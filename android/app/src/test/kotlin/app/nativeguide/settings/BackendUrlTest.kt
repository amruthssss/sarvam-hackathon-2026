package app.nativeguide.settings

import app.nativeguide.core.contract.Language
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class BackendUrlTest {
    @Test
    fun acceptsHttpsAndStripsTrailingSlash() {
        assertEquals(
            "https://abc.trycloudflare.com",
            BackendUrl.validate(" https://abc.trycloudflare.com/ ", false),
        )
    }

    @Test
    fun rejectsHttpWithoutCleartext() {
        assertNull(BackendUrl.validate("http://10.0.2.2:8000", false))
    }

    @Test
    fun acceptsLanAndEmulatorHttpWithCleartext() {
        for (url in listOf("http://10.0.2.2:8000", "http://192.168.1.5:8000")) {
            assertEquals(url, BackendUrl.validate(url, true))
        }
    }

    @Test
    fun rejectsQueryFragmentUserInfoBlankAndOtherSchemes() {
        for (url in listOf("https://h/?a=1", "https://h/#x", "https://u:p@h", "", "ftp://h", "https://")) {
            assertNull(BackendUrl.validate(url, false), url)
            assertNull(BackendUrl.validate(url, true), url)
        }
    }

    @Test
    fun rejectsPortZeroAndMalformedOrOutOfRangePorts() {
        val urls = listOf(
            "https://h:0", "https://h:00", "http://10.0.2.2:0", "https://h:", "https://h:/",
            "https://h:65536", "https://h:99999999999", "https://h:-1", "https://h:abc",
        )
        for (url in urls) {
            assertNull(BackendUrl.validate(url, false), url)
            assertNull(BackendUrl.validate(url, true), url)
        }
    }

    @Test
    fun acceptsTheEdgesOfThePortRange() {
        for (url in listOf("https://h:1", "https://h:65535")) {
            assertEquals(url, BackendUrl.validate(url, false))
        }
    }

    /** The network client builds `<url>/<path>` with OkHttp, which throws on a URL it cannot parse. */
    @Test
    fun everyAcceptedUrlIsOneTheNetworkClientCanBuild() {
        val inputs = listOf(
            "https://h", "https://h:0", "https://h:", "https://h:1", "https://h:65535", "https://h:65536",
            "http://10.0.2.2:8000", "http://10.0.2.2:0", "https://h:00", "https://h:/", "https://h//",
        )
        for (input in inputs) {
            val valid = BackendUrl.validate(input, true) ?: continue
            assertNotNull("$valid/v1/step".toHttpUrlOrNull(), input)
        }
    }

    @Test
    fun configTextNeverShowsTheUrlOrToken() {
        val text = BackendConfig("https://secret-host.example", "tokentokentoken16", Language.EN).toString()
        assertFalse(text.contains("secret-host"))
        assertFalse(text.contains("tokentoken"))
    }
}
