"""Text to speech with an in-memory LRU cache of the audio."""

from collections import OrderedDict
from collections.abc import Mapping
from typing import Protocol

from nativeguide.domain.labels import strip_markers
from nativeguide.domain.models import Language
from nativeguide.domain.voices import pace_for, speaker_for
from nativeguide.sarvam.port import SarvamPort


class Speaker(Protocol):
    async def speak(self, text: str, language: Language) -> bytes | None:
        """mp3 audio for `text`, or None when there is deliberately no audio."""
        ...


class SpeechService:
    def __init__(
        self,
        port: SarvamPort,
        speaker: str | None = None,
        max_items: int = 256,
        speakers: Mapping[Language, str] | None = None,
        preprocessing: bool = True,
    ) -> None:
        """`speaker`, `speakers` and `preprocessing` are what the port is configured with; the
        voice they give each language is part of the cache key.
        """
        self._port = port
        self._speaker = speaker
        self._speakers: Mapping[Language, str] = {} if speakers is None else speakers
        self._preprocessing = preprocessing
        self._max_items = max_items
        self._cache: OrderedDict[tuple[str, Language, str, float, bool], bytes] = OrderedDict()

    async def speak(self, text: str, language: Language) -> bytes:
        """Return mp3 audio for `text` without its label markers.

        A SarvamError from the port propagates and nothing is cached.
        """
        spoken = strip_markers(text)
        speaker = speaker_for(language, self._speakers, self._speaker)
        key = (spoken, language, speaker, pace_for(speaker), self._preprocessing)
        cached = self._cache.get(key)
        if cached is not None:
            self._cache.move_to_end(key)
            return cached
        audio = await self._port.speak(spoken, language)
        self._cache[key] = audio
        if len(self._cache) > self._max_items:
            self._cache.popitem(last=False)
        return audio
