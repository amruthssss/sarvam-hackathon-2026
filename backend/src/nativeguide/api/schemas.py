"""Request and response bodies of the JSON endpoints. Step shapes live in domain.models."""

from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, computed_field

from nativeguide.domain.models import (
    MAX_ID_CHARS,
    Delivery,
    Language,
    ScreenSnapshot,
    delivery_of,
)
from nativeguide.domain.models import CancelStatus as CancelStatus


class Health(BaseModel):
    status: Literal["ok"] = "ok"
    sarvam: Literal["live", "fake"]


class SessionCreate(BaseModel):
    """Only the language: a goal comes only from a confirmed transcription (contract v0.2)."""

    model_config = ConfigDict(extra="forbid")

    language: Language


class SessionCreated(BaseModel):
    session_id: str


class CancelTranscription(BaseModel):
    model_config = ConfigDict(extra="forbid")

    session_id: str
    transcription_id: str = Field(min_length=1, max_length=MAX_ID_CHARS)


class CancelResult(BaseModel):
    status: CancelStatus


class ExplainRequest(BaseModel):
    session_id: str
    language: Language
    screen: ScreenSnapshot


class ExplainResponse(BaseModel):
    text: str
    audio_mp3_b64: str | None
    """None in fake mode, or when speech synthesis failed, timed out or had no time left."""

    @computed_field  # type: ignore[prop-decorator]
    @property
    def delivery(self) -> Delivery:
        """Derived from `audio_mp3_b64`, so it can never disagree with it."""
        return delivery_of(self.audio_mp3_b64)
