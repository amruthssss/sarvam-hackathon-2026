import pytest

from nativeguide.domain.state import Event, IllegalTransition, SessionState, transition

S = SessionState
E = Event

TABLE: list[tuple[SessionState, Event, SessionState]] = [
    (S.IDLE, E.start_listening, S.LISTENING),
    (S.LISTENING, E.audio_received, S.PLANNING),
    (S.IDLE, E.goal_text, S.PLANNING),
    (S.PLANNING, E.plan_ready, S.SPEAKING),
    (S.SPEAKING, E.speech_done, S.WAITING),
    (S.WAITING, E.user_acted, S.VERIFYING),
    (S.VERIFYING, E.verified_done, S.PLANNING),
    (S.VERIFYING, E.verified_not_done, S.PLANNING),
    (S.PLANNING, E.task_complete, S.DONE),
    (S.PLANNING, E.need_help, S.NEED_USER),
    (S.NEED_USER, E.goal_text, S.PLANNING),
]


@pytest.mark.parametrize(("state", "event", "expected"), TABLE)
def test_defined_transition(state: SessionState, event: Event, expected: SessionState) -> None:
    assert transition(state, event) is expected


@pytest.mark.parametrize("state", list(SessionState))
def test_stop_from_any_state_returns_to_idle(state: SessionState) -> None:
    assert transition(state, E.stop) is S.IDLE


@pytest.mark.parametrize(
    ("state", "event"),
    [
        (S.WAITING, E.plan_ready),
        (S.DONE, E.plan_ready),
        (S.IDLE, E.plan_ready),
        (S.IDLE, E.user_acted),
        (S.SPEAKING, E.goal_text),
        (S.DONE, E.audio_received),
        (S.NEED_USER, E.speech_done),
    ],
)
def test_undefined_pair_raises(state: SessionState, event: Event) -> None:
    with pytest.raises(IllegalTransition, match=f"{state.value}.*{event.value}"):
        transition(state, event)
