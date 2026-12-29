"""The one interface through which every AI call goes."""

from typing import Protocol, runtime_checkable

from nativeguide.domain.models import Language


class SarvamError(Exception):
    """A Sarvam call failed."""


class SarvamTimeout(SarvamError):
    """A Sarvam call timed out. Retrying it would likely time out again."""


class SarvamCutOff(SarvamError):
    """A chat reply stopped at the token limit (finish_reason "length"): what it wrote, if
    anything, is cut short, so it is never read as a reply."""


class SarvamRateLimited(SarvamError):
    """HTTP 429: the key being used has sent too much for now."""


@runtime_checkable
class SarvamPort(Protocol):
    async def transcribe(self, audio_wav: bytes, language: Language, keyterms: list[str]) -> str:
        """Speech to text."""
        ...

    async def chat(
        self,
        messages: list[dict[str, str]],
        json_schema: dict[str, object] | None,
        *,
        model: str | None = None,
    ) -> str:
        """Chat completion; returns the reply text. `model=None` is the thinker, sarvam-105b;
        a planner call passes PLANNER_SCHEMA as `json_schema`.
        """
        ...

    async def identify_language(self, text: str) -> str:
        """Return the language code of the text, such as "kn-IN"."""
        ...

    async def translate(
        self, text: str, target: Language, *, source: str = "auto", model: str | None = None
    ) -> str:
        """Translate the text into the target language. `source` is the text's language code;
        `model=None` is mayura:v1. sarvam-translate:v1 does not accept the source "auto".
        """
        ...

    async def speak(self, text: str, language: Language) -> bytes:
        """Text to speech; returns mp3 bytes."""
        ...
