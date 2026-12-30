"""Backend settings, read from the environment and from backend/.env (git-ignored).

Environment variables win over the file. Secret values are never logged or put in errors.
"""

import json
from enum import StrEnum
from pathlib import Path
from typing import Annotated, Literal

from pydantic import (
    Field,
    SecretStr,
    StringConstraints,
    ValidationError,
    ValidationInfo,
    field_validator,
)
from pydantic_settings import BaseSettings, NoDecode, SettingsConfigDict

from nativeguide.domain.models import Language

ENV_FILE = Path(__file__).resolve().parents[2] / ".env"
"""backend/.env, wherever the process was started from."""

MIN_DEMO_TOKEN_LENGTH = 16

_SpeakerId = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1)]
_ModelName = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1)]


class ConfigError(Exception):
    """The settings are missing or invalid. The message names variables, never values."""


class KeyMode(StrEnum):
    """Whose Sarvam key a call uses (spec 13.1)."""

    server = "server"
    """SARVAM_API_KEY from the environment (local runs); the X-Sarvam-Key header is ignored."""
    user = "user"
    """Hosted: each request's own X-Sarvam-Key; SARVAM_API_KEY is never used."""


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=ENV_FILE,
        env_file_encoding="utf-8",
        extra="ignore",
        hide_input_in_errors=True,
    )

    sarvam_api_key: SecretStr | None = None
    """Unset or blank runs the backend in fake mode."""
    key_mode: KeyMode = KeyMode.server
    demo_token: SecretStr | None = Field(default=None, validate_default=True)
    """Required in KEY_MODE=server, where it guards the owner's key. Optional in `user`: enforced
    only if set (blank counts as unset)."""
    admin_token: SecretStr | None = None
    """Turns on GET /v1/admin/status (header X-Admin-Token); unset or blank, that page is 404."""
    rate_per_minute: int = Field(default=30, ge=1)
    """Requests a minute per install (X-Install-Id); requests without one share one bucket."""
    rate_per_day: int = Field(default=600, ge=1)
    """Requests per UTC day per install, with the same shared bucket."""
    key_check_per_minute: int = Field(default=60, ge=1)
    """POST /v1/key/check calls a minute from all installs together."""
    sarvam_base_url: str = "https://api.sarvam.ai"
    tts_speaker: str | None = None
    """One voice for every language. It bypasses the per-language map and TTS_SPEAKERS."""
    tts_speakers: Annotated[dict[Language, _SpeakerId], NoDecode] = Field(default_factory=dict)
    """JSON object, language code to speaker id; replaces the default voice of those languages."""
    tts_preprocessing: bool = True
    """Sent to Sarvam as `enable_preprocessing`."""
    planner_mode: Literal["reasoning", "strict_json"] = "reasoning"
    """"reasoning": the thinker (sarvam-105b) gets no response_format, which would turn its
    reasoning off (measured 29 Dec), and its JSON is read from the reply text. "strict_json":
    the earlier planner, constrained by PLANNER_SCHEMA_MODE; kept as a fallback configuration.
    """
    planner_schema_mode: Literal["json_schema", "json_object"] = "json_schema"
    """The response_format of a planner call in planner_mode "strict_json"."""
    planner_temperature: float = Field(default=0.5, ge=0.0, le=2.0)
    planner_reasoning_effort: Literal["off", "low", "medium", "high"] = "low"
    """The value "off" disables the planner's reasoning."""
    planner_max_tokens: int = Field(default=8192, ge=64, le=8192)
    """On web pages the live emulator's planner calls used up to about 5,700 reasoning tokens,
    and one was cut at 6,143 (29 Dec); at about 270 tokens/s, 8192 takes about 30 s, inside
    the 34 s call cap. (6144 beat 4096 and 8192 on Settings screens with a 25 s cap in
    docs/scorecard/2026-12-29-cutoff-experiment.md.)"""
    planner_call_timeout_s: float = Field(default=34.0, gt=0.0, le=60.0)
    """The upper cap on one planner call; within it a call gets the step budget left less
    PLANNER_SPEECH_RESERVE_S."""
    planner_speech_reserve_s: float = Field(default=3.0, ge=0.0, le=20.0)
    """Step budget kept back from planning, for the response and its speech."""
    planner_min_attempt_s: float = Field(default=8.0, gt=0.0, le=60.0)
    """Another planner attempt is made only if at least this long is left after the reserve."""
    planner_parallel: int = Field(default=2, ge=1, le=3)
    """Identical planner calls started together in each attempt; the first reply that passes
    every check is used and the others are cancelled. 1 is one call per attempt. Each extra
    call costs about as many planner tokens again."""
    planner_hedge_after_s: float = Field(default=18.0, gt=0.0, le=60.0)
    """With PLANNER_PARALLEL above 1, an attempt with no passing reply this long after it
    started gets one extra call; it also gets it at once when one of its calls fails while
    another still runs. 18 s is the p95 of the 29 Dec scorecards' planner calls."""
    talker_model: _ModelName = "sarvam-105b-conversations"
    """The fast model, called without reasoning, that explains a screen. It never plans a step."""
    log_level: str = "INFO"

    @field_validator("sarvam_api_key", "tts_speaker", "admin_token", mode="before")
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
    def _token_long_enough(cls, value: SecretStr | None, info: ValidationInfo) -> SecretStr | None:
        # key_mode is declared first, so it is in info.data unless it was itself invalid.
        user_mode = info.data.get("key_mode") is KeyMode.user
        token = "" if value is None else value.get_secret_value()
        if user_mode and not token.strip():
            return None
        if value is None:
            raise ValueError("required when KEY_MODE is server")
        if not token.strip():
            raise ValueError("must not be blank")
        if len(token) < MIN_DEMO_TOKEN_LENGTH:
            raise ValueError(f"must be at least {MIN_DEMO_TOKEN_LENGTH} characters")
        return value

    @field_validator("admin_token")
    @classmethod
    def _admin_token_long_enough(cls, value: SecretStr | None) -> SecretStr | None:
        if value is not None and len(value.get_secret_value()) < MIN_DEMO_TOKEN_LENGTH:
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
