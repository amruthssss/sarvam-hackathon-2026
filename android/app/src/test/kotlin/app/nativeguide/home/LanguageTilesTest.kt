package app.nativeguide.home

import app.nativeguide.core.contract.Language
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LanguageTilesTest {
    // Escaped code points, taken from the approved brief, so the test does not depend on how an editor
    // stores Indic text. Odia uses DDA + NUKTA (U+0B21 U+0B3C), the NFC form.
    private val nativeNames = mapOf(
        Language.KN to "\u0C95\u0CA8\u0CCD\u0CA8\u0CA1",
        Language.HI to "\u0939\u093F\u0928\u094D\u0926\u0940",
        Language.EN to "English",
        Language.BN to "\u09AC\u09BE\u0982\u09B2\u09BE",
        Language.GU to "\u0A97\u0AC1\u0A9C\u0AB0\u0ABE\u0AA4\u0AC0",
        Language.ML to "\u0D2E\u0D32\u0D2F\u0D3E\u0D33\u0D02",
        Language.MR to "\u092E\u0930\u093E\u0920\u0940",
        Language.OD to "\u0B13\u0B21\u0B3C\u0B3F\u0B06",
        Language.PA to "\u0A2A\u0A70\u0A1C\u0A3E\u0A2C\u0A40",
        Language.TA to "\u0BA4\u0BAE\u0BBF\u0BB4\u0BCD",
        Language.TE to "\u0C24\u0C46\u0C32\u0C41\u0C17\u0C41",
    )

    private val englishNames = mapOf(
        Language.KN to "Kannada",
        Language.HI to "Hindi",
        Language.EN to "English",
        Language.BN to "Bengali",
        Language.GU to "Gujarati",
        Language.ML to "Malayalam",
        Language.MR to "Marathi",
        Language.OD to "Odia",
        Language.PA to "Punjabi",
        Language.TA to "Tamil",
        Language.TE to "Telugu",
    )

    @Test
    fun elevenTilesInLanguageEntriesOrder() {
        val tiles = languageTiles()

        assertEquals(11, tiles.size)
        assertEquals(Language.entries.toList(), tiles.map { it.language })
    }

    @Test
    fun nativeNamesAreExact() {
        languageTiles().forEach { tile ->
            assertEquals(nativeNames.getValue(tile.language), tile.nativeName, tile.language.name)
        }
    }

    @Test
    fun englishNamesAreExact() {
        languageTiles().forEach { tile ->
            assertEquals(englishNames.getValue(tile.language), tile.englishName, tile.language.name)
        }
    }

    /** L-AN: every language is shown the same way as English: no tile carries a Beta mark. */
    @Test
    fun noLanguageIsMarkedBeta() {
        assertTrue(LanguageTile::class.java.declaredFields.none { it.name.contains("beta", ignoreCase = true) })
        assertTrue(languageTiles().all { it.language.tested })
    }
}
