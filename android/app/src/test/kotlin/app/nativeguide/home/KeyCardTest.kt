package app.nativeguide.home

import app.nativeguide.net.KeyCheckStatus
import app.nativeguide.settings.FakeCipher
import app.nativeguide.settings.KeyStatus
import app.nativeguide.settings.KeyVault
import app.nativeguide.settings.MapStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
        assertEquals(KeyLine("Your key works.", good = true), works.line)
        assertEquals(KeyStatus.SAVED, works.keyStatus)
        assertEquals(KeyLine(KeyCheckStatus.KEY_INVALID.message, good = false), rejected.line)
        assertEquals(KeyStatus.SAVED, rejected.keyStatus)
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
