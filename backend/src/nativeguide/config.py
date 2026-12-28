"""Backend settings, read from the environment and from backend/.env (git-ignored).

Environment variables win over the file. Secret values are never logged or put in errors.
"""

import json
from pathlib import Path
from typing import Annotated, Literal

from pydantic import Field, SecretStr, StringConstraints, ValidationError, field_validator
from pydantic_settings import BaseSettings, NoDecode, SettingsConfigDict

from nativeguide.domain.models import Language

ENV_FILE = Path(__file__).resolve().parents[2] / ".env"
"""backend/.env, wherever the process was started from."""

MIN_DEMO_TOKEN_LENGTH = 16

_SpeakerId = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1)]


class ConfigError(Exception):
    """The settings are missing or invalid. The message names variables, never values."""


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=ENV_FILE,
        env_file_encoding="utf-8",
        extra="ignore",
        hide_input_in_errors=True,
    )

    sarvam_api_key: SecretStr | None = None
    """Unset or blank runs the backend in fake mode."""
    demo_token: SecretStr
    sarvam_base_url: str = "https://api.sarvam.ai"
    tts_speaker: str | None = None
    """One voice for every language. It bypasses the per-language map and TTS_SPEAKERS."""
    tts_speakers: Annotated[dict[Language, _SpeakerId], NoDecode] = Field(default_factory=dict)
    """JSON object, language code to speaker id; replaces the default voice of those languages."""
    tts_preprocessing: bool = True
    """Sent to Sarvam as `enable_preprocessing`."""
    planner_schema_mode: Literal["json_schema", "json_object"] = "json_schema"
    planner_temperature: float = Field(default=0.5, ge=0.0, le=2.0)
    planner_reasoning_effort: Literal["off", "low", "medium", "high"] = "low"
    """The value "off" disables the planner's reasoning."""
    planner_max_tokens: int = Field(default=1024, ge=64, le=8192)
    log_level: str = "INFO"

    @field_validator("sarvam_api_key", "tts_speaker", mode="before")
    @classmethod
    def _blank_is_none(cls, value: object) -> object:
        return None if isinstance(value, str) and not value.strip() else value

    @field_validator("tts_speakers", mode="before")
    @classmethod
    def _parse_speakers(cls, value: object) -> object:
        """NoDecode leaves the JSON to us, so that a bad value is reported like any other."""
        if not isinstance(value, str):
            return value
        return json.loads(value) if value.strip() else {}

    @field_validator("demo_token")
    @classmethod
    def _token_long_enough(cls, value: SecretStr) -> SecretStr:
        token = value.get_secret_value()
        if not token.strip():
            raise ValueError("must not be blank")
        if len(token) < MIN_DEMO_TOKEN_LENGTH:
            raise ValueError(f"must be at least {MIN_DEMO_TOKEN_LENGTH} characters")
        return value


def load_settings(env_file: Path | None = ENV_FILE) -> Settings:
    """Read the settings; `env_file=None` reads the environment only.

    Raises ConfigError naming the bad variables, without values or a chained cause.
    """
    try:
        return Settings(_env_file=env_file)
    except ValidationError as error:
        names = sorted({str(e["loc"][0]).upper() for e in error.errors() if e["loc"]})
        message = f"missing or invalid setting(s): {', '.join(names)}"
    raise ConfigError(message) from None
