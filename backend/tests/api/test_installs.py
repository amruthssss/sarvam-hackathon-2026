"""Anonymous installs: the per-install rate limit and the owner's status page (spec 13.2).

The API tests run in fake mode (no Sarvam key), with Settings built in code: no test reads
backend/.env. Install ids are random UUIDs made by the test.
"""

import json
import logging
import secrets
import uuid
from collections.abc import AsyncIterator, Iterator
from contextlib import asynccontextmanager

import httpx
import pytest
import respx
from fastapi import FastAPI
from starlette.applications import Starlette
from starlette.requests import Request
from starlette.responses import PlainTextResponse
from starlette.routing import Route
from starlette.types import Message, Receive, Scope, Send

from nativeguide.api import installs as installs_module
from nativeguide.api.app import CANNED_DEMO_GOAL, create_app
from nativeguide.api.installs import (
    MAX_INSTALLS_PER_DAY,
    InstallLimiter,
    InstallTracker,
    StatusCounts,
)
from nativeguide.config import KeyMode, Settings, load_settings

TOKEN = "test-token-0123456789"
ADMIN = "admin-token-not-real-0123456789"
AUTH = {"X-Demo-Token": TOKEN}
WAV = b"RIFF0000WAVEfmt "
DAY = 86_400.0
START = 20_000 * DAY + 3_600.0
"""01:00 UTC on some day."""
SCREEN: dict[str, object] = {
    "package": "com.android.settings",
    "title": "Settings",
    "elements": [
        {
            "id": "e1",
            "role": "button",
            "label": "Display",
            "bounds": [0, 450, 1080, 600],
            "clickable": True,
        }
    ],
}


@pytest.fixture(autouse=True)
def _isolated(monkeypatch: pytest.MonkeyPatch) -> Iterator[None]:
    for name in (
        "KEY_MODE",
        "SARVAM_API_KEY",
        "DEMO_TOKEN",
        "ADMIN_TOKEN",
        "RATE_PER_MINUTE",
        "RATE_PER_DAY",
        "LOG_LEVEL",
    ):
        monkeypatch.delenv(name, raising=False)
    logger = logging.getLogger("nativeguide")
    level = logger.level
    yield
    logger.setLevel(level)


class ManualClock:
    def __init__(self, now: float) -> None:
        self.now = now

    def __call__(self) -> float:
        return self.now


def new_id() -> str:
    return str(uuid.uuid4())


def settings(**changes: object) -> Settings:
    values: dict[str, object] = {"demo_token": TOKEN, **changes}
    return Settings(_env_file=None, **values)  # type: ignore[arg-type]


@asynccontextmanager
async def running(app: FastAPI) -> AsyncIterator[httpx.AsyncClient]:
    async with app.router.lifespan_context(app):
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(
            transport=transport, base_url="http://test", headers=AUTH
        ) as client:
            yield client


def install(install_id: str | None) -> dict[str, str]:
    return {} if install_id is None else {"X-Install-Id": install_id}


def keyed(install_id: str, key: str = "placeholder-key-not-real-0001") -> dict[str, str]:
    """Headers of a key check: the install id and a made-up key."""
    return {**install(install_id), "X-Sarvam-Key": key}


async def new_session(client: httpx.AsyncClient, install_id: str | None) -> httpx.Response:
    return await client.post(
        "/v1/sessions", json={"language": "en-IN"}, headers=install(install_id)
    )


async def guided_turn(client: httpx.AsyncClient, install_id: str) -> list[httpx.Response]:
    """Session, transcription and confirmed step from one install, in fake mode."""
    session = await new_session(client, install_id)
    session_id = session.json()["session_id"]
    body = {"session_id": session_id, "transcription_id": "t1", "language": "en-IN"}
    heard = await client.post(
        "/v1/transcribe",
        data={"request": json.dumps(body)},
        files={"audio": ("speech.wav", WAV, "audio/wav")},
        headers=install(install_id),
    )
    assert heard.json()["transcript"] == CANNED_DEMO_GOAL
    step = {
        "session_id": session_id,
        "step_id": "s1",
        "language": "en-IN",
        "screen": SCREEN,
        "last_step": None,
        "confirmed_goal": {"transcription_id": "t1", "text": CANNED_DEMO_GOAL},
    }
    planned = await client.post(
        "/v1/step", data={"request": json.dumps(step)}, headers=install(install_id)
    )
    assert planned.status_code == 200  # counted whatever the step says
    return [session, heard, planned]


# --- the tracker ----------------------------------------------------------------


def test_rate_limit_per_minute_and_day() -> None:
    clock = ManualClock(START)
    tracker = InstallTracker(per_minute=30, per_day=600, clock=clock)
    me, other = new_id(), new_id()

    assert all(tracker.hit(me, "other") for _ in range(30))
    assert not tracker.hit(me, "other")  # the 31st in a minute
    assert tracker.hit(other, "other")  # another install has its own limits
    clock.now += 59.9
    assert not tracker.hit(me, "other")
    clock.now += 0.2  # the first 30 are now over a minute old
    assert tracker.hit(me, "step")

    allowed = 31  # refused requests are not counted
    while allowed < 600:  # spaced out, so the minute limit never binds
        clock.now += 2.1
        assert tracker.hit(me, "step")
        allowed += 1
    clock.now += 120.0
    assert not tracker.hit(me, "step")  # the 601st today
    assert tracker.hit(other, "step")

    counts = tracker.snapshot()
    assert (counts.installs_today, counts.steps_today) == (2, 571)


def test_unknown_install_bucket() -> None:
    tracker = InstallTracker(per_minute=3, per_day=600, clock=ManualClock(START))
    nameless = [None, "", "not-a-uuid", str(uuid.uuid1()), "f" * 32, new_id() + "x" * 64]

    results = [tracker.hit(value, "other") for value in nameless]

    assert results == [True, True, True, False, False, False]  # one shared bucket of 3
    assert tracker.hit(new_id(), "other")  # a real install is apart
    me = uuid.uuid4()
    spellings = [str(me), str(me).upper(), "{" + str(me) + "}", me.hex]
    assert [tracker.hit(spelling, "transcribe") for spelling in spellings] == [
        True,
        True,
        True,
        False,
    ]
    counts = tracker.snapshot()
    assert counts.installs_today == 2  # the shared bucket is not an install
    assert counts.transcriptions_today == 3


def test_cap_evicts_least_recent_bucket_instead_of_unknown() -> None:
    tracker = InstallTracker(per_minute=1, per_day=600, clock=ManualClock(START), max_installs=2)
    a, b, c = new_id(), new_id(), new_id()
    assert tracker.hit(a, "other") and tracker.hit(b, "other")
    assert not tracker.hit(a, "other")  # a is now the most recent install, b the least

    assert tracker.hit(c, "other")  # b's bucket is evicted: c gets its own, not the unknown one
    assert tracker.hit(None, "other")  # so the unknown bucket is still unused
    assert not tracker.hit(a, "other")  # a kept its bucket and its limit
    assert tracker.hit(b, "other")  # b comes back with a fresh bucket, evicting c
    assert tracker.tracked_installs == 2


def test_flood_of_new_ids_does_not_lock_out_existing_active_install() -> None:
    clock = ManualClock(START)
    tracker = InstallTracker(clock=clock)  # the defaults: 30 a minute, 600 a day, 10,000 installs
    me = new_id()
    assert tracker.hit(me, "step")

    for _ in range(MAX_INSTALLS_PER_DAY + 500):  # fresh ids, one request each
        assert tracker.hit(new_id(), "other")
    clock.now += 1.0

    assert tracker.hit(me, "step")  # the active install is still served
    assert tracker.hit(new_id(), "step")  # and so is a brand-new one
    assert tracker.hit(None, "other")  # the flood never reached the unknown bucket


def test_memory_stays_bounded_at_cap() -> None:
    clock = ManualClock(START)
    tracker = InstallTracker(per_minute=30, per_day=600, clock=clock, max_installs=100)
    for _ in range(1_000):
        assert tracker.hit(new_id(), "other")
        assert tracker.tracked_installs <= 100
        clock.now += 0.01
    assert tracker.tracked_installs == 100

    clock.now += DAY  # a new day: buckets idle for over a minute are dropped
    tracker.snapshot()
    assert tracker.tracked_installs == 0


def test_key_check_cap_window_slides() -> None:
    clock = ManualClock(START)
    tracker = InstallTracker(key_check_per_minute=3, clock=clock)

    def check() -> bool:  # each from a new install, so only the shared cap can refuse
        return tracker.hit(new_id(), "other", key_check=True)

    assert [check() for _ in range(4)] == [True, True, True, False]
    clock.now += 30.0
    assert not check()
    clock.now += 29.9  # 59.9 s after the first three
    assert not check()
    clock.now += 0.2  # the first three are now over a minute old; refusals were not recorded
    assert [check() for _ in range(4)] == [True, True, True, False]


def test_key_check_refused_by_shared_cap_not_counted_against_install() -> None:
    tracker = InstallTracker(per_minute=2, key_check_per_minute=1, clock=ManualClock(START))
    me, other = new_id(), new_id()
    assert tracker.hit(me, "other", key_check=True)

    assert not tracker.hit(other, "other", key_check=True)  # the shared cap is full
    assert tracker.snapshot().installs_today == 1  # other's refused check was not counted
    assert tracker.hit(other, "other") and tracker.hit(other, "other")  # its full minute
    assert not tracker.hit(other, "other")


def test_day_rollover_resets_counts() -> None:
    clock = ManualClock(START)
    tracker = InstallTracker(per_minute=30, per_day=2, clock=clock)
    me = new_id()
    assert tracker.hit(me, "step") and tracker.hit(me, "transcribe")
    assert not tracker.hit(me, "other")
    tracker.record_error()
    assert tracker.snapshot() == StatusCounts(
        installs_today=1, steps_today=1, transcriptions_today=1, errors_today=1, uptime_s=0
    )

    clock.now = START - 3_600.0 + DAY - 1.0  # 23:59:59 UTC, the same day
    assert not tracker.hit(me, "other")
    clock.now += 1.0  # 00:00 UTC
    assert tracker.snapshot() == StatusCounts(
        installs_today=0,
        steps_today=0,
        transcriptions_today=0,
        errors_today=0,
        uptime_s=int(DAY - 3_600.0),
    )
    assert tracker.hit(me, "step") and tracker.hit(me, "step")
    assert not tracker.hit(me, "step")  # the new day's limit
    clock.now += DAY  # a day with no requests: the counts reset again
    tracker.record_error()
    assert tracker.snapshot().steps_today == 0
    assert tracker.snapshot().errors_today == 1


# --- the middleware -------------------------------------------------------------


async def test_server_errors_are_counted_once() -> None:
    tracker = InstallTracker(clock=ManualClock(START))

    async def boom(request: Request) -> PlainTextResponse:
        raise RuntimeError("boom")

    async def down(request: Request) -> PlainTextResponse:
        return PlainTextResponse("down", status_code=503)

    async def fine(request: Request) -> PlainTextResponse:
        return PlainTextResponse("ok")

    inner = Starlette(
        routes=[
            Route("/v1/boom", boom, methods=["POST"]),
            Route("/v1/down", down, methods=["POST"]),
            Route("/v1/fine", fine, methods=["POST"]),
            Route("/healthz", down, methods=["GET"]),
        ]
    )
    transport = httpx.ASGITransport(app=InstallLimiter(inner, tracker), raise_app_exceptions=False)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        statuses = [
            (await client.post("/v1/boom")).status_code,
            (await client.post("/v1/down")).status_code,
            (await client.post("/v1/fine")).status_code,
            (await client.get("/healthz")).status_code,  # not a /v1/ route: not counted
        ]

    assert statuses == [500, 503, 200, 503]
    assert tracker.snapshot().errors_today == 2


async def test_other_scopes_pass_straight_through() -> None:
    seen: list[str] = []

    async def inner(scope: Scope, receive: Receive, send: Send) -> None:
        seen.append(scope["type"])

    async def receive() -> Message:
        return {"type": "lifespan.startup"}

    async def send(message: Message) -> None:
        return None

    tracker = InstallTracker(per_minute=1, clock=ManualClock(START))
    limiter = InstallLimiter(inner, tracker)
    for _ in range(3):
        await limiter({"type": "lifespan"}, receive, send)

    assert seen == ["lifespan"] * 3


# --- the API --------------------------------------------------------------------


async def test_rate_limited_requests_get_429() -> None:
    app = create_app(settings(admin_token=ADMIN))
    me, other = new_id(), new_id()
    async with running(app) as client:
        mine = [(await new_session(client, me)).status_code for _ in range(31)]
        limited = await new_session(client, me)
        theirs = await new_session(client, other)
        nameless = await new_session(client, None)
        health = [(await client.get("/healthz")).status_code for _ in range(40)]
        status = [
            (await client.get("/v1/admin/status", headers={"X-Admin-Token": ADMIN})).status_code
            for _ in range(40)
        ]

    assert mine == [200] * 30 + [429]
    assert limited.status_code == 429
    assert limited.json() == {"error": "rate_limited"}
    assert (theirs.status_code, nameless.status_code) == (200, 200)
    assert health == [200] * 40  # never limited: Render's health check calls it
    assert status == [200] * 40  # the owner's page is not limited either


async def test_key_check_global_cap_across_installs() -> None:
    app = create_app(settings(key_check_per_minute=2, rate_per_minute=1))
    a, b, c, d = (new_id() for _ in range(4))
    async with running(app) as client:
        responses = [
            await client.post("/v1/key/check", headers=keyed(a)),
            await client.post("/v1/key/check", headers=keyed(a)),  # a's own limit
            await client.post("/v1/key/check", headers=keyed(b)),
            await client.post("/v1/key/check", headers=keyed(c)),  # the cap for everyone
            await new_session(client, d),  # other routes are not under that cap
        ]

    # a's refusal did not use up the shared cap, so b still got through.
    assert [r.status_code for r in responses] == [200, 429, 200, 429, 200]
    assert responses[0].json() == responses[2].json() == {"status": "ok"}
    assert responses[3].json() == {"error": "rate_limited"}


async def test_key_check_refused_by_shared_cap_not_counted_in_the_api() -> None:
    app = create_app(settings(key_check_per_minute=1, rate_per_minute=2))
    a, b = new_id(), new_id()
    async with running(app) as client:
        responses = [
            await client.post("/v1/key/check", headers=keyed(a)),
            await client.post("/v1/key/check", headers=keyed(b)),  # the shared cap is full
            await new_session(client, b),  # b's own minute is untouched
            await new_session(client, b),
            await new_session(client, b),
        ]

    assert [r.status_code for r in responses] == [200, 429, 200, 200, 429]


async def test_key_check_without_key_does_not_use_shared_slot() -> None:
    app = create_app(Settings(_env_file=None, key_mode=KeyMode.user, key_check_per_minute=1))  # type: ignore[call-arg]
    with respx.mock(base_url="https://api.sarvam.ai", assert_all_called=False) as router:
        lid = router.post("/text-lid").respond(json={"language_code": "en-IN"})
        async with running(app) as client:
            responses = [
                await client.get("/v1/key/check", headers=install(new_id())),
                await client.post("/v1/key/check", headers=install(new_id())),
                await client.post("/v1/key/check", headers=keyed(new_id(), "   ")),
                await client.post("/v1/key/check", headers=keyed(new_id(), "has a space")),
                await client.post("/v1/key/check", headers=keyed(new_id())),  # takes the slot
                await client.post("/v1/key/check", headers=keyed(new_id())),
            ]

    assert [r.status_code for r in responses] == [405, 401, 401, 401, 200, 429]
    assert responses[4].json() == {"status": "ok"}
    assert responses[5].json() == {"error": "rate_limited"}
    assert lid.call_count == 1


async def test_status_counts_only() -> None:
    app = create_app(settings(admin_token=ADMIN))
    me, other = new_id(), new_id()
    async with running(app) as client:
        turn = await guided_turn(client, me)
        await new_session(client, other)
        await new_session(client, None)  # the unknown bucket is not an install
        response = await client.get("/v1/admin/status", headers={"X-Admin-Token": ADMIN})

    assert response.status_code == 200
    body = response.json()
    uptime = body.pop("uptime_s")
    assert isinstance(uptime, int) and uptime >= 0
    assert body == {
        "installs_today": 2,
        "steps_today": 1,
        "transcriptions_today": 1,
        "errors_today": 0,
    }
    session_id = turn[0].json()["session_id"]
    for private in (me, other, session_id, CANNED_DEMO_GOAL, "Display", "t1", "s1"):
        assert private not in response.text


async def test_text_turn_counts_in_transcriptions_today() -> None:
    """A typed turn (POST /v1/text-turn) stands in for a transcription on the status page."""
    app = create_app(settings(admin_token=ADMIN))
    me = new_id()
    typed = "Make the words larger please"
    async with running(app) as client:
        session = await new_session(client, me)
        session_id = session.json()["session_id"]
        body = {
            "session_id": session_id,
            "transcription_id": "t1",
            "language": "en-IN",
            "text": typed,
        }
        turn = await client.post("/v1/text-turn", json=body, headers=install(me))
        response = await client.get("/v1/admin/status", headers={"X-Admin-Token": ADMIN})

    assert turn.status_code == 200
    counts = response.json()
    assert counts["transcriptions_today"] == 1
    assert counts["steps_today"] == 0
    assert counts["installs_today"] == 1
    for private in (me, session_id, typed):
        assert private not in response.text


async def test_status_requires_admin_token_constant_time(monkeypatch: pytest.MonkeyPatch) -> None:
    compared: list[tuple[bytes, bytes]] = []
    real = secrets.compare_digest

    def spy(given: bytes, expected: bytes) -> bool:
        compared.append((given, expected))
        return real(given, expected)

    monkeypatch.setattr(installs_module.secrets, "compare_digest", spy)
    app = create_app(settings(admin_token=ADMIN))
    async with running(app) as client:
        missing = await client.get("/v1/admin/status")  # the demo token is not the admin token
        wrong = await client.get(
            "/v1/admin/status", headers={"X-Admin-Token": "wrong-admin-token-0123456789"}
        )
        right = await client.get(
            "/v1/admin/status", headers={"X-Admin-Token": ADMIN, "X-Demo-Token": ""}
        )

    assert [r.status_code for r in (missing, wrong, right)] == [401, 401, 200]
    assert missing.json() == wrong.json() == {"error": "unauthorized"}
    assert compared == [
        (b"", ADMIN.encode()),
        (b"wrong-admin-token-0123456789", ADMIN.encode()),
        (ADMIN.encode(), ADMIN.encode()),
    ]
    assert ADMIN not in missing.text + wrong.text + right.text


@pytest.mark.parametrize("admin", [None, "", "   "], ids=["unset", "empty", "blank"])
async def test_status_404_without_admin_token(
    admin: str | None, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    if admin is not None:
        monkeypatch.setenv("ADMIN_TOKEN", admin)
    app = create_app(load_settings(env_file=None))
    async with running(app) as client:
        response = await client.get(
            "/v1/admin/status", headers={"X-Admin-Token": admin or "anything-0123456789"}
        )

    assert response.status_code == 404


async def test_install_id_never_logged(caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.DEBUG)
    app = create_app(settings(admin_token=ADMIN, log_level="DEBUG", rate_per_minute=4))
    me = new_id()
    async with running(app) as client:
        responses = await guided_turn(client, me)
        responses.append(await new_session(client, me))
        responses.append(await new_session(client, me))  # the 5th in a minute
        responses.append(await client.get("/v1/admin/status", headers={"X-Admin-Token": ADMIN}))

    assert responses[-2].status_code == 429
    assert caplog.records  # logging did run
    assert me not in caplog.text
    assert all(me not in str(record.__dict__) for record in caplog.records)
    for response in responses:
        assert me not in response.text
        assert all(me not in value for value in response.headers.values())
