"""In-memory guidance sessions, one per user task, expiring after a period of idleness.

Sessions hold the goal, the history, the pending transcriptions and the cached responses by
step_id, so a retried step can be replayed. Session contents are never logged.

A `refused` step closes its session: everything but its stored responses is erased, and only
`get_for_replay` (used by StepService.handle alone) still finds it, so the refusing step_id
can be replayed. Nothing renews a closed session, so it expires `ttl_s` after closing.
"""

import asyncio
import secrets
import time
from collections.abc import Callable, Iterable
from dataclasses import dataclass, field
from typing import TYPE_CHECKING

from nativeguide.domain.models import Language, StepResponse
from nativeguide.domain.navigation import Visit, mark_dead_end
from nativeguide.domain.state import SessionState

if TYPE_CHECKING:
    from nativeguide.services.transcriptions import PendingTranscription


class SessionNotFound(Exception):
    """The session is unknown, has expired or was closed."""


@dataclass(frozen=True)
class GivenStep:
    """What one next_step added to its session, so that a step the phone never showed can be
    taken back (ruling X6)."""

    step_id: str
    text: str
    """Its history entry."""
    labels: frozenset[str]
    """The labels it added to `given_labels`; not those an earlier step had already given."""
    visit: bool = False
    """It added a visit, the last in `visits`."""
    marked: int | None = None
    """The index of the visit its go_back marked as a dead end."""


@dataclass
class Session:
    id: str
    language: Language
    last_seen: float
    goal: str | None = None
    state: SessionState = SessionState.IDLE
    awaiting_answer: bool = False
    """True only while the last response was the planner's own question."""
    history: list[str] = field(default_factory=list)
    planned_steps: int = 0
    """next_step responses planned for the current goal; StepService caps them."""
    given_labels: set[str] = field(default_factory=set)
    """⟦Labels⟧ quoted in the steps given, which a task_done recap may quote again."""
    last_given: GivenStep | None = None
    """The most recent next_step; StepService takes it back if the phone re-plans it unshown."""
    visits: list[Visit] = field(default_factory=list)
    """The next_steps of this task (B4), for the verifier and the planner; cleared with the
    goal, never logged or stored anywhere else."""
    responses: dict[str, StepResponse] = field(default_factory=dict)
    transcriptions: "dict[str, PendingTranscription]" = field(default_factory=dict)
    """By transcription id, in insertion order; at most MAX_TRANSCRIPTIONS records."""
    retired_ids: set[str] = field(default_factory=set)
    """Ids of evicted records, never usable again in this session."""
    closed: bool = False
    """Set by a refusal: only a replay of a stored step_id is still answered."""
    lock: asyncio.Lock = field(default_factory=asyncio.Lock, repr=False, compare=False)

    def drop_goal(self) -> None:
        """Forget the goal and its history, so the next confirmed words are a new goal."""
        self.goal = None
        self.history = []
        self.given_labels = set()
        self.last_given = None
        self.visits = []

    def give_step(
        self, step_id: str, text: str, labels: Iterable[str], visit: Visit | None = None
    ) -> None:
        """Record a next_step: its text in the history, its labels, one more planned step and
        its visit. A go_back visit first marks the visit that led here as a dead end, if one
        did (navigation.mark_dead_end).
        """
        added = frozenset(labels) - self.given_labels
        self.history.append(text)
        self.given_labels |= added
        self.planned_steps += 1
        marked = None
        if visit is not None:
            if visit.action == "go_back":
                marked = mark_dead_end(self.visits)
                visit.goal_not_there = marked is not None
            visit.step_id = step_id
            self.visits.append(visit)
        self.last_given = GivenStep(
            step_id=step_id, text=text, labels=added, visit=visit is not None, marked=marked
        )

    def take_back(self, step: GivenStep) -> None:
        """Undo `give_step` for `step`, the last step given: its history entry, the labels it
        added and its count, never below 0. StepService checks that it is the last entry.
        """
        self.history.pop()
        self.given_labels -= step.labels
        self.planned_steps = max(0, self.planned_steps - 1)
        self.last_given = None
        if step.visit:
            self.visits.pop()
        if step.marked is not None:
            self.visits[step.marked].dead_end = False


class SessionStore:
    def __init__(self, clock: Callable[[], float] = time.monotonic, ttl_s: float = 1800) -> None:
        self._clock = clock
        self._ttl_s = ttl_s
        self._sessions: dict[str, Session] = {}

    def create(self, language: Language) -> Session:
        session = Session(id=secrets.token_urlsafe(16), language=language, last_seen=self._clock())
        self._sessions[session.id] = session
        return session

    def get(self, session_id: str) -> Session | None:
        """The open session, renewed; None if it is unknown, expired or closed."""
        session = self._unexpired(session_id)
        if session is None or session.closed:
            return None
        session.last_seen = self._clock()
        return session

    def get_for_replay(self, session_id: str) -> Session | None:
        """Like `get`, but a closed session is returned too (not renewed), for replay only."""
        session = self._unexpired(session_id)
        if session is not None and not session.closed:
            session.last_seen = self._clock()
        return session

    def close(self, session_id: str) -> None:
        """Close the session at a refusal: its replay window of `ttl_s` starts now.

        The goal, history and transcriptions are erased; the stored responses stay for replay.
        """
        session = self._sessions.get(session_id)
        if session is None:
            return
        session.closed = True
        session.last_seen = self._clock()
        session.goal = None
        session.awaiting_answer = False
        session.history = []
        session.given_labels = set()
        session.last_given = None
        session.visits = []
        session.transcriptions = {}
        session.retired_ids = set()

    def purge_expired(self) -> int:
        now = self._clock()
        expired = [sid for sid, s in self._sessions.items() if self._is_expired(s, now)]
        for sid in expired:
            del self._sessions[sid]
        return len(expired)

    def _unexpired(self, session_id: str) -> Session | None:
        """The session, or None if unknown; an expired one is removed and None returned."""
        session = self._sessions.get(session_id)
        if session is None:
            return None
        if self._is_expired(session, self._clock()):
            del self._sessions[session_id]
            return None
        return session

    def _is_expired(self, session: Session, now: float) -> bool:
        return now - session.last_seen > self._ttl_s
