package app.nativeguide.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DemoTokenTest {
    private val stored = "s".repeat(16)

    @Test
    fun requiresSixteenCharacters() {
        assertFalse(DemoToken.isValid("a".repeat(15)))
        assertTrue(DemoToken.isValid("a".repeat(16)))
    }

    @Test
    fun rejectsWhitespaceAndControlCharacters() {
        assertFalse(DemoToken.isValid("abcdefgh ijklmnop"))
        assertFalse(DemoToken.isValid("abcdefgh\nijklmnop"))
    }

    @Test
    fun emptyEntryKeepsTheStoredToken() {
        assertEquals(stored, DemoToken.toSave("", stored))
        assertNull(DemoToken.toSave("", null))
    }

    @Test
    fun enteredTokenReplacesTheStoredOneOnlyWhenValid() {
        assertEquals("n".repeat(16), DemoToken.toSave("n".repeat(16), stored))
        assertNull(DemoToken.toSave("short", stored))
    }
}
