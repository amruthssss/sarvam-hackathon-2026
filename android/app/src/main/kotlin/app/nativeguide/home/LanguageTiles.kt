package app.nativeguide.home

import app.nativeguide.core.contract.Language

/**
 * One tile of the home screen's language grid: the name in its own script, large, and in English, small.
 * [beta] marks a language without live testing; the UI must not claim such a language is supported.
 */
data class LanguageTile(val language: Language, val nativeName: String, val englishName: String, val beta: Boolean)

fun languageTiles(): List<LanguageTile> = Language.entries.map { language ->
    LanguageTile(language, language.nativeName, language.englishName, beta = !language.tested)
}

// Written as escapes so the exact code points survive any editor. The readable name follows each one.
private val Language.nativeName: String
    get() = when (this) {
        Language.KN -> "\u0C95\u0CA8\u0CCD\u0CA8\u0CA1" // ಕನ್ನಡ
        Language.HI -> "\u0939\u093F\u0928\u094D\u0926\u0940" // हिन्दी
        Language.EN -> "English"
        Language.BN -> "\u09AC\u09BE\u0982\u09B2\u09BE" // বাংলা
        Language.GU -> "\u0A97\u0AC1\u0A9C\u0AB0\u0ABE\u0AA4\u0AC0" // ગુજરાતી
        Language.ML -> "\u0D2E\u0D32\u0D2F\u0D3E\u0D33\u0D02" // മലയാളം
        Language.MR -> "\u092E\u0930\u093E\u0920\u0940" // मराठी
        Language.OD -> "\u0B13\u0B21\u0B3C\u0B3F\u0B06" // ଓଡ଼ିଆ (DDA + NUKTA, the NFC form)
        Language.PA -> "\u0A2A\u0A70\u0A1C\u0A3E\u0A2C\u0A40" // ਪੰਜਾਬੀ
        Language.TA -> "\u0BA4\u0BAE\u0BBF\u0BB4\u0BCD" // தமிழ்
        Language.TE -> "\u0C24\u0C46\u0C32\u0C41\u0C17\u0C41" // తెలుగు
    }

private val Language.englishName: String
    get() = when (this) {
        Language.KN -> "Kannada"
        Language.HI -> "Hindi"
        Language.EN -> "English"
        Language.BN -> "Bengali"
        Language.GU -> "Gujarati"
        Language.ML -> "Malayalam"
        Language.MR -> "Marathi"
        Language.OD -> "Odia"
        Language.PA -> "Punjabi"
        Language.TA -> "Tamil"
        Language.TE -> "Telugu"
    }
