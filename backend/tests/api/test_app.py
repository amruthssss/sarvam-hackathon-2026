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
import respx
from fastapi import FastAPI

from nativeguide.api import app as app_module
from nativeguide.api.app import (
    CANNED_DEMO_EXPLANATION,
    CANNED_DEMO_REPLY,
    create_app,
    get_app,
)
from nativeguide.api.schemas import ExplainResponse
from nativeguide.config import ConfigError, Settings, load_settings
from nativeguide.domain.guards import check_decision, mentions_secret, parse_decision
from nativeguide.domain.labels import word_count
from nativeguide.domain.models import Language, ScreenSnapshot
from nativeguide.domain.phrases import PhraseKey, phrase, with_closing
from nativeguide.sarvam.fake import FakeSarvam
from nativeguide.sarvam.port import SarvamError
from nativeguide.services.sessions import SessionStore
from nativeguide.services.steps import StepService

TOKEN = "test-token-0123456789"
AUTH = {"X-Demo-Token": TOKEN}
SECRET_LABEL = "Zebra Lantern 42"
WAV = b"RIFF0000WAVEfmt "
TESTED = tuple(Language)  # L-BE: every language is prewarmed


@pytest.fixture(autouse=True)
def _isolated(monkeypatch: pytest.MonkeyPatch) -> Iterator[None]:
    """No developer environment leaks in, and the app's logging setup does not leak out."""
    for name in (
        "SARVAM_API_KEY",
        "DEMO_TOKEN",
        "TTS_SPEAKER",
        "TTS_SPEAKERS",
        "TTS_PREPROCESSING",
        "SARVAM_BASE_URL",
        "PLANNER_TEMPERATURE",
        "PLANNER_REASONING_EFFORT",
        "PLANNER_MAX_TOKENS",
        "PLANNER_MODE",
        "PLANNER_CALL_TIMEOUT_S",
        "PLANNER_SPEECH_RESERVE_S",
        "PLANNER_MIN_ATTEMPT_S",
        "PLANNER_PARALLEL",
        "TALKER_MODEL",
    ):
        monkeypatch.delenv(name, raising=False)
    logger = logging.getLogger("nativeguide")
    level = logger.level
    yield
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


async def new_session(client: httpx.AsyncClient) -> str:
    response = await client.post("/v1/sessions", json={"language": "en-IN"})
    assert response.status_code == 200
    session_id = response.json()["session_id"]
    assert isinstance(session_id, str)
    return session_id


GOAL = "bigger text"


async def confirm_goal(client: httpx.AsyncClient, session_id: str) -> dict[str, str]:
    """Transcribe a recording (the port hears GOAL) and return the phone's confirmation."""
    body = {"session_id": session_id, "transcription_id": "t1", "language": "en-IN"}
    response = await client.post(
        "/v1/transcribe",
        data={"request": json.dumps(body)},
        files={"audio": ("speech.wav", WAV, "audio/wav")},
    )
    assert response.status_code == 200
    assert response.json()["status"] == "heard"
    return {"transcription_id": "t1", "text": response.json()["transcript"]}


async def confirmed_step(client: httpx.AsyncClient, step_id: str = "s1") -> str:
    """A new session, a confirmed goal, and the step request that carries it."""
    session_id = await new_session(client)
    return step_request(session_id, step_id, confirmed_goal=await confirm_goal(client, session_id))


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
        step = await client.post("/v1/step", data={"request": await confirmed_step(client)})
    assert health.json()["sarvam"] == "fake"
    assert step.status_code == 200
    assert step.json()["status"] == "next_step"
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
    port = FakeSarvam(chat_replies=[reply()], transcript=GOAL)
    app = create_app(settings(sarvam_api_key="placeholder-not-a-key"), port=port)
    async with running(app) as client:
        health = await client.get("/healthz")
        step = await client.post("/v1/step", data={"request": await confirmed_step(client)})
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

    def __init__(
        self,
        api_key: str,
        base_url: str,
        speaker: str | None,
        speakers: dict[Language, str],
        preprocessing: bool,
        schema_mode: str,
        temperature: float,
        reasoning_effort: str,
        max_tokens: int,
        planner_mode: str,
        talker_model: str,
    ) -> None:
        self.decoding = (temperature, reasoning_effort, max_tokens)
        self.models = (planner_mode, talker_model)
        self.api_key = api_key
        self.base_url = base_url
        self.speaker = speaker
        self.voices = (speakers, preprocessing)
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
            tts_speakers={"hi-IN": "priya_hi_customer"},
            tts_preprocessing=False,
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
    assert http.voices == ({Language.HI: "priya_hi_customer"}, False)
    assert http.schema_mode == "json_object"
    # TYPE_YOURSELF shares USER_INPUT's text: synthesised once; 13 in each of 11 languages.
    assert http.speaks == 143
    assert http.closed


async def test_live_mode_passes_the_planner_decoding_settings(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    RecordingHttp.instances.clear()
    monkeypatch.setattr(app_module, "SarvamHttp", RecordingHttp)
    create_app(
        settings(
            sarvam_api_key="placeholder-not-a-key",
            planner_temperature=0.2,
            planner_reasoning_effort="off",
            planner_max_tokens=2048,
        )
    )
    (http,) = RecordingHttp.instances
    assert http.decoding == (0.2, "off", 2048)


async def test_live_mode_thinks_with_reasoning_and_talks_with_the_talker_by_default(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    RecordingHttp.instances.clear()
    monkeypatch.setattr(app_module, "SarvamHttp", RecordingHttp)
    create_app(settings(sarvam_api_key="placeholder-not-a-key"))
    (http,) = RecordingHttp.instances
    assert http.decoding == (0.5, "low", 8192)
    assert http.models == ("reasoning", "sarvam-105b-conversations")


async def test_live_mode_passes_the_planner_mode_and_talker_model(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    RecordingHttp.instances.clear()
    monkeypatch.setattr(app_module, "SarvamHttp", RecordingHttp)
    create_app(
        settings(
            sarvam_api_key="placeholder-not-a-key",
            planner_mode="strict_json",
            talker_model="talker-x",
        )
    )
    (http,) = RecordingHttp.instances
    assert http.models == ("strict_json", "talker-x")


def test_create_app_gives_the_step_service_the_call_limit_and_talker(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    built: list[dict[str, object]] = []

    class RecordingSteps(StepService):
        def __init__(self, *args: object, **kwargs: object) -> None:
            built.append(kwargs)
            super().__init__(*args, **kwargs)  # type: ignore[arg-type]

    monkeypatch.setattr(app_module, "StepService", RecordingSteps)
    create_app(
        settings(
            planner_call_timeout_s=9.5,
            planner_speech_reserve_s=2.5,
            planner_min_attempt_s=6.0,
            planner_parallel=3,
            planner_hedge_after_s=12.0,
            talker_model="talker-x",
        ),
        port=FakeSarvam(chat_replies=[]),
    )
    (kwargs,) = built
    assert kwargs["planner_call_timeout_s"] == 9.5
    assert kwargs["planner_speech_reserve_s"] == 2.5
    assert kwargs["planner_min_attempt_s"] == 6.0
    assert kwargs["planner_parallel"] == 3
    assert kwargs["planner_hedge_after_s"] == 12.0
    assert kwargs["talker_model"] == "talker-x"


async def test_explain_goes_to_the_talker_model() -> None:
    port = FakeSarvam(chat_replies=["This is the settings screen."])
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post(
            "/v1/explain", json={"session_id": session_id, "language": "en-IN", "screen": screen()}
        )
    assert response.status_code == 200
    assert ("chat", "no_schema", "sarvam-105b-conversations") in port.calls


# --- the fake-mode demo step (P3-A) ----------------------------------------------


E1_BOUNDS = [0, 450, 1080, 600]


def element(id: str = "e1", label: str = "Display", clickable: bool = True) -> dict[str, object]:
    return {
        "id": id,
        "role": "button",
        "label": label,
        "bounds": E1_BOUNDS,
        "clickable": clickable,
    }


def screen_of(*elements: dict[str, object]) -> dict[str, object]:
    return {"package": "com.android.settings", "title": "Settings", "elements": list(elements)}


INELIGIBLE = {
    "missing": screen_of(element(id="e2")),
    "not_clickable": screen_of(element(clickable=False)),
    "empty_label": screen_of(element(label="")),
    "blank_label": screen_of(element(label="   ")),
}


class DemoSpy:
    """Counts the demo port's chat calls and the demo hook's calls, leaving both unchanged."""

    def __init__(self, monkeypatch: pytest.MonkeyPatch) -> None:
        self.chats = 0
        self.plans = 0
        chat = app_module.DemoSarvam.chat
        plan = app_module.demo_plan

        async def counting_chat(
            port: app_module.DemoSarvam,
            messages: list[dict[str, str]],
            json_schema: dict[str, object] | None,
        ) -> str:
            self.chats += 1
            return await chat(port, messages, json_schema)

        def counting_plan(screen: ScreenSnapshot, history: list[str]) -> str:
            self.plans += 1
            return plan(screen, history)

        monkeypatch.setattr(app_module.DemoSarvam, "chat", counting_chat)
        monkeypatch.setattr(app_module, "demo_plan", counting_plan)


async def demo_step(
    client: httpx.AsyncClient, screen_: dict[str, object]
) -> tuple[str, dict[str, object]]:
    """The whole two-stage turn in a new session: its id and the confirming step's response."""
    session_id = await new_session(client)
    confirmation = await confirm_goal(client, session_id)
    assert confirmation["text"] == app_module.CANNED_DEMO_GOAL
    form = step_request(session_id, screen=screen_, confirmed_goal=confirmation)
    response = await client.post("/v1/step", data={"request": form})
    assert response.status_code == 200
    return session_id, response.json()


async def test_fake_mode_transcription_hears_the_demo_goal_and_does_not_plan(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    spy = DemoSpy(monkeypatch)
    async with running(create_app(settings())) as client:
        confirmation = await confirm_goal(client, await new_session(client))

    assert app_module.CANNED_DEMO_GOAL == "Show me how this works"
    assert confirmation["text"] == app_module.CANNED_DEMO_GOAL
    assert (spy.chats, spy.plans) == (0, 0)


async def test_fake_mode_without_confirmation_never_plans(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    spy = DemoSpy(monkeypatch)
    async with running(create_app(settings())) as client:
        session_id = await new_session(client)
        await confirm_goal(client, session_id)  # heard, but the user has not said yes
        response = await client.post("/v1/step", data={"request": step_request(session_id)})

    assert response.json()["status"] == "need_user"
    assert response.json()["element_id"] is None
    assert (spy.chats, spy.plans) == (0, 0)


async def test_fake_mode_valid_clickable_e1_gets_one_highlighted_step(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    spy = DemoSpy(monkeypatch)
    async with running(create_app(settings())) as client:
        _, body = await demo_step(client, screen_of(element()))

    assert body["status"] == "next_step"
    assert body["element_id"] == "e1"
    assert body["bounds"] == E1_BOUNDS
    # It names its own target (label_not_target, B3); markers are not spoken.
    assert body["instruction"] == "Tap the highlighted item, Display."
    assert body["done_when"] == {"kind": "screen_changed", "value": ""}
    assert body["delivery"] == "text_only"
    assert body["transcript"] is None
    assert (spy.chats, spy.plans) == (0, 1)


@pytest.mark.parametrize("case", ["missing", "not_clickable"])
def test_the_canned_demo_no_target_reply_passes_the_guards(case: str) -> None:
    decision = parse_decision(app_module.CANNED_DEMO_NO_TARGET)
    assert decision is not None
    assert decision.status == "need_user"
    assert check_decision(decision, ScreenSnapshot.model_validate(INELIGIBLE[case])) == []


async def _assert_no_highlight(screen_: dict[str, object]) -> None:
    async with running(create_app(settings())) as client:
        _, body = await demo_step(client, screen_)

    assert body["status"] == "need_user"
    assert body["instruction"] == "This demo needs a screen with a button to point at."
    assert body["element_id"] is None
    assert body["bounds"] is None


async def test_fake_mode_missing_e1_gives_need_user_without_a_highlight() -> None:
    await _assert_no_highlight(INELIGIBLE["missing"])


async def test_fake_mode_non_clickable_e1_gives_need_user_without_a_highlight() -> None:
    await _assert_no_highlight(INELIGIBLE["not_clickable"])


@pytest.mark.parametrize("case", list(INELIGIBLE))
async def test_fake_mode_never_highlights_an_ineligible_target(case: str) -> None:
    async with running(create_app(settings())) as client:
        _, body = await demo_step(client, INELIGIBLE[case])

    assert body["status"] != "next_step"
    assert body["element_id"] is None
    assert body["bounds"] is None


async def test_fake_mode_after_the_step_is_done_says_all_done() -> None:
    async with running(create_app(settings())) as client:
        session_id, first = await demo_step(client, screen_of(element()))
        assert first["status"] == "next_step"
        form = step_request(session_id, "s2", last_step={"id": "s1", "result": "done"})
        response = await client.post("/v1/step", data={"request": form})

    assert response.json()["status"] == "task_done"
    assert response.json()["element_id"] is None
    assert response.json()["bounds"] is None


async def test_live_mode_never_uses_the_demo_planner(monkeypatch: pytest.MonkeyPatch) -> None:
    spy = DemoSpy(monkeypatch)
    port = LiveFake(chat_replies=[reply()], transcript=GOAL)
    async with running(create_app(settings(), port=port)) as client:
        step = await client.post("/v1/step", data={"request": await confirmed_step(client)})

    assert step.json()["status"] == "next_step"
    assert step.json()["instruction"] == "Tap Display."  # the port's reply, not the demo's
    assert ("chat", "schema") in port.calls
    assert spy.plans == 0


async def test_the_demo_port_answers_a_planner_call_with_the_canned_task_done() -> None:
    # Steps use demo_plan instead; the port itself stays harmless if asked to plan.
    assert await app_module.DemoSarvam().chat([], {}) == CANNED_DEMO_REPLY


# --- prewarm --------------------------------------------------------------------


async def test_startup_prewarms_fixed_phrases_in_live_mode_only() -> None:
    live = LiveFake(chat_replies=[])
    app = create_app(settings(), port=live)
    async with running(app):
        await app.state.prewarm
    speaks = [call for call in live.calls if call[0] == "speak"]
    # Not the I_HEARD template, nor THANK_YOU alone (TASK_DONE is warmed with it, as said);
    # TYPE_YOURSELF shares USER_INPUT's text, synthesised once.
    assert len(speaks) == (len(PhraseKey) - 3) * len(TESTED) == 143  # 11 languages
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
    assert len(failures) == 154  # 14 phrases in 11 languages (L-BE)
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
    # Distinct texts: 13 in each of 11 languages (L-BE).
    assert len([call for call in port.calls if call[0] == "speak"]) == 143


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
                "/v1/transcribe",
                data={"request": "{}"},
                files={"audio": ("speech.wav", WAV, "audio/wav")},
            ),
            await client.post(
                "/v1/transcribe/cancel", json={"session_id": "x", "transcription_id": "t1"}
            ),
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
    port = FakeSarvam(chat_replies=[reply()], transcript=GOAL)
    async with running(create_app(settings(), port=port)) as client:
        response = await client.post("/v1/step", data={"request": await confirmed_step(client)})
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
    # Contract v0.3 (B5): every next_step names its action; words only for a type step.
    assert body["action"] == "tap"
    assert body["text_to_type"] is None


async def test_a_v03_snapshot_with_the_list_signal_is_planned() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript=GOAL)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        goal = await confirm_goal(client, session_id)
        v03_screen = {**screen(), "more_below": True, "more_below_bounds": [0, 300, 1080, 2200]}
        response = await client.post(
            "/v1/step",
            data={"request": step_request(session_id, confirmed_goal=goal, screen=v03_screen)},
        )
    assert response.status_code == 200
    assert response.json()["status"] == "next_step"


async def test_inverted_more_below_bounds_get_422_without_echoing_the_screen() -> None:
    bad = {
        **screen(label=SECRET_LABEL),
        "more_below": True,
        "more_below_bounds": [0, 900, 1080, 300],
    }
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        response = await client.post("/v1/step", data={"request": step_request("x", screen=bad)})
    assert response.status_code == 422
    body = response.json()
    assert body["error"] == "validation"
    assert [item["loc"] for item in body["detail"]] == [
        ["body", "request", "screen", "more_below_bounds"]
    ]
    assert SECRET_LABEL not in response.text


async def test_a_transcription_carries_the_v03_audio_fields() -> None:
    port = FakeSarvam(chat_replies=[], transcript=GOAL)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        body = {"session_id": session_id, "transcription_id": "t1", "language": "en-IN"}
        response = await client.post(
            "/v1/transcribe",
            data={"request": json.dumps(body)},
            files={"audio": ("speech.wav", WAV, "audio/wav")},
        )
    assert response.status_code == 200
    heard = response.json()
    for field in (
        "confirmation_audio_mp3_b64",
        "ack_text",
        "ack_audio_mp3_b64",
        "wait_audio_mp3_b64",
    ):
        assert isinstance(heard[field], str)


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


async def test_an_unknown_session_gets_404() -> None:
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        step = await client.post("/v1/step", data={"request": step_request("no-such-session")})
        explain = await client.post(
            "/v1/explain",
            json={"session_id": "no-such-session", "language": "en-IN", "screen": screen()},
        )
        transcribe = await client.post(
            "/v1/transcribe",
            data={
                "request": json.dumps(
                    {"session_id": "no-such-session", "transcription_id": "t1", "language": "en-IN"}
                )
            },
            files={"audio": ("speech.wav", WAV, "audio/wav")},
        )
    for response in (step, explain, transcribe):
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


async def test_a_request_field_over_1_mb_gets_413_too_large() -> None:
    # The body cap (api/limits.py, 256 KiB on /v1/step) refuses it before the framework parses it.
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        response = await client.post("/v1/step", files={"request": (None, "x" * (1024 * 1024 + 1))})
    assert response.status_code == 413
    assert response.json() == {"error": "too_large"}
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
    port = FailingSpeechLiveFake(chat_replies=[reply()], transcript=GOAL)
    async with running(create_app(settings(), port=port)) as client:
        response = await client.post("/v1/step", data={"request": await confirmed_step(client)})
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
    monkeypatch.setattr(
        app_module,
        "TranscriptionService",
        partial(app_module.TranscriptionService, response_budget_s=0.6),
    )
    port = StalledSpeech(chat_replies=[reply(), "This is the settings screen."], transcript=GOAL)
    loop = asyncio.get_running_loop()
    start = loop.time()
    # One planner call, so the second scripted reply is the explanation's.
    async with running(create_app(settings(planner_parallel=1), port=port)) as client:
        request = await confirmed_step(client)
        session_id = json.loads(request)["session_id"]
        step = await client.post("/v1/step", data={"request": request})
        again = await client.post("/v1/step", data={"request": request})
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


async def test_a_rejected_voice_gives_a_text_only_step() -> None:
    app = create_app(
        settings(
            sarvam_api_key="placeholder-not-a-key",
            tts_speakers={"en-IN": "no_such_voice"},
        )
    )
    with respx.mock(base_url="https://api.sarvam.ai") as sarvam:
        sarvam.post("/speech-to-text").respond(json={"transcript": GOAL})
        sarvam.post("/v2/chat/completions").respond(
            json={"choices": [{"message": {"content": reply()}}]}
        )
        tts = sarvam.post("/text-to-speech").respond(400)
        async with running(app) as client:
            await app.state.prewarm
            body = await confirmed_step(client)
            response = (await client.post("/v1/step", data={"request": body})).json()

    assert response["instruction"] == "Tap Display."
    assert response["audio_mp3_b64"] is None
    assert response["delivery"] == "text_only"
    assert json.loads(tts.calls.last.request.content)["speaker"] == "no_such_voice"


# --- settings -------------------------------------------------------------------


def test_voice_settings_defaults() -> None:
    configured = settings()
    assert configured.tts_speakers == {}
    assert configured.tts_preprocessing is True


def test_voice_settings_are_read_from_the_environment(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    monkeypatch.setenv("TTS_SPEAKERS", '{"hi-IN": "priya_hi_customer"}')
    monkeypatch.setenv("TTS_PREPROCESSING", "false")
    loaded = load_settings(env_file=None)
    assert loaded.tts_speakers == {Language.HI: "priya_hi_customer"}
    assert loaded.tts_preprocessing is False


def test_blank_tts_speakers_means_no_override(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    monkeypatch.setenv("TTS_SPEAKERS", " ")
    assert load_settings(env_file=None).tts_speakers == {}


@pytest.mark.parametrize(
    "value", ["not json", '["a"]', '{"xx-IN": "a_voice"}', '{"hi-IN": " "}', '{"hi-IN": 3}']
)
def test_bad_tts_speakers_fails_naming_it_without_values(
    value: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    monkeypatch.setenv("TTS_SPEAKERS", value)
    with pytest.raises(ConfigError) as caught:
        load_settings(env_file=None)
    assert str(caught.value) == "missing or invalid setting(s): TTS_SPEAKERS"


# --- the earlier settings tests ---------------------------------------------------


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


def test_planner_decoding_defaults_load(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    loaded = load_settings(env_file=None)
    assert loaded.planner_temperature == 0.5
    assert loaded.planner_reasoning_effort == "low"
    assert loaded.planner_max_tokens == 8192
    assert loaded.planner_mode == "reasoning"
    assert loaded.planner_call_timeout_s == 34.0
    assert loaded.planner_speech_reserve_s == 3.0
    assert loaded.planner_min_attempt_s == 8.0
    assert loaded.planner_parallel == 2
    assert loaded.planner_hedge_after_s == 18.0
    assert loaded.talker_model == "sarvam-105b-conversations"


def test_the_planner_time_settings_are_read(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    monkeypatch.setenv("PLANNER_SPEECH_RESERVE_S", "2.5")
    monkeypatch.setenv("PLANNER_MIN_ATTEMPT_S", "6")
    monkeypatch.setenv("PLANNER_PARALLEL", "1")
    monkeypatch.setenv("PLANNER_HEDGE_AFTER_S", "15")
    loaded = load_settings(env_file=None)
    assert loaded.planner_speech_reserve_s == 2.5
    assert loaded.planner_min_attempt_s == 6.0
    assert loaded.planner_parallel == 1
    assert loaded.planner_hedge_after_s == 15.0


def test_the_planner_mode_call_limit_and_talker_model_are_read(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    monkeypatch.setenv("PLANNER_MODE", "strict_json")
    monkeypatch.setenv("PLANNER_CALL_TIMEOUT_S", "9.5")
    monkeypatch.setenv("TALKER_MODEL", "talker-x")
    loaded = load_settings(env_file=None)
    assert loaded.planner_mode == "strict_json"
    assert loaded.planner_call_timeout_s == 9.5
    assert loaded.talker_model == "talker-x"


def test_planner_temperature_and_the_other_decoding_settings_are_read(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    monkeypatch.setenv("PLANNER_TEMPERATURE", "0.2")
    monkeypatch.setenv("PLANNER_REASONING_EFFORT", "off")
    monkeypatch.setenv("PLANNER_MAX_TOKENS", "2048")
    loaded = load_settings(env_file=None)
    assert loaded.planner_temperature == 0.2
    assert loaded.planner_reasoning_effort == "off"
    assert loaded.planner_max_tokens == 2048


@pytest.mark.parametrize(
    ("name", "value"),
    [
        ("PLANNER_TEMPERATURE", "0"),
        ("PLANNER_TEMPERATURE", "2"),
        ("PLANNER_MAX_TOKENS", "64"),
        ("PLANNER_MAX_TOKENS", "8192"),
        ("PLANNER_CALL_TIMEOUT_S", "0.1"),
        ("PLANNER_CALL_TIMEOUT_S", "60"),
        ("PLANNER_SPEECH_RESERVE_S", "0"),
        ("PLANNER_SPEECH_RESERVE_S", "20"),
        ("PLANNER_MIN_ATTEMPT_S", "0.1"),
        ("PLANNER_MIN_ATTEMPT_S", "60"),
        ("PLANNER_PARALLEL", "1"),
        ("PLANNER_PARALLEL", "3"),
    ],
)
def test_planner_decoding_range_ends_are_accepted(
    name: str, value: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    monkeypatch.setenv(name, value)
    assert getattr(load_settings(env_file=None), name.lower()) == float(value)


@pytest.mark.parametrize(
    ("name", "value"),
    [
        ("PLANNER_TEMPERATURE", "3"),
        ("PLANNER_TEMPERATURE", "-0.1"),
        ("PLANNER_TEMPERATURE", "nan"),
        ("PLANNER_REASONING_EFFORT", "max"),
        ("PLANNER_MAX_TOKENS", "63"),
        ("PLANNER_MAX_TOKENS", "8193"),
        ("PLANNER_MODE", "fast"),
        ("PLANNER_CALL_TIMEOUT_S", "0"),
        ("PLANNER_CALL_TIMEOUT_S", "-1"),
        ("PLANNER_CALL_TIMEOUT_S", "60.5"),
        ("PLANNER_CALL_TIMEOUT_S", "nan"),
        ("PLANNER_SPEECH_RESERVE_S", "-0.1"),
        ("PLANNER_SPEECH_RESERVE_S", "20.5"),
        ("PLANNER_SPEECH_RESERVE_S", "nan"),
        ("PLANNER_MIN_ATTEMPT_S", "0"),
        ("PLANNER_MIN_ATTEMPT_S", "60.5"),
        ("PLANNER_MIN_ATTEMPT_S", "nan"),
        ("PLANNER_PARALLEL", "0"),
        ("PLANNER_PARALLEL", "4"),
        ("PLANNER_PARALLEL", "1.5"),
        ("TALKER_MODEL", " "),
    ],
)
def test_an_invalid_planner_decoding_setting_is_named_without_its_value(
    name: str, value: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("DEMO_TOKEN", TOKEN)
    monkeypatch.setenv(name, value)
    with pytest.raises(ConfigError) as caught:
        load_settings(env_file=None)
    assert str(caught.value) == f"missing or invalid setting(s): {name}"


def test_get_app_builds_settings_from_the_environment(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(app_module, "load_settings", lambda: settings())
    assert isinstance(get_app(), FastAPI)


def test_create_app_sets_the_configured_log_level() -> None:
    create_app(settings(log_level="debug"), port=FakeSarvam(chat_replies=[]))
    assert logging.getLogger("nativeguide").level == logging.DEBUG


# --- installed_apps: the opted-in app list ----------------------------------------------

APP_SENTINEL = "Zebra Lantern Cabs"


class RecordingLiveFake(LiveFake):
    """Keeps the planner messages, so a test can see what reached the prompt."""

    def __init__(self, chat_replies: list[str]) -> None:
        super().__init__(chat_replies=chat_replies, transcript=GOAL)
        self.messages: list[list[dict[str, str]]] = []

    async def chat(
        self,
        messages: list[dict[str, str]],
        json_schema: dict[str, object] | None,
        *,
        model: str | None = None,
    ) -> str:
        if json_schema is not None:
            self.messages.append(messages)
        return await super().chat(messages, json_schema, model=model)


async def test_a_step_with_installed_apps_plans_with_them(
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.DEBUG)
    port = RecordingLiveFake([reply(), reply()])
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        goal = await confirm_goal(client, session_id)
        body = step_request(session_id, confirmed_goal=goal, installed_apps=["Ola", APP_SENTINEL])
        response = await client.post("/v1/step", data={"request": body})

    assert response.status_code == 200
    assert response.json()["status"] == "next_step"
    assert port.messages  # one or more parallel planner calls, each with the list
    assert all(f'"Ola", "{APP_SENTINEL}"' in messages[-1]["content"] for messages in port.messages)
    assert APP_SENTINEL not in response.text
    assert APP_SENTINEL not in caplog.text
    assert all(APP_SENTINEL not in str(record.__dict__) for record in caplog.records)


async def test_an_old_step_request_without_installed_apps_still_plans() -> None:
    port = RecordingLiveFake([reply(), reply()])
    async with running(create_app(settings(), port=port)) as client:
        response = await client.post("/v1/step", data={"request": await confirmed_step(client)})

    assert response.status_code == 200
    assert response.json()["status"] == "next_step"
    assert port.messages
    assert all("Apps on this phone" not in messages[-1]["content"] for messages in port.messages)


@pytest.mark.parametrize(
    "apps",
    [
        [APP_SENTINEL] + [f"App {number}" for number in range(150)],
        ["Ola", APP_SENTINEL + "x" * 30],
        [APP_SENTINEL, 7],
    ],
    ids=["over_150", "name_over_40", "not_a_string"],
)
async def test_a_bad_app_list_gets_422_without_echoing_or_logging_it(
    apps: list[object], caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        response = await client.post(
            "/v1/step", data={"request": step_request("x", installed_apps=apps)}
        )

    assert response.status_code == 422
    body = response.json()
    assert body["error"] == "validation"
    for item in body["detail"]:
        assert set(item) == {"loc", "msg", "type"}
        assert item["loc"][:3] == ["body", "request", "installed_apps"]
    assert APP_SENTINEL not in response.text
    assert APP_SENTINEL not in caplog.text
    assert all(APP_SENTINEL not in str(record.__dict__) for record in caplog.records)


class SpokenTextLiveFake(LiveFake):
    """Also keeps every text it synthesised (test-only)."""

    def __init__(self, chat_replies: list[str]) -> None:
        super().__init__(chat_replies=chat_replies, transcript=GOAL, lid="en-IN")
        self.spoken: list[str] = []

    async def speak(self, text: str, language: Language) -> bytes:
        self.spoken.append(text)
        return await super().speak(text, language)


async def test_the_fixed_done_line_is_prewarmed_with_its_thanks() -> None:
    live = SpokenTextLiveFake(chat_replies=[])
    app = create_app(settings(), port=live)
    async with running(app):
        await app.state.prewarm

    for language in TESTED:
        done = phrase(PhraseKey.TASK_DONE, language)
        assert with_closing(done, language) in live.spoken
        assert done not in live.spoken  # never said alone any more
        assert phrase(PhraseKey.THANK_YOU, language) not in live.spoken


async def test_a_fixed_done_reply_with_thanks_is_served_from_the_cache() -> None:
    three = json.dumps(
        {
            "status": "task_done",
            "element_id": "",
            "action": "none",
            "instruction": "Done. Two. Three.",
            "done_when": {"kind": "screen_changed", "value": ""},
        }
    )
    live = SpokenTextLiveFake(chat_replies=[three, three])
    app = create_app(settings(), port=live)
    async with running(app) as client:
        await app.state.prewarm
        body = await confirmed_step(client)
        before = len(live.spoken)
        response = await client.post("/v1/step", data={"request": body})

    done = with_closing(phrase(PhraseKey.TASK_DONE, Language.EN), Language.EN)
    assert response.json()["status"] == "task_done"
    assert response.json()["instruction"] == done
    assert response.json()["delivery"] == "spoken"
    assert live.spoken[before:] == []
