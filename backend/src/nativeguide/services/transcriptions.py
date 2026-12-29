"""Stage 1 of a turn: speech recognition, or typed words, into a short-lived pending record.

The service recognises with a `Transcriber` and may hand a heard result to a `Voice`, which adds
the spoken lines. It never plans, and no step is produced here. A heard transcript waits in the
session as an OPEN record until the user confirms it on the phone; StepService then validates and
claims it under the session lock (stage 2).

Every record function runs under `session.lock`, with no await between a check and the
change it guards. Log records carry event keys and numbers only, never ids or text.
"""

import asyncio
import logging
import time
import unicodedata
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from enum import StrEnum
from typing import Literal, Protocol

from nativeguide.domain.guards import goal_reveals_secret, may_reveal_secret
from nativeguide.domain.models import (
    CancelStatus,
    ConfirmedGoal,
    Language,
    TextTurnRequest,
    TranscribeRequest,
    TranscribeResponse,
    TranscribeStatus,
)
from nativeguide.services.sessions import Session, SessionNotFound, SessionStore

_log = logging.getLogger(__name__)

_BIDI_CONTROLS = frozenset(map(chr, (*range(0x202A, 0x202F), *range(0x2066, 0x206A))))

PENDING_TTL_S = 90.0
"""An OPEN or HELD record can be confirmed for this long after it was returned or renewed."""
TRANSCRIBE_BUDGET_S = 28.0
"""Recognition gets at most this long; then the result is `failed`."""
RESPONSE_BUDGET_S = 6.0
"""Spoken lines are dropped rather than delaying the response past this."""
MAX_TRANSCRIPTIONS = 64
"""Records kept per session; the oldest terminal one is evicted to make room."""
MAX_TRANSCRIPTION_IDS = 256
"""Distinct transcription ids a session accepts over its life: records plus retired ids."""


class Transcriber(Protocol):
    async def transcribe(self, audio_wav: bytes, language: Language, keyterms: list[str]) -> str:
        """Speech to text."""
        ...


class Voice(Protocol):
    async def dress(
        self,
        response: TranscribeResponse,
        language: Language,
        budget_s: float,
        *,
        read_back: bool = True,
    ) -> TranscribeResponse:
        """`response` with whatever spoken lines were ready within `budget_s`.

        `read_back=False` leaves out "I heard: …": typed words are already on screen.
        """
        ...


class PendingState(StrEnum):
    OPEN = "OPEN"
    HELD = "HELD"
    CONFIRMING = "CONFIRMING"
    COMPLETED = "COMPLETED"
    FAILED = "FAILED"
    CANCELLED = "CANCELLED"
    REPLACED = "REPLACED"
    EXPIRED = "EXPIRED"
    UNUSABLE = "UNUSABLE"


LIVE_STATES = frozenset({PendingState.OPEN, PendingState.HELD, PendingState.CONFIRMING})
CONFIRMABLE_STATES = frozenset({PendingState.OPEN, PendingState.HELD})
CLAIMED_STATES = frozenset({PendingState.CONFIRMING, PendingState.COMPLETED, PendingState.FAILED})
_REPLAYABLE_STATES = frozenset({PendingState.OPEN, PendingState.HELD, PendingState.UNUSABLE})


@dataclass
class PendingTranscription:
    id: str
    state: PendingState
    status: TranscribeStatus | None
    """What /v1/transcribe answered; None for a tombstone (a cancel that came first)."""
    transcript: str | None
    """Kept only while the record is OPEN or HELD."""
    purpose: Literal["goal", "answer"]
    question_open: bool
    """For an answer turn: whether the planner's question was open when it was recorded."""
    expires_at: float
    consumed_by: str | None = None
    """The step_id that claimed the record."""
    ack_text: str | None = None
    """The ack line of a heard record, for a replay; erased with the transcript."""
    read_back: bool = True
    """Whether "I heard: …" is spoken for it: not for typed words, on either route."""


class TranscriptionNotValid(Exception):
    """The transcription id or its record can't be used; always the same 409 body."""


def normalise(text: str) -> str:
    """Whitespace-normalised NFC, the form in which a confirmation is compared."""
    return unicodedata.normalize("NFC", " ".join(text.split()))


def id_state(
    session: Session, transcription_id: str
) -> PendingTranscription | Literal["retired", "over_budget", "new"]:
    """Classify an id before any other check."""
    record = session.transcriptions.get(transcription_id)
    if record is not None:
        return record
    if transcription_id in session.retired_ids:
        return "retired"
    if len(session.transcriptions) + len(session.retired_ids) >= MAX_TRANSCRIPTION_IDS:
        return "over_budget"
    return "new"


def expire_due(session: Session, now: float) -> None:
    """Move every OPEN or HELD record past its expiry to EXPIRED."""
    for record in session.transcriptions.values():
        if record.state in CONFIRMABLE_STATES and now > record.expires_at:
            close(record, PendingState.EXPIRED)


def check_confirmation(
    session: Session, goal: ConfirmedGoal, step_id: str, now: float
) -> PendingTranscription:
    """The record `goal` confirms, if it may be claimed by `step_id`.

    Raises TranscriptionNotValid otherwise, leaving the state unchanged, except that an OPEN
    or HELD record past its expiry becomes EXPIRED first.
    """
    found = id_state(session, goal.transcription_id)
    if not isinstance(found, PendingTranscription):
        raise TranscriptionNotValid
    if found.state in CONFIRMABLE_STATES and now > found.expires_at:
        close(found, PendingState.EXPIRED)
    if found.state not in CONFIRMABLE_STATES or found.transcript is None:
        # CONFIRMING, COMPLETED or FAILED here was claimed by another step_id: the same one
        # is answered by replay before validation.
        raise TranscriptionNotValid
    if normalise(goal.text) != normalise(found.transcript):
        raise TranscriptionNotValid
    if found.purpose == "goal" and session.goal is not None:
        raise TranscriptionNotValid
    return found


def hold(record: PendingTranscription, now: float) -> None:
    """A short-circuit kept the confirmation usable for the retry, renewed from `now`."""
    record.state = PendingState.HELD
    record.expires_at = now + PENDING_TTL_S


def claim(record: PendingTranscription, step_id: str) -> None:
    """Bind the record to `step_id` for its one planning run; its text lives on elsewhere."""
    record.state = PendingState.CONFIRMING
    record.consumed_by = step_id
    record.transcript = None
    record.ack_text = None


def finish(record: PendingTranscription, completed: bool) -> None:
    close(record, PendingState.COMPLETED if completed else PendingState.FAILED)


def close(record: PendingTranscription, state: PendingState) -> None:
    """Move the record to a terminal `state` and erase its transcript."""
    record.state = state
    record.transcript = None
    record.ack_text = None


def insert(session: Session, record: PendingTranscription) -> None:
    """The only way a record enters the session. A full map first evicts its oldest terminal
    record, whose id is retired for the session's life. At most one record is live, so one
    can always be evicted.
    """
    if len(session.transcriptions) >= MAX_TRANSCRIPTIONS:
        oldest = next(
            rid for rid, held in session.transcriptions.items() if held.state not in LIVE_STATES
        )
        del session.transcriptions[oldest]
        session.retired_ids.add(oldest)
    session.transcriptions[record.id] = record


class TranscriptionService:
    def __init__(
        self,
        transcriber: Transcriber,
        sessions: SessionStore,
        clock: Callable[[], float] = time.monotonic,
        ttl_s: float = PENDING_TTL_S,
        budget_s: float = TRANSCRIBE_BUDGET_S,
        voice: Voice | None = None,
        response_budget_s: float = RESPONSE_BUDGET_S,
    ) -> None:
        """Build with `TimedPort(raw_port)` so each recognition call is logged with its time."""
        self._transcriber = transcriber
        self._sessions = sessions
        self._clock = clock
        self._ttl_s = ttl_s
        self._budget_s = budget_s
        self._voice = voice
        self._response_budget_s = response_budget_s

    async def transcribe(self, req: TranscribeRequest, audio_wav: bytes) -> TranscribeResponse:
        """Transcribe once into a new pending record; the same id replays its first answer."""

        async def recognise() -> str | None:
            return await self._recognise(audio_wav, req.language)

        return await self._accept(req, recognise, event="transcribed", read_back=True)

    async def text_turn(self, req: TextTurnRequest) -> TranscribeResponse:
        """Typed words in place of a recording: the same record, filters and ids."""

        async def typed() -> str | None:
            return _typed_words(req.text)

        return await self._accept(req, typed, event="text_turn", read_back=False)

    async def _accept(
        self,
        req: TranscribeRequest,
        hear: Callable[[], Awaitable[str | None]],
        *,
        event: str,
        read_back: bool,
    ) -> TranscribeResponse:
        """What both kinds of turn share: the record for the words `hear` returns, then the
        spoken lines of a `heard` answer. Those are made outside the session lock, so they
        never hold up a cancel. A replay speaks them again, with the ack text the record kept:
        no audio is kept here.
        """
        started = self._clock()
        response, record = await self._record(req, hear, event, read_back)
        if self._voice is None or response.status is not TranscribeStatus.heard:
            return response
        left = self._response_budget_s - (self._clock() - started)
        dressed = await self._voice.dress(response, req.language, left, read_back=record.read_back)
        if record.state in CONFIRMABLE_STATES:  # not cancelled or replaced meanwhile
            record.ack_text = dressed.ack_text
        return dressed

    async def _record(
        self,
        req: TranscribeRequest,
        hear: Callable[[], Awaitable[str | None]],
        event: str,
        read_back: bool,
    ) -> tuple[TranscribeResponse, PendingTranscription]:
        session = self._session(req.session_id)
        async with session.lock:
            if session.closed:  # closed by a refusal this request waited behind
                raise SessionNotFound("session not found")
            expire_due(session, self._clock())
            found = id_state(session, req.transcription_id)
            if isinstance(found, PendingTranscription):
                if found.state in _REPLAYABLE_STATES and found.status is not None:
                    return _response(found, found.status), found
                _log.warning("transcription_invalid")
                raise TranscriptionNotValid
            if found != "new":
                _log.warning("transcription_invalid")
                raise TranscriptionNotValid
            for live in session.transcriptions.values():
                if live.state in CONFIRMABLE_STATES:
                    close(live, PendingState.REPLACED)
            purpose: Literal["goal", "answer"] = "goal" if session.goal is None else "answer"
            heard = await hear()
            status = _status(heard, purpose)
            usable = status is TranscribeStatus.heard
            record = PendingTranscription(
                id=req.transcription_id,
                state=PendingState.OPEN if usable else PendingState.UNUSABLE,
                status=status,
                transcript=heard if usable else None,
                purpose=purpose,
                question_open=purpose == "answer" and session.awaiting_answer,
                expires_at=self._clock() + self._ttl_s,
                read_back=read_back,
            )
            insert(session, record)
            _log.info("%s status=%s", event, status.value)
            return _response(record, status), record

    async def cancel(self, session_id: str, transcription_id: str) -> CancelStatus:
        """Close a pending record, or say why it can't be; an unseen id becomes a tombstone."""
        session = self._session(session_id)
        async with session.lock:
            if session.closed:
                raise SessionNotFound("session not found")
            now = self._clock()
            expire_due(session, now)
            result = self._cancel(session, transcription_id, now)
        _log.info("transcription_cancel result=%s", result.value)
        return result

    def _cancel(self, session: Session, transcription_id: str, now: float) -> CancelStatus:
        found = id_state(session, transcription_id)
        if found == "retired":
            return CancelStatus.already_closed
        if found == "over_budget":  # no new id can be used in this session any more
            return CancelStatus.cancelled
        if found == "new":
            tombstone = PendingTranscription(
                id=transcription_id,
                state=PendingState.CANCELLED,
                status=None,
                transcript=None,
                purpose="goal",
                question_open=False,
                expires_at=now,
            )
            insert(session, tombstone)
            return CancelStatus.cancelled
        if found.state in CONFIRMABLE_STATES:
            close(found, PendingState.CANCELLED)
            return CancelStatus.cancelled
        if found.state is PendingState.CANCELLED:
            return CancelStatus.cancelled
        if found.state in CLAIMED_STATES:
            return CancelStatus.already_confirmed
        return CancelStatus.already_closed

    def _session(self, session_id: str) -> Session:
        session = self._sessions.get(session_id)
        if session is None:
            raise SessionNotFound("session not found")
        return session

    async def _recognise(self, audio_wav: bytes, language: Language) -> str | None:
        """Whitespace-normalised text, or None if recognition failed or ran out of time.

        One attempt, with no on-screen hints: no screen is sent before the user confirms.
        """
        try:
            async with asyncio.timeout(self._budget_s):
                heard = await self._transcriber.transcribe(audio_wav, language, [])
        except Exception as error:  # a timeout or any recognition error
            _log.warning(
                "transcription_failed language=%s error=%s", language.value, type(error).__name__
            )
            return None
        return " ".join(heard.split())


def _typed_words(text: str) -> str:
    """Typed text on one line in NFC, without control characters and bidi controls, which
    could split a secret word ("O\x00TP") past the filter.
    """
    kept = "".join(
        char
        for char in " ".join(text.split())
        if unicodedata.category(char) != "Cc" and char not in _BIDI_CONTROLS
    )
    return unicodedata.normalize("NFC", " ".join(kept.split()))


def _status(heard: str | None, purpose: Literal["goal", "answer"]) -> TranscribeStatus:
    if heard is None:
        return TranscribeStatus.failed
    if not heard:
        return TranscribeStatus.not_heard
    if purpose == "goal" and goal_reveals_secret(heard):
        _log.warning("goal_withheld")
        return TranscribeStatus.withheld
    if purpose == "answer" and may_reveal_secret(heard):
        _log.warning("answer_withheld")
        return TranscribeStatus.withheld
    return TranscribeStatus.heard


def _response(record: PendingTranscription, status: TranscribeStatus) -> TranscribeResponse:
    return TranscribeResponse(
        status=status,
        transcription_id=record.id,
        transcript=record.transcript,
        ack_text=record.ack_text,
    )
