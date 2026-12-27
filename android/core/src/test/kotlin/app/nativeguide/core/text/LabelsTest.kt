package app.nativeguide.core.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LabelsTest {
    private fun String.codePointTotal(): Int = codePointCount(0, length)

    @Test
    fun collapsesWhitespace() {
        assertEquals("Network & internet", Labels.normalise("  Network\n&\u00A0internet \t"))
    }

    /** Every character Python's `str.split()` treats as whitespace, as the backend does. */
    @Test
    fun collapsesTheSameWhitespaceAsTheBackend() {
        val whitespace = "\u0009\u000A\u000B\u000C\u000D\u001C\u001D\u001E\u001F\u0020\u0085\u00A0" +
            "\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200A\u2028\u2029" +
            "\u202F\u205F\u3000"
        for (space in whitespace) {
            assertEquals("a b", Labels.normalise("a$space${space}b"), "U+%04X".format(space.code))
        }
    }

    @Test
    fun keepsCharactersTheBackendDoesNotTreatAsWhitespace() {
        for (kept in "\u180E\u200B\u200C\u200D\u2060\uFEFF") {
            assertEquals("a${kept}b", Labels.normalise("a${kept}b"), "U+%04X".format(kept.code))
        }
    }

    @Test
    fun appliesNfc() {
        assertEquals("\u00E9", Labels.normalise("e\u0301"))
    }

    @Test
    fun nullAndBlank() {
        assertEquals("", Labels.normalise(null))
        assertEquals("", Labels.normalise(" \n "))
    }

    @Test
    fun truncatesTo300CodePoints() {
        assertEquals(300, Labels.normalise("a".repeat(400)).length)

        val result = Labels.normalise("a".repeat(299) + "😀😀")

        assertEquals("a".repeat(299) + "😀", result)
        assertEquals(300, result.codePointTotal())
        assertFalse(Character.isHighSurrogate(result.last()))
    }

    @Test
    fun countsCodePointsNotUtf16Units() {
        assertEquals("😀".repeat(300), Labels.normalise("😀".repeat(300)))
    }

    @Test
    fun countsCodePointsAfterNfc() {
        assertEquals("\u00E9".repeat(300), Labels.normalise("e\u0301".repeat(400)))
    }

    @Test
    fun truncatedLabelHasNoTrailingSpace() {
        assertEquals("a".repeat(299), Labels.normalise("a".repeat(299) + " b"))
    }

    @Test
    fun truncatesIndic() {
        val kannada = "ಕನ್ನಡ".repeat(80)
        assertEquals(400, kannada.codePointTotal())

        assertEquals(300, Labels.normalise(kannada).codePointTotal())
    }

    @Test
    fun matchesIgnoringJoiners() {
        assertTrue(Labels.matches("ಪಾಸ್\u200Cವರ್ಡ್", "ಪಾಸ್ವರ್ಡ್"))
        assertTrue(Labels.matches("ಪಾಸ್\u200Dವರ್ಡ್", "ಪಾಸ್ವರ್ಡ್"))
        assertTrue(Labels.matches("Font\nsize", "Font size"))
        assertFalse(Labels.matches("Display", "Displays"))
    }
}
