package app.nativeguide.audio

import app.nativeguide.core.contract.Language
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Follow-up 2: the listening sheet's words follow the session language, like the home switch. */
class SheetTextTest {
    private val english = SheetLabels(
        title = "Speak your request",
        titleTyping = "Speak or type your request",
        tapToSpeak = "Tap to speak",
        listening = "Listening\u2026",
        done = "Done",
        cancel = "Cancel",
        type = "Type",
        hint = "What do you want to do?",
        send = "Send",
        newTaskTitle = "Start a new task?",
        keepGoing = "Keep going",
    )

    private fun fields(labels: SheetLabels) = listOf(
        labels.title, labels.titleTyping, labels.tapToSpeak, labels.listening, labels.done,
        labels.cancel, labels.type, labels.hint, labels.send, labels.newTaskTitle, labels.keepGoing,
    )

    @Test
    fun englishIsTheSheetsWording() {
        assertEquals(english, SheetText.forLanguage(Language.EN))
    }

    /** L-AN: every language other than English has its own drafts; none falls back to English. */
    @Test
    fun everyLanguageHasDraftsInItsOwnScript() {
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
            val labels = SheetText.forLanguage(language)
            for ((own, en) in fields(labels).zip(fields(english))) {
                assertTrue(own.isNotBlank(), "${language.name}: blank")
                assertNotEquals(en, own, "${language.name}: falls back to English")
                val letters = own.filter { it.isLetter() }
                assertTrue(letters.count { it in block } * 5 >= letters.length * 4, "${language.name}: mostly its own script: $own")
            }
            assertEquals(fields(labels).size, fields(labels).toSet().size, "${language.name}: every label differs")
        }
    }

    @Test
    fun theBridgeCarriesTheSessionLanguage() {
        val gen = ListenSheetBridge.open(ListenSheetBridge.Callbacks({}, {}, {}, {}, language = Language.KN))
        assertEquals(Language.KN, ListenSheetBridge.language(gen))
        assertEquals(Language.EN, ListenSheetBridge.language(gen + 1)) // another sheet's activity
        ListenSheetBridge.close()
        assertEquals(Language.EN, ListenSheetBridge.language(gen))
    }
}
