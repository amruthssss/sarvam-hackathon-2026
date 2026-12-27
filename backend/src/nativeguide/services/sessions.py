"""In-memory guidance sessions, one per user task, expiring after a period of idleness.

Sessions hold the goal, the history and the cached responses by step_id, so a retried
step can be replayed. Session contents are never logged.
"""

import asyncio
import secrets
import time
from collections.abc import Callable
from dataclasses import dataclass, field

from nativeguide.domain.models import Language, StepResponse
from nativeguide.domain.state import SessionState


@dataclass
class Session:
    id: str
    language: Language
    goal: str | None
    last_seen: float
    state: SessionState = SessionState.IDLE
    awaiting_answer: bool = False
    """True only while the last response was the planner's own question."""
    history: list[str] = field(default_factory=list)
    responses: dict[str, StepResponse] = field(default_factory=dict)
    lock: asyncio.Lock = field(default_factory=asyncio.Lock, repr=False, compare=False)


class SessionStore:
    def __init__(self, clock: Callable[[], float] = time.monotonic, ttl_s: float = 1800) -> None:
        self._clock = clock
        self._ttl_s = ttl_s
        self._sessions: dict[str, Session] = {}

    def create(self, language: Language, goal: str | None) -> Session:
        session = Session(
            id=secrets.token_urlsafe(16),
            language=language,
            goal=goal,
            last_seen=self._clock(),
        )
        self._sessions[session.id] = session
        return session

    def get(self, session_id: str) -> Session | None:
        session = self._sessions.get(session_id)
        if session is None:
            return None
        now = self._clock()
        if self._is_expired(session, now):
            del self._sessions[session_id]
            return None
        session.last_seen = now
        return session

    def purge_expired(self) -> int:
        now = self._clock()
        expired = [sid for sid, s in self._sessions.items() if self._is_expired(s, now)]
        for sid in expired:
            del self._sessions[sid]
        return len(expired)

    def _is_expired(self, session: Session, now: float) -> bool:
        return now - session.last_seen > self._ttl_s
