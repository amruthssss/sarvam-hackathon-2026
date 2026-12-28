"""Stage 1 of the voice turn: transcription only, into a short-lived pending record."""

import asyncio
import logging

import pytest

from conftest import HEARD, Rig, SeedGoal, SpyPort, settings_screen
from nativeguide.domain.models import CancelStatus, Language, TranscribeRequest, TranscribeStatus
from nativeguide.sarvam.port import SarvamError
from nativeguide.services.sessions import SessionNotFound
from nativeguide.services.transcriptions import (
    MAX_TRANSCRIPTION_IDS,
    MAX_TRANSCRIPTIONS,
    PENDING_TTL_S,
    PendingState,
    TranscriptionNotValid,
    TranscriptionService,
    check_confirmation,
)

# The secret goals of Phase 1 (test_steps.py), in English, Hindi and Kannada.
SECRET_GOALS = [
    ("my OTP is 1234", Language.EN),
    ("the password is sunflower", Language.EN),
    ("मेरा ओटीपी 4 5 6 7 है", Language.HI),
    ("मेरा पासवर्ड abc है", Language.HI),
    ("ನನ್ನ ಪಿನ್ \u0ce7\u0ce8\u0ce9\u0cea", Language.KN),  # Kannada digits
    ("ಓಟಿಪಿ 9 8 7 6", Language.KN),
    ("ओटीपी \u0967\u0968\u0969\u096a", Language.HI),  # Devanagari digits
    ("wifi password ಹೇಳು 12-34", Language.KN),
    ("मेरा code 5678 hai", Language.HI),
    ("O\u200bT\u200bP 1234", Language.EN),
    ("\uff2f\uff34\uff30 1234", Language.EN),  # fullwidth OTP
    ("network key: hunter2", Language.EN),
]


def failed_rig() -> Rig:
    rig = Rig()
    rig.port.transcribe_error = SarvamError("transcribe failed")
    return rig


async def outcome(rig: Rig, status: str) -> TranscribeStatus:
    if status == "not_heard":
        rig.port.transcript = "  "
    elif status == "withheld":
        rig.port.transcript = "my OTP is 1234"
    elif status == "failed":
        rig.port.transcribe_error = SarvamError("transcribe failed")
    return (await rig.transcribe("t1")).status


@pytest.mark.parametrize("status", ["heard", "not_heard", "withheld", "failed"])
async def test_transcription_never_calls_the_planner(status: str) -> None:
    rig = Rig()

    assert await outcome(rig, status) is TranscribeStatus(status)

    assert rig.port.count("chat") == 0
    assert rig.port.count("transcribe") == 1


async def test_a_heard_transcript_creates_one_open_record() -> None:
    rig = Rig(SpyPort(transcript="  make   the text\n bigger "))
    rig.clock.now = 100.0

    response = await rig.transcribe("t1")

    assert response.status is TranscribeStatus.heard
    assert response.transcription_id == "t1"
    assert response.transcript == HEARD
    record = rig.record("t1")
    assert list(rig.session.transcriptions) == ["t1"]
    assert record.state is PendingState.OPEN
    assert record.transcript == HEARD
    assert record.expires_at == 100.0 + PENDING_TTL_S == 190.0
    assert record.purpose == "goal"
    assert record.question_open is False
    assert record.consumed_by is None


async def test_an_empty_transcript_is_not_heard_and_cannot_be_confirmed() -> None:
    rig = Rig(SpyPort(transcript=" \n "))

    response = await rig.transcribe("t1")

    assert response.status is TranscribeStatus.not_heard
    assert response.transcript is None
    record = rig.record("t1")
    assert record.state is PendingState.UNUSABLE
    assert record.transcript is None
    with pytest.raises(TranscriptionNotValid):
        check_confirmation(rig.session, rig.confirmation("t1", "x"), "s1", rig.clock())


async def test_check_confirmation_expires_a_record_past_its_expiry() -> None:
    rig = Rig()
    await rig.transcribe("t1")
    record = rig.record("t1")

    assert check_confirmation(rig.session, rig.confirmation("t1"), "s1", 90.0) is record
    with pytest.raises(TranscriptionNotValid):
        check_confirmation(rig.session, rig.confirmation("t1"), "s1", 90.5)

    assert record.state is PendingState.EXPIRED
    assert record.transcript is None


@pytest.mark.parametrize(("goal", "language"), SECRET_GOALS)
async def test_a_goal_giving_a_secret_is_withheld_never_stored_or_returned(
    goal: str, language: Language, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    rig = Rig(SpyPort(transcript=goal))

    response = await rig.transcribe("t1")

    assert response.status is TranscribeStatus.withheld
    assert response.transcript is None
    record = rig.record("t1")
    assert record.state is PendingState.UNUSABLE
    assert record.transcript is None
    assert goal not in response.model_dump_json()
    assert goal not in caplog.text
    assert all(goal not in str(r.__dict__) for r in caplog.records)
    assert any(r.getMessage() == "goal_withheld" for r in caplog.records)
    assert rig.port.count("chat") == 0
    assert rig.session.goal is None


async def test_an_answer_naming_a_secret_is_withheld(
    caplog: pytest.LogCaptureFixture, seed_goal: SeedGoal
) -> None:
    caplog.set_level(logging.DEBUG)
    rig = Rig(SpyPort(transcript="the code is 4815"))
    seed_goal(rig.session, "Open an app")  # an earlier claim set it
    rig.session.awaiting_answer = True

    response = await rig.transcribe("t1")

    assert response.status is TranscribeStatus.withheld
    assert response.transcript is None
    record = rig.record("t1")
    assert record.purpose == "answer"
    assert record.state is PendingState.UNUSABLE
    assert record.transcript is None
    assert "4815" not in caplog.text
    assert any(r.getMessage() == "answer_withheld" for r in caplog.records)


async def test_an_answer_turn_records_whether_a_question_was_open(seed_goal: SeedGoal) -> None:
    rig = Rig()
    seed_goal(rig.session, "Open an app")
    rig.session.awaiting_answer = True

    await rig.transcribe("t1", text="the settings app")

    record = rig.record("t1")
    assert record.purpose == "answer"
    assert record.question_open is True
    assert rig.session.awaiting_answer is True  # transcription changes no other state


async def test_a_goal_that_only_mentions_a_code_is_heard() -> None:
    rig = Rig(SpyPort(transcript="scan a QR code"))

    response = await rig.transcribe("t1")

    assert response.status is TranscribeStatus.heard
    assert response.transcript == "scan a QR code"


async def test_a_failed_transcription_reports_failed_and_keeps_nothing() -> None:
    rig = failed_rig()

    response = await rig.transcribe("t1")

    assert response.status is TranscribeStatus.failed
    assert response.transcript is None
    assert rig.record("t1").state is PendingState.UNUSABLE
    assert rig.record("t1").transcript is None
    assert rig.port.count("transcribe") == 1


async def test_a_slow_transcription_reports_failed_within_the_budget() -> None:
    rig = Rig()
    rig.port.transcribe_delay_s = 5.0
    service = TranscriptionService(rig.port, rig.store, clock=rig.clock, budget_s=2.0)
    loop = asyncio.get_running_loop()
    start = loop.time()
    response = await service.transcribe(
        TranscribeRequest(session_id=rig.session.id, transcription_id="t1", language=Language.EN),
        b"RIFF",
    )

    assert loop.time() - start < 4
    assert response.status is TranscribeStatus.failed
    assert rig.record("t1").state is PendingState.UNUSABLE


async def test_transcription_sends_no_hints() -> None:
    rig = Rig()

    await rig.transcribe("t1")

    assert rig.port.keyterms == [[]]


@pytest.mark.parametrize("text", [HEARD, "  "], ids=["heard", "not_heard"])
async def test_the_same_transcription_id_replays_without_transcribing_again(text: str) -> None:
    rig = Rig(SpyPort(transcript=text))
    first = await rig.transcribe("t1")
    rig.port.transcript = "something else"

    again = await rig.transcribe("t1")

    assert again == first
    assert rig.port.count("transcribe") == 1


async def _make_held(rig: Rig, tid: str = "t1") -> None:
    await rig.transcribe(tid)
    await rig.steps.handle(
        rig.step(f"hold-{tid}", rig.confirmation(tid), screen=settings_screen(elements=[]))
    )
    assert rig.record(tid).state is PendingState.HELD


@pytest.mark.parametrize("state", ["OPEN", "HELD"])
async def test_a_new_transcription_replaces_the_live_record(state: str) -> None:
    rig = Rig()
    if state == "HELD":
        await _make_held(rig)
    else:
        await rig.transcribe("t1")
    seen: list[PendingState] = []
    rig.port.on_transcribe = lambda: seen.append(rig.record("t1").state)

    await rig.transcribe("t2")

    assert seen == [PendingState.REPLACED]
    assert rig.record("t1").transcript is None
    assert rig.record("t2").state is PendingState.OPEN


@pytest.mark.parametrize("state", ["OPEN", "HELD"])
async def test_cancel_closes_the_live_record(state: str, caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.DEBUG)
    rig = Rig()
    if state == "HELD":
        await _make_held(rig)
    else:
        await rig.transcribe("t1")

    result = await rig.cancel("t1")

    assert result is CancelStatus.cancelled
    assert rig.record("t1").state is PendingState.CANCELLED
    assert rig.record("t1").transcript is None
    assert any(r.getMessage() == "transcription_cancel result=cancelled" for r in caplog.records)
    assert HEARD not in caplog.text
    assert "t1" not in caplog.text


async def test_cancel_before_the_transcription_arrives_refuses_that_id() -> None:
    rig = Rig()

    assert await rig.cancel("t1") is CancelStatus.cancelled
    tombstone = rig.record("t1")
    assert tombstone.state is PendingState.CANCELLED
    assert tombstone.transcript is None

    with pytest.raises(TranscriptionNotValid):
        await rig.transcribe("t1")
    assert rig.port.count("transcribe") == 0


async def test_repeated_cancel_is_harmless() -> None:
    rig = Rig()
    await rig.transcribe("t1")

    assert await rig.cancel("t1") is CancelStatus.cancelled
    assert await rig.cancel("t1") is CancelStatus.cancelled
    assert rig.record("t1").state is PendingState.CANCELLED
    assert list(rig.session.transcriptions) == ["t1"]


async def _reach(rig: Rig, state: str) -> None:
    """Leave record t1 in `state`."""
    if state == "COMPLETED":
        await rig.transcribe("t1")
        await rig.confirm("t1")
    elif state == "FAILED":
        rig.port.chat_error = SarvamError("chat failed")
        await rig.transcribe("t1")
        await rig.confirm("t1")
    elif state == "REPLACED":
        await rig.transcribe("t1")
        await rig.transcribe("t2")
    elif state == "EXPIRED":
        await rig.transcribe("t1")
        rig.clock.now += PENDING_TTL_S + 1
    elif state == "UNUSABLE":
        await rig.transcribe("t1", text="")
    else:  # pragma: no cover
        raise AssertionError(state)


@pytest.mark.parametrize(
    ("state", "expected"),
    [
        ("COMPLETED", CancelStatus.already_confirmed),
        ("FAILED", CancelStatus.already_confirmed),
        ("REPLACED", CancelStatus.already_closed),
        ("EXPIRED", CancelStatus.already_closed),
        ("UNUSABLE", CancelStatus.already_closed),
    ],
)
async def test_cancel_reports_what_it_could_not_undo(state: str, expected: CancelStatus) -> None:
    rig = Rig()
    await _reach(rig, state)

    result = await rig.cancel("t1")

    assert result is expected
    assert rig.record("t1").state is PendingState(state)
    assert await rig.cancel("t1") is expected
    assert rig.record("t1").state is PendingState(state)


@pytest.mark.parametrize(
    "state", ["COMPLETED", "FAILED", "REPLACED", "EXPIRED", "UNUSABLE", "CANCELLED"]
)
async def test_terminal_records_keep_no_transcript(state: str) -> None:
    rig = Rig()
    if state == "CANCELLED":
        await rig.transcribe("t1")
        await rig.cancel("t1")
    else:
        await _reach(rig, state)
    if state == "EXPIRED":
        await rig.cancel("t-other")  # any request under the lock expires the record

    record = rig.record("t1")
    assert record.state is PendingState(state)
    assert record.transcript is None


async def test_records_are_bounded_and_the_live_one_is_kept() -> None:
    rig = Rig()
    for n in range(MAX_TRANSCRIPTIONS + 1):
        await rig.transcribe(f"t{n}")

    transcriptions = rig.session.transcriptions
    assert len(transcriptions) == MAX_TRANSCRIPTIONS == 64
    live = f"t{MAX_TRANSCRIPTIONS}"
    assert transcriptions[live].state is PendingState.OPEN
    assert "t0" not in transcriptions
    assert rig.session.retired_ids == {"t0"}
    assert list(transcriptions)[0] == "t1"


async def test_an_evicted_tombstone_still_refuses_its_id() -> None:
    rig = Rig()
    assert await rig.cancel("t0") is CancelStatus.cancelled
    for n in range(1, MAX_TRANSCRIPTIONS + 1):
        await rig.transcribe(f"t{n}")

    assert "t0" not in rig.session.transcriptions
    assert "t0" in rig.session.retired_ids
    assert len(rig.session.transcriptions) == 64

    transcribes = rig.port.count("transcribe")
    with pytest.raises(TranscriptionNotValid):
        await rig.transcribe("t0")
    assert rig.port.count("transcribe") == transcribes

    with pytest.raises(TranscriptionNotValid):
        await rig.confirm("t0")
    assert rig.port.count("chat") == 0

    assert await rig.cancel("t0") is CancelStatus.already_closed
    assert "t0" not in rig.session.transcriptions


async def test_a_session_accepts_at_most_256_transcription_ids() -> None:
    rig = Rig()
    for n in range(MAX_TRANSCRIPTION_IDS):
        if n % 3 == 1:
            assert await rig.cancel(f"t{n}") is CancelStatus.cancelled
        else:
            await rig.transcribe(f"t{n}")
    session = rig.session
    assert len(session.transcriptions) == 64
    assert len(session.retired_ids) == 192
    live_id = f"t{MAX_TRANSCRIPTION_IDS - 1}"
    live = rig.record(live_id)
    assert live.state is PendingState.OPEN

    transcribes = rig.port.count("transcribe")
    with pytest.raises(TranscriptionNotValid):
        await rig.transcribe("t-257")
    assert rig.port.count("transcribe") == transcribes
    assert rig.record(live_id) is live
    assert live.state is PendingState.OPEN
    assert live.transcript == HEARD

    assert await rig.cancel("t-258") is CancelStatus.cancelled
    assert "t-258" not in session.transcriptions
    assert "t-258" not in session.retired_ids
    assert len(session.transcriptions) + len(session.retired_ids) == 256

    with pytest.raises(TranscriptionNotValid):
        await rig.transcribe("t-258")


async def test_a_closed_session_refuses_transcription_and_cancel() -> None:
    rig = Rig()
    await rig.transcribe("t1")
    rig.store.close(rig.session.id)

    with pytest.raises(SessionNotFound):
        await rig.transcribe("t2")
    with pytest.raises(SessionNotFound):
        await rig.cancel("t1")
    assert rig.port.count("transcribe") == 1


async def test_an_unknown_session_refuses_transcription_and_cancel() -> None:
    rig = Rig()
    other = rig.new_session()
    other.id = "missing"

    with pytest.raises(SessionNotFound):
        await rig.transcribe("t1", session=other)
    with pytest.raises(SessionNotFound):
        await rig.cancel("t1", session=other)
