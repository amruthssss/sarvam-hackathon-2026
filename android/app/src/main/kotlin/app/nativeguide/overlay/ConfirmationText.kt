package app.nativeguide.overlay

import app.nativeguide.core.contract.Language

/** The goal confirmation and its outcome messages, in the session language (P3-L). */
data class ConfirmationLabels(
    val heard: String,
    val confirm: String,
    val reject: String,
    val tryAgain: String,
    val sayOnlyTheTask: String,
    val connectionProblem: String,
)

/** Not Android resources: these follow the session language, not the device locale. */
object ConfirmationText {
    // Drafts: the Hindi and Kannada strings need a native speaker's check (U9).
    private val english = ConfirmationLabels(
        heard = "I heard:",
        confirm = "Yes, that's right",
        reject = "No, try again",
        tryAgain = "Tap the bubble and say it again.",
        sayOnlyTheTask = "Please say only what you want to do. Never say a code or password.",
        connectionProblem = "Connection problem. Tap the bubble to try again.",
    )

    private val hindi = ConfirmationLabels(
        heard = "मैंने सुना:",
        confirm = "हाँ, सही है",
        reject = "नहीं, फिर से बोलें",
        tryAgain = "बबल पर टैप करें और फिर से बोलें।",
        sayOnlyTheTask = "सिर्फ़ बताइए कि आप क्या करना चाहते हैं। कोई कोड या पासवर्ड कभी न बोलें।",
        connectionProblem = "कनेक्शन में समस्या है। फिर से कोशिश करने के लिए बबल पर टैप करें।",
    )

    private val kannada = ConfirmationLabels(
        heard = "ನಾನು ಕೇಳಿದ್ದು:",
        confirm = "ಹೌದು, ಸರಿ",
        reject = "ಇಲ್ಲ, ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ",
        tryAgain = "ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ ಮತ್ತೆ ಹೇಳಿ.",
        sayOnlyTheTask = "ನೀವು ಏನು ಮಾಡಬೇಕೆಂದಿದ್ದೀರಿ ಎಂಬುದನ್ನು ಮಾತ್ರ ಹೇಳಿ. ಯಾವುದೇ ಕೋಡ್ ಅಥವಾ ಪಾಸ್‌ವರ್ಡ್ ಹೇಳಬೇಡಿ.",
        connectionProblem = "ಸಂಪರ್ಕ ಸಮಸ್ಯೆ. ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಲು ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ.",
    )

    fun forLanguage(language: Language): ConfirmationLabels = when (language) {
        Language.KN -> kannada
        Language.HI -> hindi
        else -> english
    }
}
