import asyncio

import pytest

from nativeguide.domain.models import Language
from nativeguide.sarvam.fake import FakeSarvam
from nativeguide.sarvam.port import SarvamError
from nativeguide.services.speech import SpeechService


class FailingOncePort(FakeSarvam):
    def __init__(self) -> None:
        super().__init__([])
        self._failed = False

    async def speak(self, text: str, language: Language) -> bytes:
        if not self._failed:
            self._failed = True
            raise SarvamError("boom")
        return await super().speak(text, language)


async def test_same_text_is_spoken_once() -> None:
    port = FakeSarvam([])
    speech = SpeechService(port)

    first = await speech.speak("Tap Display", Language.EN)
    second = await speech.speak("Tap Display", Language.EN)

    assert first == second == b"ID3fake:Tap Display"
    assert port.calls == [("speak", "en-IN")]


async def test_different_language_is_spoken_again() -> None:
    port = FakeSarvam([])
    speech = SpeechService(port)

    await speech.speak("Tap Display", Language.EN)
    await speech.speak("Tap Display", Language.KN)

    assert port.calls == [("speak", "en-IN"), ("speak", "kn-IN")]


async def test_markers_are_stripped_before_the_port_and_the_cache() -> None:
    port = FakeSarvam([])
    speech = SpeechService(port, speaker="anushka")

    audio = await speech.speak("Tap ⟦Display⟧", Language.EN)
    await speech.speak("Tap Display", Language.EN)

    assert audio == b"ID3fake:Tap Display"
    assert len(port.calls) == 1


async def test_least_recently_used_entry_is_evicted() -> None:
    port = FakeSarvam([])
    speech = SpeechService(port, max_items=2)

    await speech.speak("one", Language.EN)
    await speech.speak("two", Language.EN)
    await speech.speak("one", Language.EN)  # hit: "two" is now the oldest
    await speech.speak("three", Language.EN)  # evicts "two"
    assert len(port.calls) == 3

    await speech.speak("one", Language.EN)
    assert len(port.calls) == 3
    await speech.speak("two", Language.EN)
    assert len(port.calls) == 4


async def test_error_propagates_and_is_not_cached() -> None:
    port = FailingOncePort()
    speech = SpeechService(port)

    with pytest.raises(SarvamError):
        await speech.speak("Tap Display", Language.EN)

    assert await speech.speak("Tap Display", Language.EN) == b"ID3fake:Tap Display"


class StallingPort(FakeSarvam):
    """Speech stalls while `stalled` is set, as a hung TTS call would."""

    def __init__(self) -> None:
        super().__init__([])
        self.stalled = True

    async def speak(self, text: str, language: Language) -> bytes:
        if self.stalled:
            await asyncio.sleep(10)
        return await super().speak(text, language)


async def test_speech_cut_off_by_a_timeout_is_not_cached() -> None:
    port = StallingPort()
    speech = SpeechService(port)

    with pytest.raises(TimeoutError):
        async with asyncio.timeout(0.05):
            await speech.speak("Tap Display", Language.EN)
    port.stalled = False

    assert await speech.speak("Tap Display", Language.EN) == b"ID3fake:Tap Display"
    assert await speech.speak("Tap Display", Language.EN) == b"ID3fake:Tap Display"
    assert port.calls == [("speak", "en-IN")]


async def test_a_changed_voice_does_not_reuse_the_old_clip() -> None:
    port = FakeSarvam([])
    overrides: dict[Language, str] = {}
    speech = SpeechService(port, speakers=overrides)

    await speech.speak("Tap Display", Language.EN)
    overrides[Language.EN] = "another_en_voice"
    await speech.speak("Tap Display", Language.EN)
    await speech.speak("Tap Display", Language.EN)

    assert port.calls == [("speak", "en-IN"), ("speak", "en-IN")]
