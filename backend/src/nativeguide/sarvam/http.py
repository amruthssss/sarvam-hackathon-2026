"""SarvamPort over Sarvam AI's REST API.

Every failure is raised as SarvamError naming the operation and, if there was one, the HTTP
status; a timeout is raised as its subclass SarvamTimeout. The key, the request and the
response never reach the message, and SarvamError is raised outside any `except` block so
that no chained exception carries them either.

The key of a call is `request_key` if it is set (KEY_MODE=user: the caller's own key, for one
request), else the constructor's. Sarvam's refusal of a key (HTTP 401, 402 or 403) is raised as
SarvamKeyRejected and recorded in the request's `key_verdict`, if it has one. Sarvam's error
text is never read, so a key it quotes cannot reach a message or a log.
"""

import base64
import json
import logging
from collections.abc import Mapping
from contextvars import ContextVar
from typing import Any, Literal

import httpx

from nativeguide.domain.models import Language
from nativeguide.domain.voices import pace_for, speaker_for
from nativeguide.sarvam.port import SarvamCutOff, SarvamError, SarvamRateLimited, SarvamTimeout

# Timeouts in seconds, per attempt.
_STT_TIMEOUT = 20.0
# Above the 34 s planner call cap, so the service's own per-call limit governs a planner call
# (review ANS-PAR, m-5). The talker's acknowledgement and replies have their own shorter
# limits; /v1/explain's talker call (reasoning off) has only this one.
_CHAT_TIMEOUT = 36.0
_TTS_TIMEOUT = 15.0
_TEXT_TIMEOUT = 10.0  # language identification and translation

_KEYTERM_LIMIT = 50
_LID_INPUT_LIMIT = 1000
_FINISH_REASONS = frozenset({"stop", "length", "tool_calls", "content_filter", "function_call"})

THINKER_MODEL = "sarvam-105b"
"""Decides every step; the model of a chat call made without `model`."""
TALKER_MODEL = "sarvam-105b-conversations"
"""Talks to the person; called with reasoning off. It never decides a step."""

_log = logging.getLogger(__name__)

KeyRefusal = Literal["key_invalid", "no_credits"]
_KEY_REFUSALS: dict[int, KeyRefusal] = {401: "key_invalid", 403: "key_invalid", 402: "no_credits"}

request_key: ContextVar[str | None] = ContextVar("sarvam_request_key", default=None)
"""The caller's own Sarvam key, for one request only (KEY_MODE=user). api/keys.py sets it and
resets it in a `finally`; tasks the request starts inherit it. Unset in KEY_MODE=server."""


class KeyVerdict:
    """What Sarvam said about one request's key: None, or the first refusal. One per request,
    shared with the tasks that the request starts. Holds no key.
    """

    __slots__ = ("status",)

    def __init__(self) -> None:
        self.status: KeyRefusal | None = None


key_verdict: ContextVar[KeyVerdict | None] = ContextVar("sarvam_key_verdict", default=None)
"""Set beside `request_key`, so that a refusal swallowed by a service still reaches the API."""


class SarvamKeyRejected(SarvamError):
    """Sarvam refused the key: `reason` is "key_invalid" (HTTP 401/403) or "no_credits" (402)."""

    def __init__(self, operation: str, status: int, reason: KeyRefusal) -> None:
        super().__init__(f"{operation}: HTTP {status}")
        self.reason: KeyRefusal = reason


class SarvamHttp:
    def __init__(
        self,
        api_key: str | None,
        base_url: str = "https://api.sarvam.ai",
        speaker: str | None = None,
        schema_mode: Literal["json_schema", "json_object"] = "json_schema",
        client: httpx.AsyncClient | None = None,
        temperature: float = 0.5,
        reasoning_effort: Literal["off", "low", "medium", "high"] = "low",
        max_tokens: int = 4096,
        speakers: Mapping[Language, str] | None = None,
        preprocessing: bool = True,
        planner_mode: Literal["reasoning", "strict_json"] = "reasoning",
        talker_model: str = TALKER_MODEL,
    ) -> None:
        """`speakers` replaces the default voice of some languages; `speaker`, if set, is the
        voice of every language. A `client` passed in stays the caller's to close.

        In `planner_mode` "reasoning" a thinker call with a schema (a planner call) sends no
        response_format: any response_format makes sarvam-105b skip its reasoning (measured
        29 Dec), so the caller reads the JSON from the reply text. "strict_json" sends the
        `schema_mode` response_format as before. A call to `talker_model` always has reasoning
        off, and keeps a schema it is given as a response_format.

        `api_key=None` (KEY_MODE=user) sends a call only when `request_key` is set.
        """
        self._api_key = api_key
        self._base_url = base_url.rstrip("/")
        self._speaker = speaker
        self._speakers: Mapping[Language, str] = {} if speakers is None else speakers
        self._preprocessing = preprocessing
        self._schema_mode = schema_mode
        self._temperature = temperature
        self._reasoning_effort = reasoning_effort
        self._max_tokens = max_tokens
        self._planner_mode = planner_mode
        self._talker_model = talker_model
        self._client = httpx.AsyncClient() if client is None else client
        self._owns_client = client is None

    async def aclose(self) -> None:
        if self._owns_client:
            await self._client.aclose()

    async def transcribe(self, audio_wav: bytes, language: Language, keyterms: list[str]) -> str:
        form: dict[str, str] = {
            "model": "saaras:v4",
            "mode": "codemix",
            "language_code": language.value,
        }
        if keyterms:
            # One `keyterms` field holding a JSON array of strings: the live API answers 400
            # ("'keyterms' must be a valid JSON array of strings") to repeated fields.
            form["keyterms"] = json.dumps(keyterms[:_KEYTERM_LIMIT], ensure_ascii=False)
        reply = await self._post(
            "transcribe",
            "/speech-to-text",
            _STT_TIMEOUT,
            data=form,
            files={"file": ("audio.wav", audio_wav, "audio/wav")},
        )
        return _text("transcribe", reply.get("transcript"))

    async def chat(
        self,
        messages: list[dict[str, str]],
        json_schema: dict[str, object] | None,
        *,
        model: str | None = None,
    ) -> str:
        """`model=None` is the thinker, THINKER_MODEL, which always reasons."""
        chosen = THINKER_MODEL if model is None else model
        talker = model is not None and model == self._talker_model
        body: dict[str, object] = {
            "model": chosen,
            "temperature": self._temperature,
            # JSON null is how Sarvam's model page disables reasoning.
            "reasoning_effort": (
                None if talker or self._reasoning_effort == "off" else self._reasoning_effort
            ),
            "max_tokens": self._max_tokens,
            "messages": messages,
        }
        if json_schema is not None and (talker or self._planner_mode == "strict_json"):
            body["response_format"] = self._response_format(json_schema)
        reply = await self._post("chat", "/v2/chat/completions", _CHAT_TIMEOUT, json=body)
        _log_chat_usage(reply)  # before the content, so a truncated empty reply is visible
        if _finish_reason(reply) == "length":
            raise SarvamCutOff("chat: cut off at the token limit")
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

    async def translate(
        self, text: str, target: Language, *, source: str = "auto", model: str | None = None
    ) -> str:
        body = {
            "input": text,
            "source_language_code": source,
            "target_language_code": target.value,
            "model": model or "mayura:v1",
        }
        if model is None:  # the colloquial style is mayura's
            body["mode"] = "modern-colloquial"
        reply = await self._post(
            "translate",
            "/translate",
            _TEXT_TIMEOUT,
            json=body,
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
        refusal = _KEY_REFUSALS.get(response.status_code)
        if refusal is not None:
            verdict = key_verdict.get()
            if verdict is not None and verdict.status is None:
                verdict.status = refusal
            raise SarvamKeyRejected(operation, response.status_code, refusal)
        if response.status_code == 429:
            raise SarvamRateLimited(f"{operation}: HTTP 429")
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
        key = request_key.get() or self._api_key  # read per call: the caller's key, if any
        if key is None:
            raise SarvamError(f"{operation}: no key")
        headers = {"api-subscription-key": key}
        try:
            return await self._client.post(
                self._base_url + path, headers=headers, timeout=seconds, **content
            )
        except httpx.TimeoutException:
            timed_out = True
        except Exception:  # anything else from the client may quote the key or the body
            timed_out = False
        if timed_out:
            raise SarvamTimeout(f"{operation}: timed out")
        raise SarvamError(f"{operation}: request failed")


def _finish_reason(reply: dict[str, Any]) -> str:
    """The reply's finish reason if it is an allow-listed one, else "other" or "none"."""
    try:
        reason = reply["choices"][0]["finish_reason"]
    except (KeyError, IndexError, TypeError):
        reason = None
    if not isinstance(reason, str):
        return "none"
    return reason if reason in _FINISH_REASONS else "other"


def _log_chat_usage(reply: dict[str, Any]) -> None:
    """Token counts and an allow-listed finish reason; never text from the server."""
    reason = _finish_reason(reply)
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
