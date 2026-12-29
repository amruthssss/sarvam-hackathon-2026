"""Bring-your-own Sarvam key (KEY_MODE=user, spec 13.1).

Each Sarvam-calling request carries the person's key in the X-Sarvam-Key header. The key is
held only in the request-scoped `request_key` (sarvam/http.py) while that request runs, and is
reset in a `finally`. It is never stored in a session, logged, echoed or put in an error, and
Sarvam's error text (which might quote it) is never read. In KEY_MODE=server the header is
ignored and the environment key is used, as before.
"""

import asyncio
import re
from collections.abc import AsyncIterator, Awaitable, Callable
from contextlib import asynccontextmanager
from typing import Annotated, Literal

from fastapi import FastAPI, Header, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel

from nativeguide.config import KeyMode
from nativeguide.sarvam.http import KeyVerdict, SarvamKeyRejected, key_verdict, request_key
from nativeguide.sarvam.port import SarvamError, SarvamPort

KEY_CHECK_TEXT = "Hello"
"""What /v1/key/check sends to Sarvam's text language identification, its cheapest call."""

KEY_CHECK_TIMEOUT_S = 10.0
"""The whole check, retry included; past it the answer is "unavailable"."""

_KEY_SHAPE = re.compile(r"[\x21-\x7e]{1,256}")
"""Printable ASCII without spaces, at most 256 characters. Anything else is not a key, and is
never put in a header."""


def looks_like_key(value: str | None) -> bool:
    """Whether `value`, without surrounding spaces, has the shape of a key. Logs nothing."""
    return _KEY_SHAPE.fullmatch((value or "").strip()) is not None


class KeyRequired(Exception):
    """KEY_MODE=user, and the request has no X-Sarvam-Key or a blank one."""


class KeyInvalid(Exception):
    """The key is malformed, or Sarvam refused it (HTTP 401 or 403)."""


class NoCredits(Exception):
    """Sarvam refused the key for want of credits (HTTP 402)."""


class KeyCheckResponse(BaseModel):
    status: Literal["ok", "key_invalid", "no_credits", "unavailable"]


def sarvam_key_header(mode: KeyMode) -> Callable[[str | None], Awaitable[str | None]]:
    """A FastAPI dependency: the request's key in KEY_MODE=user, None in KEY_MODE=server.

    Raises KeyRequired for a missing or blank header and KeyInvalid for a malformed one.
    """

    async def read_key(x_sarvam_key: Annotated[str | None, Header()] = None) -> str | None:
        if mode is KeyMode.server:
            return None  # the environment key, as before
        key = (x_sarvam_key or "").strip()
        if not key:
            raise KeyRequired
        if not looks_like_key(key):
            raise KeyInvalid
        return key

    return read_key


@asynccontextmanager
async def key_scope(key: str | None) -> AsyncIterator[KeyVerdict]:
    """Make `key` this request's Sarvam key while the body runs, and yield what Sarvam says
    about it. `key=None` (KEY_MODE=server) sets nothing.
    """
    verdict = KeyVerdict()
    if key is None:
        yield verdict
        return
    key_token = request_key.set(key)
    verdict_token = key_verdict.set(verdict)
    try:
        yield verdict
    finally:
        key_verdict.reset(verdict_token)
        request_key.reset(key_token)


@asynccontextmanager
async def sarvam_key(key: str | None) -> AsyncIterator[None]:
    """`key_scope`, then KeyInvalid or NoCredits if Sarvam refused the key, in place of what
    the body returned or raised: the services turn a failed call into a fallback reply, which
    would hide a key that the person has to fix.
    """
    async with key_scope(key) as verdict:
        try:
            yield
        except Exception:
            if verdict.status is None:
                raise
    if verdict.status == "key_invalid":
        raise KeyInvalid
    if verdict.status == "no_credits":
        raise NoCredits


async def check_key(
    port: SarvamPort, key: str | None, timeout_s: float = KEY_CHECK_TIMEOUT_S
) -> KeyCheckResponse:
    """Try `key` (KEY_MODE=server: the environment key) on Sarvam's cheapest call."""
    async with key_scope(key):
        try:
            async with asyncio.timeout(timeout_s):
                await port.identify_language(KEY_CHECK_TEXT)
        except SarvamKeyRejected as refused:
            return KeyCheckResponse(status=refused.reason)
        except (SarvamError, TimeoutError):  # an outage, a slow or odd reply: not the key
            return KeyCheckResponse(status="unavailable")
    return KeyCheckResponse(status="ok")


_ERRORS: dict[type[Exception], tuple[str, int]] = {
    KeyRequired: ("key_required", 401),
    KeyInvalid: ("key_invalid", 401),
    NoCredits: ("no_credits", 402),
}


def add_key_error_handlers(app: FastAPI) -> None:
    """One fixed body per error, never the key."""
    for kind, (error, status) in _ERRORS.items():
        app.add_exception_handler(kind, _fixed_body(error, status))


def _fixed_body(error: str, status: int) -> Callable[[Request, Exception], Awaitable[JSONResponse]]:
    async def handler(request: Request, exc: Exception) -> JSONResponse:
        return JSONResponse({"error": error}, status_code=status)

    return handler
