package app.nativeguide.overlay

import app.nativeguide.core.contract.Language
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConfirmationTextTest {
    private val english = ConfirmationLabels(
        heard = "I heard:",
        confirm = "Yes, that's right",
        reject = "No, try again",
        tryAgain = "Tap the bubble and say it again.",
        sayOnlyTheTask = "Please say only what you want to do. Never say a code or password.",
        typeOnlyTheTask = "Please type only what you want to do. Never type a code or password.",
        noServer = "This app has no server set up yet.",
        typeAgain = "Tap the bubble and type it again.",
        boxDidNotOpen = "The request box did not open. Tap the bubble to try again.",
        connectionProblem = "Connection problem. Tap the bubble to try again.",
        closePanel = "Close the notification panel to continue.",
        unlockPhone = "Unlock the phone to continue.",
        openTheApp = "Open the app you need help with.",
        cannotSee = "I can't see that on this screen. Tap the bubble to try again.",
        replay = "Play again",
    )

    private val hindi = ConfirmationLabels(
        heard = "मैंने सुना:",
        confirm = "हाँ, सही है",
        reject = "नहीं, फिर से बोलें",
        tryAgain = "बबल पर टैप करें और फिर से बोलें।",
        sayOnlyTheTask = "सिर्फ़ बताइए कि आप क्या करना चाहते हैं। कोई कोड या पासवर्ड कभी न बोलें।",
        typeOnlyTheTask = "सिर्फ़ लिखिए कि आप क्या करना चाहते हैं। कोई कोड या पासवर्ड कभी न लिखें।",
        noServer = "इस ऐप में अभी कोई सर्वर सेट नहीं है।",
        typeAgain = "बबल पर टैप करें और फिर से लिखें।",
        boxDidNotOpen = "अनुरोध बॉक्स नहीं खुला। फिर से कोशिश करने के लिए बबल पर टैप करें।",
        connectionProblem = "कनेक्शन में समस्या है। फिर से कोशिश करने के लिए बबल पर टैप करें।",
        closePanel = "आगे बढ़ने के लिए सूचना पैनल बंद करें।",
        unlockPhone = "आगे बढ़ने के लिए फ़ोन अनलॉक करें।",
        openTheApp = "जिस ऐप में मदद चाहिए, उसे खोलें।",
        cannotSee = "मुझे यह इस स्क्रीन पर नहीं दिख रहा। फिर से कोशिश करने के लिए बबल पर टैप करें।",
        replay = "फिर से सुनें",
    )

    private val kannada = ConfirmationLabels(
        heard = "ನಾನು ಕೇಳಿದ್ದು:",
        confirm = "ಹೌದು, ಸರಿ",
        reject = "ಇಲ್ಲ, ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ",
        tryAgain = "ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ ಮತ್ತೆ ಹೇಳಿ.",
        sayOnlyTheTask = "ನೀವು ಏನು ಮಾಡಬೇಕೆಂದಿದ್ದೀರಿ ಎಂಬುದನ್ನು ಮಾತ್ರ ಹೇಳಿ. ಯಾವುದೇ ಕೋಡ್ ಅಥವಾ ಪಾಸ್‌ವರ್ಡ್ ಹೇಳಬೇಡಿ.",
        typeOnlyTheTask = "ನೀವು ಏನು ಮಾಡಬೇಕೆಂದಿದ್ದೀರಿ ಎಂಬುದನ್ನು ಮಾತ್ರ ಟೈಪ್ ಮಾಡಿ. ಯಾವುದೇ ಕೋಡ್ ಅಥವಾ ಪಾಸ್‌ವರ್ಡ್ ಟೈಪ್ ಮಾಡಬೇಡಿ.",
        noServer = "ಈ ಆ್ಯಪ್‌ನಲ್ಲಿ ಇನ್ನೂ ಯಾವುದೇ ಸರ್ವರ್ ಹೊಂದಿಸಿಲ್ಲ.",
        typeAgain = "ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ ಮತ್ತೆ ಟೈಪ್ ಮಾಡಿ.",
        boxDidNotOpen = "ವಿನಂತಿ ಬಾಕ್ಸ್ ತೆರೆಯಲಿಲ್ಲ. ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಲು ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ.",
        connectionProblem = "ಸಂಪರ್ಕ ಸಮಸ್ಯೆ. ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಲು ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ.",
        closePanel = "ಮುಂದುವರಿಯಲು ಅಧಿಸೂಚನೆ ಫಲಕವನ್ನು ಮುಚ್ಚಿ.",
        unlockPhone = "ಮುಂದುವರಿಯಲು ಫೋನ್ ಅನ್‌ಲಾಕ್ ಮಾಡಿ.",
        openTheApp = "ನಿಮಗೆ ಸಹಾಯ ಬೇಕಾದ ಆ್ಯಪ್ ತೆರೆಯಿರಿ.",
        cannotSee = "ಇದು ಈ ಸ್ಕ್ರೀನ್‌ನಲ್ಲಿ ನನಗೆ ಕಾಣುತ್ತಿಲ್ಲ. ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಲು ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ.",
        replay = "ಮತ್ತೆ ಕೇಳಿ",
    )

    private val fields = listOf<Pair<String, (ConfirmationLabels) -> String>>(
        "heard" to { it.heard },
        "confirm" to { it.confirm },
        "reject" to { it.reject },
        "tryAgain" to { it.tryAgain },
        "sayOnlyTheTask" to { it.sayOnlyTheTask },
        "typeOnlyTheTask" to { it.typeOnlyTheTask },
        "noServer" to { it.noServer },
        "typeAgain" to { it.typeAgain },
        "boxDidNotOpen" to { it.boxDidNotOpen },
        "connectionProblem" to { it.connectionProblem },
        "closePanel" to { it.closePanel },
        "unlockPhone" to { it.unlockPhone },
        "openTheApp" to { it.openTheApp },
        "cannotSee" to { it.cannotSee },
        "replay" to { it.replay },
    )

    /** The Unicode block a language's labels are written in. English has none to check. */
    private fun scriptBlock(language: Language): CharRange? = when (language) {
        Language.KN -> '\u0C80'..'\u0CFF'
        Language.HI, Language.MR -> '\u0900'..'\u097F'
        Language.EN -> null
        Language.BN -> '\u0980'..'\u09FF'
        Language.GU -> '\u0A80'..'\u0AFF'
        Language.ML -> '\u0D00'..'\u0D7F'
        Language.OD -> '\u0B00'..'\u0B7F'
        Language.PA -> '\u0A00'..'\u0A7F'
        Language.TA -> '\u0B80'..'\u0BFF'
        Language.TE -> '\u0C00'..'\u0C7F'
    }

    @Test
    fun kannadaHindiAndEnglishHaveTheirOwnLabels() {
        assertEquals(kannada, ConfirmationText.forLanguage(Language.KN))
        assertEquals(hindi, ConfirmationText.forLanguage(Language.HI))
        assertEquals(english, ConfirmationText.forLanguage(Language.EN))
    }

    @Test
    fun everyLabelIsNonBlankAndDistinctAcrossLanguages() {
        assertEquals(11, Language.entries.size)
        val all = Language.entries.map { ConfirmationText.forLanguage(it) }
        for ((name, field) in fields) {
            val values = all.map(field)
            assertFalse(values.any { it.isBlank() }, "$name: no label may be blank: $values")
            assertEquals(Language.entries.size, values.toSet().size, "$name: labels must differ: $values")
        }
        val hindiLabels = ConfirmationText.forLanguage(Language.HI)
        val marathiLabels = ConfirmationText.forLanguage(Language.MR)
        for ((name, field) in fields) {
            assertNotEquals(field(hindiLabels), field(marathiLabels), "$name: Hindi and Marathi must differ")
        }
    }

    @Test
    fun everyLanguageHasItsOwnLabels() {
        val nonEnglish = Language.entries.filter { it != Language.EN }
        assertEquals(10, nonEnglish.size)
        for (language in nonEnglish) {
            val labels = ConfirmationText.forLanguage(language)
            for ((name, field) in fields) {
                assertNotEquals(field(english), field(labels), "${language.name}.$name must not fall back to English")
            }
        }
    }

    @Test
    fun labelsAreWrittenInTheLanguageScript() {
        var checked = 0
        for (language in Language.entries) {
            val block = scriptBlock(language) ?: continue
            checked++
            val labels = ConfirmationText.forLanguage(language)
            for ((name, field) in fields) {
                val letters = field(labels).filter { it.isLetter() }
                val inBlock = letters.count { it in block }
                assertTrue(
                    letters.isNotEmpty() && inBlock * 5 >= letters.length * 4,
                    "${language.name}.$name: only $inBlock of ${letters.length} letters are in " +
                        "U+%04X..U+%04X".format(block.first.code, block.last.code),
                )
            }
        }
        assertEquals(10, checked)
    }
}
