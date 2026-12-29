"""The two-stage voice turn through the HTTP app: /v1/transcribe, then a confirming /v1/step."""

import base64
import json
import logging
from collections.abc import AsyncIterator, Iterator
from contextlib import asynccontextmanager
from functools import partial

import httpx
import pytest
from fastapi import FastAPI

from nativeguide.api import app as app_module
from nativeguide.api.app import create_app
from nativeguide.config import Settings
from nativeguide.sarvam.fake import FakeSarvam
from nativeguide.services.sessions import SessionStore
from nativeguide.services.transcriptions import TranscriptionService

TOKEN = "test-token-0123456789"
AUTH = {"X-Demo-Token": TOKEN}
MAX_AUDIO_BYTES = 960_044
TRANSCRIPT = "make the letters bigger please"
ACK = "Okay, let's make the letters bigger."
WAV = b"RIFF0000WAVEfmt "
BANK = "net.one97.paytm"  # on the packaged deny-list


@pytest.fixture(autouse=True)
def _isolated(monkeypatch: pytest.MonkeyPatch) -> Iterator[None]:
    """No developer environment leaks in, and the app's logging setup does not leak out."""
    for name in ("SARVAM_API_KEY", "DEMO_TOKEN", "TTS_SPEAKER", "SARVAM_BASE_URL"):
        monkeypatch.delenv(name, raising=False)
    logger = logging.getLogger("nativeguide")
    level = logger.level
    yield
    logger.setLevel(level)


# --- helpers --------------------------------------------------------------------


def settings(**changes: object) -> Settings:
    return Settings(_env_file=None, demo_token=TOKEN, **changes)  # type: ignore[arg-type]


def screen(package: str = "com.android.settings") -> dict[str, object]:
    return {
        "package": package,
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


def reply() -> str:
    return json.dumps(
        {
            "status": "next_step",
            "element_id": "e1",
            "action": "tap",
            "instruction": "Tap ⟦Display⟧.",
            "done_when": {"kind": "screen_changed", "value": ""},
        }
    )


def step_form(session_id: str, step_id: str = "s1", **changes: object) -> dict[str, str]:
    body: dict[str, object] = {
        "session_id": session_id,
        "step_id": step_id,
        "language": "en-IN",
        "screen": screen(),
        "last_step": None,
        **changes,
    }
    return {"request": json.dumps(body)}


def transcribe_form(session_id: str, tid: str = "t1", **changes: object) -> dict[str, str]:
    body = {"session_id": session_id, "transcription_id": tid, "language": "en-IN", **changes}
    return {"request": json.dumps(body)}


def audio(data: bytes = WAV) -> dict[str, tuple[str, bytes, str]]:
    return {"audio": ("speech.wav", data, "audio/wav")}


def goal(tid: str = "t1", text: str = TRANSCRIPT) -> dict[str, str]:
    return {"transcription_id": tid, "text": text}


@asynccontextmanager
async def running(app: FastAPI) -> AsyncIterator[httpx.AsyncClient]:
    async with app.router.lifespan_context(app):
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(
            transport=transport, base_url="http://test", headers=AUTH
        ) as client:
            yield client


async def new_session(client: httpx.AsyncClient) -> str:
    response = await client.post("/v1/sessions", json={"language": "en-IN"})
    assert response.status_code == 200
    session_id = response.json()["session_id"]
    assert isinstance(session_id, str)
    return session_id


async def transcribe(client: httpx.AsyncClient, session_id: str, tid: str = "t1") -> httpx.Response:
    return await client.post("/v1/transcribe", data=transcribe_form(session_id, tid), files=audio())


def calls(port: FakeSarvam, name: str) -> int:
    return sum(1 for call in port.calls if call[0] == name)


class LiveFake(FakeSarvam):
    live = True


async def app_prewarmed(client: httpx.AsyncClient) -> None:
    """Wait until the background prewarm has spoken its last fixed phrase."""
    app = client._transport.app  # type: ignore[attr-defined]
    await app.state.prewarm


# --- the boundary in fake and live mode -----------------------------------------


async def _boundary_flow(port: FakeSarvam, mode: str) -> None:
    # One planner call per attempt, so the calls counted are the planning calls (PAR: the
    # parallel calls are tested in test_steps.py).
    app = create_app(settings(planner_parallel=1), port=port)
    async with running(app) as client:
        if app.state.prewarm is not None:
            await app.state.prewarm
        assert (await client.get("/healthz")).json()["sarvam"] == mode
        session_id = await new_session(client)

        heard = await transcribe(client, session_id)
        assert heard.status_code == 200
        assert heard.json() == {
            "status": "heard",
            "transcription_id": "t1",
            "transcript": TRANSCRIPT,
            "confirmation_audio_mp3_b64": spoken(f"I heard: {TRANSCRIPT}. Is that right?"),
            "ack_text": "Okay, I am on it.",
            "ack_audio_mp3_b64": spoken("Okay, I am on it."),
            "wait_audio_mp3_b64": spoken("One moment."),
        }
        assert calls(port, "chat") == 0

        unconfirmed = await client.post("/v1/step", data=step_form(session_id, "s1"))
        assert unconfirmed.status_code == 200
        assert unconfirmed.json()["status"] == "need_user"
        assert calls(port, "chat") == 0

        confirming = await client.post(
            "/v1/step", data=step_form(session_id, "s2", confirmed_goal=goal())
        )
        assert confirming.status_code == 200
        assert confirming.json()["status"] == "next_step"
        assert confirming.json()["transcript"] is None
        assert calls(port, "chat") == 1


async def test_fake_mode_cannot_bypass_confirmation() -> None:
    await _boundary_flow(FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT), "fake")


async def test_live_mode_follows_the_same_boundary() -> None:
    await _boundary_flow(LiveFake(chat_replies=[reply()], transcript=TRANSCRIPT), "live")


LIFECYCLE_CASES = [
    "expired",
    "cancelled",
    "replaced",
    "another_session",
    "mismatched_text",
    "claimed_under_another_step_id",
]


async def _invalid_confirmation(
    client: httpx.AsyncClient, case: str
) -> tuple[dict[str, str], httpx.Response | None]:
    """Set up `case`; return the invalid step form and the earlier valid step, if any."""
    session_id = await new_session(client)
    assert (await transcribe(client, session_id)).json()["status"] == "heard"
    confirmation = goal()
    target = session_id
    earlier = None
    step_id = "s1"
    if case == "cancelled":
        cancel = {"session_id": session_id, "transcription_id": "t1"}
        assert (await client.post("/v1/transcribe/cancel", json=cancel)).status_code == 200
    elif case == "replaced":
        assert (await transcribe(client, session_id, "t2")).status_code == 200
    elif case == "another_session":
        target = await new_session(client)
    elif case == "mismatched_text":
        confirmation = goal(text="make the letters smaller please")
    elif case == "claimed_under_another_step_id":
        earlier = await client.post(
            "/v1/step", data=step_form(session_id, "s1", confirmed_goal=confirmation)
        )
        assert earlier.json()["status"] == "next_step"
        step_id = "s2"
    return step_form(target, step_id, confirmed_goal=confirmation), earlier


@pytest.mark.parametrize("case", LIFECYCLE_CASES)
async def test_fake_mode_enforces_the_same_lifecycle(
    case: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    if case == "expired":  # every record expires at once
        monkeypatch.setattr(
            app_module, "TranscriptionService", partial(TranscriptionService, ttl_s=-1.0)
        )
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        form, earlier = await _invalid_confirmation(client, case)
        chats = calls(port, "chat")

        first = await client.post("/v1/step", data=form)
        retry = await client.post("/v1/step", data=form)

        assert first.status_code == retry.status_code == 409
        assert first.json() == retry.json() == {"error": "transcription_invalid"}
        assert calls(port, "chat") == chats
        if earlier is not None:  # the step that claimed the record replays unchanged
            original = json.loads(form["request"]) | {"step_id": "s1"}
            again = await client.post("/v1/step", data={"request": json.dumps(original)})
            assert again.content == earlier.content
            assert calls(port, "chat") == chats


@pytest.mark.parametrize(
    "case", ["unknown_id", "another_session", "expired", "cancelled", "claimed", "mismatched_text"]
)
async def test_transcription_invalid_has_one_fixed_body(
    case: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    if case == "expired":
        monkeypatch.setattr(
            app_module, "TranscriptionService", partial(TranscriptionService, ttl_s=-1.0)
        )
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        if case == "unknown_id":
            session_id = await new_session(client)
            form = step_form(session_id, confirmed_goal=goal("t-unknown-0042"))
        else:
            lifecycle = "claimed_under_another_step_id" if case == "claimed" else case
            form, _ = await _invalid_confirmation(client, lifecycle)

        response = await client.post("/v1/step", data=form)

    assert response.status_code == 409
    assert response.json() == {"error": "transcription_invalid"}
    sent = json.loads(form["request"])["confirmed_goal"]
    assert sent["transcription_id"] not in response.text
    assert sent["text"] not in response.text
    assert "make the" not in response.text


# --- request validation ---------------------------------------------------------


async def test_a_step_with_an_audio_part_is_rejected_before_any_sarvam_call() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post("/v1/step", data=step_form(session_id), files=audio())
    assert response.status_code == 422
    body = response.json()
    assert body["error"] == "validation"
    assert [item["loc"] for item in body["detail"]] == [["body", "audio"]]
    assert port.calls == []


async def test_transcribe_requires_audio() -> None:
    port = FakeSarvam(chat_replies=[], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post("/v1/transcribe", data=transcribe_form(session_id))
    assert response.status_code == 422
    assert ["body", "audio"] in [item["loc"] for item in response.json()["detail"]]
    assert port.calls == []


async def test_transcribe_refuses_a_screen_field() -> None:
    port = FakeSarvam(chat_replies=[], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post(
            "/v1/transcribe", data=transcribe_form(session_id, screen=screen()), files=audio()
        )
    assert response.status_code == 422
    assert response.json()["error"] == "validation"
    assert "Display" not in response.text
    assert port.calls == []


@pytest.mark.parametrize(
    "confirmation",
    [{"text": TRANSCRIPT}, {"transcription_id": "", "text": TRANSCRIPT}],
    ids=["missing", "empty"],
)
async def test_a_confirmation_missing_its_transcription_id_gets_422(
    confirmation: dict[str, str],
) -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        await transcribe(client, session_id)
        response = await client.post(
            "/v1/step", data=step_form(session_id, confirmed_goal=confirmation)
        )
    assert response.status_code == 422
    assert response.json()["error"] == "validation"
    assert TRANSCRIPT not in response.text
    assert calls(port, "chat") == 0


@pytest.mark.parametrize("step_id", ["", "x" * 65], ids=["blank", "oversized"])
async def test_a_blank_or_oversized_step_id_gets_422(step_id: str) -> None:
    port = FakeSarvam(chat_replies=[reply()])
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post("/v1/step", data=step_form(session_id, step_id))
    assert response.status_code == 422
    assert port.calls == []


async def test_a_session_with_goal_text_gets_422() -> None:
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        response = await client.post(
            "/v1/sessions", json={"language": "en-IN", "goal_text": "bigger text"}
        )
    assert response.status_code == 422
    assert response.json()["error"] == "validation"
    assert "bigger text" not in response.text


async def test_unsupported_language_gets_422() -> None:
    port = FakeSarvam(chat_replies=[], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        transcription = await client.post(
            "/v1/transcribe", data=transcribe_form(session_id, language="fr-FR"), files=audio()
        )
        session = await client.post("/v1/sessions", json={"language": "fr-FR"})
    assert transcription.status_code == 422
    assert session.status_code == 422
    assert port.calls == []


# --- moved from test_app.py: spoken goals now go to /v1/transcribe ---------------


async def test_a_transcription_returns_the_transcript_and_the_step_does_not() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        heard = await transcribe(client, session_id)
        step = await client.post("/v1/step", data=step_form(session_id, confirmed_goal=goal()))
    assert heard.status_code == 200
    assert heard.json()["transcript"] == TRANSCRIPT
    assert step.status_code == 200
    assert step.json()["status"] == "next_step"
    assert step.json()["transcript"] is None


async def test_a_spoken_goal_holding_a_secret_is_not_kept_or_echoed() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript="my OTP is 4 8 1 5")
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await transcribe(client, session_id)
    body = response.json()
    assert response.status_code == 200
    assert body == {
        "status": "withheld",
        "transcription_id": "t1",
        "transcript": None,
        "confirmation_audio_mp3_b64": None,
        "ack_text": None,
        "ack_audio_mp3_b64": None,
        "wait_audio_mp3_b64": None,
    }
    assert "4 8 1 5" not in response.text
    assert calls(port, "chat") == 0


async def test_a_spoken_goal_that_only_mentions_a_code_is_kept_and_echoed() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript="scan a QR code")
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await transcribe(client, session_id)
    body = response.json()
    assert body["status"] == "heard"
    assert body["transcript"] == "scan a QR code"


async def test_audio_at_the_limit_is_accepted() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post(
            "/v1/transcribe",
            data=transcribe_form(session_id),
            files=audio(b"\0" * MAX_AUDIO_BYTES),
        )
    assert response.status_code == 200
    assert response.json()["status"] == "heard"


async def test_oversized_audio_gets_413() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post(
            "/v1/transcribe",
            data=transcribe_form(session_id),
            files=audio(b"\0" * (MAX_AUDIO_BYTES + 1)),
        )
    assert response.status_code == 413
    assert response.json() == {"error": "audio_too_large"}
    assert calls(port, "transcribe") == 0


# --- cancel and refusal ---------------------------------------------------------


@pytest.mark.parametrize("tid", ["", "x" * 65], ids=["empty", "65_characters"])
async def test_a_cancel_with_an_id_outside_1_to_64_characters_gets_422(
    tid: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    stores: list[SessionStore] = []

    def capturing_store() -> SessionStore:
        stores.append(SessionStore())
        return stores[-1]

    monkeypatch.setattr(app_module, "SessionStore", capturing_store)
    async with running(create_app(settings(), port=FakeSarvam(chat_replies=[]))) as client:
        session_id = await new_session(client)
        response = await client.post(
            "/v1/transcribe/cancel", json={"session_id": session_id, "transcription_id": tid}
        )
    assert response.status_code == 422
    assert response.json()["error"] == "validation"
    session = stores[0].get(session_id)
    assert session is not None
    assert session.transcriptions == {}  # no tombstone
    assert session.retired_ids == set()


async def test_cancel_reports_what_happened() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        await transcribe(client, session_id, "t1")
        cancel_t1 = {"session_id": session_id, "transcription_id": "t1"}
        first = await client.post("/v1/transcribe/cancel", json=cancel_t1)
        second = await client.post("/v1/transcribe/cancel", json=cancel_t1)

        await transcribe(client, session_id, "t2")
        await client.post("/v1/step", data=step_form(session_id, "s1", confirmed_goal=goal("t2")))
        planned = await client.post(
            "/v1/transcribe/cancel", json={"session_id": session_id, "transcription_id": "t2"}
        )
        unknown = await client.post(
            "/v1/transcribe/cancel", json={"session_id": "no-such", "transcription_id": "t1"}
        )
        extra = await client.post("/v1/transcribe/cancel", json={**cancel_t1, "x": 1})

    assert first.status_code == second.status_code == 200
    assert first.json() == second.json() == {"status": "cancelled"}
    assert planned.json() == {"status": "already_confirmed"}
    assert unknown.status_code == 404
    assert unknown.json() == {"error": "session_not_found"}
    assert extra.status_code == 422


async def test_a_refused_session_replays_the_same_step_and_refuses_everything_else() -> None:
    port = FakeSarvam(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        assert (await transcribe(client, session_id)).json()["status"] == "heard"
        refusing = step_form(session_id, "s1", confirmed_goal=goal(), screen=screen(BANK))

        refused = await client.post("/v1/step", data=refusing)
        sarvam_calls = list(port.calls)
        again = await client.post("/v1/step", data=refusing)
        other_step = await client.post("/v1/step", data=step_form(session_id, "s2"))
        transcription = await transcribe(client, session_id, "t2")
        cancel = await client.post(
            "/v1/transcribe/cancel", json={"session_id": session_id, "transcription_id": "t1"}
        )
        explain = await client.post(
            "/v1/explain", json={"session_id": session_id, "language": "en-IN", "screen": screen()}
        )

    assert refused.status_code == 200
    assert refused.json()["status"] == "refused"
    assert again.status_code == 200
    assert again.content == refused.content
    for response in (other_step, transcription, cancel, explain):
        assert response.status_code == 404
        assert response.json() == {"error": "session_not_found"}
    assert port.calls == sarvam_calls
    assert calls(port, "chat") == 0


# --- speak-back and the ack line ------------------------------------------------


class TalkingFake(LiveFake):
    """Live fake whose talker answers `ACK`; only the thinker takes the scripted replies."""

    async def chat(
        self,
        messages: list[dict[str, str]],
        json_schema: dict[str, object] | None,
        *,
        model: str | None = None,
    ) -> str:
        if model is not None:
            self.calls.append(("chat", "talker", model))
            return ACK
        return await super().chat(messages, json_schema)


def spoken(text: str) -> str:
    return base64.b64encode(b"ID3fake:" + text.encode()).decode("ascii")


async def test_a_heard_response_carries_the_read_back_ack_and_wait_audio() -> None:
    port = TalkingFake(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        first = await transcribe(client, session_id)
        replay = await transcribe(client, session_id)
        step = await client.post("/v1/step", data=step_form(session_id, confirmed_goal=goal()))

    body = first.json()
    assert body["confirmation_audio_mp3_b64"] == spoken(f"I heard: {TRANSCRIPT}. Is that right?")
    assert body["ack_text"] == ACK
    assert body["ack_audio_mp3_b64"] == spoken(ACK)
    assert body["wait_audio_mp3_b64"] == spoken("One moment.")
    assert replay.json() == body
    assert step.json()["status"] == "next_step"
    talker_calls = [call for call in port.calls if call[:2] == ("chat", "talker")]
    assert talker_calls == [("chat", "talker", "sarvam-105b-conversations")]  # not on replay


async def test_the_persons_words_are_not_kept_in_the_speech_cache() -> None:
    port = TalkingFake(chat_replies=[reply()], transcript=TRANSCRIPT)
    async with running(create_app(settings(), port=port)) as client:
        await app_prewarmed(client)
        session_id = await new_session(client)
        await transcribe(client, session_id)
        before = calls(port, "speak")
        await transcribe(client, session_id)

    # The read-back and the ack are synthesised again; "One moment." is prewarmed.
    assert calls(port, "speak") - before == 2


async def test_fake_mode_sends_the_fixed_ack_and_no_audio() -> None:
    async with running(create_app(settings())) as client:
        session_id = await new_session(client)
        body = (await transcribe(client, session_id)).json()

    assert body["status"] == "heard"
    assert body["ack_text"] == "Okay. I'm looking at your screen."
    assert body["confirmation_audio_mp3_b64"] is None
    assert body["ack_audio_mp3_b64"] is None
    assert body["wait_audio_mp3_b64"] is None
