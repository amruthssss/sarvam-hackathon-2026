package app.nativeguide.settings

import app.nativeguide.apps.AppMemory
import app.nativeguide.privacy.PrivacyConsent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** P-AN + v2-C: Withdraw consent removes the key, the remembered app list and the agreement. */
class WithdrawConsentTest {
    @Test
    fun withdrawDeletesTheKeyTheAppListAndTheAgreement() {
        val prefs = MapStore()
        val secrets = MapStore()
        val vault = KeyVault(secrets, FakeCipher())
        val apps = AppMemory(prefs)
        val consent = PrivacyConsent(prefs)
        val installId = InstallId(prefs)
        consent.agree()
        vault.save("sk_test_fake_0123456789abcdef") // made up: not a real key
        apps.remember(listOf("Ola", "Chrome"))
        val id = installId.get()

        withdrawConsent(vault, apps, consent)

        assertFalse(vault.hasKey())
        assertFalse(apps.optedIn())
        assertEquals(emptyList<String>(), apps.apps())
        assertFalse(consent.agreed())
        assertTrue(secrets.map.isEmpty())
        // Only the anonymous install id stays, as before (spec 13.2): it is not personal data.
        assertEquals(mapOf(InstallId.NAME to id), prefs.map.toMap())
    }
}
