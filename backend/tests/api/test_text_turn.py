"""POST /v1/text-turn: a typed request in place of a recorded one (spec 14.2)."""

import json
import logging
import time

import httpx
import pytest

from api.test_two_stage import (
    ACK,
    TOKEN,
    TalkingFake,
    _isolated,
    calls,
    goal,
    new_session,
    reply,
    running,
    spoken,
    step_form,
    transcribe,
)
from nativeguide.api.app import create_app
from nativeguide.config import Settings

__all__ = ["_isolated"]  # the autouse fixture, shared with the speech tests

TYPED = "make the letters bigger please"
KEY = "typed-user-key-not-real"


def settings(**changes: object) -> Settings:
    values: dict[str, object] = {"demo_token": TOKEN, **changes}
    return Settings(_env_file=None, **values)  # type: ignore[arg-type]


def fake() -> TalkingFake:
    return TalkingFake(chat_replies=[reply()], transcript="heard by speech")


def body(session_id: str, text: object = TYPED, tid: str = "t1") -> dict[str, object]:
    return {"session_id": session_id, "transcription_id": tid, "language": "en-IN", "text": text}


async def typed(
    client: httpx.AsyncClient, session_id: str, text: object = TYPED, tid: str = "t1"
) -> httpx.Response:
    return await client.post("/v1/text-turn", json=body(session_id, text, tid))


async def test_text_turn_goal_heard_creates_confirmable_record() -> None:
    port = fake()
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await typed(client, session_id, "  make   the letters\nbigger please ")
        step = await client.post("/v1/step", data=step_form(session_id, confirmed_goal=goal()))

    assert response.status_code == 200
    assert response.json() == {
        "status": "heard",
        "transcription_id": "t1",
        "transcript": TYPED,
        "confirmation_audio_mp3_b64": None,
        "ack_text": ACK,
        "ack_audio_mp3_b64": spoken(ACK),
        "wait_audio_mp3_b64": spoken("One moment."),
    }
    assert step.json()["status"] == "next_step"
    assert calls(port, "transcribe") == 0


async def test_text_turn_confirmation_audio_is_null() -> None:
    port = fake()
    async with running(create_app(settings(), port=port)) as client:
        await client._transport.app.state.prewarm  # type: ignore[attr-defined]
        session_id = await new_session(client)
        before = calls(port, "speak")
        first = await typed(client, session_id)
        replay = await typed(client, session_id, "something else entirely")

    assert first.json()["confirmation_audio_mp3_b64"] is None
    assert replay.json() == first.json()  # the id keeps its first answer, as for speech
    assert calls(port, "speak") - before == 2  # the ack each time; no read-back
    talker_calls = [call for call in port.calls if call[:2] == ("chat", "talker")]
    assert len(talker_calls) == 1


async def test_text_turn_with_otp_digits_withheld() -> None:
    port = fake()
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await typed(client, session_id, "my OTP is 4815")
        confirm = await client.post(
            "/v1/step", data=step_form(session_id, confirmed_goal=goal(text="my OTP is 4815"))
        )

    assert response.status_code == 200
    assert response.json()["status"] == "withheld"
    assert response.json()["transcript"] is None
    assert response.json()["ack_text"] is None
    assert "4815" not in response.text
    assert confirm.status_code == 409
    assert calls(port, "chat") == 0
    assert calls(port, "speak") == 0


async def test_text_turn_answer_turn_uses_answer_filter() -> None:
    # Digits alone pass the goal filter and fail the answer filter.
    async with running(create_app(settings(), port=fake())) as client:
        session_id = await new_session(client)
        as_goal = await typed(client, session_id, "call 98765", "t1")
        await client.post(
            "/v1/step",
            data=step_form(session_id, confirmed_goal=goal(text="call 98765")),
        )
        as_answer = await typed(client, session_id, "call 98765", "t2")

    assert as_goal.json()["status"] == "heard"
    assert as_answer.json()["status"] == "withheld"
    assert as_answer.json()["transcript"] is None


@pytest.mark.parametrize(
    "text",
    ["", "   \n\t ", "\u200b\u200b", "SECRETWORD" + "a" * 491, "SECRETWORD\ud800", 7, None],
    ids=["empty", "blank", "invisible", "501", "surrogate", "number", "null"],
)
async def test_text_turn_too_long_422_without_echo(text: object) -> None:
    port = fake()
    async with running(create_app(settings(), port=port)) as client:
        session_id = await new_session(client)
        response = await client.post(
            "/v1/text-turn",
            content=json.dumps(body(session_id, text)).encode("ascii"),
            headers={"Content-Type": "application/json"},
        )
    assert response.status_code == 422
    assert response.json()["error"] == "validation"
    assert "SECRETWORD" not in response.text
    assert port.calls == []


async def test_text_turn_accepts_500_characters_after_trimming_and_nfc() -> None:
    text = "  " + "a" * 499 + "e\u0301" + "  "  # 500 once composed
    async with running(create_app(settings(), port=fake())) as client:
        session_id = await new_session(client)
        response = await typed(client, session_id, text)
    assert response.status_code == 200
    assert response.json()["transcript"] == "a" * 499 + "\u00e9"


async def test_text_turn_refuses_unknown_fields() -> None:
    async with running(create_app(settings(), port=fake())) as client:
        session_id = await new_session(client)
        response = await client.post(
            "/v1/text-turn", json={**body(session_id), "screen": {"package": "x"}}
        )
    assert response.status_code == 422
    assert TYPED not in response.text


async def test_text_turn_shares_the_ids_and_replaces_the_live_record() -> None:
    async with running(create_app(settings(), port=fake())) as client:
        session_id = await new_session(client)
        await transcribe(client, session_id, "t1")
        await typed(client, session_id, TYPED, "t2")
        replaced = await client.post(
            "/v1/step", data=step_form(session_id, "s1", confirmed_goal=goal("t1", TYPED))
        )
        claimed = await client.post(
            "/v1/step", data=step_form(session_id, "s2", confirmed_goal=goal("t2"))
        )
        reused = await typed(client, session_id, TYPED, "t2")
        unknown = await typed(client, "no-such-session")

    assert replaced.status_code == 409
    assert claimed.json()["status"] == "next_step"
    assert reused.status_code == 409
    assert reused.json() == {"error": "transcription_invalid"}
    assert unknown.status_code == 404


async def test_text_turn_needs_the_demo_token_and_is_rate_limited() -> None:
    async with running(create_app(settings(rate_per_minute=2), port=fake())) as client:
        session_id = await new_session(client)
        unauthorised = await client.post(
            "/v1/text-turn", json=body(session_id), headers={"X-Demo-Token": "wrong"}
        )
        limited = await typed(client, session_id)

    assert unauthorised.status_code == 401
    assert limited.status_code == 429


async def test_text_turn_needs_key_in_user_mode() -> None:
    port = fake()
    async with running(create_app(settings(key_mode="user"), port=port)) as client:
        session_id = await new_session(client)
        missing = await typed(client, session_id)
        assert port.calls == []
        given = await client.post(
            "/v1/text-turn", json=body(session_id), headers={"X-Sarvam-Key": KEY}
        )

    assert missing.status_code == 401
    assert missing.json() == {"error": "key_required"}
    assert given.status_code == 200
    assert given.json()["status"] == "heard"


@pytest.mark.parametrize("text", [TYPED, "my password is zebra4815"], ids=["heard", "withheld"])
async def test_text_turn_never_logs_text(text: str, caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.DEBUG)
    async with running(create_app(settings(log_level="DEBUG"), port=fake())) as client:
        session_id = await new_session(client)
        await typed(client, session_id, text)
        await typed(client, session_id, "x" * 600, "t2")

    assert "text_turn status=" in caplog.text
    for part in ("letters", "zebra", "4815", "xxxxx"):
        assert part not in caplog.text


# --- size, control characters and replay across routes (review fixes) ---------------


@pytest.mark.parametrize(("pairs", "status"), [(500_000, 413), (50_000, 422)])
async def test_text_turn_huge_text_rejected_before_normalising(pairs: int, status: int) -> None:
    # NFC is quadratic on runs of mixed combining marks: about 1 MB would take minutes. Over the
    # 256 KiB body cap the request is refused unread (413); under it, about 200 KB here, the raw
    # length cap refuses it before NFC (422).
    huge = "a" + "\u0301\u0316" * pairs
    async with running(create_app(settings(), port=fake())) as client:
        session_id = await new_session(client)
        start = time.perf_counter()
        response = await typed(client, session_id, huge)

    assert time.perf_counter() - start < 1
    assert response.status_code == status


async def test_text_turn_raw_cap_without_echo() -> None:
    async with running(create_app(settings(), port=fake())) as client:
        session_id = await new_session(client)
        over = await typed(client, session_id, "SECRETWORD" + " " * 1991)  # 2,001 raw
        at = await typed(client, session_id, "word" + " " * 1996)  # 2,000 raw, 4 trimmed

    assert over.status_code == 422
    assert over.json()["detail"][0]["type"] == "string_too_long"
    assert "SECRETWORD" not in over.text
    assert at.status_code == 200
    assert at.json()["transcript"] == "word"


@pytest.mark.parametrize(
    "text", ["O\x00TP is 123456", "pass\u202eword is zebra", "O\x07\u2066TP is 123456"]
)
async def test_text_turn_control_chars_cannot_dodge_secret_filter(text: str) -> None:
    async with running(create_app(settings(), port=fake())) as client:
        session_id = await new_session(client)
        response = await typed(client, session_id, text)

    assert response.json()["status"] == "withheld"


async def test_text_turn_drops_control_and_bidi_characters() -> None:
    async with running(create_app(settings(), port=fake())) as client:
        session_id = await new_session(client)
        response = await typed(client, session_id, "open \x00 the\u202e \u2069map e\x01\u0301")

    assert response.json()["transcript"] == "open the map \u00e9"


async def test_replay_across_routes_keeps_record_read_back() -> None:
    async with running(create_app(settings(), port=fake())) as client:
        session_id = await new_session(client)
        await typed(client, session_id, TYPED, "t1")
        typed_as_speech = await transcribe(client, session_id, "t1")
        spoken_first = await transcribe(client, session_id, "t2")
        speech_as_typed = await typed(client, session_id, TYPED, "t2")

    assert typed_as_speech.json()["confirmation_audio_mp3_b64"] is None
    assert spoken_first.json()["confirmation_audio_mp3_b64"] is not None
    assert speech_as_typed.json() == spoken_first.json()
