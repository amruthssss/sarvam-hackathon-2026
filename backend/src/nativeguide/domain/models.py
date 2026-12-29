"""Domain models. Field names follow shared/contract/step-api.md."""

import unicodedata
from enum import StrEnum
from typing import Annotated, Literal, Self

from pydantic import (
    BaseModel,
    ConfigDict,
    Field,
    ValidationInfo,
    computed_field,
    field_validator,
    model_validator,
)

Bounds = tuple[int, int, int, int]
"""Screen pixels as (left, top, right, bottom)."""

Delivery = Literal["spoken", "text_only"]
"""How a response reaches the user: with audio to play, or as text only."""

StepAction = Literal["tap", "type", "scroll", "go_back"]
"""What a next_step asks the user to do (contract v0.3)."""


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
    more_below: bool = False
    """Contract v0.3: true when a large visible list on screen can still scroll down (the list
    reports scroll-down, or scroll-forward on a clearly vertical list). For code only; never
    shown to the planner (shown to the reasoning thinker, it scrolled on the wrong page)."""
    more_below_bounds: Bounds | None = None
    """Contract v0.3: the bounds of that list, when known."""

    @field_validator("focused_password_bounds", "more_below_bounds")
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
    # A rejected reply's words never reach an error message.
    model_config = ConfigDict(hide_input_in_errors=True)

    status: Literal["next_step", "task_done", "need_user", "cannot_see"]
    element_id: str
    action: Literal["tap", "type", "scroll", "go_back", "none"]
    instruction: str
    done_when: DoneWhen
    text_to_type: str | None = Field(default=None, repr=False)
    """Contract v0.3: the words a type step offers to type for the user. Never logged, and kept
    out of repr. A blank value reads as null; any other value with an action other than "type"
    makes the reply invalid."""

    @field_validator("text_to_type")
    @classmethod
    def _text_only_for_type(cls, value: str | None, info: ValidationInfo) -> str | None:
        if value is None or not value.strip():
            return None
        # An invalid or missing action is reported on its own; this adds no second error.
        if "action" in info.data and info.data["action"] != "type":
            raise ValueError("text_to_type is only for action type")
        return value


MAX_ID_CHARS = 64
"""`step_id` and `transcription_id` are 1-64 characters; the phone sends UUIDs."""
MAX_TYPED_CHARS = 500
MAX_RAW_TYPED_CHARS = 4 * MAX_TYPED_CHARS

MAX_CONFIRMED_GOAL_CHARS = 2000


class ConfirmedGoal(_Model):
    """The transcript the user confirmed on the phone, sent back with its transcription id."""

    transcription_id: str = Field(min_length=1, max_length=MAX_ID_CHARS)
    text: str = Field(min_length=1, max_length=MAX_CONFIRMED_GOAL_CHARS)


MAX_INSTALLED_APPS = 150
"""`installed_apps` holds at most this many names as sent; a longer list gets 422, as
`elements` over 60 does. The phone keeps to it."""
MAX_APP_NAME_CHARS = 40
"""An app name is at most this many characters (code points) once cleaned; longer gets 422."""
MAX_RAW_APP_NAME_CHARS = 4 * MAX_APP_NAME_CHARS
"""An app name as sent, before cleaning: the cap is checked first, as for typed text."""
_APP_NAME_JOINERS = frozenset("\u200c\u200d")
"""Kept: Indic names need them. Every other control or format character is removed."""


def _clean_app_name(name: str) -> str:
    """Whitespace runs (line breaks included) become one space, control and format characters
    go (Pydantic already refuses lone surrogates), the ends are trimmed; NFC comes only after
    the length check, so it stays cheap. The error never quotes the name."""
    kept = []
    for char in name:
        if char.isspace():
            kept.append(" ")
        elif char in _APP_NAME_JOINERS or unicodedata.category(char) not in ("Cc", "Cf"):
            kept.append(char)
    text = " ".join("".join(kept).split())
    if len(text) > MAX_APP_NAME_CHARS:
        raise ValueError(f"each app name must be at most {MAX_APP_NAME_CHARS} characters")
    return unicodedata.normalize("NFC", text)


class StepRequest(_Model):
    # Error messages never echo the request (app names, screen text): defence in depth.
    model_config = ConfigDict(hide_input_in_errors=True)

    session_id: str
    language: Language
    screen: ScreenSnapshot
    last_step: LastStep | None = None
    step_id: str = Field(min_length=1, max_length=MAX_ID_CHARS)
    confirmed_goal: ConfirmedGoal | None = None
    installed_apps: tuple[Annotated[str, Field(max_length=MAX_RAW_APP_NAME_CHARS)], ...] = Field(
        default=(), max_length=MAX_INSTALLED_APPS, repr=False
    )
    """Names of apps on the phone, sent only after the person turned the app list on (banking
    and payment apps are left out on the phone). Omitted or null: none, as before. Cleaned
    (_clean_app_name), then blanks and repeats are dropped, in the order sent. Used only in
    this request's planner prompt: never stored, never logged, and kept out of repr."""

    @field_validator("installed_apps", mode="before")
    @classmethod
    def _null_is_none(cls, value: object) -> object:
        return () if value is None else value

    @field_validator("installed_apps")
    @classmethod
    def _clean_app_names(cls, value: tuple[str, ...]) -> tuple[str, ...]:
        names = (_clean_app_name(name) for name in value)
        return tuple(dict.fromkeys(name for name in names if name))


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


class TextTurnRequest(TranscribeRequest):
    """Stage 1 of a typed turn (spec 14.2): the words instead of the recording."""

    model_config = ConfigDict(extra="forbid", hide_input_in_errors=True)

    text: str = Field(max_length=MAX_RAW_TYPED_CHARS)
    """1 to MAX_TYPED_CHARS characters once trimmed and NFC-normalised. The raw cap is checked
    first: NFC is quadratic on long runs of combining marks and runs on the event loop.
    """

    @field_validator("text")
    @classmethod
    def _typed_text(cls, value: str) -> str:
        text = unicodedata.normalize("NFC", value.strip())
        kinds = [unicodedata.category(char) for char in text]
        visible = any(kind[0] not in "CZ" for kind in kinds)
        if not visible or "Cs" in kinds or len(text) > MAX_TYPED_CHARS:
            raise ValueError(f"must be 1 to {MAX_TYPED_CHARS} characters")
        return text


class TranscribeResponse(_Model):
    status: TranscribeStatus
    transcription_id: str
    transcript: str | None = None
    """Set only for `heard`."""
    confirmation_audio_mp3_b64: str | None = None
    """Contract v0.3: the spoken read-back of what was heard."""
    ack_text: str | None = None
    """Contract v0.3: a short "I'm on it" line for the wait after the person confirms."""
    ack_audio_mp3_b64: str | None = None
    """Contract v0.3: the audio of `ack_text`."""
    wait_audio_mp3_b64: str | None = None
    """Contract v0.3: a "One moment." clip the phone plays when a later step is slow."""


class CancelStatus(StrEnum):
    """The answer to POST /v1/transcribe/cancel (re-exported by api.schemas)."""

    cancelled = "cancelled"
    already_confirmed = "already_confirmed"
    already_closed = "already_closed"


class StepResponse(_Model):
    # Built by the backend; a bad one must not put text_to_type into an error message.
    model_config = ConfigDict(hide_input_in_errors=True)

    status: StepStatus
    step_id: str
    element_id: str | None = None
    bounds: Bounds | None = None
    instruction: str
    done_when: DoneWhen | None = None
    audio_mp3_b64: str | None = None
    transcript: str | None = None
    action: StepAction | None = None
    """Contract v0.3: what a next_step asks the user to do; null means a tap (v0.2)."""
    text_to_type: str | None = Field(default=None, repr=False)
    """Contract v0.3: words the phone may type for the user, after they agree; only with
    action "type". Never logged, and kept out of repr. A blank value reads as null, as on
    PlannerDecision. model_copy skips these checks, so a response that sets it is built with
    the constructor or model_validate."""

    @field_validator("text_to_type")
    @classmethod
    def _blank_text_is_null(cls, value: str | None) -> str | None:
        return None if value is None or not value.strip() else value

    @model_validator(mode="after")
    def _text_only_for_type(self) -> Self:
        if self.text_to_type is not None and self.action != "type":
            raise ValueError("text_to_type needs action type")
        return self

    @computed_field  # type: ignore[prop-decorator]
    @property
    def delivery(self) -> Delivery:
        """Derived from `audio_mp3_b64`, so it can never disagree with it."""
        return delivery_of(self.audio_mp3_b64)
