"""Fixed lines spoken without a model call, pre-synthesised to speech at startup."""

from enum import StrEnum

from nativeguide.domain.models import Language


class PhraseKey(StrEnum):
    REFUSED = "refused"
    USER_INPUT = "user_input"
    CANNOT_SEE = "cannot_see"
    NEED_USER = "need_user"
    WELL_DONE = "well_done"
    TASK_DONE = "task_done"
    GOAL_WITHHELD = "goal_withheld"


ENGLISH: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "For your safety, I don't guide inside banking or payment apps. "
        "Please ask someone you trust."
    ),
    PhraseKey.USER_INPUT: "Please type it yourself. I will wait.",
    PhraseKey.CANNOT_SEE: ("I can't read this screen yet. Please wait a moment and tap me again."),
    PhraseKey.NEED_USER: ("I'm not sure about the next step. Can you tell me what you see?"),
    PhraseKey.WELL_DONE: "Well done.",
    PhraseKey.TASK_DONE: "All done. Well done!",
    PhraseKey.GOAL_WITHHELD: (
        "For your safety, I did not keep that. Please say only what you want to do."
    ),
}
"""Source texts. Untested languages are translated from these."""

# translation: unreviewed
_KANNADA: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "ನಿಮ್ಮ ಸುರಕ್ಷತೆಗಾಗಿ, ಬ್ಯಾಂಕ್ ಅಥವಾ ಹಣ ಪಾವತಿಯ ಆ್ಯಪ್ ಒಳಗೆ ನಾನು ದಾರಿ ತೋರಿಸುವುದಿಲ್ಲ. ದಯವಿಟ್ಟು ನೀವು ನಂಬುವವರನ್ನು ಕೇಳಿ."
    ),
    PhraseKey.USER_INPUT: "ದಯವಿಟ್ಟು ನೀವೇ ಟೈಪ್ ಮಾಡಿ. ನಾನು ಕಾಯುತ್ತೇನೆ.",
    PhraseKey.CANNOT_SEE: ("ಈ ಸ್ಕ್ರೀನ್ ಅನ್ನು ನನಗೆ ಇನ್ನೂ ಓದಲು ಆಗುತ್ತಿಲ್ಲ. ದಯವಿಟ್ಟು ಸ್ವಲ್ಪ ಕಾದು, ನನ್ನನ್ನು ಮತ್ತೆ ಒತ್ತಿ."),
    PhraseKey.NEED_USER: ("ಮುಂದೆ ಏನು ಮಾಡಬೇಕು ಎಂದು ನನಗೆ ಖಚಿತವಿಲ್ಲ. ನಿಮಗೆ ಏನು ಕಾಣಿಸುತ್ತಿದೆ ಎಂದು ಹೇಳುತ್ತೀರಾ?"),
    PhraseKey.WELL_DONE: "ತುಂಬಾ ಚೆನ್ನಾಗಿ ಮಾಡಿದಿರಿ.",
    PhraseKey.TASK_DONE: "ಎಲ್ಲಾ ಮುಗಿಯಿತು. ತುಂಬಾ ಚೆನ್ನಾಗಿ ಮಾಡಿದಿರಿ!",
    PhraseKey.GOAL_WITHHELD: (
        "ನಿಮ್ಮ ಸುರಕ್ಷತೆಗಾಗಿ ನಾನು ಅದನ್ನು ಇಟ್ಟುಕೊಂಡಿಲ್ಲ. ದಯವಿಟ್ಟು ನೀವು ಏನು ಮಾಡಬೇಕು ಎಂಬುದನ್ನು ಮಾತ್ರ ಹೇಳಿ."
    ),
}

# translation: unreviewed
# Worded to avoid first-person verb gender, since the speaker voice is configurable.
_HINDI: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "आपकी सुरक्षा के लिए, मुझे बैंक या पेमेंट वाले ऐप के अंदर रास्ता बताने की अनुमति नहीं है। "
        "कृपया किसी भरोसेमंद व्यक्ति से पूछिए।"
    ),
    PhraseKey.USER_INPUT: "कृपया इसे आप खुद टाइप कीजिए। तब तक इंतज़ार रहेगा।",
    PhraseKey.CANNOT_SEE: ("अभी यह स्क्रीन पढ़ी नहीं जा रही है। कृपया थोड़ा रुकिए और मुझे फिर से दबाइए।"),
    PhraseKey.NEED_USER: (
        "अगला कदम क्या है, यह मुझे पक्का नहीं पता। क्या आप बता सकते हैं कि आपको क्या दिख रहा है?"
    ),
    PhraseKey.WELL_DONE: "बहुत बढ़िया।",
    PhraseKey.TASK_DONE: "सब हो गया। बहुत बढ़िया!",
    PhraseKey.GOAL_WITHHELD: (
        "आपकी सुरक्षा के लिए मैंने वह नहीं रखा। कृपया सिर्फ़ बताइए कि आप क्या करना चाहते हैं।"
    ),
}

_FIXED: dict[Language, dict[PhraseKey, str]] = {
    Language.EN: ENGLISH,
    Language.KN: _KANNADA,
    Language.HI: _HINDI,
}


def phrase(key: PhraseKey, language: Language) -> str | None:
    """Return the fixed line, or None when the language is untested."""
    texts = _FIXED.get(language)
    return None if texts is None else texts[key]
