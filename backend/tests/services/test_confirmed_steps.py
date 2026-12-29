"""Stage 2 of the voice turn: a step plans only from a validated confirmation, claimed once."""

import asyncio
import logging

import pytest

from conftest import (
    BANK,
    HEARD,
    QUESTION,
    SHORT_CIRCUIT_SCREENS,
    ConfirmedTurn,
    Rig,
    SeedGoal,
    SpyPort,
    plan_reply,
    settings_screen,
)
from nativeguide.domain.models import (
    CancelStatus,
    Language,
    LastStep,
    ScreenSnapshot,
    StepResult,
    StepStatus,
)
from nativeguide.domain.phrases import ENGLISH, PhraseKey
from nativeguide.sarvam.port import SarvamError
from nativeguide.services import steps as steps_module
from nativeguide.services.sessions import SessionNotFound
from nativeguide.services.transcriptions import (
    PENDING_TTL_S,
    PendingState,
    TranscriptionNotValid,
)

NEED_USER = ENGLISH[PhraseKey.NEED_USER]
EMPTY = settings_screen(elements=[])
REFUSING = settings_screen(package=BANK)


async def settle() -> None:
    """Let every runnable task run until it blocks."""
    for _ in range(20):
        await asyncio.sleep(0)


def no_record_confirming(rig: Rig) -> bool:
    return all(r.state is not PendingState.CONFIRMING for r in rig.session.transcriptions.values())


# --- a valid confirmation -------------------------------------------------------


async def test_a_valid_confirmation_plans_exactly_once() -> None:
    rig = Rig()
    await rig.transcribe("t1")

    response = await rig.confirm("t1", step_id="s1")

    assert rig.port.count("chat") == 1
    assert response.status is StepStatus.next_step
    assert response.element_id == "e1"
    assert response.transcript is None
    record = rig.record("t1")
    assert record.state is PendingState.COMPLETED
    assert record.consumed_by == "s1"
    assert record.transcript is None
    assert rig.session.goal == HEARD
    assert HEARD in rig.port.messages[0][-1]["content"]


async def test_a_confirmation_from_the_shared_fixture_is_planned(
    confirmed_turn: ConfirmedTurn,
) -> None:
    rig = Rig()
    goal = await confirmed_turn(rig.store, rig.session, "open settings", "t9", clock=rig.clock)

    response = await rig.steps.handle(rig.step("s1", goal))

    assert response.status is StepStatus.next_step
    assert rig.session.goal == "open settings"
    assert rig.record("t9").state is PendingState.COMPLETED


async def test_a_heard_transcript_is_never_planned_without_a_confirmation() -> None:
    rig = Rig()
    await rig.transcribe("t1")

    response = await rig.steps.handle(rig.step("s1"))

    assert response.status is StepStatus.need_user
    assert response.instruction == NEED_USER
    assert rig.port.count("chat") == 0
    assert rig.record("t1").state is PendingState.OPEN
    assert rig.session.goal is None


# --- invalid confirmations ------------------------------------------------------


async def test_an_unknown_transcription_id_is_rejected(caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.DEBUG)
    rig = Rig()
    await rig.transcribe("t1")

    with pytest.raises(TranscriptionNotValid):
        await rig.confirm("t-unknown")

    assert rig.port.count("chat") == 0
    assert rig.record("t1").state is PendingState.OPEN
    assert "s1" not in rig.session.responses
    assert any(r.getMessage() == "transcription_invalid" for r in caplog.records)
    assert "t-unknown" not in caplog.text


async def test_a_transcription_id_from_another_session_is_rejected() -> None:
    rig = Rig()
    session_a = rig.session
    session_b = rig.new_session()
    await rig.transcribe("t1", session=session_a)

    with pytest.raises(TranscriptionNotValid):
        await rig.confirm("t1", session=session_b)

    assert rig.record("t1", session=session_a).state is PendingState.OPEN
    assert session_b.transcriptions == {}
    assert rig.port.count("chat") == 0


async def test_an_expired_transcription_cannot_be_planned() -> None:
    rig = Rig()
    await rig.transcribe("t1")
    rig.clock.now += PENDING_TTL_S + 1

    with pytest.raises(TranscriptionNotValid):
        await rig.confirm("t1", step_id="s1")
    assert rig.record("t1").state is PendingState.EXPIRED
    assert rig.record("t1").transcript is None

    await rig.transcribe("t2")
    await rig.confirm("t2", step_id="s2", screen=EMPTY)
    assert rig.record("t2").state is PendingState.HELD
    rig.clock.now += PENDING_TTL_S + 1
    with pytest.raises(TranscriptionNotValid):
        await rig.confirm("t2", step_id="s3")
    assert rig.record("t2").state is PendingState.EXPIRED
    assert rig.port.count("chat") == 0


async def test_a_transcription_is_still_usable_exactly_at_its_expiry() -> None:
    rig = Rig()
    await rig.transcribe("t1")
    rig.clock.now += PENDING_TTL_S

    response = await rig.confirm("t1")

    assert response.status is StepStatus.next_step


async def test_a_cancelled_transcription_cannot_be_planned() -> None:
    rig = Rig()
    await rig.transcribe("t1")
    await rig.cancel("t1")

    with pytest.raises(TranscriptionNotValid):
        await rig.confirm("t1")

    assert rig.record("t1").state is PendingState.CANCELLED
    assert rig.port.count("chat") == 0


async def test_a_replaced_transcription_cannot_be_planned() -> None:
    rig = Rig()
    await rig.transcribe("t1")
    await rig.transcribe("t2")

    with pytest.raises(TranscriptionNotValid):
        await rig.confirm("t1")

    assert rig.record("t1").state is PendingState.REPLACED
    assert rig.record("t2").state is PendingState.OPEN
    assert rig.port.count("chat") == 0


async def test_confirmed_text_must_match_the_stored_transcript() -> None:
    rig = Rig(SpyPort(transcript="Cafe\u0301 menu open"))
    await rig.transcribe("t1")

    with pytest.raises(TranscriptionNotValid):
        await rig.confirm("t1", step_id="s1", text="Cafe menu open")
    assert rig.record("t1").state is PendingState.OPEN
    assert rig.port.count("chat") == 0

    response = await rig.confirm("t1", step_id="s2", text="  Caf\u00e9   menu\nopen ")
    assert response.status is StepStatus.next_step
    assert rig.record("t1").state is PendingState.COMPLETED


async def test_a_goal_turn_confirmed_after_a_goal_exists_is_rejected(seed_goal: SeedGoal) -> None:
    rig = Rig()
    await rig.transcribe("t1")
    assert rig.record("t1").purpose == "goal"
    seed_goal(rig.session, "Open an app")  # as if an earlier claim had set it

    with pytest.raises(TranscriptionNotValid):
        await rig.confirm("t1")

    assert rig.record("t1").state is PendingState.OPEN
    assert rig.session.goal == "Open an app"
    assert rig.port.count("chat") == 0


# --- replay and reuse -----------------------------------------------------------


async def test_the_same_step_id_replays_the_original_result() -> None:
    rig = Rig()
    await rig.transcribe("t1")
    first = await rig.confirm("t1", step_id="s1")
    calls = list(rig.port.calls)

    again = await rig.confirm("t1", step_id="s1")

    assert again == first
    assert rig.port.calls == calls


@pytest.mark.parametrize("state", ["COMPLETED", "FAILED"])
async def test_a_different_step_id_cannot_reuse_the_transcription(state: str) -> None:
    rig = Rig()
    if state == "FAILED":
        rig.port.chat_error = SarvamError("chat failed")
    await rig.transcribe("t1")
    await rig.confirm("t1", step_id="s1")
    assert rig.record("t1").state is PendingState(state)
    chats = rig.port.count("chat")

    with pytest.raises(TranscriptionNotValid):
        await rig.confirm("t1", step_id="s2")

    assert rig.port.count("chat") == chats
    assert rig.record("t1").state is PendingState(state)


async def test_a_retry_after_a_lost_response_does_not_plan_again() -> None:
    rig = Rig()
    await rig.transcribe("t1")
    request = rig.step("s1", rig.confirmation("t1"))
    first = await rig.steps.handle(request)  # the phone never receives this one
    chats = rig.port.count("chat")

    retry = await rig.steps.handle(request)

    assert retry == first
    assert rig.port.count("chat") == chats == 1


# --- concurrency ----------------------------------------------------------------


@pytest.mark.parametrize("same_step_id", [True, False], ids=["same_step_id", "other_step_id"])
async def test_concurrent_confirmations_plan_once(
    same_step_id: bool, monkeypatch: pytest.MonkeyPatch
) -> None:
    rig = Rig()
    await rig.transcribe("t1")
    checks: list[str] = []
    original = steps_module.check_confirmation

    def spy(*args: object, **kwargs: object) -> object:
        checks.append(str(args[2]))
        return original(*args, **kwargs)  # type: ignore[arg-type]

    monkeypatch.setattr(steps_module, "check_confirmation", spy)
    rig.port.chat_gate = asyncio.Event()
    second_id = "s1" if same_step_id else "s2"

    first = asyncio.create_task(rig.confirm("t1", step_id="s1"))
    await rig.port.chat_entered.wait()
    second = asyncio.create_task(rig.confirm("t1", step_id=second_id))
    await settle()

    # (c) the second request waits for the lock before it validates anything.
    assert checks == ["s1"]
    assert not second.done()

    rig.port.chat_gate.set()
    results = await asyncio.gather(first, second, return_exceptions=True)

    assert rig.port.count("chat") == 1
    if same_step_id:  # (a) the duplicate replays the stored result
        assert results[0] == results[1]
        assert checks == ["s1"]
    else:  # (b) a different step_id cannot reuse the claimed record
        assert isinstance(results[1], TranscriptionNotValid)
        assert checks == ["s1", "s2"]
    assert rig.record("t1").state is PendingState.COMPLETED
    assert rig.record("t1").consumed_by == "s1"


# --- planning failures ----------------------------------------------------------


@pytest.mark.parametrize(
    ("failure", "attempts", "reason"),
    [
        ("rejected", 2, "rejected"),
        ("sarvam", 2, "sarvam"),
        ("budget", 1, "timeout"),
        ("unexpected", 1, "error"),
    ],
)
async def test_a_planner_failure_after_confirmation_is_stored_and_replayed(
    failure: str, attempts: int, reason: str, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    port = SpyPort(chat_replies=["bad", "{not json"] if failure == "rejected" else None)
    options: dict[str, object] = {}
    if failure == "sarvam":
        port.chat_error = SarvamError("chat failed")
    elif failure == "budget":
        port.chat_gate = asyncio.Event()  # never set: the planner never answers
        options["step_budget_s"] = 0.2
    elif failure == "unexpected":
        port.chat_error = RuntimeError("unexpected")
    rig = Rig(port, **options)
    await rig.transcribe("t1")

    response = await rig.confirm("t1", step_id="s1")

    assert rig.record("t1").state is PendingState.FAILED
    assert response.status is StepStatus.need_user
    assert response.instruction == NEED_USER
    assert rig.port.count("chat") == attempts
    assert await rig.confirm("t1", step_id="s1") == response
    with pytest.raises(TranscriptionNotValid):
        await rig.confirm("t1", step_id="s2")
    assert rig.port.count("chat") == attempts
    assert rig.session.goal == HEARD
    assert no_record_confirming(rig)
    assert any(r.getMessage() == f"confirmation_failed reason={reason}" for r in caplog.records)
    assert HEARD not in caplog.text


async def test_a_retry_after_a_server_timeout_does_not_plan_again() -> None:
    port = SpyPort()
    port.chat_gate = asyncio.Event()
    rig = Rig(port, step_budget_s=0.2)
    await rig.transcribe("t1")

    first = await rig.confirm("t1", step_id="s1")
    chats = rig.port.count("chat")
    port.chat_gate.set()  # the planner would answer now, but it is never asked again
    retry = await rig.confirm("t1", step_id="s1")

    assert rig.record("t1").state is PendingState.FAILED
    assert first.status is StepStatus.need_user
    assert retry == first
    assert rig.port.count("chat") == chats == 1


async def test_a_cancelled_request_task_leaves_no_record_confirming(
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.DEBUG)
    rig = Rig()
    rig.port.chat_gate = asyncio.Event()
    await rig.transcribe("t1")
    task = asyncio.create_task(rig.confirm("t1", step_id="s1"))
    await rig.port.chat_entered.wait()

    task.cancel()
    with pytest.raises(asyncio.CancelledError):
        await task

    assert rig.record("t1").state is PendingState.FAILED
    assert not rig.session.lock.locked()
    stored = rig.session.responses["s1"]
    assert stored.status is StepStatus.need_user
    assert stored.instruction == NEED_USER
    assert await rig.confirm("t1", step_id="s1") == stored
    assert rig.port.count("chat") == 1
    assert any(r.getMessage() == "confirmation_failed reason=cancelled" for r in caplog.records)


async def test_cancel_racing_confirmation_is_deterministic() -> None:
    # (a) The cancel takes the lock first.
    rig = Rig()
    await rig.transcribe("t1")
    cancelled, confirmed = await asyncio.gather(
        rig.cancel("t1"), rig.confirm("t1"), return_exceptions=True
    )
    assert cancelled is CancelStatus.cancelled
    assert isinstance(confirmed, TranscriptionNotValid)
    assert rig.port.count("chat") == 0

    # (b) The confirmation takes the lock first, with the planner blocked.
    rig = Rig()
    rig.port.chat_gate = asyncio.Event()
    await rig.transcribe("t1")
    confirming = asyncio.create_task(rig.confirm("t1"))
    await rig.port.chat_entered.wait()
    cancelling = asyncio.create_task(rig.cancel("t1"))
    await settle()
    assert not cancelling.done()
    assert rig.record("t1").state is PendingState.CONFIRMING

    rig.port.chat_gate.set()
    response = await confirming

    assert await cancelling is CancelStatus.already_confirmed
    assert response.status is StepStatus.next_step
    assert rig.record("t1").state is PendingState.COMPLETED


# --- short-circuits and refusal -------------------------------------------------


@pytest.mark.parametrize("status", ["user_input", "cannot_see"])
async def test_a_short_circuit_holds_the_confirmation_and_renews_its_expiry(status: str) -> None:
    rig = Rig()
    await rig.transcribe("t1")
    rig.clock.now = 10.0

    first = await rig.confirm("t1", step_id="s1", screen=SHORT_CIRCUIT_SCREENS[status])

    assert first.status is StepStatus(status)
    record = rig.record("t1")
    assert record.state is PendingState.HELD
    assert record.expires_at == 10.0 + PENDING_TTL_S
    assert record.transcript == HEARD
    assert record.consumed_by is None

    rig.clock.now = 90.0
    await rig.confirm("t1", step_id="s2", screen=SHORT_CIRCUIT_SCREENS[status])
    assert record.state is PendingState.HELD
    assert record.expires_at == 90.0 + PENDING_TTL_S
    assert rig.port.count("chat") == 0
    assert rig.session.goal is None

    rig.clock.now = 170.0  # past the first expiry, inside the renewed one
    response = await rig.confirm("t1", step_id="s3")
    assert response.status is StepStatus.next_step
    assert record.state is PendingState.COMPLETED
    assert rig.port.count("chat") == 1


async def test_refused_closes_the_session_and_the_confirmation(
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.DEBUG)
    rig = Rig()
    await rig.transcribe("t1")
    record = rig.record("t1")

    refused = await rig.confirm("t1", step_id="s1", screen=REFUSING)

    assert refused.status is StepStatus.refused
    assert record.state is PendingState.CANCELLED
    assert record.transcript is None
    session = rig.session
    assert session.closed
    assert session.goal is None
    assert session.history == []
    assert session.transcriptions == {}
    assert session.retired_ids == set()
    assert rig.port.count("chat") == 0
    assert any(r.getMessage() == "session_closed reason=refused" for r in caplog.records)
    with pytest.raises(SessionNotFound):
        await rig.steps.handle(rig.step("s2"))
    assert await rig.confirm("t1", step_id="s1", screen=REFUSING) == refused


async def test_requests_queued_behind_a_refusal_get_session_not_found() -> None:
    rig = Rig()
    await rig.transcribe("t1")
    rig.port.speak_gate = asyncio.Event()
    refusing = asyncio.create_task(rig.confirm("t1", step_id="r1", screen=REFUSING))
    await rig.port.speak_entered.wait()
    assert not rig.session.closed

    queued = [
        asyncio.create_task(rig.steps.handle(rig.step("s2"))),
        asyncio.create_task(rig.transcribe("t2")),
        asyncio.create_task(rig.cancel("t1")),
        asyncio.create_task(rig.steps.explain(rig.session.id, Language.EN, settings_screen())),
    ]
    await settle()
    assert not any(task.done() for task in queued)  # all four passed lookup

    rig.port.speak_gate.set()
    refused = await refusing
    results = await asyncio.gather(*queued, return_exceptions=True)

    assert refused.status is StepStatus.refused
    assert all(isinstance(result, SessionNotFound) for result in results)
    assert rig.port.count("chat") == 0
    assert rig.port.count("transcribe") == 1
    assert await rig.steps.handle(rig.step("r1", rig.confirmation("t1"), REFUSING)) == refused


async def test_the_replay_window_starts_when_the_refusal_closes_the_session() -> None:
    rig = Rig()
    session = rig.session
    await rig.transcribe("t1")
    rig.port.chat_gate = asyncio.Event()
    request_a = asyncio.create_task(rig.confirm("t1", step_id="a1"))
    await rig.port.chat_entered.wait()

    rig.clock.now = 0.0
    refusal = rig.step("b1", screen=REFUSING)
    request_b = asyncio.create_task(rig.steps.handle(refusal))
    await settle()
    assert session.last_seen == 0.0  # B's lookup renewed it
    assert not request_b.done()

    rig.clock.now = 60.0
    rig.port.chat_gate.set()
    await request_a
    refused = await request_b

    assert refused.status is StepStatus.refused
    assert session.closed
    assert session.last_seen == 60.0

    rig.clock.now = 1830.0  # over 1800 s after B's lookup, under 1800 s after closing
    assert await rig.steps.handle(refusal) == refused
    assert session.last_seen == 60.0

    rig.clock.now = 1860.0  # exactly 1800 s after closing
    assert await rig.steps.handle(refusal) == refused
    assert session.last_seen == 60.0

    rig.clock.now = 1860.5
    with pytest.raises(SessionNotFound):
        await rig.steps.handle(refusal)
    assert rig.store.get_for_replay(session.id) is None
    assert rig.store.purge_expired() == 0  # already gone


# --- secrets, answers and later steps -------------------------------------------


async def test_the_confirmed_text_is_checked_for_secrets_again(
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.DEBUG)
    secret = "my OTP is 1234"
    rig = Rig()
    await rig.transcribe("t1")
    rig.record("t1").transcript = secret  # as if the stage-1 filter had missed it

    response = await rig.confirm("t1", text=secret)

    assert response.status is StepStatus.need_user
    assert response.instruction == ENGLISH[PhraseKey.GOAL_WITHHELD]
    assert rig.record("t1").state is PendingState.CANCELLED
    assert rig.record("t1").transcript is None
    assert rig.session.goal is None
    assert rig.port.count("chat") == 0
    assert secret not in response.model_dump_json()
    assert secret not in caplog.text


@pytest.mark.parametrize("question_open", [True, False])
async def test_a_confirmed_answer_is_added_only_when_a_question_was_open(
    question_open: bool, seed_goal: SeedGoal
) -> None:
    rig = Rig(SpyPort(chat_replies=[QUESTION] if question_open else []))
    seed_goal(rig.session, "Open an app")  # an earlier claim set it
    if question_open:
        await rig.steps.handle(rig.step("s0"))
        assert rig.session.awaiting_answer
    await rig.transcribe("t1", text="the settings app")
    assert rig.record("t1").question_open is question_open

    response = await rig.confirm("t1", step_id="s1", text="the settings app")

    assert response.status is StepStatus.next_step
    assert rig.record("t1").state is PendingState.COMPLETED
    prompt = rig.port.messages[-1][-1]["content"]
    if question_open:
        assert rig.session.goal == "Open an app | User's answer: the settings app"
        assert "User's answer: the settings app" in prompt
    else:
        assert rig.session.goal == "Open an app"
        assert "the settings app" not in prompt


async def test_later_steps_plan_from_the_claimed_goal() -> None:
    rig = Rig()
    await rig.transcribe("t1")
    await rig.confirm("t1", step_id="s1")
    assert rig.record("t1").state is PendingState.COMPLETED

    done = LastStep(id="s1", result=StepResult.done)
    response = await rig.steps.handle(rig.step("s2", last_step=done))

    assert response.status is StepStatus.next_step
    assert rig.port.count("chat") == 2
    assert HEARD in rig.port.messages[1][-1]["content"]


async def test_an_expired_session_invalidates_its_pending_transcription() -> None:
    rig = Rig()
    await rig.transcribe("t1")
    rig.clock.now = 1801.0

    with pytest.raises(SessionNotFound):
        await rig.confirm("t1")
    with pytest.raises(SessionNotFound):
        await rig.cancel("t1")
    assert rig.port.count("chat") == 0


# --- the demo planning hook (fake mode only) --------------------------------------


async def test_demo_planner_reply_still_passes_the_guards() -> None:
    planned: list[str] = []

    def absent_target(screen: ScreenSnapshot, history: list[str]) -> str:
        planned.append(screen.package)
        return plan_reply(element_id="e9", instruction="Tap the highlighted item.")

    rig = Rig(demo_planner=absent_target)
    await rig.transcribe("t1")

    response = await rig.confirm("t1", step_id="s1")

    assert response.status is StepStatus.need_user
    assert response.instruction == NEED_USER
    assert response.element_id is None
    assert response.bounds is None
    assert planned == ["com.android.settings"] * steps_module.PLANNER_ATTEMPTS
    assert rig.port.count("chat") == 0  # the hook stands in for the planner call
    assert rig.record("t1").state is PendingState.FAILED
