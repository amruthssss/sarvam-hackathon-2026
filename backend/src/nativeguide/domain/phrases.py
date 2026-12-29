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
    STEP_CAP = "step_cap"
    TRY_ALONE = "try_alone"
    ON_IT = "on_it"
    I_HEARD = "i_heard"
    ONE_MOMENT = "one_moment"
    CANT_SEE_HERE = "cant_see_here"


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
    PhraseKey.STEP_CAP: (
        "This is taking many steps. Let's start again: tap me and tell me your task."
    ),
    PhraseKey.TRY_ALONE: "Next time, try it yourself; tap the bubble if you need me.",
    PhraseKey.ON_IT: "Okay. I'm looking at your screen.",
    PhraseKey.I_HEARD: "I heard: {transcript}. Is that right?",
    PhraseKey.ONE_MOMENT: "One moment.",
    PhraseKey.CANT_SEE_HERE: "I'm not sure. I can't identify the correct option on this screen.",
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
    PhraseKey.STEP_CAP: ("ಇದಕ್ಕೆ ತುಂಬಾ ಹಂತಗಳು ಆಗುತ್ತಿವೆ. ಮತ್ತೆ ಶುರು ಮಾಡೋಣ: ನನ್ನನ್ನು ಒತ್ತಿ, ನಿಮ್ಮ ಕೆಲಸವನ್ನು ಹೇಳಿ."),
    PhraseKey.TRY_ALONE: "ಮುಂದಿನ ಬಾರಿ ನೀವೇ ಪ್ರಯತ್ನಿಸಿ; ಸಹಾಯ ಬೇಕಾದರೆ ಬಬಲ್ ಮೇಲೆ ಟ್ಯಾಪ್ ಮಾಡಿ.",
    PhraseKey.ON_IT: "ಸರಿ. ನಿಮ್ಮ ಸ್ಕ್ರೀನ್ ನೋಡುತ್ತಿದ್ದೇನೆ.",
    PhraseKey.I_HEARD: "ನನಗೆ ಕೇಳಿಸಿದ್ದು: {transcript}. ಇದು ಸರಿಯೇ?",
    PhraseKey.ONE_MOMENT: "ಒಂದು ಕ್ಷಣ.",
    PhraseKey.CANT_SEE_HERE: "ನನಗೆ ಖಚಿತವಿಲ್ಲ. ಈ ಸ್ಕ್ರೀನ್ ಮೇಲೆ ಸರಿಯಾದ ಆಯ್ಕೆಯನ್ನು ಗುರುತಿಸಲು ಆಗುತ್ತಿಲ್ಲ.",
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
    PhraseKey.STEP_CAP: (
        "इसमें बहुत सारे कदम हो रहे हैं। चलिए फिर से शुरू करते हैं: मुझे दबाइए और अपना काम बताइए।"
    ),
    PhraseKey.TRY_ALONE: "अगली बार इसे खुद करके देखें; ज़रूरत हो तो बबल पर टैप करें।",
    PhraseKey.ON_IT: "ठीक है। अब आपकी स्क्रीन देखी जा रही है।",
    PhraseKey.I_HEARD: "सुनाई दिया: {transcript}. क्या यह सही है?",
    PhraseKey.ONE_MOMENT: "एक पल रुकिए।",
    PhraseKey.CANT_SEE_HERE: "मुझे पक्का नहीं पता। इस स्क्रीन पर सही विकल्प पहचान में नहीं आ रहा है।",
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
