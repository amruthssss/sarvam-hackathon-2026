package app.nativeguide.overlay

import app.nativeguide.core.contract.Language
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class ConfirmationTextTest {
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

    @Test
    fun kannadaHindiAndEnglishHaveTheirOwnLabels() {
        assertEquals(kannada, ConfirmationText.forLanguage(Language.KN))
        assertEquals(hindi, ConfirmationText.forLanguage(Language.HI))
        assertEquals(english, ConfirmationText.forLanguage(Language.EN))
    }

    @Test
    fun everyLabelIsNonBlankAndDistinctAcrossTheThreeLanguages() {
        val all = listOf(Language.KN, Language.HI, Language.EN).map { ConfirmationText.forLanguage(it) }
        val fields = listOf<(ConfirmationLabels) -> String>(
            { it.heard }, { it.confirm }, { it.reject },
            { it.tryAgain }, { it.sayOnlyTheTask }, { it.connectionProblem },
        )
        for (field in fields) {
            val values = all.map(field)
            assertFalse(values.any { it.isBlank() })
            assertEquals(3, values.toSet().size, "labels must differ: $values")
        }
    }

    @Test
    fun untestedLanguagesUseEnglish() {
        val untested = Language.entries.filter { !it.tested }
        assertEquals(8, untested.size)
        for (language in untested) assertEquals(english, ConfirmationText.forLanguage(language), language.name)
    }
}
