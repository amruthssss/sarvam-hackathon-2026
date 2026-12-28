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
from collections.abc import Callable
from dataclasses import dataclass, field
from typing import TYPE_CHECKING

from nativeguide.domain.models import Language, StepResponse
from nativeguide.domain.state import SessionState

if TYPE_CHECKING:
    from nativeguide.services.transcriptions import PendingTranscription


class SessionNotFound(Exception):
    """The session is unknown, has expired or was closed."""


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
    responses: dict[str, StepResponse] = field(default_factory=dict)
    transcriptions: "dict[str, PendingTranscription]" = field(default_factory=dict)
    """By transcription id, in insertion order; at most MAX_TRANSCRIPTIONS records."""
    retired_ids: set[str] = field(default_factory=set)
    """Ids of evicted records, never usable again in this session."""
    closed: bool = False
    """Set by a refusal: only a replay of a stored step_id is still answered."""
    lock: asyncio.Lock = field(default_factory=asyncio.Lock, repr=False, compare=False)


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
