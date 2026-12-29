"""KEY_MODE=user: each person brings their own Sarvam key in X-Sarvam-Key (spec 13.1).

Sarvam is faked at the HTTP layer with respx, so a test sees exactly which key each call
sends. Settings are built in code (`_env_file=None`): no test reads backend/.env. Every key
here is a made-up placeholder.
"""

import asyncio
import base64
import json
import logging
from collections.abc import AsyncIterator, Callable, Iterator
from contextlib import asynccontextmanager

import httpx
import pytest
import respx
from fastapi import FastAPI

from nativeguide.api.app import create_app
from nativeguide.api.keys import (
    KEY_CHECK_TIMEOUT_S,
    KeyInvalid,
    NoCredits,
    check_key,
    key_scope,
    sarvam_key,
)
from nativeguide.config import KeyMode, Settings
from nativeguide.sarvam.fake import FakeSarvam
from nativeguide.sarvam.http import key_verdict, request_key

BASE = "https://api.sarvam.ai"
USER_KEY = "person-key-not-real-7c41"
OTHER_KEY = "other-person-key-not-real-2a90"
ENV_KEY = "server-env-key-not-real-0b9e"
TOKEN = "test-token-0123456789"
WAV = b"RIFF0000WAVEfmt "
GOAL = "bigger text"
EXPLANATION = "This is the Settings screen. It lists the options of your phone."
ACK = "Okay, looking at your screen."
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
PLAN = json.dumps(
    {
        "status": "next_step",
        "element_id": "e1",
        "action": "tap",
        "instruction": "Tap ⟦Display⟧.",
        "done_when": {"kind": "screen_changed", "value": ""},
    }
)
MP3 = base64.b64encode(b"ID3mp3").decode()
OK_BODIES: dict[str, dict[str, object]] = {
    "/speech-to-text": {"transcript": GOAL},
    "/text-lid": {"language_code": "en-IN"},
    "/translate": {"translated_text": "translated"},
    "/text-to-speech": {"audios": [MP3]},
}


@pytest.fixture(autouse=True)
def _isolated(monkeypatch: pytest.MonkeyPatch) -> Iterator[None]:
    """No developer environment leaks in, and the app's logging setup does not leak out."""
    for name in (
        "KEY_MODE",
        "SARVAM_API_KEY",
        "DEMO_TOKEN",
        "ADMIN_TOKEN",
        "SARVAM_BASE_URL",
        "TTS_SPEAKER",
        "TTS_SPEAKERS",
        "LOG_LEVEL",
    ):
        monkeypatch.delenv(name, raising=False)
    logger = logging.getLogger("nativeguide")
    level = logger.level
    yield
    logger.setLevel(level)
    assert request_key.get() is None
    assert key_verdict.get() is None


# --- helpers --------------------------------------------------------------------


def user_settings(**changes: object) -> Settings:
    return Settings(_env_file=None, key_mode=KeyMode.user, **changes)  # type: ignore[arg-type]


def server_settings(**changes: object) -> Settings:
    values: dict[str, object] = {"demo_token": TOKEN, "sarvam_api_key": ENV_KEY, **changes}
    return Settings(_env_file=None, **values)  # type: ignore[arg-type]


@asynccontextmanager
async def running(app: FastAPI, headers: dict[str, str]) -> AsyncIterator[httpx.AsyncClient]:
    """Run the app's lifespan around a client that talks to it in-process."""
    async with app.router.lifespan_context(app):
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(
            transport=transport, base_url="http://test", headers=headers
        ) as client:
            yield client


Refuse = Callable[[httpx.Request], int | None]


class SarvamApi:
    """Every Sarvam endpoint on one respx route. It records the key and path of each call and
    answers with `refuse(request)` as the status (its error text quoting the key, as a
    careless server might), or with a success body when that is None.
    """

    def __init__(self, router: respx.Router, refuse: Refuse | None = None) -> None:
        self.keys: list[str] = []
        self.paths: list[str] = []
        self.spoken: list[str] = []
        self.refuse = refuse
        router.route().mock(side_effect=self.answer)

    def answer(self, request: httpx.Request) -> httpx.Response:
        key = request.headers.get("api-subscription-key", "")
        self.keys.append(key)
        self.paths.append(request.url.path)
        status = None if self.refuse is None else self.refuse(request)
        if status is not None:
            return httpx.Response(status, text=f"Sarvam: the key {key} was not accepted")
        if request.url.path == "/text-to-speech":
            self.spoken.append(json.loads(request.content)["text"])
        if request.url.path == "/v2/chat/completions":
            body = json.loads(request.content)
            ack = "that you are on it" in body["messages"][0]["content"]  # the talker's ack
            content = PLAN if body["model"] == "sarvam-105b" else ACK if ack else EXPLANATION
            return httpx.Response(200, json={"choices": [{"message": {"content": content}}]})
        return httpx.Response(200, json=OK_BODIES[request.url.path])


def refuse_all(status: int) -> Refuse:
    return lambda request: status


async def new_session(client: httpx.AsyncClient) -> str:
    response = await client.post("/v1/sessions", json={"language": "en-IN"})
    assert response.status_code == 200
    session_id = response.json()["session_id"]
    assert isinstance(session_id, str)
    return session_id


async def transcribe(client: httpx.AsyncClient, session_id: str) -> httpx.Response:
    body = {"session_id": session_id, "transcription_id": "t1", "language": "en-IN"}
    return await client.post(
        "/v1/transcribe",
        data={"request": json.dumps(body)},
        files={"audio": ("speech.wav", WAV, "audio/wav")},
    )


async def step(
    client: httpx.AsyncClient, session_id: str, confirmed: dict[str, str] | None = None
) -> httpx.Response:
    body: dict[str, object] = {
        "session_id": session_id,
        "step_id": "s1",
        "language": "en-IN",
        "screen": SCREEN,
        "last_step": None,
    }
    if confirmed is not None:
        body["confirmed_goal"] = confirmed
    return await client.post("/v1/step", data={"request": json.dumps(body)})


async def explain(client: httpx.AsyncClient, session_id: str) -> httpx.Response:
    body = {"session_id": session_id, "language": "en-IN", "screen": SCREEN}
    return await client.post("/v1/explain", json=body)


async def full_turn(client: httpx.AsyncClient) -> list[httpx.Response]:
    """Session, transcription, confirmed step, explanation and key check, all answered 200."""
    session_id = await new_session(client)
    heard = await transcribe(client, session_id)
    assert heard.status_code == 200
    assert heard.json()["transcript"] == GOAL
    planned = await step(client, session_id, {"transcription_id": "t1", "text": GOAL})
    described = await explain(client, session_id)
    checked = await client.post("/v1/key/check")
    responses = [heard, planned, described, checked]
    assert [r.status_code for r in responses] == [200, 200, 200, 200]
    assert planned.json()["status"] == "next_step"
    assert described.json()["text"] == EXPLANATION
    assert checked.json() == {"status": "ok"}
    return responses


def user_headers(key: str = USER_KEY) -> dict[str, str]:
    return {"X-Sarvam-Key": key}


# --- the key header -------------------------------------------------------------


@pytest.mark.parametrize(
    "headers",
    [{}, {"X-Sarvam-Key": ""}, {"X-Sarvam-Key": "   "}],
    ids=["missing", "empty", "blank"],
)
async def test_user_mode_requires_key_header(headers: dict[str, str]) -> None:
    app = create_app(user_settings())
    with respx.mock(base_url=BASE, assert_all_called=False) as router:
        sarvam = SarvamApi(router)
        async with running(app, headers) as client:
            assert (await client.get("/healthz")).json()["sarvam"] == "live"
            session_id = await new_session(client)  # calls no Sarvam endpoint, needs no key
            responses = [
                await transcribe(client, session_id),
                await step(client, session_id),
                await explain(client, session_id),
                await client.post("/v1/key/check"),
            ]

    assert [r.status_code for r in responses] == [401] * 4
    assert [r.json() for r in responses] == [{"error": "key_required"}] * 4
    assert sarvam.keys == []


@pytest.mark.parametrize(
    "key",
    ["has a space-not-real", "ключ-not-real-1234", "x" * 257],
    ids=["space", "non_ascii", "long"],
)
async def test_a_malformed_key_is_invalid_without_a_sarvam_call(key: str) -> None:
    app = create_app(user_settings())
    with respx.mock(base_url=BASE, assert_all_called=False) as router:
        sarvam = SarvamApi(router)
        async with running(app, {}) as client:
            # httpx would refuse to send a non-ASCII header, so it goes in raw.
            response = await client.post("/v1/key/check", headers=[(b"x-sarvam-key", key.encode())])

    assert response.status_code == 401
    assert response.json() == {"error": "key_invalid"}
    assert sarvam.keys == []


@pytest.mark.parametrize("environment_key", [None, ENV_KEY], ids=["no_env_key", "env_key_set"])
async def test_user_mode_uses_header_key_for_sarvam_calls(environment_key: str | None) -> None:
    configured = user_settings(sarvam_api_key=environment_key)
    app = create_app(configured)
    with respx.mock(base_url=BASE, assert_all_called=False) as router:
        sarvam = SarvamApi(router)
        async with running(app, user_headers()) as client:
            assert app.state.prewarm is None  # no key at startup, so nothing to prewarm
            await full_turn(client)

    assert configured.demo_token is None
    assert {"/speech-to-text", "/v2/chat/completions", "/text-lid"} <= set(sarvam.paths)
    assert sarvam.keys and set(sarvam.keys) == {USER_KEY}


async def test_server_mode_ignores_header() -> None:
    app = create_app(server_settings())
    headers = {"X-Demo-Token": TOKEN, **user_headers()}
    with respx.mock(base_url=BASE, assert_all_called=False) as router:
        sarvam = SarvamApi(router)
        async with running(app, headers) as client:
            await app.state.prewarm
            await full_turn(client)
        assert set(sarvam.keys) == {ENV_KEY}

        # Today's behaviour: a refused environment key gives the usual fallback, not 401.
        refused = create_app(server_settings())
        SarvamApi(router, refuse_all(401))
        async with running(refused, {"X-Demo-Token": TOKEN}) as client:
            await refused.state.prewarm
            described = await explain(client, await new_session(client))

    assert described.status_code == 200
    assert described.json()["text"] != EXPLANATION


async def test_user_mode_enforces_a_demo_token_only_if_set() -> None:
    with respx.mock(base_url=BASE, assert_all_called=False) as router:
        SarvamApi(router)
        guarded = create_app(user_settings(demo_token=TOKEN))
        async with running(guarded, user_headers()) as client:
            assert (await client.post("/v1/key/check")).json() == {"error": "unauthorized"}
            client.headers["X-Demo-Token"] = TOKEN
            assert (await client.post("/v1/key/check")).json() == {"status": "ok"}

        open_app = create_app(user_settings())
        async with running(open_app, user_headers()) as client:
            assert (await client.post("/v1/key/check")).json() == {"status": "ok"}


@pytest.mark.parametrize(("mode", "speech_calls"), [("user", 2), ("server", 1)])
async def test_user_mode_step_audio_not_cached(mode: str, speech_calls: int) -> None:
    """Audio made from one person's screen is not kept for the next person in KEY_MODE=user;
    server mode still caches it.
    """
    user = mode == "user"
    app = create_app(user_settings() if user else server_settings())
    with respx.mock(base_url=BASE, assert_all_called=False) as router:
        sarvam = SarvamApi(router)
        async with running(app, user_headers() if user else {"X-Demo-Token": TOKEN}) as client:
            if not user:
                await app.state.prewarm
            steps: list[httpx.Response] = []
            explanations: list[httpx.Response] = []
            for _ in range(2):  # two sessions, the same screen and the same goal
                session_id = await new_session(client)
                assert (await transcribe(client, session_id)).status_code == 200
                confirmed = {"transcription_id": "t1", "text": GOAL}
                steps.append(await step(client, session_id, confirmed))
                explanations.append(await explain(client, session_id))

    instruction = steps[0].json()["instruction"]
    assert [s.json()["instruction"] for s in steps] == [instruction] * 2
    assert [e.json()["text"] for e in explanations] == [EXPLANATION] * 2
    assert all(r.json()["delivery"] == "spoken" for r in steps + explanations)
    assert sarvam.spoken.count(instruction) == speech_calls
    assert sarvam.spoken.count(EXPLANATION) == speech_calls


async def test_user_mode_fixed_phrase_audio_is_shared_between_people() -> None:
    """KEY_MODE=user: a fixed line (the same words for everyone) is synthesised once and then
    shared, while lines made from a person's screen or words stay uncached (the test above).
    """
    bank = {**SCREEN, "package": "net.one97.paytm"}  # deny-listed: answered with a fixed line
    app = create_app(user_settings())
    with respx.mock(base_url=BASE, assert_all_called=False) as router:
        sarvam = SarvamApi(router)
        async with running(app, {}) as client:
            refusals: list[httpx.Response] = []
            for key in (USER_KEY, OTHER_KEY):  # two people, each with their own key
                client.headers.update(user_headers(key))
                session_id = await new_session(client)
                body = {"session_id": session_id, "language": "en-IN", "screen": bank}
                refusals.append(await client.post("/v1/explain", json=body))

    assert [r.status_code for r in refusals] == [200, 200]
    refused = refusals[0].json()["text"]
    assert [r.json()["text"] for r in refusals] == [refused] * 2
    assert all(r.json()["delivery"] == "spoken" for r in refusals)
    assert sarvam.spoken.count(refused) == 1
    assert "/v2/chat/completions" not in sarvam.paths  # nothing was read from the screen


# --- refused keys ---------------------------------------------------------------


async def refused_responses(status: int) -> list[httpx.Response]:
    """Transcription, explanation and step, each in a run where Sarvam refuses the key."""
    responses: list[httpx.Response] = []
    with respx.mock(base_url=BASE, assert_all_called=False) as router:
        app = create_app(user_settings())
        SarvamApi(router, refuse_all(status))
        async with running(app, user_headers()) as client:
            session_id = await new_session(client)
            responses.append(await transcribe(client, session_id))
            responses.append(await explain(client, session_id))

        app = create_app(user_settings())
        sarvam = SarvamApi(router)
        async with running(app, user_headers()) as client:
            session_id = await new_session(client)
            assert (await transcribe(client, session_id)).status_code == 200
            sarvam.refuse = refuse_all(status)  # from the step on
            responses.append(
                await step(client, session_id, {"transcription_id": "t1", "text": GOAL})
            )
    return responses


@pytest.mark.parametrize("status", [401, 403])
async def test_sarvam_401_maps_key_invalid(status: int) -> None:
    responses = await refused_responses(status)

    assert [r.status_code for r in responses] == [401, 401, 401]
    assert [r.json() for r in responses] == [{"error": "key_invalid"}] * 3


async def test_sarvam_402_maps_no_credits() -> None:
    responses = await refused_responses(402)

    assert [r.status_code for r in responses] == [402, 402, 402]
    assert [r.json() for r in responses] == [{"error": "no_credits"}] * 3


async def test_a_refusal_wins_over_an_error_it_caused() -> None:
    with pytest.raises(KeyInvalid):
        async with sarvam_key(USER_KEY):
            verdict = key_verdict.get()
            assert verdict is not None
            verdict.status = "key_invalid"
            raise RuntimeError("a failure after the refusal")
    with pytest.raises(NoCredits):
        async with sarvam_key(USER_KEY):
            verdict = key_verdict.get()
            assert verdict is not None
            verdict.status = "no_credits"
    with pytest.raises(RuntimeError):  # no refusal: the error is the body's own
        async with sarvam_key(USER_KEY):
            raise RuntimeError("unrelated")


async def test_server_mode_scope_sets_nothing() -> None:
    async with key_scope(None) as verdict:
        assert request_key.get() is None
        assert key_verdict.get() is None
    assert verdict.status is None
    async with sarvam_key(None):
        assert request_key.get() is None


# --- the key check --------------------------------------------------------------


@pytest.mark.parametrize(
    ("answers", "expected"),
    [
        ([httpx.Response(200, json={"language_code": "en-IN"})], "ok"),
        ([httpx.Response(401)], "key_invalid"),
        ([httpx.Response(403)], "key_invalid"),
        ([httpx.Response(402)], "no_credits"),
        ([httpx.Response(500), httpx.Response(503)], "unavailable"),
        ([httpx.Response(429), httpx.Response(429)], "unavailable"),
        ([httpx.Response(400)], "unavailable"),
        ([httpx.ReadTimeout("slow")], "unavailable"),
        ([httpx.Response(200, text="not json")], "unavailable"),
    ],
    ids=["ok", "401", "403", "402", "5xx", "429", "400", "timeout", "bad_body"],
)
async def test_key_check_statuses(answers: list[httpx.Response | Exception], expected: str) -> None:
    app = create_app(user_settings())
    with respx.mock(base_url=BASE, assert_all_called=False) as router:
        lid = router.post("/text-lid").mock(side_effect=answers)
        async with running(app, user_headers()) as client:
            response = await client.post("/v1/key/check")

    assert response.status_code == 200
    assert response.json() == {"status": expected}
    assert USER_KEY not in response.text
    request = lid.calls.last.request
    assert request.headers["api-subscription-key"] == USER_KEY
    assert json.loads(request.content) == {"input": "Hello"}


class SlowLid(FakeSarvam):
    async def identify_language(self, text: str) -> str:
        await asyncio.sleep(60)
        return "en-IN"


async def test_key_check_gives_up_after_its_time_limit() -> None:
    """A retried 5xx could take two 10 s attempts; the phone waits for one at most."""
    assert KEY_CHECK_TIMEOUT_S == 10.0

    result = await check_key(SlowLid([]), USER_KEY, timeout_s=0.05)

    assert result.status == "unavailable"
    assert request_key.get() is None


# --- the key stays secret and per request ----------------------------------------


@pytest.mark.parametrize(
    ("refuse", "from_step"),
    [
        (None, False),
        (refuse_all(401), False),
        (refuse_all(402), False),
        (refuse_all(500), False),
        (refuse_all(403), True),
    ],
    ids=["ok", "401", "402", "500", "403_from_the_step"],
)
async def test_key_never_logged_or_echoed(
    refuse: Refuse | None, from_step: bool, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    app = create_app(user_settings(log_level="DEBUG"))
    responses: list[httpx.Response] = []
    with respx.mock(base_url=BASE, assert_all_called=False) as router:
        sarvam = SarvamApi(router, None if from_step else refuse)
        async with running(app, user_headers()) as client:
            session_id = await new_session(client)
            heard = await transcribe(client, session_id)
            sarvam.refuse = refuse
            confirmed = {"transcription_id": "t1", "text": GOAL}
            responses += [
                heard,
                await step(client, session_id, confirmed),
                await explain(client, session_id),
                await client.post("/v1/key/check"),
                await client.post("/v1/key/check", headers={"X-Sarvam-Key": "bad key " + USER_KEY}),
            ]

    assert USER_KEY in sarvam.keys  # the key did reach Sarvam ...
    for response in responses:  # ... and nowhere else
        assert USER_KEY not in response.text
        assert all(USER_KEY not in value for value in response.headers.values())
    assert USER_KEY not in caplog.text
    assert all(USER_KEY not in str(record.__dict__) for record in caplog.records)
    assert caplog.records  # logging did run


async def test_key_context_does_not_leak_between_requests() -> None:
    """Two people at once: each request reaches Sarvam with its own key, and only the person
    whose key Sarvam refuses is told so.
    """
    first_calls: set[str] = set()
    both_in = asyncio.Event()

    async def chat(request: httpx.Request) -> httpx.Response:
        key = request.headers["api-subscription-key"]
        first_calls.add(key)
        if len(first_calls) == 2:
            both_in.set()
        await asyncio.wait_for(both_in.wait(), 5)  # both requests are in flight at once
        if key == OTHER_KEY:
            return httpx.Response(401)
        return httpx.Response(200, json={"choices": [{"message": {"content": EXPLANATION}}]})

    def speak(request: httpx.Request) -> httpx.Response:
        ok = request.headers["api-subscription-key"] == USER_KEY
        return httpx.Response(200, json={"audios": [MP3]}) if ok else httpx.Response(401)

    checks_in: set[str] = set()
    both_checking = asyncio.Event()

    async def lid(request: httpx.Request) -> httpx.Response:
        key = request.headers["api-subscription-key"]
        if json.loads(request.content) == {"input": "Hello"}:  # a key check
            checks_in.add(key)
            if len(checks_in) == 2:
                both_checking.set()
            await asyncio.wait_for(both_checking.wait(), 5)
        if key == USER_KEY:
            return httpx.Response(200, json={"language_code": "en-IN"})
        return httpx.Response(402)

    app = create_app(user_settings())
    with respx.mock(base_url=BASE, assert_all_called=False) as router:
        chat_route = router.post("/v2/chat/completions").mock(side_effect=chat)
        speak_route = router.post("/text-to-speech").mock(side_effect=speak)
        lid_route = router.post("/text-lid").mock(side_effect=lid)
        async with running(app, {}) as client:
            session_a = await new_session(client)
            session_b = await new_session(client)
            mine, theirs = await asyncio.gather(
                client.post(
                    "/v1/explain",
                    json={"session_id": session_a, "language": "en-IN", "screen": SCREEN},
                    headers=user_headers(USER_KEY),
                ),
                client.post(
                    "/v1/explain",
                    json={"session_id": session_b, "language": "en-IN", "screen": SCREEN},
                    headers=user_headers(OTHER_KEY),
                ),
            )
            checks = await asyncio.gather(
                client.post("/v1/key/check", headers=user_headers(USER_KEY)),
                client.post("/v1/key/check", headers=user_headers(OTHER_KEY)),
            )

    assert both_in.is_set() and both_checking.is_set()
    assert mine.status_code == 200
    assert mine.json()["text"] == EXPLANATION
    assert theirs.status_code == 401
    assert theirs.json() == {"error": "key_invalid"}
    assert [c.json() for c in checks] == [{"status": "ok"}, {"status": "no_credits"}]
    sent = [
        call.request.headers["api-subscription-key"]
        for route in (chat_route, speak_route, lid_route)
        for call in route.calls
    ]
    assert sorted(set(sent)) == sorted({USER_KEY, OTHER_KEY})
    assert sent.count(USER_KEY) >= 3 and sent.count(OTHER_KEY) >= 2
