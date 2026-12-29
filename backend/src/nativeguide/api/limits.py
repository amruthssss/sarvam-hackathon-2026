"""Request body caps, checked before anything reads or parses a body.

FastAPI reads and parses a body before it runs the token and key checks, so one unauthenticated
request of tens of MB could push a 512 MB instance out of memory and lose every session. This
pure ASGI middleware runs outside the rest of the app, the install limiter included:

- a declared Content-Length over the route's cap gets 413 `too_large` at once, unread;
- a body without one (chunked) is counted as it streams in, and the request gets 413 the moment
  the count crosses the cap. The app never sees more than the cap; whatever it was answering
  is replaced by the 413.

Nothing here logs a body or any header value.
"""

import logging
from typing import Final

from starlette.types import ASGIApp, Message, Receive, Scope, Send

_log = logging.getLogger(__name__)

DEFAULT_MAX_BODY_BYTES: Final = 256 * 1024
"""Every route but /v1/transcribe. The largest screen the contract allows (60 elements with
300-character labels) is under half of it, even with every character JSON-escaped; with the
largest app list as well (150 names of 40 characters) the step request is under 60% of it."""
AUDIO_BYTES: Final = 30 * 16_000 * 2 + 44
"""The largest audio part /v1/transcribe accepts: 30 s of 16 kHz mono 16-bit PCM plus the WAV
header. The same number as app.MAX_AUDIO_BYTES, which a test pins."""
MULTIPART_OVERHEAD_BYTES: Final = 64 * 1024
"""Room for the `request` field and the multipart boundaries and part headers."""
TRANSCRIBE_MAX_BODY_BYTES: Final = AUDIO_BYTES + MULTIPART_OVERHEAD_BYTES

_CAPS: Final = {"/v1/transcribe": TRANSCRIBE_MAX_BODY_BYTES}
_MAX_LENGTH_DIGITS: Final = 18
"""A declared length with more digits than this is over any cap; it is not parsed."""
_TOO_LARGE: Final = b'{"error":"too_large"}'


def max_body_bytes(path: str) -> int:
    return _CAPS.get(path, DEFAULT_MAX_BODY_BYTES)


class BodyTooLarge(Exception):
    """Raised from receive() once a streamed body has crossed its cap, and on every read after."""


class BodyLimit:
    def __init__(self, app: ASGIApp) -> None:
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        cap = max_body_bytes(scope["path"])
        declared = _declared_length(scope)
        if declared is not None and declared > cap:
            await _too_large(send, cap)
            return
        seen = 0
        over = False
        answered = False

        async def capped_receive() -> Message:
            nonlocal seen, over
            if over:
                raise BodyTooLarge
            message = await receive()
            if message["type"] == "http.request":
                seen += len(message.get("body", b""))
                if seen > cap:
                    over = True  # this chunk is dropped: the app never gets past the cap
                    raise BodyTooLarge
            return message

        async def guarded_send(message: Message) -> None:
            nonlocal answered
            if over and not answered:
                return  # the 413 below replaces whatever the app answers
            if message["type"] == "http.response.start":
                answered = True
            await send(message)

        try:
            await self.app(scope, capped_receive, guarded_send)
        except Exception:
            # FastAPI turns a failed body read into a 400; anything else that escapes is the
            # same refusal, unless a response had already started before the cap was crossed.
            if answered or not over:
                raise
        if over and not answered:
            await _too_large(send, cap)


def _declared_length(scope: Scope) -> int | None:
    """The largest Content-Length the request declares, or None if none parses as a number."""
    declared: int | None = None
    for name, value in scope["headers"]:
        if name.lower() != b"content-length":
            continue
        digits = bytes(value).strip()
        if not digits.isdigit():
            continue  # not a length: the body is counted as it streams in instead
        length = int(digits) if len(digits) <= _MAX_LENGTH_DIGITS else 10**_MAX_LENGTH_DIGITS
        declared = length if declared is None else max(declared, length)
    return declared


async def _too_large(send: Send, cap: int) -> None:
    _log.info("request_body_too_large cap_bytes=%d", cap)
    headers = [
        (b"content-type", b"application/json"),
        (b"content-length", str(len(_TOO_LARGE)).encode()),
        (b"connection", b"close"),
    ]
    await send({"type": "http.response.start", "status": 413, "headers": headers})
    await send({"type": "http.response.body", "body": _TOO_LARGE})
