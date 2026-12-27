"""Session state machine: a pure transition function over a fixed table."""

from enum import StrEnum


class SessionState(StrEnum):
    IDLE = "IDLE"
    LISTENING = "LISTENING"
    PLANNING = "PLANNING"
    SPEAKING = "SPEAKING"
    WAITING = "WAITING"
    VERIFYING = "VERIFYING"
    DONE = "DONE"
    NEED_USER = "NEED_USER"


class Event(StrEnum):
    start_listening = "start_listening"
    audio_received = "audio_received"
    goal_text = "goal_text"
    plan_ready = "plan_ready"
    speech_done = "speech_done"
    user_acted = "user_acted"
    verified_done = "verified_done"
    verified_not_done = "verified_not_done"
    task_complete = "task_complete"
    need_help = "need_help"
    stop = "stop"


class IllegalTransition(Exception):
    """Raised when an event has no defined transition from the current state."""


_TABLE: dict[tuple[SessionState, Event], SessionState] = {
    (SessionState.IDLE, Event.start_listening): SessionState.LISTENING,
    (SessionState.LISTENING, Event.audio_received): SessionState.PLANNING,
    (SessionState.IDLE, Event.goal_text): SessionState.PLANNING,
    (SessionState.PLANNING, Event.plan_ready): SessionState.SPEAKING,
    (SessionState.SPEAKING, Event.speech_done): SessionState.WAITING,
    (SessionState.WAITING, Event.user_acted): SessionState.VERIFYING,
    (SessionState.VERIFYING, Event.verified_done): SessionState.PLANNING,
    (SessionState.VERIFYING, Event.verified_not_done): SessionState.PLANNING,
    (SessionState.PLANNING, Event.task_complete): SessionState.DONE,
    (SessionState.PLANNING, Event.need_help): SessionState.NEED_USER,
    (SessionState.NEED_USER, Event.goal_text): SessionState.PLANNING,
    **{(state, Event.stop): SessionState.IDLE for state in SessionState},
}


def transition(state: SessionState, event: Event) -> SessionState:
    """Return the next state, or raise IllegalTransition if the pair is not in the table."""
    try:
        return _TABLE[(state, event)]
    except KeyError:
        raise IllegalTransition(f"no transition from {state.value} on {event.value}") from None
