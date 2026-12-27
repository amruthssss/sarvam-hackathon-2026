"""The one interface through which every AI call goes."""

from typing import Protocol, runtime_checkable

from nativeguide.domain.models import Language


class SarvamError(Exception):
    """A Sarvam call failed."""


class SarvamTimeout(SarvamError):
    """A Sarvam call timed out. Retrying it would likely time out again."""


@runtime_checkable
class SarvamPort(Protocol):
    async def transcribe(self, audio_wav: bytes, language: Language, keyterms: list[str]) -> str:
        """Speech to text."""
        ...

    async def chat(
        self, messages: list[dict[str, str]], json_schema: dict[str, object] | None
    ) -> str:
        """Chat completion; returns the reply text."""
        ...

    async def identify_language(self, text: str) -> str:
        """Return the language code of the text, such as "kn-IN"."""
        ...

    async def translate(self, text: str, target: Language) -> str:
        """Translate the text into the target language."""
        ...

    async def speak(self, text: str, language: Language) -> bytes:
        """Text to speech; returns mp3 bytes."""
        ...
