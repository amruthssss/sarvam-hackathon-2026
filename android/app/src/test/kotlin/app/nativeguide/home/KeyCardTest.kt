package app.nativeguide.home

import app.nativeguide.net.KeyCheckStatus
import app.nativeguide.settings.FakeCipher
import app.nativeguide.settings.KeyStatus
import app.nativeguide.settings.KeyVault
import app.nativeguide.settings.MapStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test

/** A6 fix round 1: what the key card says, worked out without the screen. */
class KeyCardTest {
    // Made up: not a real key.
    private val key = "sk_test_fake_0123456789abcdef"
    private val store = MapStore()
    private val cipher = FakeCipher()

    @Test
    fun savedKeyLineNeverClaimsAnUnreadableKey() {
        assertEquals("No key saved yet", keyStatusText(KeyStatus.NONE))
        assertEquals("Key saved: \u2022\u2022\u2022\u2022", keyStatusText(KeyStatus.SAVED))
        assertEquals(
            "Your saved key could not be opened. Please remove it and save it again.",
            keyStatusText(KeyStatus.UNREADABLE),
        )
    }

    @Test
    fun checkWithAnUnreadableKeyAsksToSaveItAgain() {
        KeyVault(store, cipher).save(key)
        cipher.failDecrypt = true

        val result = checkSavedKey(KeyVault(store, cipher)) { fail("the server must not be asked without a key") }

        assertEquals(
            KeyLine("Your saved key could not be opened. Please remove it and save it again.", good = false),
            result.line,
        )
        assertEquals(KeyStatus.UNREADABLE, result.keyStatus)
    }

    @Test
    fun checkOpensTheSavedKeyAndShowsTheServersAnswer() {
        KeyVault(store, cipher).save(key)
        var sent: String? = null

        val works = checkSavedKey(KeyVault(store, cipher)) {
            sent = it
            KeyCheckStatus.OK
        }
        val rejected = checkSavedKey(KeyVault(store, cipher)) { KeyCheckStatus.KEY_INVALID }

        assertEquals(key, sent)
        // v2-D: a key that passed the test says so, with what it means; a failure keeps its own line.
        assertEquals(KeyLine("Tested and encrypted", good = true, detail = TESTED_DETAIL), works.line)
        assertEquals(KeyStatus.SAVED, works.keyStatus)
        assertEquals(KeyLine(KeyCheckStatus.KEY_INVALID.message, good = false), rejected.line)
        assertEquals(KeyStatus.SAVED, rejected.keyStatus)
    }

    /** v2-D: the button is "Test key"; a passed test reads "Tested and encrypted"; no part of the key is shown. */
    @Test
    fun testKeyCopy() {
        assertEquals("Test key", TEST_KEY_LABEL)
        assertEquals("Testing\u2026", TESTING)
        assertEquals("Tested and encrypted", TESTED_AND_ENCRYPTED)
        assertEquals(
            "The NativeGuide server and Sarvam accepted your key. It is stored encrypted on this phone.",
            TESTED_DETAIL,
        )
        // The home screen uses the constants: the old wording is gone from the key card's sources.
        val home = java.io.File(System.getProperty("repo.dir"), "android/app/src/main/kotlin/app/nativeguide/home")
        for (name in listOf("HomeScreen.kt", "KeyCard.kt", "DevSetupCopy.kt")) {
            val text = java.io.File(home, name).readText()
            assertFalse("Check key" in text, name)
            assertFalse("Checking\\u2026" in text || "Checking\u2026" in text, name)
        }
        assertTrue("Text(TEST_KEY_LABEL)" in java.io.File(home, "HomeScreen.kt").readText())

        // No line the card can show quotes the key, whatever the server said.
        KeyVault(store, cipher).save(key)
        for (status in KeyCheckStatus.entries) {
            for (dev in listOf(false, true)) {
                val line = checkSavedKey(KeyVault(store, cipher), dev) { status }.line
                assertFalse(key.take(6) in line.text || key.takeLast(6) in line.text, status.name)
                assertFalse(line.detail?.let { key.take(6) in it || key.takeLast(6) in it } ?: false, status.name)
                assertEquals(if (status == KeyCheckStatus.OK) TESTED_DETAIL else null, line.detail, status.name)
            }
        }
    }

    @Test
    fun checkWithNoSavedKeyAsksForOne() {
        val result = checkSavedKey(KeyVault(store, cipher)) { fail("the server must not be asked without a key") }

        assertEquals(KeyLine(KeyCheckStatus.KEY_REQUIRED.message, good = false), result.line)
        assertEquals(KeyStatus.NONE, result.keyStatus)
    }

    @Test
    fun wakingUpNoteAfterFiveSeconds() {
        assertNull(checkingNote(0))
        assertNull(checkingNote(4_999))
        assertEquals("The server may be waking up; this can take a minute.", checkingNote(5_000))
        assertEquals("The server may be waking up; this can take a minute.", checkingNote(90_000))
    }
}
