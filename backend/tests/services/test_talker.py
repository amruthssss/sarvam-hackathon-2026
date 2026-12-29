"""The talker's "I'm on it" line and the audio put on a heard transcription."""

import asyncio
import logging

import pytest

from conftest import WAV, ManualClock, SpyPort
from nativeguide.domain.models import Language, TranscribeRequest, TranscribeStatus
from nativeguide.domain.phrases import PhraseKey, phrase
from nativeguide.sarvam.port import SarvamError
from nativeguide.services import talker as talker_module
from nativeguide.services.sessions import SessionStore
from nativeguide.services.speech import SpeechService
from nativeguide.services.talker import SpeakBack, Talker
from nativeguide.services.transcriptions import TranscriptionService

MODEL = "talker-model"
ON_IT = "Okay. I'm looking at your screen."
ACK = "Okay, let's find the text size."
TRANSCRIPT = "make the {letters} bigger please"


class TalkerPort(SpyPort):
    """Its chat answers `ack` as the talker; speech records the exact text it was given."""

    def __init__(self, ack: str = ACK, transcript: str = TRANSCRIPT) -> None:
        super().__init__(transcript=transcript)
        self.ack = ack
        self.models: list[str | None] = []
        self.spoken: list[str] = []
        self.speak_delay_s: dict[str, float] = {}
        self.translation: str | None = None
        self.translated_to: Language | None = None

    async def chat(
        self,
        messages: list[dict[str, str]],
        json_schema: dict[str, object] | None,
        *,
        model: str | None = None,
    ) -> str:
        self.models.append(model)
        self.messages.append(messages)
        if self.chat_gate is not None:
            await self.chat_gate.wait()
        if self.chat_error is not None:
            raise self.chat_error
        return self.ack

    async def translate(
        self, text: str, target: Language, *, source: str = "auto", model: str | None = None
    ) -> str:
        self.translated_to = target
        if self.translation is not None:
            return self.translation
        return await super().translate(text, target, source=source, model=model)

    async def identify_language(self, text: str) -> str:
        """A translation is in the language it was asked for."""
        if self.translated_to is None:
            return await super().identify_language(text)
        return self.translated_to.value

    async def speak(self, text: str, language: Language) -> bytes:
        self.spoken.append(text)
        for part, delay in self.speak_delay_s.items():
            if part in text:
                await asyncio.sleep(delay)
        return await super().speak(text, language)


def speak_back(port: TalkerPort) -> SpeakBack:
    speech = SpeechService(port)
    return SpeakBack(Talker(port, MODEL), port, speech, speech)


async def heard(
    port: TalkerPort,
    language: Language = Language.EN,
    clock: ManualClock | None = None,
    budget_s: float = 6.0,
):
    store = SessionStore()
    session = store.create(language)
    service = TranscriptionService(
        port,
        store,
        clock=clock or ManualClock(),
        voice=speak_back(port),
        response_budget_s=budget_s,
    )
    request = TranscribeRequest(session_id=session.id, transcription_id="t1", language=language)
    return await service.transcribe(request, WAV)


def audio_of(text: str) -> str:
    import base64

    return base64.b64encode(b"ID3fake:" + text.encode()).decode("ascii")


# --- the ack line ---------------------------------------------------------------


async def test_ack_uses_the_talker_model_and_returns_its_line() -> None:
    port = TalkerPort(ack="  Okay, let's   find the text size.\n")

    line = await Talker(port, MODEL).ack(TRANSCRIPT, Language.HI)

    assert line == ACK
    assert port.models == [MODEL]
    system, user = port.messages[0]
    assert "Hindi" in system["content"]
    assert user == {"role": "user", "content": TRANSCRIPT}


@pytest.mark.parametrize(
    "bad",
    [
        "Okay, looking for ⟦Display⟧.",
        "Okay, tell me your password.",
        "one two three four five six seven eight nine ten eleven twelve thirteen",
        "   ",
    ],
    ids=["quoted_label", "secret", "too_long", "empty"],
)
async def test_ack_rejects_quoted_labels(bad: str) -> None:
    assert await Talker(TalkerPort(ack=bad), MODEL).ack(TRANSCRIPT, Language.EN) == ON_IT


async def test_ack_allows_exactly_twelve_words() -> None:
    line = "one two three four five six seven eight nine ten eleven twelve"
    assert await Talker(TalkerPort(ack=line), MODEL).ack(TRANSCRIPT, Language.EN) == line


async def test_ack_falls_back_on_timeout(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(talker_module, "ACK_TIMEOUT_S", 0.01)
    port = TalkerPort()
    port.chat_gate = asyncio.Event()  # never set

    assert await Talker(port, MODEL).ack(TRANSCRIPT, Language.EN) == ON_IT


async def test_ack_falls_back_on_a_failed_call_in_the_persons_language() -> None:
    port = TalkerPort()
    port.chat_error = SarvamError("chat failed")

    line = await Talker(port, MODEL).ack(TRANSCRIPT, Language.KN)

    assert line == phrase(PhraseKey.ON_IT, Language.KN)


# --- the heard response -----------------------------------------------------------


async def test_heard_response_has_confirmation_audio_of_exact_transcript() -> None:
    port = TalkerPort()

    response = await heard(port)

    read_back = f"I heard: {TRANSCRIPT}. Is that right?"
    assert read_back in port.spoken
    assert response.confirmation_audio_mp3_b64 == audio_of(read_back)
    assert response.ack_text == ACK
    assert response.ack_audio_mp3_b64 == audio_of(ACK)
    assert response.wait_audio_mp3_b64 == audio_of("One moment.")
    assert response.transcript == TRANSCRIPT


@pytest.mark.parametrize("language", list(Language))
async def test_the_read_back_in_every_language_keeps_the_transcript(language: Language) -> None:
    # L-BE: every language reads back from its own table, with no translation call.
    port = TalkerPort()

    response = await heard(port, language)

    said = phrase(PhraseKey.I_HEARD, language).replace("{transcript}", TRANSCRIPT)
    assert response.confirmation_audio_mp3_b64 == audio_of(said)


async def test_the_three_syntheses_run_concurrently() -> None:
    port = TalkerPort()
    port.speak_delay_s = {"": 0.2}
    loop = asyncio.get_running_loop()
    start = loop.time()

    await heard(port)

    assert loop.time() - start < 0.5


async def test_not_heard_has_no_audio() -> None:
    port = TalkerPort(transcript="   ")

    response = await heard(port)

    assert response.status is TranscribeStatus.not_heard
    assert response.confirmation_audio_mp3_b64 is None
    assert response.ack_text is None
    assert response.ack_audio_mp3_b64 is None
    assert response.wait_audio_mp3_b64 is None
    assert port.spoken == []
    assert port.models == []


async def test_audio_skipped_after_budget() -> None:
    """Speech that would run past the budget is dropped; what was ready is kept."""
    port = TalkerPort()
    port.speak_delay_s = {"I heard": 30.0, ACK: 30.0}

    response = await heard(port, budget_s=0.2)

    assert response.status is TranscribeStatus.heard
    assert response.transcript == TRANSCRIPT
    assert response.confirmation_audio_mp3_b64 is None
    assert response.ack_text == ACK
    assert response.ack_audio_mp3_b64 is None
    assert response.wait_audio_mp3_b64 == audio_of("One moment.")


async def test_nothing_is_added_when_recognition_used_the_whole_budget() -> None:
    clock = ManualClock()
    port = TalkerPort()
    port.on_transcribe = lambda: setattr(clock, "now", 6.0)

    response = await heard(port, clock=clock)

    assert response.status is TranscribeStatus.heard
    assert response.ack_text is None
    assert port.spoken == []
    assert port.models == []


async def test_failed_speech_leaves_the_clip_empty() -> None:
    class Mute(TalkerPort):
        async def speak(self, text: str, language: Language) -> bytes:
            raise SarvamError("speak failed")

    response = await heard(Mute())

    assert response.status is TranscribeStatus.heard
    assert response.ack_text == ACK
    assert response.ack_audio_mp3_b64 is None
    assert response.confirmation_audio_mp3_b64 is None


async def test_speech_with_no_audio_leaves_the_clip_empty() -> None:
    class Silent:
        async def speak(self, text: str, language: Language) -> bytes | None:
            return None

    port = TalkerPort()
    dressed = SpeakBack(Talker(port, MODEL), port, Silent(), Silent())
    store = SessionStore()
    session = store.create(Language.EN)
    service = TranscriptionService(port, store, voice=dressed)

    response = await service.transcribe(
        TranscribeRequest(session_id=session.id, transcription_id="t1", language=Language.EN), WAV
    )

    assert response.ack_text == ACK
    assert response.wait_audio_mp3_b64 is None


async def test_ack_text_not_logged(caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.DEBUG)

    class Failing(TalkerPort):
        async def speak(self, text: str, language: Language) -> bytes:
            raise SarvamError("speak failed")

    for port in (TalkerPort(), Failing(), TalkerPort(ack="my password is " + ACK)):
        await heard(port)

    assert "text size" not in caplog.text
    assert "bigger" not in caplog.text


# --- the talker never words a step ----------------------------------------------


@pytest.mark.parametrize(
    "line",
    [
        "Tap the Settings button.",
        "Okay, press Display now.",
        "CLICK on the icon.",
        "Open Settings, please.",
        "Now select Display.",
        "Type your name here.",
        "Scroll down a little.",
        "Swipe up.",
        "Go to Settings.",
    ],
)
async def test_ack_rejects_imperative_en(line: str) -> None:
    assert await Talker(TalkerPort(ack=line), MODEL).ack(TRANSCRIPT, Language.EN) == ON_IT


@pytest.mark.parametrize(
    "line",
    [
        "सेटिंग्स पर टैप करें।",
        "डिस्प्ले को दबाएँ।",
        "सेटिंग्स खोलिए।",
        "नीचे स्क्रॉल करें",
        "अब डिस्प्ले चुनें।",
        "सेटिंग्स में जाइए।",
        "ठीक है, Settings पर tap करें।",
    ],
)
async def test_ack_rejects_imperative_hi(line: str) -> None:
    result = await Talker(TalkerPort(ack=line), MODEL).ack(TRANSCRIPT, Language.HI)
    assert result == phrase(PhraseKey.ON_IT, Language.HI)


@pytest.mark.parametrize(
    "line",
    [
        "ಸೆಟ್ಟಿಂಗ್ಸ್ ಮೇಲೆ ಟ್ಯಾಪ್ ಮಾಡಿ.",
        "ಡಿಸ್ಪ್ಲೇ ಒತ್ತಿ.",
        "ಸೆಟ್ಟಿಂಗ್ಸ್ ತೆರೆಯಿರಿ.",
        "ಕೆಳಗೆ ಸ್ಕ್ರಾಲ್ ಮಾಡಿ.",
        "ಡಿಸ್ಪ್ಲೇ ಆಯ್ಕೆಮಾಡಿ.",
        "ಸೆಟ್ಟಿಂಗ್ಸ್\u200cಗೆ ಹೋಗಿ.",
    ],
)
async def test_ack_rejects_imperative_kn(line: str) -> None:
    result = await Talker(TalkerPort(ack=line), MODEL).ack(TRANSCRIPT, Language.KN)
    assert result == phrase(PhraseKey.ON_IT, Language.KN)


@pytest.mark.parametrize(
    "line",
    [
        "Okay, let's find the text size. Looking at your screen.",
        "Sure, I can help with your typewriter photos.",  # whole words only
    ],
)
async def test_ack_allows_spec_example(line: str) -> None:
    assert await Talker(TalkerPort(ack=line), MODEL).ack(TRANSCRIPT, Language.EN) == line


# L-BE: every language's ack is checked; one instructing line per newly listed language.
@pytest.mark.parametrize(
    ("language", "line"),
    [
        (Language.BN, "সেটিংসে ট্যাপ করুন।"),
        (Language.GU, "સેટિંગ્સ પર ટેપ કરો."),
        (Language.ML, "സെറ്റിംഗ്സ് ടാപ്പ് ചെയ്യുക."),
        (Language.MR, "सेटिंग्ज वर टॅप करा."),
        (Language.OD, "ସେଟିଂସରେ ଟ୍ୟାପ୍ କରନ୍ତୁ।"),
        (Language.PA, "ਸੈਟਿੰਗਾਂ 'ਤੇ ਟੈਪ ਕਰੋ।"),
        (Language.TA, "அமைப்புகளைத் தட்டவும்."),
        (Language.TE, "సెట్టింగ్‌లను నొక్కండి."),
        (Language.BN, "সেটিংস খুলুন।"),
        (Language.TA, "செட்டிங்ஸை ஓபன் செய்யுங்கள்."),
    ],
)
async def test_ack_rejects_an_instruction_in_every_language(language: Language, line: str) -> None:
    port = TalkerPort(ack=line)

    assert await Talker(port, MODEL).ack(TRANSCRIPT, language) == phrase(PhraseKey.ON_IT, language)
    assert port.models == [MODEL]  # the talker was asked, as in English


async def test_ack_in_a_newly_listed_language_is_used() -> None:
    line = "சரி, உங்கள் திரையைப் பார்க்கிறேன்."
    assert await Talker(TalkerPort(ack=line), MODEL).ack(TRANSCRIPT, Language.TA) == line


# --- talker calls, the cached phrase, the budget --------------------------------


def service_for(
    port: TalkerPort, fixed: SpeechService, personal: SpeechService, budget_s: float = 6.0
) -> tuple[TranscriptionService, TranscribeRequest, SessionStore]:
    store = SessionStore()
    session = store.create(Language.EN)
    service = TranscriptionService(
        port,
        store,
        voice=SpeakBack(Talker(port, MODEL), port, fixed, personal),
        response_budget_s=budget_s,
    )
    request = TranscribeRequest(session_id=session.id, transcription_id="t1", language=Language.EN)
    return service, request, store


async def test_one_talker_call_per_heard_transcription_and_none_on_replay() -> None:
    port = TalkerPort()
    speech = SpeechService(port)
    service, request, store = service_for(port, speech, SpeechService(port, max_items=0))

    first = await service.transcribe(request, WAV)
    replay = await service.transcribe(request, WAV)

    assert port.models == [MODEL]
    assert replay.ack_text == first.ack_text == ACK
    assert replay.ack_audio_mp3_b64 == audio_of(ACK)

    await service.cancel(request.session_id, "t1")
    session = store.get(request.session_id)
    assert session is not None
    assert session.transcriptions["t1"].ack_text is None  # erased with the transcript


async def test_the_fixed_ack_is_spoken_from_the_cache() -> None:
    port = TalkerPort(ack="Tap Display.")
    speech = SpeechService(port)
    await speech.speak(ON_IT, Language.EN)  # as the prewarm does
    service, request, _ = service_for(port, speech, SpeechService(port, max_items=0))

    response = await service.transcribe(request, WAV)

    assert response.ack_text == ON_IT
    assert response.ack_audio_mp3_b64 == audio_of(ON_IT)
    assert port.spoken.count(ON_IT) == 1


async def test_a_pending_ack_call_at_the_budget_leaves_the_fixed_text() -> None:
    port = TalkerPort()
    port.chat_gate = asyncio.Event()  # never set

    response = await heard(port, budget_s=0.2)

    assert response.ack_text == ON_IT
    assert response.ack_audio_mp3_b64 is None


@pytest.mark.parametrize(
    ("language", "line"),
    [
        (Language.EN, "Touch the Settings button."),
        (Language.EN, "Choose Display."),
        (Language.EN, "Pick Display from the list."),
        (Language.EN, "Hit the search icon."),
        (Language.EN, "Enter your address."),
        (Language.EN, "Start by tapping Settings."),
        (Language.EN, "Turn on Wi-Fi."),
        (Language.EN, "Head to Settings."),
        (Language.HI, "सेटिंग्स को टच करें।"),
        (Language.HI, "सेटिंग्स को छुएं।"),
        (Language.HI, "अपना पता डालें।"),
        (Language.HI, "अपना पता भरें।"),
        (Language.HI, "बटन दबाकर देखें।"),
        (Language.KN, "ಸೆಟ್ಟಿಂಗ್ಸ್ ಟಚ್ ಮಾಡಿ."),
        (Language.KN, "ಸೆಟ್ಟಿಂಗ್ಸ್ ಮುಟ್ಟಿ."),
        (Language.KN, "ವಿಳಾಸ ನಮೂದಿಸಿ."),
    ],
)
async def test_ack_rejects_other_instruction_words(language: Language, line: str) -> None:
    result = await Talker(TalkerPort(ack=line), MODEL).ack(TRANSCRIPT, language)
    assert result == phrase(PhraseKey.ON_IT, language)


# Review LANG m-1: an ack is checked against its own language's verbs and English only.
@pytest.mark.parametrize(
    ("language", "line"),
    [
        (Language.HI, "मैं आपकी स्क्रीन देखने जा रही हूँ।"),  # Marathi "जा" is not Hindi's
        (Language.TE, "సరే, టాప్ వార్తలు చూస్తున్నాను."),  # "top", not "tap"
        (Language.TA, "சரி, டாப் செய்திகளைப் பார்க்கிறேன்."),
        (Language.BN, "ঠিক আছে, নির্বাচন খবর দেখছি।"),  # "election"
        (Language.GU, "સારું, તમારી પસંદ જોઈ રહ્યો છું."),  # "liking"
    ],
)
async def test_an_ack_with_an_ordinary_word_is_used(language: Language, line: str) -> None:
    assert await Talker(TalkerPort(ack=line), MODEL).ack(TRANSCRIPT, language) == line


@pytest.mark.parametrize(
    ("language", "line"),
    [
        (Language.BN, "ঠিক আছে, নির্বাচন করুন বোতামটি।"),
        (Language.GU, "સારું, પસંદ કરો બટન."),
        (Language.TA, "சரி, டேப் செய்யுங்கள்."),
        (Language.TE, "సరే, ట్యాప్ చేయండి."),
        (Language.HI, "ठीक है, tap कीजिए।"),  # English verbs count in every language
    ],
)
async def test_an_ack_with_its_own_languages_verb_is_refused(language: Language, line: str) -> None:
    result = await Talker(TalkerPort(ack=line), MODEL).ack(TRANSCRIPT, language)
    assert result == phrase(PhraseKey.ON_IT, language)
