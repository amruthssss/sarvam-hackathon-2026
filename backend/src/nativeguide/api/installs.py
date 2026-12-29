"""Anonymous installs (spec 13.2): a per-install rate limit and the owner's status counts.

The phone sends a random UUID v4 as X-Install-Id; it holds no personal data. Requests without
a valid one share one "unknown" bucket with the same limits. Everything is in memory: counts
reset on restart and at 00:00 UTC, nothing is written to disk, and an install id is never
logged or returned.
"""

import secrets
import time
import uuid
from collections import OrderedDict, deque
from collections.abc import Awaitable, Callable
from typing import Annotated, Literal

from fastapi import Header
from pydantic import BaseModel, SecretStr
from starlette.responses import JSONResponse
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from nativeguide.api.auth import Unauthorized
from nativeguide.api.keys import looks_like_key

RequestKind = Literal["step", "transcribe", "other"]

MINUTE_S = 60.0
DAY_S = 86_400.0
MAX_INSTALLS_PER_DAY = 10_000
"""At most this many install buckets are held, so memory stays bounded; past it, the one used
least recently is evicted."""

_MAX_ID_CHARS = 64
_KINDS: dict[str, RequestKind] = {
    "/v1/step": "step",
    "/v1/transcribe": "transcribe",
    "/v1/text-turn": "transcribe",  # a typed turn counts as a transcription
}


class StatusCounts(BaseModel):
    """The owner's status page: counts only, never ids, goals, screens or keys."""

    installs_today: int
    steps_today: int
    transcriptions_today: int
    errors_today: int
    uptime_s: int


class _Bucket:
    """One install's requests: the times within the last minute, and today's count."""

    __slots__ = ("recent", "today")

    def __init__(self) -> None:
        self.recent: deque[float] = deque()
        self.today = 0


class InstallTracker:
    """Per-install request limits (a sliding minute and the UTC day), one shared limit on key
    checks, and today's counts.

    At most `max_installs` install buckets are held: past that, a new install evicts the one
    used least recently, which starts afresh if it comes back. Requests without a valid
    install id share one "unknown" bucket. `clock` gives wall-clock seconds since the epoch;
    days start at 00:00 UTC.
    """

    def __init__(
        self,
        per_minute: int = 30,
        per_day: int = 600,
        clock: Callable[[], float] = time.time,
        max_installs: int = MAX_INSTALLS_PER_DAY,
        key_check_per_minute: int = 60,
    ) -> None:
        self._per_minute = per_minute
        self._per_day = per_day
        self._clock = clock
        self._max_installs = max_installs
        self._key_check_per_minute = key_check_per_minute
        self._started = clock()
        self._day = _day_of(self._started)
        self._installs: OrderedDict[str, _Bucket] = OrderedDict()  # least recently used first
        self._unknown = _Bucket()
        self._key_checks: deque[float] = deque()
        self._evicted_today = 0  # evicted installs that had made a request today
        self._steps = 0
        self._transcriptions = 0
        self._errors = 0

    @property
    def tracked_installs(self) -> int:
        """How many install buckets are held: never more than `max_installs`."""
        return len(self._installs)

    def hit(self, install_id: str | None, kind: RequestKind, *, key_check: bool = False) -> bool:
        """Count one request; False means it is over a limit, and then nothing is counted.

        `key_check=True` (a POST /v1/key/check carrying a key) also needs a slot under the
        limit shared by all installs, taken only once the install's own limits allow it.
        """
        now = self._clock()
        self._roll(now)
        bucket = self._bucket(install_id)
        _expire(bucket.recent, now)
        if len(bucket.recent) >= self._per_minute or bucket.today >= self._per_day:
            return False
        if key_check and not self._take_key_check_slot(now):
            return False
        bucket.recent.append(now)
        bucket.today += 1
        if kind == "step":
            self._steps += 1
        elif kind == "transcribe":
            self._transcriptions += 1
        return True

    def _take_key_check_slot(self, now: float) -> bool:
        """A slot under `key_check_per_minute` for all installs; False (nothing taken) if full."""
        _expire(self._key_checks, now)
        if len(self._key_checks) >= self._key_check_per_minute:
            return False
        self._key_checks.append(now)
        return True

    def record_error(self) -> None:
        self._roll(self._clock())
        self._errors += 1

    def snapshot(self) -> StatusCounts:
        """Today's counts. `installs_today` can count an install twice if it was evicted (past
        `max_installs`) and came back the same day.
        """
        now = self._clock()
        self._roll(now)
        return StatusCounts(
            installs_today=self._evicted_today + sum(1 for b in self._installs.values() if b.today),
            steps_today=self._steps,
            transcriptions_today=self._transcriptions,
            errors_today=self._errors,
            uptime_s=int(max(0.0, now - self._started)),
        )

    def _bucket(self, install_id: str | None) -> _Bucket:
        canonical = _canonical(install_id)
        if canonical is None:
            return self._unknown
        bucket = self._installs.get(canonical)
        if bucket is not None:
            self._installs.move_to_end(canonical)
            return bucket
        if len(self._installs) >= self._max_installs:
            _, evicted = self._installs.popitem(last=False)
            if evicted.today:
                self._evicted_today += 1
        bucket = self._installs[canonical] = _Bucket()
        return bucket

    def _roll(self, now: float) -> None:
        """At a new UTC day, start today's counts afresh and drop buckets idle for a minute;
        the last minute's requests still count against the minute limit.
        """
        day = _day_of(now)
        if day == self._day:
            return
        self._day = day
        self._steps = self._transcriptions = self._errors = self._evicted_today = 0
        self._unknown.today = 0
        for install, bucket in list(self._installs.items()):
            bucket.today = 0
            _expire(bucket.recent, now)
            if not bucket.recent:
                del self._installs[install]


class InstallLimiter:
    """ASGI middleware for the /v1/ routes but the owner's /v1/admin/ ones.

    Over a limit (the install's own, or the shared one on /v1/key/check) it answers 429
    `{"error":"rate_limited"}` without calling the app. It counts
    a request that ends in a server error (HTTP 5xx or an unhandled exception) once.
    """

    def __init__(self, app: ASGIApp, tracker: InstallTracker) -> None:
        self._app = app
        self._tracker = tracker

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        path: str = scope["path"] if scope["type"] == "http" else ""
        if not path.startswith("/v1/") or path.startswith("/v1/admin/"):
            await self._app(scope, receive, send)
            return
        # Only a key check that can reach Sarvam takes a slot under the limit shared by all.
        shared = (
            path == "/v1/key/check"
            and scope["method"] == "POST"
            and looks_like_key(_header(scope, b"x-sarvam-key"))
        )
        kind = _KINDS.get(path, "other")
        if not self._tracker.hit(_header(scope, b"x-install-id"), kind, key_check=shared):
            await JSONResponse({"error": "rate_limited"}, status_code=429)(scope, receive, send)
            return
        status = 0

        async def watch(message: Message) -> None:
            nonlocal status
            if message["type"] == "http.response.start":
                status = message["status"]
            await send(message)

        try:
            await self._app(scope, receive, watch)
        except Exception:
            self._tracker.record_error()
            raise
        if status >= 500:
            self._tracker.record_error()


def admin_token_auth(expected: SecretStr) -> Callable[[str | None], Awaitable[None]]:
    """A FastAPI dependency: X-Admin-Token must equal ADMIN_TOKEN, compared in constant time."""
    expected_bytes = expected.get_secret_value().encode()

    async def require_admin_token(
        x_admin_token: Annotated[str | None, Header()] = None,
    ) -> None:
        given = (x_admin_token or "").encode()
        if not secrets.compare_digest(given, expected_bytes):
            raise Unauthorized

    return require_admin_token


def _day_of(now: float) -> int:
    return int(now // DAY_S)


def _expire(times: deque[float], now: float) -> None:
    """Drop the times that are a minute old or more."""
    while times and times[0] <= now - MINUTE_S:
        times.popleft()


def _canonical(install_id: str | None) -> str | None:
    """The install id as a lowercase UUID v4, or None if it is not one."""
    if not install_id or len(install_id) > _MAX_ID_CHARS:
        return None
    try:
        parsed = uuid.UUID(install_id)
    except ValueError:
        return None
    return str(parsed) if parsed.version == 4 else None


def _header(scope: Scope, wanted: bytes) -> str | None:
    """The first value of a header, by its lowercase name."""
    for name, value in scope["headers"]:
        if name == wanted:
            return bytes(value).decode("latin-1")
    return None
