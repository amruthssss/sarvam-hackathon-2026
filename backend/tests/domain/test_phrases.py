import unicodedata

import pytest

from nativeguide.domain.guards import mentions_secret
from nativeguide.domain.models import Language
from nativeguide.domain.phrases import ENGLISH, PhraseKey, phrase

TESTED = [language for language in Language if language.tested]
UNTESTED = [language for language in Language if not language.tested]


def test_english_source_texts() -> None:
    assert ENGLISH == {
        PhraseKey.REFUSED: (
            "For your safety, I don't guide inside banking or payment apps. "
            "Please ask someone you trust."
        ),
        PhraseKey.USER_INPUT: "Please type it yourself. I will wait.",
        PhraseKey.CANNOT_SEE: (
            "I can't read this screen yet. Please wait a moment and tap me again."
        ),
        PhraseKey.NEED_USER: ("I'm not sure about the next step. Can you tell me what you see?"),
        PhraseKey.WELL_DONE: "Well done.",
        PhraseKey.TASK_DONE: "All done. Well done!",
        PhraseKey.GOAL_WITHHELD: (
            "For your safety, I did not keep that. Please say only what you want to do."
        ),
        PhraseKey.STEP_CAP: (
            "This is taking many steps. Let's start again: tap me and tell me your task."
        ),
        PhraseKey.TRY_ALONE: "Next time, try it yourself; tap the bubble if you need me.",
        PhraseKey.ON_IT: "Okay. I'm looking at your screen.",
        PhraseKey.I_HEARD: "I heard: {transcript}. Is that right?",
        PhraseKey.ONE_MOMENT: "One moment.",
        PhraseKey.CANT_SEE_HERE: (
            "I'm not sure. I can't identify the correct option on this screen."
        ),
    }


@pytest.mark.parametrize("key", PhraseKey)
def test_english_phrase_is_the_source_text(key: PhraseKey) -> None:
    assert phrase(key, Language.EN) == ENGLISH[key]


@pytest.mark.parametrize("key", PhraseKey)
@pytest.mark.parametrize(
    ("language", "first", "last"),
    [(Language.KN, "\u0c80", "\u0cff"), (Language.HI, "\u0900", "\u097f")],
)
def test_translation_is_in_native_script(
    key: PhraseKey, language: Language, first: str, last: str
) -> None:
    text = phrase(key, language)
    assert text is not None
    assert any(first <= char <= last for char in text)


@pytest.mark.parametrize("key", PhraseKey)
@pytest.mark.parametrize("language", TESTED)
def test_phrase_is_speakable(key: PhraseKey, language: Language) -> None:
    text = phrase(key, language)
    assert text
    # Symbols, emoji and invisible format characters would reach the TTS engine.
    assert not [c for c in text if unicodedata.category(c)[0] == "S"]
    assert not [c for c in text if unicodedata.category(c).startswith("C")]


@pytest.mark.parametrize("key", PhraseKey)
@pytest.mark.parametrize("language", UNTESTED)
def test_untested_language_has_no_fixed_phrase(key: PhraseKey, language: Language) -> None:
    assert phrase(key, language) is None


def test_goal_withheld_translations() -> None:
    assert phrase(PhraseKey.GOAL_WITHHELD, Language.HI) == (
        "आपकी सुरक्षा के लिए मैंने वह नहीं रखा। कृपया सिर्फ़ बताइए कि आप क्या करना चाहते हैं।"
    )
    assert phrase(PhraseKey.GOAL_WITHHELD, Language.KN) == (
        "ನಿಮ್ಮ ಸುರಕ್ಷತೆಗಾಗಿ ನಾನು ಅದನ್ನು ಇಟ್ಟುಕೊಂಡಿಲ್ಲ. ದಯವಿಟ್ಟು ನೀವು ಏನು ಮಾಡಬೇಕು ಎಂಬುದನ್ನು ಮಾತ್ರ ಹೇಳಿ."
    )


def test_step_cap_translations() -> None:
    assert phrase(PhraseKey.STEP_CAP, Language.KN) == (
        "ಇದಕ್ಕೆ ತುಂಬಾ ಹಂತಗಳು ಆಗುತ್ತಿವೆ. ಮತ್ತೆ ಶುರು ಮಾಡೋಣ: ನನ್ನನ್ನು ಒತ್ತಿ, ನಿಮ್ಮ ಕೆಲಸವನ್ನು ಹೇಳಿ."
    )
    assert phrase(PhraseKey.STEP_CAP, Language.HI) == (
        "इसमें बहुत सारे कदम हो रहे हैं। चलिए फिर से शुरू करते हैं: मुझे दबाइए और अपना काम बताइए।"
    )


def test_try_alone_translations() -> None:
    assert phrase(PhraseKey.TRY_ALONE, Language.HI) == (
        "अगली बार इसे खुद करके देखें; ज़रूरत हो तो बबल पर टैप करें।"
    )
    assert phrase(PhraseKey.TRY_ALONE, Language.KN) == (
        "ಮುಂದಿನ ಬಾರಿ ನೀವೇ ಪ್ರಯತ್ನಿಸಿ; ಸಹಾಯ ಬೇಕಾದರೆ ಬಬಲ್ ಮೇಲೆ ಟ್ಯಾಪ್ ಮಾಡಿ."
    )


@pytest.mark.parametrize("key", PhraseKey)
@pytest.mark.parametrize("language", TESTED)
def test_no_fixed_phrase_names_a_secret(key: PhraseKey, language: Language) -> None:
    text = phrase(key, language)
    assert text is not None
    assert not mentions_secret(text)


def test_cant_see_here_translations() -> None:
    # B3: the verifier rejected every reply, so nothing on this screen can be pointed at.
    assert phrase(PhraseKey.CANT_SEE_HERE, Language.HI) == (
        "मुझे पक्का नहीं पता। इस स्क्रीन पर सही विकल्प पहचान में नहीं आ रहा है।"
    )
    assert phrase(PhraseKey.CANT_SEE_HERE, Language.KN) == (
        "ನನಗೆ ಖಚಿತವಿಲ್ಲ. ಈ ಸ್ಕ್ರೀನ್ ಮೇಲೆ ಸರಿಯಾದ ಆಯ್ಕೆಯನ್ನು ಗುರುತಿಸಲು ಆಗುತ್ತಿಲ್ಲ."
    )
