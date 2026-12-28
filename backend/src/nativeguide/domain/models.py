"""Domain models. Field names follow shared/contract/step-api.md."""

import unicodedata
from enum import StrEnum
from typing import Literal, Self

from pydantic import BaseModel, ConfigDict, Field, computed_field, field_validator, model_validator

Bounds = tuple[int, int, int, int]
"""Screen pixels as (left, top, right, bottom)."""

Delivery = Literal["spoken", "text_only"]
"""How a response reaches the user: with audio to play, or as text only."""


def delivery_of(audio_mp3_b64: str | None) -> Delivery:
    """Spoken exactly when there is audio: the one place this rule lives."""
    return "text_only" if audio_mp3_b64 is None else "spoken"


def _check_ordered(bounds: Bounds) -> Bounds:
    left, top, right, bottom = bounds
    if left >= right or top >= bottom:
        raise ValueError("bounds need left < right and top < bottom")
    return bounds


class _Model(BaseModel):
    model_config = ConfigDict(frozen=True)


class Language(StrEnum):
    KN = "kn-IN"
    HI = "hi-IN"
    EN = "en-IN"
    BN = "bn-IN"
    GU = "gu-IN"
    ML = "ml-IN"
    MR = "mr-IN"
    OD = "od-IN"
    PA = "pa-IN"
    TA = "ta-IN"
    TE = "te-IN"

    @property
    def tested(self) -> bool:
        return self in (Language.KN, Language.HI, Language.EN)


class UiElement(_Model):
    id: str
    role: str
    label: str = Field(max_length=300)
    state: str | None = None
    bounds: Bounds
    clickable: bool

    @field_validator("label", "state")
    @classmethod
    def _one_line(cls, value: str | None) -> str | None:
        """One line in NFC, so labels compare equal however the phone composed them."""
        return None if value is None else unicodedata.normalize("NFC", " ".join(value.split()))

    @field_validator("bounds")
    @classmethod
    def _bounds_ordered(cls, value: Bounds) -> Bounds:
        return _check_ordered(value)


class ScreenSnapshot(_Model):
    package: str
    title: str | None = None
    has_focused_password: bool = False
    focused_password_bounds: Bounds | None = None
    elements: list[UiElement] = Field(max_length=60)

    @field_validator("focused_password_bounds")
    @classmethod
    def _bounds_ordered(cls, value: Bounds | None) -> Bounds | None:
        return None if value is None else _check_ordered(value)

    @model_validator(mode="after")
    def _password_focus_has_bounds(self) -> Self:
        if self.has_focused_password and self.focused_password_bounds is None:
            raise ValueError("has_focused_password needs focused_password_bounds")
        return self

    def element(self, id: str) -> UiElement | None:
        return next((e for e in self.elements if e.id == id), None)

    def labels(self) -> set[str]:
        return {e.label for e in self.elements}


class StepResult(StrEnum):
    done = "done"
    not_done = "not_done"
    skipped = "skipped"


class LastStep(_Model):
    id: str
    result: StepResult


class DoneWhenKind(StrEnum):
    text_visible = "text_visible"
    element_gone = "element_gone"
    screen_changed = "screen_changed"
    toggle_state = "toggle_state"


class DoneWhen(_Model):
    kind: DoneWhenKind
    value: str


class StepStatus(StrEnum):
    next_step = "next_step"
    task_done = "task_done"
    need_user = "need_user"
    user_input = "user_input"
    cannot_see = "cannot_see"
    refused = "refused"


class PlannerDecision(_Model):
    status: Literal["next_step", "task_done", "need_user", "cannot_see"]
    element_id: str
    action: Literal["tap", "type", "scroll", "go_back", "none"]
    instruction: str
    done_when: DoneWhen


MAX_ID_CHARS = 64
"""`step_id` and `transcription_id` are 1-64 characters; the phone sends UUIDs."""

MAX_CONFIRMED_GOAL_CHARS = 2000


class ConfirmedGoal(_Model):
    """The transcript the user confirmed on the phone, sent back with its transcription id."""

    transcription_id: str = Field(min_length=1, max_length=MAX_ID_CHARS)
    text: str = Field(min_length=1, max_length=MAX_CONFIRMED_GOAL_CHARS)


class StepRequest(_Model):
    session_id: str
    language: Language
    screen: ScreenSnapshot
    last_step: LastStep | None = None
    step_id: str = Field(min_length=1, max_length=MAX_ID_CHARS)
    confirmed_goal: ConfirmedGoal | None = None


class TranscribeStatus(StrEnum):
    heard = "heard"
    not_heard = "not_heard"
    withheld = "withheld"
    failed = "failed"


class TranscribeRequest(_Model):
    """Stage 1 of a voice turn: audio only. Unknown fields, such as a screen, are refused."""

    model_config = ConfigDict(extra="forbid")

    session_id: str
    transcription_id: str = Field(min_length=1, max_length=MAX_ID_CHARS)
    language: Language


class TranscribeResponse(_Model):
    status: TranscribeStatus
    transcription_id: str
    transcript: str | None = None
    """Set only for `heard`."""


class CancelStatus(StrEnum):
    """The answer to POST /v1/transcribe/cancel (re-exported by api.schemas)."""

    cancelled = "cancelled"
    already_confirmed = "already_confirmed"
    already_closed = "already_closed"


class StepResponse(_Model):
    status: StepStatus
    step_id: str
    element_id: str | None = None
    bounds: Bounds | None = None
    instruction: str
    done_when: DoneWhen | None = None
    audio_mp3_b64: str | None = None
    transcript: str | None = None

    @computed_field  # type: ignore[prop-decorator]
    @property
    def delivery(self) -> Delivery:
        """Derived from `audio_mp3_b64`, so it can never disagree with it."""
        return delivery_of(self.audio_mp3_b64)
