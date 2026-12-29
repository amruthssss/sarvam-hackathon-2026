"""Request body caps (api/limits.py): checked before anything reads or parses a body.

The API tests run in fake mode (no Sarvam key), with Settings built in code: no test reads
backend/.env. Bodies are made-up bytes; no test sends a real key.
"""

import json
import logging
import uuid
from collections.abc import AsyncIterator, Iterator
from contextlib import asynccontextmanager

import httpx
import pytest
from fastapi import FastAPI
from starlette.types import Message, Receive, Scope, Send

from nativeguide.api import app as app_module
from nativeguide.api.app import CANNED_DEMO_GOAL, create_app
from nativeguide.api.limits import (
    DEFAULT_MAX_BODY_BYTES,
    MULTIPART_OVERHEAD_BYTES,
    TRANSCRIBE_MAX_BODY_BYTES,
    BodyLimit,
    BodyTooLarge,
    max_body_bytes,
)
from nativeguide.config import KeyMode, Settings

TOKEN = "test-token-0123456789"
AUTH = {"X-Demo-Token": TOKEN}
TOO_LARGE = {"error": "too_large"}
FLOOD_CHUNK = b"{}," * 5_000
"""15,000 bytes of the `[{},{},...]` flood that peaks at about 25x its size in json.loads."""


@pytest.fixture(autouse=True)
def _isolated(monkeypatch: pytest.MonkeyPatch) -> Iterator[None]:
    for name in ("KEY_MODE", "SARVAM_API_KEY", "DEMO_TOKEN", "ADMIN_TOKEN", "LOG_LEVEL"):
        monkeypatch.delenv(name, raising=False)
    yield


def settings(**changes: object) -> Settings:
    values: dict[str, object] = {"demo_token": TOKEN, **changes}
    return Settings(_env_file=None, **values)  # type: ignore[arg-type]


@asynccontextmanager
async def running(
    app: FastAPI, headers: dict[str, str] | None = None
) -> AsyncIterator[httpx.AsyncClient]:
    async with app.router.lifespan_context(app):
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=AUTH if headers is None else headers,
        ) as client:
            yield client


def http_scope(path: str, headers: list[tuple[bytes, bytes]]) -> Scope:
    return {
        "type": "http",
        "asgi": {"version": "3.0"},
        "http_version": "1.1",
        "method": "POST",
        "scheme": "http",
        "path": path,
        "raw_path": path.encode(),
        "query_string": b"",
        "root_path": "",
        "headers": [(b"host", b"test"), *headers],
        "client": ("127.0.0.1", 50_000),
        "server": ("test", 80),
    }


class Wire:
    """One request's receive and send ends, recording what crosses them."""

    def __init__(self, chunks: list[bytes] | None = None) -> None:
        self._chunks = list(chunks or [])
        self.received = 0
        self.receive_calls = 0
        self.sent: list[Message] = []

    async def receive(self) -> Message:
        self.receive_calls += 1
        if not self._chunks:
            return {"type": "http.disconnect"}
        chunk = self._chunks.pop(0)
        self.received += len(chunk)
        return {"type": "http.request", "body": chunk, "more_body": bool(self._chunks)}

    async def send(self, message: Message) -> None:
        self.sent.append(message)

    @property
    def status(self) -> int:
        return int(self.sent[0]["status"])

    @property
    def body(self) -> bytes:
        return b"".join(m.get("body", b"") for m in self.sent if m["type"] == "http.response.body")


async def echo_length(scope: Scope, receive: Receive, send: Send) -> None:
    """An inner app that reads the whole body and answers with its length."""
    size = 0
    while True:
        message = await receive()
        if message["type"] != "http.request":
            break
        size += len(message.get("body", b""))
        if not message.get("more_body", False):
            break
    await send({"type": "http.response.start", "status": 200, "headers": []})
    await send({"type": "http.response.body", "body": str(size).encode()})


async def new_session(client: httpx.AsyncClient) -> str:
    response = await client.post("/v1/sessions", json={"language": "en-IN"})
    assert response.status_code == 200
    return str(response.json()["session_id"])


def wav(size: int) -> bytes:
    return b"RIFF" + b"\0" * (size - 4)


# --- the caps ---------------------------------------------------------------------


def test_caps_follow_the_audio_limit() -> None:
    assert DEFAULT_MAX_BODY_BYTES == 256 * 1024
    assert TRANSCRIBE_MAX_BODY_BYTES == app_module.MAX_AUDIO_BYTES + MULTIPART_OVERHEAD_BYTES
    assert max_body_bytes("/v1/transcribe") == TRANSCRIBE_MAX_BODY_BYTES
    for path in ("/v1/transcribe/cancel", "/v1/text-turn", "/v1/step", "/v1/sessions", "/x"):
        assert max_body_bytes(path) == DEFAULT_MAX_BODY_BYTES


@pytest.mark.parametrize(
    ("path", "cap"),
    [("/v1/step", DEFAULT_MAX_BODY_BYTES), ("/v1/transcribe", TRANSCRIBE_MAX_BODY_BYTES)],
)
async def test_declared_length_at_the_cap_passes_and_one_more_byte_does_not(
    path: str, cap: int
) -> None:
    limiter = BodyLimit(echo_length)
    at_cap = Wire([b"x" * cap])
    await limiter(http_scope(path, [(b"content-length", str(cap).encode())]), *ends(at_cap))
    over = Wire([b"x" * (cap + 1)])
    await limiter(http_scope(path, [(b"content-length", str(cap + 1).encode())]), *ends(over))

    assert (at_cap.status, at_cap.body) == (200, str(cap).encode())
    assert (over.status, json.loads(over.body), over.receive_calls) == (413, TOO_LARGE, 0)


def ends(wire: Wire) -> tuple[Receive, Send]:
    return wire.receive, wire.send


# --- the named cases ----------------------------------------------------------------


async def test_oversized_content_length_rejected_without_reading() -> None:
    app = create_app(settings())
    wire = Wire([FLOOD_CHUNK])
    headers = [(b"content-type", b"application/json"), (b"content-length", b"52428800")]
    async with app.router.lifespan_context(app):
        await app(http_scope("/v1/sessions", headers), *ends(wire))

    assert wire.receive_calls == 0  # not one byte of the 50 MB was read
    assert wire.status == 413
    assert json.loads(wire.body) == TOO_LARGE
    start = dict(wire.sent[0]["headers"])
    assert start[b"content-type"] == b"application/json"
    assert start[b"connection"] == b"close"


async def test_chunked_body_over_cap_rejected(caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.DEBUG)
    app = create_app(settings())
    sent = 0

    async def flood() -> AsyncIterator[bytes]:
        nonlocal sent
        sent += 1
        yield b"["
        for _ in range(1_000):  # about 15 MB if nothing stopped it
            sent += len(FLOOD_CHUNK)
            yield FLOOD_CHUNK

    async with running(app) as client:
        response = await client.post(
            "/v1/sessions", content=flood(), headers={"Content-Type": "application/json"}
        )
        after = await client.post("/v1/sessions", json={"language": "en-IN"})

    assert "content-length" not in response.request.headers  # streamed, length unknown
    assert response.status_code == 413
    assert response.json() == TOO_LARGE
    assert sent <= DEFAULT_MAX_BODY_BYTES + len(FLOOD_CHUNK)  # stopped at the cap
    assert after.status_code == 200  # the server carries on
    assert "{},{}" not in caplog.text  # body contents are never logged


async def test_chunked_body_never_reaches_the_app_past_the_cap() -> None:
    chunk = b"x" * 10_000
    wire = Wire([chunk] * 100)
    await BodyLimit(echo_length)(http_scope("/v1/step", []), *ends(wire))

    assert (wire.status, json.loads(wire.body)) == (413, TOO_LARGE)
    assert wire.received <= DEFAULT_MAX_BODY_BYTES + len(chunk)
    assert len(wire.sent) == 2  # only the 413: the app's own answer was replaced


async def test_transcribe_allows_audio_up_to_cap() -> None:
    app = create_app(settings())
    async with running(app) as client:
        session_id = await new_session(client)

        async def transcribe(audio: bytes, transcription_id: str) -> httpx.Response:
            body = {"session_id": session_id, "transcription_id": transcription_id}
            return await client.post(
                "/v1/transcribe",
                data={"request": json.dumps({**body, "language": "en-IN"})},
                files={"audio": ("speech.wav", audio, "audio/wav")},
            )

        largest = await transcribe(wav(app_module.MAX_AUDIO_BYTES), "t1")
        one_more = await transcribe(wav(app_module.MAX_AUDIO_BYTES + 1), "t2")

    size = int(largest.request.headers["content-length"])
    assert DEFAULT_MAX_BODY_BYTES < size <= TRANSCRIBE_MAX_BODY_BYTES
    assert largest.status_code == 200
    assert largest.json()["transcript"] == CANNED_DEMO_GOAL
    # Past the audio limit but inside the body cap: the route's own audio check answers.
    assert int(one_more.request.headers["content-length"]) <= TRANSCRIBE_MAX_BODY_BYTES
    assert (one_more.status_code, one_more.json()) == (413, {"error": "audio_too_large"})


def full_screen() -> dict[str, object]:
    """60 elements with 300-character Devanagari labels: the largest screen the contract allows."""
    label = "क" * 300
    return {
        "package": "com.android.settings",
        "title": "स" * 100,
        "elements": [
            {
                "id": f"e{i}",
                "role": "button",
                "label": label,
                "state": "checked",
                "bounds": [0, i * 30, 1080, i * 30 + 30],
                "clickable": True,
            }
            for i in range(60)
        ],
    }


async def test_normal_step_request_unaffected() -> None:
    app = create_app(settings())
    async with running(app) as client:
        session_id = await new_session(client)
        heard = await client.post(
            "/v1/transcribe",
            data={
                "request": json.dumps(
                    {"session_id": session_id, "transcription_id": "t1", "language": "en-IN"}
                )
            },
            files={"audio": ("speech.wav", wav(16), "audio/wav")},
        )
        step = {
            "session_id": session_id,
            "step_id": "s1",
            "language": "en-IN",
            "screen": full_screen(),
            "last_step": None,
            "confirmed_goal": {"transcription_id": "t1", "text": heard.json()["transcript"]},
        }
        # Multipart, as the phone sends it; json.dumps escapes every label character to 6 bytes.
        planned = await client.post("/v1/step", files={"request": (None, json.dumps(step))})

    assert heard.status_code == 200
    assert int(planned.request.headers["content-length"]) < DEFAULT_MAX_BODY_BYTES
    assert planned.status_code == 200
    assert planned.json()["step_id"] == "s1"


@pytest.mark.parametrize("mode", ["server-token", "user-key"])
async def test_413_happens_before_token_check(mode: str) -> None:
    if mode == "server-token":
        app = create_app(settings())  # DEMO_TOKEN enforced; no token sent
        path = "/v1/sessions"
    else:
        app = create_app(settings(key_mode=KeyMode.user, demo_token=None))  # no X-Sarvam-Key
        path = "/v1/key/check"
    body = b"[" + FLOOD_CHUNK * 20 + b"{}]"  # about 300 KB, over the 256 KB cap
    async with running(app, headers={}) as client:
        response = await client.post(
            path, content=body, headers={"Content-Type": "application/json"}
        )
        small = await client.post(path, json={"language": "en-IN"})

    assert response.status_code == 413
    assert response.json() == TOO_LARGE
    assert small.status_code == 401  # the same request under the cap is refused for its auth


async def test_rejected_before_the_install_limiter() -> None:
    app = create_app(settings(rate_per_minute=1))
    me = {"X-Install-Id": str(uuid.uuid4()), **AUTH}
    wire = Wire()
    headers = [(b"x-install-id", me["X-Install-Id"].encode()), (b"content-length", b"999999999")]
    async with running(app, headers=me) as client:
        for _ in range(3):
            await app(http_scope("/v1/sessions", headers), *ends(wire))
        allowed = await client.post("/v1/sessions", json={"language": "en-IN"})

    assert [m["status"] for m in wire.sent if m["type"] == "http.response.start"] == [413] * 3
    assert allowed.status_code == 200  # the three refused requests used none of the limit


async def test_streamed_overflow_counts_against_the_rate_limit() -> None:
    """A body without Content-Length is only refused once read, after the install limiter."""
    app = create_app(settings(rate_per_minute=1))
    me = {"X-Install-Id": str(uuid.uuid4()), **AUTH}

    async def flood() -> AsyncIterator[bytes]:
        for _ in range(100):
            yield FLOOD_CHUNK

    async with running(app, headers=me) as client:
        refused = await client.post(
            "/v1/sessions", content=flood(), headers={"Content-Type": "application/json"}
        )
        limited = await client.post("/v1/sessions", json={"language": "en-IN"})

    assert (refused.status_code, refused.json()) == (413, TOO_LARGE)
    assert (limited.status_code, limited.json()) == (429, {"error": "rate_limited"})


# --- edges ------------------------------------------------------------------------


async def test_other_scopes_pass_straight_through() -> None:
    seen: list[str] = []

    async def inner(scope: Scope, receive: Receive, send: Send) -> None:
        seen.append(scope["type"])

    wire = Wire()
    await BodyLimit(inner)({"type": "lifespan"}, *ends(wire))

    assert seen == ["lifespan"]


@pytest.mark.parametrize("value", [b"abc", b"", b"-5", b"12x"])
async def test_unparseable_content_length_falls_back_to_counting(value: bytes) -> None:
    limiter = BodyLimit(echo_length)
    small = Wire([b"x" * 10])
    await limiter(http_scope("/v1/step", [(b"content-length", value)]), *ends(small))
    big = Wire([b"x" * 200_000, b"x" * 200_000])
    await limiter(http_scope("/v1/step", [(b"content-length", value)]), *ends(big))

    assert (small.status, small.body) == (200, b"10")
    assert big.status == 413


async def test_absurd_content_length_is_rejected() -> None:
    wire = Wire()
    await BodyLimit(echo_length)(
        http_scope("/v1/step", [(b"content-length", b"9" * 40)]), *ends(wire)
    )

    assert (wire.status, wire.receive_calls) == (413, 0)


async def test_overflow_after_the_app_answered_is_not_rewritten() -> None:
    """A response already on the wire can't become a 413: the app's error goes up unchanged."""

    async def answers_then_reads(scope: Scope, receive: Receive, send: Send) -> None:
        await send({"type": "http.response.start", "status": 200, "headers": []})
        while True:
            await receive()

    wire = Wire([b"x" * 200_000, b"x" * 200_000])
    with pytest.raises(BodyTooLarge):
        await BodyLimit(answers_then_reads)(http_scope("/v1/step", []), *ends(wire))

    assert [m["status"] for m in wire.sent] == [200]


async def test_reading_again_after_the_cap_still_refuses() -> None:
    """An app that ignores the first refusal gets the same refusal, never more body."""
    refusals = 0

    async def stubborn(scope: Scope, receive: Receive, send: Send) -> None:
        nonlocal refusals
        for _ in range(3):
            try:
                await receive()
            except Exception:
                refusals += 1
        await send({"type": "http.response.start", "status": 400, "headers": []})
        await send({"type": "http.response.body", "body": b"bad"})

    wire = Wire([b"x" * 300_000, b"x" * 10])
    await BodyLimit(stubborn)(http_scope("/v1/step", []), *ends(wire))

    assert refusals == 3
    assert wire.receive_calls == 1
    assert (wire.status, json.loads(wire.body)) == (413, TOO_LARGE)


async def test_app_errors_under_the_cap_go_up_unchanged() -> None:
    async def broken(scope: Scope, receive: Receive, send: Send) -> None:
        await receive()
        raise RuntimeError("boom")

    wire = Wire([b"x" * 10])
    with pytest.raises(RuntimeError, match="boom"):
        await BodyLimit(broken)(http_scope("/v1/step", []), *ends(wire))

    assert wire.sent == []


async def test_the_largest_step_request_with_an_app_list_is_under_the_cap() -> None:
    # The largest screen plus the largest app list (150 names of 40 Devanagari characters,
    # each escaped by json.dumps to 6 bytes) still fits the /v1/step cap.
    app = create_app(settings())
    async with running(app) as client:
        session_id = await new_session(client)
        heard = await client.post(
            "/v1/transcribe",
            data={
                "request": json.dumps(
                    {"session_id": session_id, "transcription_id": "t1", "language": "en-IN"}
                )
            },
            files={"audio": ("speech.wav", wav(16), "audio/wav")},
        )
        step = {
            "session_id": session_id,
            "step_id": "s1",
            "language": "en-IN",
            "screen": full_screen(),
            "last_step": None,
            "confirmed_goal": {"transcription_id": "t1", "text": heard.json()["transcript"]},
            "installed_apps": [f"{number:03d}" + "ऐ" * 37 for number in range(150)],
        }
        planned = await client.post("/v1/step", files={"request": (None, json.dumps(step))})

    assert heard.status_code == 200
    assert int(planned.request.headers["content-length"]) < DEFAULT_MAX_BODY_BYTES
    assert planned.status_code == 200
