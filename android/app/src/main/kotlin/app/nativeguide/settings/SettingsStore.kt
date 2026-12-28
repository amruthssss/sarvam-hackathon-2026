package app.nativeguide.settings

import android.content.Context
import app.nativeguide.BuildConfig
import app.nativeguide.core.contract.Language

/** Backend settings in app-private storage. Backups are off in the manifest. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("nativeguide_settings", Context.MODE_PRIVATE)

    /** Null until the URL, token and language are all valid. */
    fun load(): BackendConfig? {
        val url = BackendUrl.validate(prefs.getString(KEY_URL, null).orEmpty(), BuildConfig.DEBUG) ?: return null
        val token = prefs.getString(KEY_TOKEN, null)?.takeIf(DemoToken::isValid) ?: return null
        val code = prefs.getString(KEY_LANGUAGE, null)
        val language = Language.entries.firstOrNull { it.code == code } ?: return null
        return BackendConfig(url, token, language)
    }

    fun save(config: BackendConfig) {
        prefs.edit()
            .putString(KEY_URL, config.baseUrl)
            .putString(KEY_TOKEN, config.demoToken)
            .putString(KEY_LANGUAGE, config.language.code)
            .apply()
    }

    private companion object {
        const val KEY_URL = "base_url"
        const val KEY_TOKEN = "demo_token"
        const val KEY_LANGUAGE = "language"
    }
}
