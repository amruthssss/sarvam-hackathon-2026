package app.nativeguide.settings

import app.nativeguide.core.contract.Language
import java.net.URI
import java.net.URISyntaxException

data class BackendConfig(val baseUrl: String, val demoToken: String, val language: Language) {
    /** The URL and token must never reach a log, so the generated text form is replaced. */
    override fun toString(): String = "BackendConfig(language=${language.code})"
}

object BackendUrl {
    /** The normalised URL, or null when it is not usable as a backend address. */
    fun validate(raw: String, allowCleartext: Boolean): String? {
        val text = raw.trim()
        val uri = try {
            URI(text)
        } catch (_: URISyntaxException) {
            return null
        }
        val schemeAllowed = uri.scheme == "https" || (allowCleartext && uri.scheme == "http")
        if (!schemeAllowed || uri.host.isNullOrEmpty() || !portAllowed(uri)) return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        return text.removeSuffix("/")
    }

    /** No port, or 1..65535. Port 0 and an empty port ("https://h:") are rejected: the client cannot build them. */
    private fun portAllowed(uri: URI): Boolean =
        if (uri.port == -1) !uri.rawAuthority.endsWith(":") else uri.port in 1..65535
}

object DemoToken {
    const val MIN_LENGTH = 16

    /** Visible ASCII only, because the token is sent as an HTTP header value. */
    fun isValid(raw: String): Boolean = raw.length >= MIN_LENGTH && raw.all { it in '!'..'~' }

    /** The token a save would keep: an empty entry keeps [stored]. Null means saving is not possible. */
    fun toSave(entered: String, stored: String?): String? =
        if (entered.isEmpty()) stored else entered.takeIf(::isValid)
}
