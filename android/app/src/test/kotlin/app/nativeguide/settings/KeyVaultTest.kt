package app.nativeguide.settings

import java.util.Base64
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The real cipher is the Android Keystore, which the JVM tests cannot reach; this one only reverses.
 * It counts opens, and notes the thread of the last one.
 */
internal class FakeCipher : SecretCipher {
    var failEncrypt = false
    var failDecrypt = false
    var decrypts = 0
    var decryptThread: Thread? = null

    override fun encrypt(plain: String): String {
        if (failEncrypt) throw IllegalStateException("keystore unavailable")
        return "sealed:" + Base64.getEncoder().encodeToString(plain.reversed().toByteArray())
    }

    override fun decrypt(blob: String): String? {
        decrypts++
        decryptThread = Thread.currentThread()
        if (failDecrypt || !blob.startsWith("sealed:")) return null
        return String(Base64.getDecoder().decode(blob.removePrefix("sealed:"))).reversed()
    }
}

class KeyVaultTest {
    // Made up: not a real key.
    private val key = "sk_test_fake_0123456789abcdef"
    private val store = MapStore()
    private val cipher = FakeCipher()
    private val vault = KeyVault(store, cipher)

    @Test
    fun removeKeyClearsStorage() {
        assertTrue(vault.save(key))
        assertTrue(vault.hasKey())
        assertEquals(key, vault.load())
        // Only the cipher's output is kept, never the key itself.
        assertEquals(1, store.map.size)
        assertFalse(store.map.values.any { key in it })

        vault.remove()

        assertTrue(store.map.isEmpty())
        assertFalse(vault.hasKey())
        assertNull(vault.load())
    }

    @Test
    fun savedKeyIsTrimmedAndMustBeAHeaderSafeValue() {
        assertTrue(vault.save("  $key \n"))
        assertEquals(key, vault.load())

        // Each of these is refused and leaves the saved key as it was.
        for (bad in listOf("", "   ", "short", "sk_test has space", "sk_test_\u00e9_0123456789", "sk_test\t0123456789")) {
            assertFalse(vault.save(bad), bad)
            assertEquals(key, vault.load())
        }
        assertEquals(null, SarvamKey.normalize("x".repeat(SarvamKey.MAX_LENGTH + 1)))
        assertEquals(key, SarvamKey.normalize(" $key "))
    }

    @Test
    fun failedEncryptionSavesNothingAndDoesNotThrow() {
        cipher.failEncrypt = true

        assertFalse(vault.save(key))
        assertTrue(store.map.isEmpty())
    }

    @Test
    fun unreadableBlobReadsAsNoKey() {
        assertTrue(vault.save(key))
        cipher.failDecrypt = true

        // A later start of the app, say, with the Keystore key gone: the blob cannot be opened.
        assertNull(KeyVault(store, cipher).load())
    }

    @Test
    fun loadDecryptsOnlyWhenTheSavedKeyChanges() {
        assertTrue(vault.save(key))
        // Another vault over the same file, as the guide service has.
        val other = KeyVault(store, cipher)

        repeat(3) { assertEquals(key, other.load()) }
        repeat(3) { assertEquals(key, vault.load()) } // the vault that saved it already holds it

        assertEquals(1, cipher.decrypts)

        val newer = "sk_test_fake_newer_9876543210"
        assertTrue(vault.save(newer))
        repeat(3) { assertEquals(newer, other.load()) }
        assertEquals(2, cipher.decrypts)

        vault.remove()
        assertNull(other.load())
    }

    @Test
    fun unreadableSavedKeyIsReportedAsUnreadable() {
        assertEquals(KeyStatus.NONE, vault.status())
        assertTrue(vault.save(key))
        assertEquals(KeyStatus.SAVED, vault.status())

        cipher.failDecrypt = true
        val afterRestart = KeyVault(store, cipher)

        assertEquals(KeyStatus.UNREADABLE, afterRestart.status())
        assertTrue(afterRestart.hasKey())
        assertNull(afterRestart.load())
        // A failed open is not remembered: once the key can be opened again, it is.
        cipher.failDecrypt = false
        assertEquals(KeyStatus.SAVED, afterRestart.status())
    }

    @Test
    fun vaultNeverShowsTheKey() {
        assertTrue(vault.save(key))

        assertFalse(key in vault.toString())
        assertEquals("\u2022\u2022\u2022\u2022", SarvamKey.MASK)
    }
}
