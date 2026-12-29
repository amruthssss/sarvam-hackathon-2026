package app.nativeguide.overlay

import app.nativeguide.core.contract.Language
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Features B, E and G: the Stop button, its message, the quiet wait caption and the hidden-bubble notice, in 11 languages. */
class TaskControlTextTest {
    private val english = TaskControlLabels(
        stop = "Stop",
        stopped = "Stopped. Tap the bubble to ask something new.",
        waitingForApp = "Waiting for the app to open\u2026",
        hidden = "NativeGuide is hidden. Open the NativeGuide app to bring it back.",
    )

    private val fields = listOf<Pair<String, (TaskControlLabels) -> String>>(
        "stop" to { it.stop },
        "stopped" to { it.stopped },
        "waitingForApp" to { it.waitingForApp },
        "hidden" to { it.hidden },
    )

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
    fun englishIsTheOwnersWording() {
        assertEquals(english, TaskControlText.forLanguage(Language.EN))
    }

    @Test
    fun everyLabelIsNonBlankAndDistinctAcrossLanguages() {
        val all = Language.entries.map { TaskControlText.forLanguage(it) }
        for ((name, field) in fields) {
            val values = all.map(field)
            assertFalse(values.any { it.isBlank() }, "$name: no label may be blank: $values")
            assertEquals(Language.entries.size, values.toSet().size, "$name: labels must differ: $values")
            assertNotEquals(field(TaskControlText.forLanguage(Language.HI)), field(TaskControlText.forLanguage(Language.MR)), name)
        }
    }

    /** The app's name stays as it is written; everything else is in the language's own script. */
    @Test
    fun labelsAreWrittenInTheLanguageScript() {
        var checked = 0
        for (language in Language.entries) {
            val block = scriptBlock(language) ?: continue
            checked++
            val labels = TaskControlText.forLanguage(language)
            for ((name, field) in fields) {
                val letters = field(labels).replace("NativeGuide", "").filter { it.isLetter() }
                val inBlock = letters.count { it in block }
                assertTrue(letters.isNotEmpty() && inBlock * 5 >= letters.length * 4, "${language.name}.$name: ${field(labels)}")
                assertNotEquals(field(english), field(labels), "${language.name}.$name must not fall back to English")
            }
            assertTrue("NativeGuide" in labels.hidden, "${language.name}: the notice names the app to open")
        }
        assertEquals(10, checked)
    }
}
