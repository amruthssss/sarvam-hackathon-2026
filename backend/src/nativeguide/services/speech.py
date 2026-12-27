"""Text to speech with an in-memory LRU cache of the audio."""

from collections import OrderedDict
from typing import Protocol

from nativeguide.domain.labels import strip_markers
from nativeguide.domain.models import Language
from nativeguide.sarvam.port import SarvamPort


class Speaker(Protocol):
    async def speak(self, text: str, language: Language) -> bytes | None:
        """mp3 audio for `text`, or None when there is deliberately no audio."""
        ...


class SpeechService:
    def __init__(self, port: SarvamPort, speaker: str | None = None, max_items: int = 256) -> None:
        """`speaker` is the voice the port is configured with; it is part of the cache key."""
        self._port = port
        self._speaker = speaker
        self._max_items = max_items
        self._cache: OrderedDict[tuple[str, Language, str | None], bytes] = OrderedDict()

    async def speak(self, text: str, language: Language) -> bytes:
        """Return mp3 audio for `text` without its label markers.

        A SarvamError from the port propagates and nothing is cached.
        """
        spoken = strip_markers(text)
        key = (spoken, language, self._speaker)
        cached = self._cache.get(key)
        if cached is not None:
            self._cache.move_to_end(key)
            return cached
        audio = await self._port.speak(spoken, language)
        self._cache[key] = audio
        if len(self._cache) > self._max_items:
            self._cache.popitem(last=False)
        return audio
