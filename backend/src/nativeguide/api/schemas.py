"""Request and response bodies of the JSON endpoints. Step shapes live in domain.models."""

from typing import Literal

from pydantic import BaseModel, computed_field, field_validator

from nativeguide.domain.models import Delivery, Language, ScreenSnapshot, delivery_of


class Health(BaseModel):
    status: Literal["ok"] = "ok"
    sarvam: Literal["live", "fake"]


class SessionCreate(BaseModel):
    language: Language
    goal_text: str | None = None

    @field_validator("goal_text")
    @classmethod
    def _blank_is_none(cls, value: str | None) -> str | None:
        """A blank goal means no goal yet, so the user is asked for one."""
        return None if value is None or not value.strip() else value


class SessionCreated(BaseModel):
    session_id: str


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
