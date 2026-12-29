package app.nativeguide.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Seals a short secret into a text blob and opens it again. The app's one is [KeystoreCipher]; the JVM
 * tests use a fake. An implementation never logs, and never puts the plain text in an exception.
 */
interface SecretCipher {
    fun encrypt(plain: String): String

    /** Null when the blob cannot be opened: damaged, or sealed by a key that is gone. */
    fun decrypt(blob: String): String?
}

/** The rules for a Sarvam API key typed or pasted into the app. */
object SarvamKey {
    const val MIN_LENGTH = 8
    const val MAX_LENGTH = 256

    /** What the app shows for a saved key. The key itself is never shown again. */
    const val MASK = "\u2022\u2022\u2022\u2022"

    /**
     * The key to keep, or null when it cannot be one. Surrounding spaces and line breaks from a paste are
     * dropped. What is left must be visible ASCII, because it is sent as an HTTP header value.
     */
    fun normalize(raw: String): String? {
        val key = raw.trim()
        if (key.length !in MIN_LENGTH..MAX_LENGTH) return null
        return key.takeIf { text -> text.all { it in '!'..'~' } }
    }
}

/** Whether a key is saved, and whether it can be opened ([KeyVault.status]). */
enum class KeyStatus { NONE, SAVED, UNREADABLE }

/**
 * The person's own Sarvam API key (spec 13.3). Only [SecretCipher]'s blob is stored, in its own
 * preference file ([PREFS_FILE]), which backups and device transfers exclude. Nothing here logs, and
 * the key is in no exception, no result and no [toString].
 *
 * An opened key is kept in memory with the blob it came from, so [load] opens the Keystore again only
 * when the stored blob has changed (a new save from any vault over the same file). Sealing and opening
 * use the Keystore, so call [save], [load] and [status] off the main thread. A failed open is not kept.
 */
class KeyVault(private val store: KeyValueStore, private val cipher: SecretCipher) {
    private var openedBlob: String? = null
    private var openedKey: String? = null

    /** False when [key] is not a usable key or the phone could not seal it; the saved key then stays. */
    @Synchronized
    fun save(key: String): Boolean {
        val normalized = SarvamKey.normalize(key) ?: return false
        val blob = try {
            cipher.encrypt(normalized)
        } catch (_: Exception) {
            // A Keystore failure. Its message never holds the key, but nothing is kept from it either.
            return false
        }
        store.put(BLOB, blob)
        openedBlob = blob
        openedKey = normalized
        return true
    }

    /** The saved key, or null when there is none or it cannot be opened. */
    @Synchronized
    fun load(): String? {
        val blob = store.get(BLOB)
        if (blob == null) {
            forget()
            return null
        }
        if (blob == openedBlob) return openedKey
        val key = try {
            cipher.decrypt(blob)
        } catch (_: Exception) {
            null
        }
        if (key == null) {
            forget()
        } else {
            openedBlob = blob
            openedKey = key
        }
        return key
    }

    /** Whether a key is saved. Reads no secret, so the app can show [SarvamKey.MASK] without opening it. */
    fun hasKey(): Boolean = store.get(BLOB) != null

    /** [KeyStatus.UNREADABLE] when a key is saved but cannot be opened, say after the Keystore key was lost. */
    @Synchronized
    fun status(): KeyStatus = when {
        !hasKey() -> KeyStatus.NONE
        load() != null -> KeyStatus.SAVED
        else -> KeyStatus.UNREADABLE
    }

    @Synchronized
    fun remove() {
        store.remove(BLOB)
        forget()
    }

    private fun forget() {
        openedBlob = null
        openedKey = null
    }

    override fun toString(): String = "KeyVault"

    companion object {
        /** The preference file that holds only the sealed key. Named in `data_extraction_rules.xml`. */
        const val PREFS_FILE = "nativeguide_secrets"

        private const val BLOB = "sarvam_key_blob"
    }
}

/**
 * [SecretCipher] over the Android Keystore: AES-256 in GCM mode with no padding, under a key that is
 * created inside the Keystore and can never be exported. The Keystore picks a fresh random IV for every
 * seal. The blob is base64 of the 12-byte IV followed by the ciphertext and its 16-byte tag.
 */
class KeystoreCipher(private val alias: String = ALIAS) : SecretCipher {
    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: newKey())
        val iv = cipher.iv
        check(iv.size == IV_BYTES) { "unexpected IV length" }
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(iv + sealed)
    }

    override fun decrypt(blob: String): String? = try {
        val bytes = Base64.getDecoder().decode(blob)
        if (bytes.size <= IV_BYTES + TAG_BITS / 8) {
            null
        } else {
            val key = existingKey()
            if (key == null) {
                null
            } else {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
                String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
            }
        }
    } catch (_: Exception) {
        // A damaged blob, a failed tag check or a Keystore error. None of them holds the key.
        null
    }

    private fun existingKey(): SecretKey? {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        return store.getKey(alias, null) as? SecretKey
    }

    private fun newKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(spec)
        return generator.generateKey()
    }

    private companion object {
        const val ALIAS = "nativeguide_sarvam_key"
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
