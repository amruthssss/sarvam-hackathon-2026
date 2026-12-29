"""Shared test fixtures and helpers.

`seed_goal` is test-only setup: production code sets a session goal only inside the claim
of a confirmed transcription (StepService._claim). `confirmed_turn` makes a goal the real
way: it transcribes a scripted text and returns the ConfirmedGoal the phone would send.

`Rig` wires a StepService and a TranscriptionService to one session store, one manual clock
and one `SpyPort`, which counts calls and can block `chat` or `speak` on an asyncio.Event.
"""

import asyncio
import json
import time
from collections.abc import Awaitable, Callable, Iterator

import pytest

from nativeguide.domain.models import (
    ConfirmedGoal,
    Language,
    LastStep,
    ScreenSnapshot,
    StepRequest,
    StepResponse,
    TranscribeRequest,
    TranscribeResponse,
    TranscribeStatus,
    UiElement,
)
from nativeguide.sarvam.fake import FakeSarvam
from nativeguide.services.language import clear_phrase_cache
from nativeguide.services.sessions import Session, SessionStore
from nativeguide.services.speech import SpeechService
from nativeguide.services.steps import StepService
from nativeguide.services.timing import TimedPort
from nativeguide.services.transcriptions import PendingTranscription, TranscriptionService

SeedGoal = Callable[[Session, str | None], None]
ConfirmedTurn = Callable[..., Awaitable[ConfirmedGoal]]

BANK = "com.example.bank"
DENYLIST = frozenset({BANK})
DISPLAY_BOUNDS = (0, 450, 1080, 600)
PASSWORD_BOUNDS = (40, 900, 1040, 1000)
WAV = b"RIFF0000WAVEfmt "
HEARD = "make the text bigger"


class ScriptedTranscriber:
    """A Transcriber that hears `text`; it has no other method."""

    def __init__(self, text: str) -> None:
        self.text = text
        self.calls = 0

    async def transcribe(self, audio_wav: bytes, language: Language, keyterms: list[str]) -> str:
        self.calls += 1
        return self.text


def seed_goal_into(session: Session, goal: str | None) -> None:
    """Test-only: give the session a goal, as Phase 1's typed goal_text did."""
    session.goal = goal


async def confirm_text(
    store: SessionStore,
    session: Session,
    text: str,
    transcription_id: str = "t1",
    clock: Callable[[], float] = time.monotonic,
) -> ConfirmedGoal:
    """Transcribe `text` in `session` and return its confirmation, as the phone's "Yes" would."""
    service = TranscriptionService(ScriptedTranscriber(text), store, clock=clock)
    response = await service.transcribe(
        TranscribeRequest(
            session_id=session.id, transcription_id=transcription_id, language=session.language
        ),
        WAV,
    )
    assert response.status is TranscribeStatus.heard
    assert response.transcript is not None
    return ConfirmedGoal(transcription_id=transcription_id, text=response.transcript)


@pytest.fixture
def seed_goal() -> SeedGoal:
    return seed_goal_into


@pytest.fixture
def confirmed_turn() -> ConfirmedTurn:
    return confirm_text


@pytest.fixture(autouse=True)
def _fresh_phrase_cache() -> Iterator[None]:
    clear_phrase_cache()
    yield
    clear_phrase_cache()


@pytest.fixture(autouse=True)
def _ack_leaves_scripted_replies(monkeypatch: pytest.MonkeyPatch) -> None:
    """The talker's ack on a heard transcription must not eat a FakeSarvam's scripted
    replies: it is recorded as ("ack", model), so "chat" still counts planning and explaining.
    """
    scripted = FakeSarvam.chat

    async def chat(
        self: FakeSarvam,
        messages: list[dict[str, str]],
        json_schema: dict[str, object] | None,
        *,
        model: str | None = None,
    ) -> str:
        if model is not None and messages and "that you are on it" in messages[0]["content"]:
            self.calls.append(("ack", model))
            return "Okay, I am on it."
        return await scripted(self, messages, json_schema, model=model)

    monkeypatch.setattr(FakeSarvam, "chat", chat)


# --- the service rig --------------------------------------------------------------


def plan_reply(
    status: str = "next_step",
    element_id: str = "e1",
    action: str = "tap",
    instruction: str = "Tap ⟦Display⟧.",
) -> str:
    return json.dumps(
        {
            "status": status,
            "element_id": element_id,
            "action": action,
            "instruction": instruction,
            "done_when": {"kind": "screen_changed", "value": ""},
        }
    )


QUESTION = plan_reply(status="need_user", element_id="", action="none", instruction="Which app?")


def settings_screen(**changes: object) -> ScreenSnapshot:
    screen = ScreenSnapshot(
        package="com.android.settings",
        title="Settings",
        elements=[
            UiElement(
                id="e1", role="button", label="Display", bounds=DISPLAY_BOUNDS, clickable=True
            ),
            UiElement(
                id="e2",
                role="button",
                label="Network & internet",
                bounds=(0, 300, 1080, 450),
                clickable=True,
            ),
        ],
    )
    return screen.model_copy(update=changes)


SHORT_CIRCUIT_SCREENS = {
    "refused": settings_screen(package=BANK),
    "user_input": settings_screen(
        has_focused_password=True, focused_password_bounds=PASSWORD_BOUNDS
    ),
    "cannot_see": settings_screen(elements=[]),
}


class ManualClock:
    def __init__(self, now: float = 0.0) -> None:
        self.now = now

    def __call__(self) -> float:
        return self.now


class SpyPort(FakeSarvam):
    """A FakeSarvam that hears `transcript` and plans its scripted chat replies, then
    `default_chat_reply`. It can be blocked or made to fail.

    Every chat call is recorded in `calls` (and its messages in `messages`) as it starts.
    `chat_gate` / `speak_gate`: when set, the call waits for the event. `chat_entered` /
    `speak_entered` are set when a call starts. `chat_error` is raised by every chat call.
    `on_transcribe` runs at the start of each transcription.
    """

    def __init__(
        self,
        chat_replies: list[str] | None = None,
        transcript: str = HEARD,
        default_chat_reply: str | None = None,
    ) -> None:
        super().__init__([])
        self.replies = list(chat_replies or [])
        self.default_reply = plan_reply() if default_chat_reply is None else default_chat_reply
        self.transcript = transcript
        self.keyterms: list[list[str]] = []
        self.messages: list[list[dict[str, str]]] = []
        self.chat_gate: asyncio.Event | None = None
        self.speak_gate: asyncio.Event | None = None
        self.chat_entered = asyncio.Event()
        self.speak_entered = asyncio.Event()
        self.chat_error: BaseException | None = None
        self.transcribe_error: BaseException | None = None
        self.transcribe_delay_s = 0.0
        self.on_transcribe: Callable[[], None] | None = None

    async def transcribe(self, audio_wav: bytes, language: Language, keyterms: list[str]) -> str:
        self.calls.append(("transcribe", language.value, str(len(keyterms))))
        self.keyterms.append(list(keyterms))
        if self.on_transcribe is not None:
            self.on_transcribe()
        if self.transcribe_delay_s:
            await asyncio.sleep(self.transcribe_delay_s)
        if self.transcribe_error is not None:
            raise self.transcribe_error
        return self.transcript

    async def chat(
        self, messages: list[dict[str, str]], json_schema: dict[str, object] | None
    ) -> str:
        self.calls.append(("chat", "no_schema" if json_schema is None else "schema"))
        self.messages.append(messages)
        self.chat_entered.set()
        if self.chat_gate is not None:
            await self.chat_gate.wait()
        if self.chat_error is not None:
            raise self.chat_error
        return self.replies.pop(0) if self.replies else self.default_reply

    async def speak(self, text: str, language: Language) -> bytes:
        self.speak_entered.set()
        if self.speak_gate is not None:
            await self.speak_gate.wait()
        return await super().speak(text, language)

    def count(self, name: str) -> int:
        return sum(1 for call in self.calls if call[0] == name)


class Rig:
    """One store, one clock and one port behind both services."""

    def __init__(self, port: SpyPort | None = None, **step_options: object) -> None:
        self.clock = ManualClock()
        self.store = SessionStore(clock=self.clock, ttl_s=1800)
        self.port = port if port is not None else SpyPort()
        speech = SpeechService(TimedPort(self.port))
        self.steps = StepService(
            self.port,
            self.store,
            speech,
            DENYLIST,
            clock=self.clock,
            **step_options,  # type: ignore[arg-type]
        )
        self.transcriptions = TranscriptionService(self.port, self.store, clock=self.clock)
        self.session = self.store.create(Language.EN)

    def new_session(self) -> Session:
        return self.store.create(Language.EN)

    async def transcribe(
        self, tid: str = "t1", session: Session | None = None, text: str | None = None
    ) -> TranscribeResponse:
        if text is not None:
            self.port.transcript = text
        target = session or self.session
        return await self.transcriptions.transcribe(
            TranscribeRequest(session_id=target.id, transcription_id=tid, language=Language.EN),
            WAV,
        )

    async def cancel(self, tid: str = "t1", session: Session | None = None) -> str:
        return await self.transcriptions.cancel((session or self.session).id, tid)

    def record(self, tid: str = "t1", session: Session | None = None) -> PendingTranscription:
        return (session or self.session).transcriptions[tid]

    @staticmethod
    def confirmation(tid: str = "t1", text: str = HEARD) -> ConfirmedGoal:
        return ConfirmedGoal(transcription_id=tid, text=text)

    def step(
        self,
        step_id: str = "s1",
        confirmed: ConfirmedGoal | None = None,
        screen: ScreenSnapshot | None = None,
        last_step: LastStep | None = None,
        session: Session | None = None,
    ) -> StepRequest:
        return StepRequest(
            session_id=(session or self.session).id,
            language=Language.EN,
            screen=screen or settings_screen(),
            last_step=last_step,
            step_id=step_id,
            confirmed_goal=confirmed,
        )

    async def confirm(
        self,
        tid: str = "t1",
        step_id: str = "s1",
        text: str = HEARD,
        screen: ScreenSnapshot | None = None,
        session: Session | None = None,
    ) -> StepResponse:
        return await self.steps.handle(
            self.step(step_id, self.confirmation(tid, text), screen=screen, session=session)
        )
