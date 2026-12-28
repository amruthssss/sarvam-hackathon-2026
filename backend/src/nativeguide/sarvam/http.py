"""SarvamPort over Sarvam AI's REST API.

Every failure is raised as SarvamError naming the operation and, if there was one, the HTTP
status; a timeout is raised as its subclass SarvamTimeout. The key, the request and the
response never reach the message, and SarvamError is raised outside any `except` block so
that no chained exception carries them either.
"""

import base64
import logging
from collections.abc import Mapping
from typing import Any, Literal

import httpx

from nativeguide.domain.models import Language
from nativeguide.domain.voices import pace_for, speaker_for
from nativeguide.sarvam.port import SarvamError, SarvamTimeout

# Timeouts in seconds, per attempt.
_STT_TIMEOUT = 20.0
_CHAT_TIMEOUT = 30.0
_TTS_TIMEOUT = 15.0
_TEXT_TIMEOUT = 10.0  # language identification and translation

_KEYTERM_LIMIT = 50
_LID_INPUT_LIMIT = 1000
_FINISH_REASONS = frozenset({"stop", "length", "tool_calls", "content_filter", "function_call"})

_log = logging.getLogger(__name__)


class SarvamHttp:
    def __init__(
        self,
        api_key: str,
        base_url: str = "https://api.sarvam.ai",
        speaker: str | None = None,
        schema_mode: Literal["json_schema", "json_object"] = "json_schema",
        client: httpx.AsyncClient | None = None,
        temperature: float = 0.5,
        reasoning_effort: Literal["off", "low", "medium", "high"] = "low",
        max_tokens: int = 1024,
        speakers: Mapping[Language, str] | None = None,
        preprocessing: bool = True,
    ) -> None:
        """`speakers` replaces the default voice of some languages; `speaker`, if set, is the
        voice of every language. A `client` passed in stays the caller's to close.
        """
        self._headers = {"api-subscription-key": api_key}
        self._base_url = base_url.rstrip("/")
        self._speaker = speaker
        self._speakers: Mapping[Language, str] = {} if speakers is None else speakers
        self._preprocessing = preprocessing
        self._schema_mode = schema_mode
        self._temperature = temperature
        self._reasoning_effort = reasoning_effort
        self._max_tokens = max_tokens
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
            "temperature": self._temperature,
            # JSON null is how Sarvam's model page disables reasoning.
            "reasoning_effort": None if self._reasoning_effort == "off" else self._reasoning_effort,
            "max_tokens": self._max_tokens,
            "messages": messages,
        }
        if json_schema is not None:
            body["response_format"] = self._response_format(json_schema)
        reply = await self._post("chat", "/v2/chat/completions", _CHAT_TIMEOUT, json=body)
        _log_chat_usage(reply)  # before the content, so a truncated empty reply is visible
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
        speaker = speaker_for(language, self._speakers, self._speaker)
        body: dict[str, object] = {
            "text": text,
            "language_code": language.value,
            "model": "bulbul:v4-flash",
            "speaker": speaker,
            "pace": pace_for(speaker),
            "enable_preprocessing": self._preprocessing,
            "output_audio_codec": "mp3",
        }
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


def _log_chat_usage(reply: dict[str, Any]) -> None:
    """Token counts and an allow-listed finish reason; never text from the server."""
    try:
        reason = reply["choices"][0]["finish_reason"]
    except (KeyError, IndexError, TypeError):
        reason = None
    if not isinstance(reason, str):
        reason = "none"
    elif reason not in _FINISH_REASONS:
        reason = "other"
    _log.info(
        "sarvam_usage name=chat finish_reason=%s prompt_tokens=%s completion_tokens=%s "
        "reasoning_tokens=%s cached_tokens=%s",
        reason,
        _count(reply, "usage", "prompt_tokens"),
        _count(reply, "usage", "completion_tokens"),
        _count(reply, "usage", "completion_tokens_details", "reasoning_tokens"),
        _count(reply, "usage", "prompt_tokens_details", "cached_tokens"),
    )


def _count(reply: dict[str, Any], *path: str) -> int | str:
    """The non-negative integer at `path`, else "none"."""
    value: object = reply
    for key in path:
        value = value.get(key) if isinstance(value, dict) else None
    if isinstance(value, int) and not isinstance(value, bool) and value >= 0:
        return value
    return "none"


def _text(operation: str, value: object) -> str:
    if not isinstance(value, str) or not value.strip():
        raise SarvamError(f"{operation}: missing or empty field in response")
    return value
