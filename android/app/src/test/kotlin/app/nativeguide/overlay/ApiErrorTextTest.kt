package app.nativeguide.overlay

import app.nativeguide.core.contract.Language
import app.nativeguide.net.ApiError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ApiErrorTextTest {
    private fun english(error: ApiError) = ApiErrorText.forLanguage(Language.EN, error)

    @Test
    fun englishIsTheBackendLine() {
        for (error in ApiError.entries.filter { it != ApiError.UNAUTHORIZED }) assertEquals(error.message, english(error))
    }

    /** Review minor 5: the person never reads deployment jargon such as "demo token". */
    @Test
    fun unauthorizedIsSaidInPlainWords() {
        assertEquals("This app's access code was not accepted. Please check the app settings.", english(ApiError.UNAUTHORIZED))
        for (language in Language.entries) {
            val text = ApiErrorText.forLanguage(language, ApiError.UNAUTHORIZED)
            for (jargon in listOf("demo", "token", "डेमो", "टोकन", "ಡೆಮೊ", "ಟೋಕನ್")) {
                assertFalse(text.contains(jargon, ignoreCase = true), "${language.name}: \"$jargon\" in \"$text\"")
            }
        }
    }

    /** L-AN: every language other than English has its own drafts; none falls back to English. */
    @Test
    fun everyLanguageHasItsOwnDrafts() {
        val blocks = mapOf(
            Language.KN to '\u0C80'..'\u0CFF',
            Language.HI to '\u0900'..'\u097F',
            Language.BN to '\u0980'..'\u09FF',
            Language.GU to '\u0A80'..'\u0AFF',
            Language.ML to '\u0D00'..'\u0D7F',
            Language.MR to '\u0900'..'\u097F',
            Language.OD to '\u0B00'..'\u0B7F',
            Language.PA to '\u0A00'..'\u0A7F',
            Language.TA to '\u0B80'..'\u0BFF',
            Language.TE to '\u0C00'..'\u0C7F',
        )
        assertEquals(Language.entries.toSet() - Language.EN, blocks.keys)
        for ((language, block) in blocks) {
            val texts = ApiError.entries.map { ApiErrorText.forLanguage(language, it) }
            for ((error, text) in ApiError.entries.zip(texts)) {
                assertNotEquals(english(error), text, "${language.name}.$error must not fall back to English")
                assertTrue(text.count { it in block } > text.count { it in 'A'..'z' }, "${language.name}.$error: mostly its own script")
            }
            assertEquals(texts.size, texts.toSet().size, "${language.name}: one line per error")
        }
    }
}
