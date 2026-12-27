"""SarvamPort over Sarvam AI's REST API.

Every failure is raised as SarvamError naming the operation and, if there was one, the HTTP
status; a timeout is raised as its subclass SarvamTimeout. The key, the request and the
response never reach the message, and SarvamError is raised outside any `except` block so
that no chained exception carries them either.
"""

import base64
from typing import Any, Literal

import httpx

from nativeguide.domain.models import Language
from nativeguide.sarvam.port import SarvamError, SarvamTimeout

# Timeouts in seconds, per attempt.
_STT_TIMEOUT = 20.0
_CHAT_TIMEOUT = 30.0
_TTS_TIMEOUT = 15.0
_TEXT_TIMEOUT = 10.0  # language identification and translation

_KEYTERM_LIMIT = 50
_LID_INPUT_LIMIT = 1000


class SarvamHttp:
    def __init__(
        self,
        api_key: str,
        base_url: str = "https://api.sarvam.ai",
        speaker: str | None = None,
        schema_mode: Literal["json_schema", "json_object"] = "json_schema",
        client: httpx.AsyncClient | None = None,
    ) -> None:
        """A `client` passed in stays the caller's to close."""
        self._headers = {"api-subscription-key": api_key}
        self._base_url = base_url.rstrip("/")
        self._speaker = speaker
        self._schema_mode = schema_mode
        self._client = httpx.AsyncClient() if client is None else client
        self._owns_client = client is None

    async def aclose(self) -> None:
        if self._owns_client:
            await self._client.aclose()

    async def transcribe(self, audio_wav: bytes, language: Language, keyterms: list[str]) -> str:
        form: dict[str, str | list[str]] = {
            "model": "saaras:v4",
            "mode": "codemix",
            "language_code": language.value,
        }
        if keyterms:
            # One repeated `keyterms` field per term. This encoding is unverified until the
            # live smoke test.
            form["keyterms"] = keyterms[:_KEYTERM_LIMIT]
        reply = await self._post(
            "transcribe",
            "/speech-to-text",
            _STT_TIMEOUT,
            data=form,
            files={"file": ("audio.wav", audio_wav, "audio/wav")},
        )
        return _text("transcribe", reply.get("transcript"))

    async def chat(
        self, messages: list[dict[str, str]], json_schema: dict[str, object] | None
    ) -> str:
        body: dict[str, object] = {
            "model": "sarvam-105b",
            "reasoning_effort": "low",
            "max_tokens": 1024,
            "messages": messages,
        }
        if json_schema is not None:
            body["response_format"] = self._response_format(json_schema)
        reply = await self._post("chat", "/v2/chat/completions", _CHAT_TIMEOUT, json=body)
        try:
            content = reply["choices"][0]["message"]["content"]
        except (KeyError, IndexError, TypeError):
            content = None
        return _text("chat", content)

    async def identify_language(self, text: str) -> str:
        reply = await self._post(
            "identify_language",
            "/text-lid",
            _TEXT_TIMEOUT,
            json={"input": text[:_LID_INPUT_LIMIT]},
        )
        return _text("identify_language", reply.get("language_code"))

    async def translate(self, text: str, target: Language) -> str:
        reply = await self._post(
            "translate",
            "/translate",
            _TEXT_TIMEOUT,
            json={
                "input": text,
                "source_language_code": "auto",
                "target_language_code": target.value,
                "model": "mayura:v1",
                "mode": "modern-colloquial",
            },
        )
        return _text("translate", reply.get("translated_text"))

    async def speak(self, text: str, language: Language) -> bytes:
        body: dict[str, object] = {
            "text": text,
            "language_code": language.value,
            "model": "bulbul:v4-flash",
            "pace": 0.85,
            "output_audio_codec": "mp3",
        }
        if self._speaker:
            body["speaker"] = self._speaker
        reply = await self._post("speak", "/text-to-speech", _TTS_TIMEOUT, json=body)
        try:
            audio = base64.b64decode(reply["audios"][0], validate=True)
        except (KeyError, IndexError, TypeError, ValueError):
            audio = b""
        if not audio:
            raise SarvamError("speak: missing or invalid audio in response")
        return audio

    def _response_format(self, schema: dict[str, object]) -> dict[str, object]:
        if self._schema_mode == "json_object":
            return {"type": "json_object"}
        return {
            "type": "json_schema",
            "json_schema": {"name": "step", "strict": True, "schema": schema},
        }

    async def _post(
        self, operation: str, path: str, seconds: float, **content: Any
    ) -> dict[str, Any]:
        """POST with one retry on 429 or 5xx; returns the JSON object of a 2xx reply."""
        response = await self._send(operation, path, seconds, content)
        if response.status_code == 429 or response.is_server_error:
            response = await self._send(operation, path, seconds, content)
        if not response.is_success:
            raise SarvamError(f"{operation}: HTTP {response.status_code}")
        try:
            reply = response.json()
        except (ValueError, RecursionError):
            reply = None
        if not isinstance(reply, dict):
            raise SarvamError(f"{operation}: response is not a JSON object")
        return reply

    async def _send(
        self, operation: str, path: str, seconds: float, content: dict[str, Any]
    ) -> httpx.Response:
        try:
            return await self._client.post(
                self._base_url + path, headers=self._headers, timeout=seconds, **content
            )
        except httpx.TimeoutException:
            timed_out = True
        except Exception:  # anything else from the client may quote the key or the body
            timed_out = False
        if timed_out:
            raise SarvamTimeout(f"{operation}: timed out")
        raise SarvamError(f"{operation}: request failed")


def _text(operation: str, value: object) -> str:
    if not isinstance(value, str) or not value.strip():
        raise SarvamError(f"{operation}: missing or empty field in response")
    return value
