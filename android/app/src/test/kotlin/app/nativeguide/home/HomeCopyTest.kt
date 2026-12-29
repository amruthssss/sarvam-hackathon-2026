package app.nativeguide.home

import app.nativeguide.core.contract.Language
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HomeCopyTest {
    /**
     * Final review F4 (app review I-1): the first line no longer invites speaking the task on
     * NativeGuide's own home screen. The owner approved this one change on 28 Dec 2026; the other two
     * lines are the approved design's.
     */
    @Test
    fun howItWorksStartsInTheAppTheUserNeedsHelpWith() {
        assertEquals(
            listOf(
                "Open the app you need help with, then tap the bubble",
                "Tap the button that glows",
                "NativeGuide checks each step",
            ),
            HOW_IT_WORKS,
        )
    }

    /** P-AN (replaces spec 13.3's line): the key box's privacy line, verbatim. Encrypted, never "hashed". */
    @Test
    fun keyPrivacyLineIsVerbatim() {
        assertEquals(
            "Your key is stored encrypted on this phone. It is sent over a secure connection to the " +
                "NativeGuide server only to talk to Sarvam, and is never saved there or written to any log.",
            KEY_PRIVACY_NOTE,
        )
    }

    /** Spec 14.1: the typed-request switch. English verbatim; Hindi and Kannada are unreviewed drafts (U9). */
    @Test
    fun typedRequestSwitchCopy() {
        val english = TypedRequestCopy("Type my request instead of speaking", "Shows a Type button next to the microphone.")
        assertEquals(english, TypedRequestCopy.forLanguage(Language.EN))
        // L-AN: every language other than English has its own drafts; none falls back to English.
        val blocks = mapOf(
            Language.KN to '\u0C80'..'\u0CFF',
            Language.HI to '\u0900'..'\u097F',
            Language.BN to '\u0980'..'\u09FF',
            Language.GU to '\u0A80'..'\u0AFF',
            Language.ML to '\u0D00'..'\u0D7F',
            Language.MR to '\u0900'..'\u097F',
            Language.OD to '\u0B00'..'\u0B7F',
            Language.PA to '\u0A00'..'\u0A7F',
            Language.TA to '\u0B80'..'\u0BFF',
            Language.TE to '\u0C00'..'\u0C7F',
        )
        assertEquals(Language.entries.toSet() - Language.EN, blocks.keys)
        for ((language, block) in blocks) {
            val copy = TypedRequestCopy.forLanguage(language)
            for (text in listOf(copy.title, copy.helper)) {
                assertTrue(text !in listOf(english.title, english.helper), "${language.name}: $text")
                val letters = text.filter { it.isLetter() }
                assertTrue(letters.count { it in block } * 5 >= letters.length * 4, "${language.name}: mostly its own script: $text")
            }
            assertNotEquals(copy.title, copy.helper)
        }
    }
}
