package app.nativeguide.privacy

import app.nativeguide.core.contract.Language
import app.nativeguide.settings.KeyValueStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** P-AN: the consent step, the full privacy notice and the stored agreement. */
class PrivacyTextTest {
    private class MapStore : KeyValueStore {
        val map = mutableMapOf<String, String>()

        override fun get(name: String): String? = map[name]

        override fun put(name: String, value: String) {
            map[name] = value
        }

        override fun remove(name: String) {
            map.remove(name)
        }
    }

    @Test
    fun theAgreementIsStoredWithTheNoticeVersion() {
        val store = MapStore()
        val consent = PrivacyConsent(store)
        assertFalse(consent.agreed()) // nothing is pre-agreed
        consent.agree()
        assertTrue(consent.agreed())
        assertEquals(PrivacyNotice.VERSION.toString(), store.map.values.single())
        // A changed notice asks again.
        store.map[store.map.keys.single()] = (PrivacyNotice.VERSION - 1).toString()
        assertFalse(consent.agreed())
        consent.agree()
        consent.withdraw()
        assertFalse(consent.agreed())
        assertTrue(store.map.isEmpty())
    }

    @Test
    fun theSummaryFollowsThePhonesLanguageWhenItIsOneOfTheEleven() {
        assertEquals(Language.HI, consentLanguage("hi", Language.EN))
        assertEquals(Language.OD, consentLanguage("or", Language.EN)) // Odia's locale code is "or"
        assertEquals(Language.TA, consentLanguage("ta", Language.KN))
        assertEquals(Language.KN, consentLanguage("fr", Language.KN)) // otherwise the chosen language
        assertEquals(Language.EN, consentLanguage("en", Language.KN))
    }

    @Test
    fun everyLanguageHasTheConsentWordsInItsOwnScript() {
        val english = ConsentText.forLanguage(Language.EN)
        assertTrue(english.bullets.size in 5..7)
        assertEquals("I agree", english.agree)
        assertEquals("Open NativeGuide and agree to the privacy notice first.", english.bubbleLine)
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
            val own = ConsentText.forLanguage(language)
            assertEquals(english.bullets.size, own.bullets.size, language.name)
            val texts = listOf(own.title, own.agree, own.readFull, own.fullInEnglish, own.bubbleLine) + own.bullets
            val englishTexts = listOf(english.title, english.agree, english.readFull, english.fullInEnglish, english.bubbleLine) + english.bullets
            for ((text, en) in texts.zip(englishTexts)) {
                assertNotEquals(en, text, "${language.name}: falls back to English")
                val letters = text.filter { it.isLetter() }
                // More than half: brand and place names (NativeGuide, Sarvam AI, Render) stay in Latin letters.
                assertTrue(letters.count { it in block } * 2 > letters.length, "${language.name}: mostly its own script: $text")
            }
            assertEquals(texts.size, texts.toSet().size, "${language.name}: every line differs")
        }
    }

    @Test
    fun theFullNoticeStatesEveryFact() {
        val text = PrivacyNotice.sections.joinToString("\n") { (heading, lines) -> heading + "\n" + lines.joinToString("\n") }
        for (fact in listOf(
            "encrypted", "secure connection", "never saved", "log", "Render", "Singapore", "Sarvam AI", "India",
            "voice", "never saved to disk", "typed request", "buttons", "language", "install id", "daily",
            "passwords", "OTPs", "PINs", "banking", "lock screen", "notifications", "screenshots", "taps",
            "consent", "6(1)(a)", "withdraw", "access", "erasure", "object", "data protection authority",
            "DPDP", "automated decisions", "ads", "selling", "tracking", "16",
            "https://github.com/amruthssss/sarvam-hackathon-2026",
        )) {
            assertTrue(text.contains(fact, ignoreCase = true), "the notice must say: $fact")
        }
        assertFalse(text.contains("hash", ignoreCase = true), "the key is encrypted, not hashed")
        assertFalse(text.contains("@"), "no email address")
        assertTrue(PrivacyNotice.sections.size >= 6)
        assertTrue(PrivacyNotice.sections.all { (heading, lines) -> heading.isNotBlank() && lines.isNotEmpty() })
    }

    @Test
    fun noUserFacingPrivacyTextDescribesTheMechanism() {
        val all = PrivacyNotice.sections.flatMap { (h, l) -> listOf(h) + l } +
            Language.entries.flatMap { ConsentText.forLanguage(it).let { c -> c.bullets + c.bubbleLine } }
        for (word in listOf("Keystore", "AES", "hash", "KeyVault", "cipher")) {
            assertTrue(all.none { it.contains(word, ignoreCase = true) }, word)
        }
    }
}
