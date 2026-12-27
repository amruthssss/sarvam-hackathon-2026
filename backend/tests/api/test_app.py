import asyncio
import base64
import json
import logging
from collections.abc import AsyncIterator, Iterator
from contextlib import asynccontextmanager
from functools import partial
from pathlib import Path

import httpx
import pytest
from fastapi import FastAPI

from nativeguide.api import app as app_module
from nativeguide.api.app import CANNED_DEMO_EXPLANATION, CANNED_DEMO_REPLY, create_app, get_app
from nativeguide.api.schemas import ExplainResponse
from nativeguide.config import ConfigError, Settings, load_settings
from nativeguide.domain.guards import check_decision, mentions_secret, parse_decision
from nativeguide.domain.labels import word_count
from nativeguide.domain.models import Language, ScreenSnapshot
from nativeguide.domain.phrases import PhraseKey
from nativeguide.sarvam.fake import FakeSarvam
from nativeguide.sarvam.port import SarvamError
from nativeguide.services.language import clear_phrase_cache
from nativeguide.services.sessions import SessionStore
from nativeguide.services.steps import StepService

TOKEN = "test-token-0123456789"
AUTH = {"X-Demo-Token": TOKEN}
SECRET_LABEL = "Zebra Lantern 42"
MAX_AUDIO_BYTES = 960_044
TRANSCRIPT = "make the letters bigger please"
WAV = b"RIFF0000WAVEfmt "
TESTED = (Language.KN, Language.HI, Language.EN)


@pytest.fixture(autouse=True)
def _isolated(monkeypatch: pytest.MonkeyPatch) -> Iterator[None]:
    """No developer environment leaks in, and the app's logging setup does not leak out."""
    for name in ("SARVAM_API_KEY", "DEMO_TOKEN", "TTS_SPEAKER", "SARVAM_BASE_URL"):
        monkeypatch.delenv(name, raising=False)
    logger = logging.getLogger("nativeguide")
    level = logger.level
    clear_phrase_cache()
    yield
    clear_phrase_cache()
    logger.setLevel(level)


# --- helpers --------------------------------------------------------------------


def settings(**changes: object) -> Settings:
    values: dict[str, object] = {"demo_token": TOKEN, **changes}
    return Settings(_env_file=None, **values)  # type: ignore[arg-type]


def screen(label: str = "Display", bounds: list[int] | None = None) -> dict[str, object]:
    return {
        "package": "com.android.settings",
        "title": "Settings",
        "elements": [
            {
                "id": "e1",
                "role": "button",
                "label": label,
                "bounds": bounds or [0, 450, 1080, 600],
                "clickable": True,
            }
        ],
    }


def step_request(session_id: str, step_id: str = "s1", **changes: object) -> str:
    body: dict[str, object] = {
        "session_id": session_id,
        "step_id": step_id,
        "language": "en-IN",
        "screen": screen(),
        "last_step": None,
        **changes,
    }
    return json.dumps(body)


def reply(status: str = "next_step", instruction: str = "Tap ⟦Display⟧.") -> str:
    return json.dumps(
        {
            "status": status,
            "element_id": "e1",
            "action": "tap",
            "instruction": instruction,
            "done_when": {"kind": "screen_changed", "value": ""},
        }
    )


@asynccontextmanager
async def running(app: FastAPI, **headers: str) -> AsyncIterator[httpx.AsyncClient]:
    """Run the app's lifespan around a client that talks to it in-process."""
    async with app.router.lifespan_context(app):
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(
            transport=transport, base_url="http://test", headers=headers or AUTH
        ) as client:
            yield client


async def new_session(client: httpx.AsyncClient, goal_text: str | None = "bigger text") -> str:
    response = await client.post("/v1/sessions", json={"language": "en-IN", "goal_text": goal_text})
    assert response.status_code == 200
    session_id = response.json()["session_id"]
    assert isinstance(session_id, str)
    return session_id


class LiveFake(FakeSarvam):
    live = True


class FailingSpeechLiveFake(LiveFake):
    async def speak(self, text: str, language: Language) -> bytes:
        self.calls.append(("speak", language.value))
        raise SarvamError("speak failed")


# --- health and mode ------------------------------------------------------------


async def test_healthz_reports_fake_mode_without_auth() -> None:
    app = create_app(settings(), port=FakeSarvam(chat_replies=[]))
    async with running(app, **{"X-Other": "x"}) as client:
        response = await client.get("/healthz")
    assert response.status_code == 200
    assert response.json() == {"status": "ok", "sarvam": "fake"}


async def test_without_a_key_create_app_runs_in_fake_mode() -> None:
    app = create_app(settings())
    async with running(app) as client:
        health = await client.get("/healthz")
        session_id = await new_session(client)
        step = await client.post("/v1/step", data={"request": step_request(session_id)})
    assert health.json()["sarvam"] == "fake"
    assert step.status_code == 200
    assert step.json()["status"] == "task_done"
    # Fake audio bytes are not mp3 that a phone could play, so fake mode sends none.
    assert step.json()["audio_mp3_b64"] is None
    assert step.json()["delivery"] == "text_only"


async def test_fake_mode_explains_with_a_plain_canned_sentence_and_no_audio(
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.WARNING)
    app = create_app(settings())
    async with running(app) as client:
        session_id = await new_session(client)
        response = await client.post(
            "/v1/explain", json={"session_id": session_id, "language": "en-IN", "screen": screen()}
        )
    assert response.status_code == 200
    assert response.json() == {
        "text": CANNED_DEMO_EXPLANATION,
        "audio_mp3_b64": None,
        "delivery": "text_only",
    }
    assert "speech_failed" not in caplog.text


def test_the_canned_demo_explanation_is_plain_speakable_text() -> None:
    assert "{" not in CANNED_DEMO_EXPLANATION
    assert not mentions_secret(CANNED_DEMO_EXPLANATION)
    assert 0 < word_count(CANNED_DEMO_EXPLANATION) <= 60


async def test_an_injected_port_that_declares_itself_live_reports_live() -> None:
    app = create_app(settings(), port=LiveFake(chat_replies=[]))
    async with running(app) as client:
        response = await client.get("/healthz")
    assert response.json() == {"status": "ok", "sarvam": "live"}


async def test_an_injected_port_wins_over_a_configured_key() -> None:
    port = FakeSarvam(chat_replies=[reply()])
    app = create_app(settings(sarvam_api_key="placeholder-not-a-key"), port=port)
    async with running(app) as client:
        health = await client.get("/healthz")
        session_id = await new_session(client)
        step = await client.post("/v1/step", data={"request": step_request(session_id)})
    assert health.json()["sarvam"] == "fake"
    assert step.json()["status"] == "next_step"
    assert ("chat", "schema") in port.calls


def test_the_canned_demo_reply_is_a_valid_task_done_decision() -> None:
    decision = parse_decision(CANNED_DEMO_REPLY)
    assert decision is not None
    assert decision.status == "task_done"
    empty = ScreenSnapshot(package="com.android.settings", elements=[])
    assert check_decision(decision, empty) == []


class RecordingHttp:
    """Stands in for SarvamHttp: records how it was built and whether it was closed."""

    instances: list["RecordingHttp"] = []

    def __init__(self, api_key: str, base_url: str, speaker: str | None, schema_mode: str) -> None:
        self.api_key = api_key
        self.base_url = base_url
        self.speaker = speaker
        self.schema_mode = schema_mode
        self.speaks = 0
        self.closed = False
        RecordingHttp.instances.append(self)

    async def speak(self, text: str, language: Language) -> bytes:
        self.speaks += 1
        return b"ID3"

    async def aclose(self) -> None:
        self.closed = True


async def test_a_configured_key_builds_the_http_adapter_and_closes_it_on_shutdown(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    RecordingHttp.instances.clear()
    monkeypatch.setattr(app_module, "SarvamHttp", RecordingHttp)
    app = create_app(
        settings(
            sarvam_api_key="placeholder-not-a-key",
            sarvam_base_url="https://sarvam.example",
            tts_speaker="anushka",
            planner_schema_mode="json_object",
        )
    )
    async with running(app) as client:
        health = await client.get("/healthz")
        await app.state.prewarm
        (http,) = RecordingHttp.instances
        assert not http.closed
    assert health.json()["sarvam"] == "live"
    assert http.api_key == "placeholder-not-a-key"
    assert http.base_url == "https://sarvam.example"
    assert http.speaker == "anushka"
    assert http.schema_mode == "json_object"
    assert http.speaks == 21
    assert http.closed


# --- prewarm --------------------------------------------------------------------


async def test_startup_prewarms_fixed_phrases_in_live_mode_only() -> None:
    live = LiveFake(chat_replies=[])
    app = create_app(settings(), port=live)
    async with running(app):
        await app.state.prewarm
    speaks = [call for call in live.calls if call[0] == "speak"]
    assert len(speaks) == len(PhraseKey) * len(TESTED) == 21
    assert sorted(set(speaks)) == sorted(("speak", lang.value) for lang in TESTED)

    fake = FakeSarvam(chat_replies=[])
    app = create_app(settings(), port=fake)
    async with running(app):
        assert app.state.prewarm is None
    assert fake.calls == []


async def test_prewarmed_phrases_are_served_from_the_cache() -> None:
    live = LiveFake(chat_replies=[], lid="en-IN")
    app = create_app(settings(), port=live)
    async with running(app) as client:
        await app.state.prewarm
        session_id = await new_session(client)
        before = len(live.calls)
        response = await client.post(
            "/v1/step",
            data={"request": step_request(session_id, screen={**screen(), "elements": []})},
        )
    assert response.json()["status"] == "cannot_see"
    assert response.json()["delivery"] == "spoken"
    assert ("speak", "en-IN") not in live.calls[before:]


async def test_a_prewarm_failure_is_logged_and_does_not_stop_startup(
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.WARNING)
    port = FailingSpeechLiveFake(chat_replies=[])
    app = create_app(settings(), port=port)
    async with running(app) as client:
        response = await client.get("/healthz")
        await app.state.prewarm
    assert response.status_code == 200
    failures = [r for r in caplog.records if r.getMessage().startswith("prewarm_failed")]
    assert len(failures) == 21
    assert "All done" not in caplog.text


class SlowSpeechLiveFake(LiveFake):
    """Live fake whose speech takes `delay_s` and that records how many run at once."""

    def __init__(self, delay_s: float) -> None:
        super().__init__(chat_replies=[])
        self.delay_s = delay_s
        self.active = 0
        self.most_active = 0

    async def speak(self, text: str, language: Language) -> bytes:
        self.active += 1
        self.most_active = max(self.most_active, self.active)
        try:
            await asyncio.sleep(self.delay_s)
        finally:
            self.active -= 1
        return await super().speak(text, language)


async def test_prewarm_runs_in_the_background_and_is_cancelled_on_shutdown() -> None:
    port = SlowSpeechLiveFake(delay_s=30)
    app = create_app(settings(), port=port)
    loop = asyncio.get_running_loop()
    start = loop.time()
    async with running(app) as client:
        response = await client.get("/healthz")
        prewarm = app.state.prewarm
        assert not prewarm.done()
    assert response.status_code == 200
    assert loop.time() - start < 5
    assert prewarm.cancelled()


async def test_prewarm_runs_at_most_three_syntheses_at_once() -> None:
    port = SlowSpeechLiveFake(delay_s=0.01)
    app = create_app(settings(), port=port)
    async with running(app):
        await app.state.prewarm
    assert port.most_active == 3
    assert len([call for call in port.calls if call[0] == "speak"]) == 21


async def test_prewarm_stops_at_its_time_cap(
    monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.WARNING)
    monkeypatch.setattr(app_module, "PREWARM_TIMEOUT_S", 0.05)
    port = SlowSpeechLiveFake(delay_s=30)
    app = create_app(settings(), port=port)
    async with running(app):
        await asyncio.wait_for(app.state.prewarm, timeout=5)
    assert any(r.getMessage() == "prewarm_timed_out" for r in caplog.records)
    assert port.active == 0


class BrokenHttp(RecordingHttp):
    async def speak(self, text: str, language: Language) -> bytes:
        raise RuntimeError("unexpected")


async def test_the_http_adapter_is_closed_even_if_prewarm_fails(
    monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.WARNING)
    RecordingHttp.instances.clear()
    monkeypatch.setattr(app_module, "SarvamHttp", BrokenHttp)
    app = create_app(settings(sarvam_api_key="placeholder-not-a-key"))
    async with running(app) as client:
        assert (await client.get("/healthz")).status_code == 200
        await app.state.prewarm
    (http,) = RecordingHttp.instances
    assert http.closed
    assert "unexpected" not in caplog.text


# --- auth -----------------------------------------------------------------------


@pytest.mark.parametrize("headers", [{"X-Other": "x"}, {"X-Demo-Token": "wrong-token"}])
async def test_a_missing_or_wrong_token_gets_401(headers: dict[str, str]) -> None:
    app = create_app(settings(), port=FakeSarvam(chat_replies=[]))
    async with running(app, **headers) as client:
        responses = [
            await client.post("/v1/sessions", json={"language": "en-IN"}),
            await client.post("/v1/step", data={"request": step_request("x")}),
            await client.post(
                "/v1/explain", json={"session_id": "x", "language": "en-IN", "screen": screen()}
            ),
        ]
    for response in responses:
        assert response.status_code == 401
        assert response.json() == {"error": "unauthorized"}


async def test_there_are_no_docs_or_schema_routes() -> None:
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        for path in ("/docs", "/redoc", "/openapi.json"):
            assert (await client.get(path)).status_code == 404


# --- sessions and steps ---------------------------------------------------------


async def test_session_then_step_returns_next_step() -> None:
    port = FakeSarvam(chat_replies=[reply()])
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post("/v1/step", data={"request": step_request(session_id)})
    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "next_step"
    assert body["step_id"] == "s1"
    assert body["element_id"] == "e1"
    assert body["bounds"] == [0, 450, 1080, 600]
    assert body["instruction"] == "Tap Display."
    assert body["done_when"] == {"kind": "screen_changed", "value": ""}
    assert base64.b64decode(body["audio_mp3_b64"]).startswith(b"ID3")
    assert body["delivery"] == "spoken"
    assert body["transcript"] is None


async def test_creating_a_session_purges_expired_ones(monkeypatch: pytest.MonkeyPatch) -> None:
    purged: list[int] = []
    original = SessionStore.purge_expired

    def spy(self: SessionStore) -> int:
        purged.append(1)
        return original(self)

    monkeypatch.setattr(SessionStore, "purge_expired", spy)
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        await new_session(client)
    assert purged == [1]


async def test_a_step_with_audio_sets_the_transcript() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client, goal_text=None)
        response = await client.post(
            "/v1/step",
            data={"request": step_request(session_id)},
            files={"audio": ("speech.wav", WAV, "audio/wav")},
        )
    assert response.status_code == 200
    assert response.json()["transcript"] == TRANSCRIPT
    assert response.json()["status"] == "next_step"


async def test_a_spoken_goal_holding_a_secret_is_not_kept_or_echoed() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript="my OTP is 4 8 1 5")
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client, goal_text=None)
        response = await client.post(
            "/v1/step",
            data={"request": step_request(session_id)},
            files={"audio": ("speech.wav", WAV, "audio/wav")},
        )
    body = response.json()
    assert response.status_code == 200
    assert body["status"] == "need_user"
    assert body["transcript"] is None
    assert "4 8 1 5" not in response.text
    assert not [call for call in port.calls if call[0] == "chat"]


async def test_a_spoken_goal_that_only_mentions_a_code_is_kept_and_echoed() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript="scan a QR code")
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client, goal_text=None)
        response = await client.post(
            "/v1/step",
            data={"request": step_request(session_id)},
            files={"audio": ("speech.wav", WAV, "audio/wav")},
        )
    body = response.json()
    assert body["status"] == "next_step"
    assert body["transcript"] == "scan a QR code"


async def test_audio_at_the_limit_is_accepted() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client, goal_text=None)
        response = await client.post(
            "/v1/step",
            data={"request": step_request(session_id)},
            files={"audio": ("speech.wav", b"\0" * MAX_AUDIO_BYTES, "audio/wav")},
        )
    assert response.status_code == 200


async def test_oversized_audio_gets_413() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client, goal_text=None)
        response = await client.post(
            "/v1/step",
            data={"request": step_request(session_id)},
            files={"audio": ("speech.wav", b"\0" * (MAX_AUDIO_BYTES + 1), "audio/wav")},
        )
    assert response.status_code == 413
    assert response.json() == {"error": "audio_too_large"}
    assert not any(call[0] == "transcribe" for call in port.calls)


async def test_an_unknown_session_gets_404() -> None:
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        step = await client.post("/v1/step", data={"request": step_request("no-such-session")})
        explain = await client.post(
            "/v1/explain",
            json={"session_id": "no-such-session", "language": "en-IN", "screen": screen()},
        )
    for response in (step, explain):
        assert response.status_code == 404
        assert response.json() == {"error": "session_not_found"}


@pytest.mark.parametrize(
    "request_field",
    [
        "{not json",
        step_request("x", screen=screen(label=SECRET_LABEL, bounds=[500, 0, 100, 10])),
        step_request("x", language="xx-XX", screen=screen(label=SECRET_LABEL)),
    ],
    ids=["malformed_json", "bad_bounds", "unknown_language"],
)
async def test_an_invalid_step_request_gets_422_without_echoing_it(request_field: str) -> None:
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        response = await client.post("/v1/step", data={"request": request_field})
    assert response.status_code == 422
    body = response.json()
    assert body["error"] == "validation"
    assert body["detail"]
    for item in body["detail"]:
        assert set(item) == {"loc", "msg", "type"}
        assert item["loc"][:2] == ["body", "request"]
    assert SECRET_LABEL not in response.text
    assert "{not json" not in response.text


@pytest.mark.parametrize(
    "request_field",
    [
        step_request("x", screen={**screen(), "has_focused_password": True}),
        step_request("x", screen=screen(label=SECRET_LABEL + "x" * 300)),
    ],
    ids=["password_focus_without_bounds", "label_over_300"],
)
async def test_an_unsafe_snapshot_gets_422_without_echoing_it(request_field: str) -> None:
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        response = await client.post("/v1/step", data={"request": request_field})
    assert response.status_code == 422
    assert response.json()["error"] == "validation"
    assert SECRET_LABEL not in response.text


async def test_a_request_field_over_1_mb_gets_400_from_the_framework() -> None:
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        response = await client.post("/v1/step", files={"request": (None, "x" * (1024 * 1024 + 1))})
    assert response.status_code == 400
    assert "xxxx" not in response.text


async def test_a_missing_request_field_gets_422() -> None:
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        response = await client.post("/v1/step", data={"other": "x"})
    assert response.status_code == 422
    assert response.json()["error"] == "validation"


async def test_an_invalid_json_body_gets_422_without_echoing_it() -> None:
    bad_screen = screen(label=SECRET_LABEL, bounds=[500, 0, 100, 10])
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        explain = await client.post(
            "/v1/explain", json={"session_id": "x", "language": "en-IN", "screen": bad_screen}
        )
        session = await client.post("/v1/sessions", json={"language": SECRET_LABEL})
    for response in (explain, session):
        assert response.status_code == 422
        body = response.json()
        assert body["error"] == "validation"
        assert all(set(item) == {"loc", "msg", "type"} for item in body["detail"])
        assert SECRET_LABEL not in response.text


# --- explain --------------------------------------------------------------------


async def test_explain_returns_text_and_audio() -> None:
    port = FakeSarvam(chat_replies=["This is the settings screen. It has a Display item."])
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post(
            "/v1/explain", json={"session_id": session_id, "language": "en-IN", "screen": screen()}
        )
    assert response.status_code == 200
    body = response.json()
    assert body["text"] == "This is the settings screen. It has a Display item."
    assert base64.b64decode(body["audio_mp3_b64"]).startswith(b"ID3")
    assert body["delivery"] == "spoken"


async def test_explain_audio_is_null_when_speech_fails() -> None:
    port = FailingSpeechLiveFake(chat_replies=["This is the settings screen."])
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post(
            "/v1/explain", json={"session_id": session_id, "language": "en-IN", "screen": screen()}
        )
    assert response.status_code == 200
    assert response.json() == {
        "text": "This is the settings screen.",
        "audio_mp3_b64": None,
        "delivery": "text_only",
    }


async def test_a_step_whose_speech_fails_is_text_only() -> None:
    port = FailingSpeechLiveFake(chat_replies=[reply()])
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post("/v1/step", data={"request": step_request(session_id)})
    body = response.json()
    assert response.status_code == 200
    assert body["status"] == "next_step"
    assert body["instruction"] == "Tap Display."
    assert body["bounds"] == [0, 450, 1080, 600]
    assert body["audio_mp3_b64"] is None
    assert body["delivery"] == "text_only"


class StalledSpeech(FakeSarvam):
    async def speak(self, text: str, language: Language) -> bytes:
        await asyncio.sleep(10)
        return await super().speak(text, language)


async def test_slow_speech_gives_text_only_responses_within_the_bound(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(app_module, "StepService", partial(StepService, tts_budget_s=0.6))
    port = StalledSpeech(chat_replies=[reply(), "This is the settings screen."])
    loop = asyncio.get_running_loop()
    start = loop.time()
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        step = await client.post("/v1/step", data={"request": step_request(session_id)})
        again = await client.post("/v1/step", data={"request": step_request(session_id)})
        explain = await client.post(
            "/v1/explain", json={"session_id": session_id, "language": "en-IN", "screen": screen()}
        )
    assert loop.time() - start < 4
    assert step.json()["status"] == "next_step"
    assert step.json()["instruction"] == "Tap Display."
    assert step.json()["delivery"] == "text_only"
    assert step.json()["audio_mp3_b64"] is None
    assert again.json() == step.json()
    assert explain.json() == {
        "text": "This is the settings screen.",
        "audio_mp3_b64": None,
        "delivery": "text_only",
    }


def test_explain_response_delivery_follows_the_audio() -> None:
    assert ExplainResponse(text="x", audio_mp3_b64="SUQz").delivery == "spoken"
    assert ExplainResponse(text="x", audio_mp3_b64=None).delivery == "text_only"
    assert ExplainResponse.model_validate(
        {"text": "x", "audio_mp3_b64": None, "delivery": "spoken"}
    ).model_dump() == {"text": "x", "audio_mp3_b64": None, "delivery": "text_only"}


# --- settings -------------------------------------------------------------------


def test_a_blank_key_and_speaker_mean_none() -> None:
    configured = settings(sarvam_api_key="  ", tts_speaker="")
    assert configured.sarvam_api_key is None
    assert configured.tts_speaker is None


def test_settings_defaults() -> None:
    configured = settings()
    assert configured.demo_token.get_secret_value() == TOKEN
    assert configured.sarvam_base_url == "https://api.sarvam.ai"
    assert configured.planner_schema_mode == "json_schema"
    assert configured.log_level == "INFO"


def test_environment_variables_win_over_the_env_file(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    env_file = tmp_path / ".env"
    env_file.write_text("demo_token=from-file-0123456789\ntts_speaker=meera\n", encoding="utf-8")
    monkeypatch.setenv("DEMO_TOKEN", "from-environment-0123456789")
    loaded = load_settings(env_file=env_file)
    assert loaded.demo_token.get_secret_value() == "from-environment-0123456789"
    assert loaded.tts_speaker == "meera"


def test_the_default_env_file_is_the_backend_directory() -> None:
    env_file = Settings.model_config.get("env_file")
    assert isinstance(env_file, Path)
    assert env_file == Path(app_module.__file__).resolve().parents[3] / ".env"


@pytest.mark.parametrize("token", [None, " ", "short-token", "x" * 15, " " * 20])
def test_a_missing_demo_token_fails_naming_it_without_values(
    token: str | None, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("SARVAM_API_KEY", "placeholder-not-a-key")
    if token is not None:
        monkeypatch.setenv("DEMO_TOKEN", token)
    with pytest.raises(ConfigError) as caught:
        load_settings(env_file=None)
    assert "DEMO_TOKEN" in str(caught.value)
    assert "placeholder-not-a-key" not in str(caught.value)
    assert caught.value.__cause__ is None
    assert caught.value.__suppress_context__


def test_a_demo_token_of_16_characters_is_accepted(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEMO_TOKEN", "x" * 16)
    assert load_settings(env_file=None).demo_token.get_secret_value() == "x" * 16


def test_get_app_builds_settings_from_the_environment(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(app_module, "load_settings", lambda: settings())
    assert isinstance(get_app(), FastAPI)


def test_create_app_sets_the_configured_log_level() -> None:
    create_app(settings(log_level="debug"), port=FakeSarvam(chat_replies=[]))
    assert logging.getLogger("nativeguide").level == logging.DEBUG
