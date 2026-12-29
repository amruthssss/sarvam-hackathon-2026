package app.nativeguide.settings

import app.nativeguide.core.contract.Language
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SettingsLoadTest {
    private val url = "https://guide.example.com"
    private val token = "t".repeat(DemoToken.MIN_LENGTH)
    private val en = Language.EN.code

    @Test
    fun demoTokenIsOptional() {
        // Hosted user-key mode: each person brings a Sarvam key, and the server needs no demo token.
        assertEquals(BackendConfig(url, "", Language.EN), backendConfigOf(url, null, en, allowCleartext = false))
        assertEquals(BackendConfig(url, "", Language.EN), backendConfigOf(url, "", en, allowCleartext = false))
        assertEquals(BackendConfig(url, token, Language.EN), backendConfigOf(url, token, en, allowCleartext = false))
    }

    @Test
    fun storedTokenThatIsNotValidOrABadUrlOrLanguageGivesNoConfig() {
        assertNull(backendConfigOf(url, "short", en, allowCleartext = false))
        assertNull(backendConfigOf("http://guide.example.com", null, en, allowCleartext = false))
        assertNull(backendConfigOf(null, null, en, allowCleartext = false))
        assertNull(backendConfigOf(url, null, "xx-XX", allowCleartext = false))
        assertNull(backendConfigOf(url, null, null, allowCleartext = false))
    }
}
