package app.nativeguide.settings

import app.nativeguide.core.contract.Language
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * T2: the backend the app talks to. The person's build (dev settings off) uses only the URL baked in at
 * build time, https only, with no demo token. A dev-settings build may use a saved override.
 */
class EffectiveBackendTest {
    // Stand-ins: the real hosted URL lives only in the git-ignored local.properties.
    private val baked = "https://baked.example.org"
    private val override = "https://override.example.net"
    private val emulator = "http://10.0.2.2:8000"
    private val token = "t".repeat(DemoToken.MIN_LENGTH)
    private val kn = Language.KN.code

    private fun user(url: String = baked, debug: Boolean = false) = BuildSettings(url, showDevSettings = false, debug = debug)

    private fun dev(url: String = baked, debug: Boolean = true) = BuildSettings(url, showDevSettings = true, debug = debug)

    @Test
    fun effectiveUrlUsesBakedDefaultWhenDevSettingsOff() {
        assertEquals(BackendConfig(baked, "", Language.KN), effectiveConfigOf(null, null, kn, user()))
        assertEquals(BackendConfig(baked, "", Language.KN), effectiveConfigOf(null, null, kn, user(" $baked/ ")))
        // No language chosen yet, or an unknown one: English, as the screens already assume.
        assertEquals(BackendConfig(baked, "", Language.EN), effectiveConfigOf(null, null, null, user()))
        assertEquals(BackendConfig(baked, "", Language.EN), effectiveConfigOf(null, null, "xx-XX", user()))
        // Nothing baked in: no server.
        assertNull(effectiveConfigOf(null, null, kn, user("")))
        assertNull(effectiveConfigOf(null, null, kn, user("not a url")))
    }

    @Test
    fun savedOverrideIgnoredWhenDevSettingsOff() {
        // Left behind by an earlier dev build, say: neither the saved URL nor the demo token is used.
        assertEquals(BackendConfig(baked, "", Language.KN), effectiveConfigOf(override, token, kn, user()))
        assertEquals(BackendConfig(baked, "", Language.KN), effectiveConfigOf(override, token, kn, user(debug = true)))
        // And never as a fallback either.
        assertNull(effectiveConfigOf(override, token, kn, user("")))
        assertNull(effectiveConfigOf(emulator, null, kn, user("", debug = true)))
    }

    @Test
    fun savedOverrideUsedWhenDevSettingsOn() {
        assertEquals(BackendConfig(override, token, Language.KN), effectiveConfigOf(override, token, kn, dev()))
        assertEquals(BackendConfig(override, "", Language.KN), effectiveConfigOf(override, null, kn, dev()))
        assertEquals(BackendConfig(emulator, "", Language.KN), effectiveConfigOf(emulator, null, kn, dev()))
        // Without a usable override, the baked default.
        assertEquals(BackendConfig(baked, "", Language.KN), effectiveConfigOf(null, null, kn, dev()))
        assertEquals(BackendConfig(baked, "", Language.KN), effectiveConfigOf("not a url", null, kn, dev()))
        assertEquals(BackendConfig(emulator, "", Language.KN), effectiveConfigOf(null, null, kn, dev(emulator)))
        // A saved demo token that is not valid still gives no config, as before.
        assertNull(effectiveConfigOf(override, "short", kn, dev()))
        // Review T2 M6: the token saved for an override never goes to the baked fallback.
        assertEquals(BackendConfig(baked, "", Language.KN), effectiveConfigOf("http://192.168.1.20:8000", token, kn, dev()))
        assertEquals(BackendConfig(baked, "", Language.KN), effectiveConfigOf(null, token, kn, dev()))
    }

    @Test
    fun bakedHttpUrlRejectedWhenDevSettingsOff() {
        for (debug in listOf(false, true)) {
            for (url in listOf(emulator, "http://localhost:8000", "http://127.0.0.1:8000", "http://baked.example.org")) {
                assertNull(effectiveConfigOf(null, null, kn, user(url, debug)), "$url, debug=$debug")
            }
        }
    }

    @Test
    fun cleartextOnlyToTheDebugHostsInADebugBuildWithDevSettings() {
        for (host in listOf("10.0.2.2", "localhost", "127.0.0.1")) {
            assertEquals("http://$host:8000", devBackendUrl("http://$host:8000", debug = true))
            assertNull(devBackendUrl("http://$host:8000", debug = false))
        }
        // Any other plain-http address: the debug network config would refuse it anyway.
        val lan = "http://192.168.1.20:8000"
        assertNull(devBackendUrl(lan, debug = true))
        assertEquals(BackendConfig(baked, "", Language.KN), effectiveConfigOf(lan, null, kn, dev()))
        assertNull(effectiveConfigOf(null, null, kn, dev(lan)))
        // Dev settings in a non-debug build: https only.
        assertEquals(override, devBackendUrl(override, debug = false))
        assertNull(effectiveConfigOf(null, null, kn, dev(emulator, debug = false)))
    }

    @Test
    fun debugHostsMatchTheDebugNetworkConfig() {
        val xml = File(System.getProperty("repo.dir"), "android/app/src/debug/res/xml/network_security_config.xml").readText()
        val domains = Regex("""<domain\b[^>]*>([^<]+)</domain>""").findAll(xml).map { it.groupValues[1].trim() }.toSet()
        assertEquals(domains, DEBUG_CLEARTEXT_HOSTS)
    }

    @Test
    fun buildSettingsTextNeverShowsTheUrl() {
        assertFalse("baked.example.org" in user().toString())
        assertFalse("baked.example.org" in dev().toString())
    }
}
