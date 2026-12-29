package app.nativeguide.settings

import android.content.Context
import android.content.SharedPreferences
import app.nativeguide.apps.AppMemory
import app.nativeguide.core.contract.Language
import app.nativeguide.privacy.PrivacyConsent

/**
 * Backend settings in app-private storage. Backups are off in the manifest. [build] says which backend
 * counts (T2): the baked one, or in a dev-settings build a saved override.
 */
class SettingsStore(context: Context, internal val build: BuildSettings = BuildSettings.CURRENT) {
    private val prefs = context.getSharedPreferences("nativeguide_settings", Context.MODE_PRIVATE)

    /** The person's own Sarvam key, sealed by the Android Keystore in a file of its own (spec 13.3). */
    val sarvamKey = KeyVault(
        PrefsStore(context.getSharedPreferences(KeyVault.PREFS_FILE, Context.MODE_PRIVATE)),
        KeystoreCipher(),
    )

    /** This install's anonymous id (spec 13.2). */
    val installId = InstallId(PrefsStore(prefs))

    /** P-AN: the agreement to the privacy notice, with its version; nothing works without it. */
    val consent = PrivacyConsent(PrefsStore(prefs))

    /** Spec 14.1: "Type my request instead of speaking", a plain preference in this file, not a secret. */
    val typedRequests = TypedRequestPreference(prefs)

    /** v2-C: the app names the person let NativeGuide know, with that opt-in. Never logged. */
    val installedApps = AppMemory(PrefsStore(prefs))

    /** P-AN: Withdraw consent ([withdrawConsent]). Preferences only: no Keystore call. */
    fun withdrawConsent() = withdrawConsent(sarvamKey, installedApps, consent)

    /** T2: whether Demo setup (the backend URL and demo token) is offered at all. */
    val devSettings: Boolean get() = build.showDevSettings

    /** The backend to use, or null when there is none ([effectiveConfigOf]). */
    fun load(): BackendConfig? = effectiveConfigOf(
        prefs.getString(KEY_URL, null),
        prefs.getString(KEY_TOKEN, null),
        prefs.getString(KEY_LANGUAGE, null),
        build,
    )

    /** The chosen language, with or without a backend: English until one is chosen. */
    fun language(): Language =
        Language.entries.firstOrNull { it.code == prefs.getString(KEY_LANGUAGE, null) } ?: Language.EN

    /** The language alone: it no longer waits for a backend URL, which the person's build never asks for. */
    fun saveLanguage(language: Language) {
        prefs.edit().putString(KEY_LANGUAGE, language.code).apply()
    }

    /** Demo setup only (a dev-settings build). */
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

/**
 * P-AN + v2-C: Withdraw consent. The saved key, the remembered app list and the agreement go from this
 * phone; the person turns the service off themselves. The anonymous install id stays (spec 13.2).
 */
internal fun withdrawConsent(key: KeyVault, apps: AppMemory, consent: PrivacyConsent) {
    key.remove()
    apps.forget()
    consent.withdraw()
}

/**
 * T2: the backend to use, or null when there is none.
 * - Dev settings off (the person's build): the baked URL, https only, with no demo token. A saved URL
 *   or token (left by a dev build, say) is ignored.
 * - Dev settings on: the saved URL when usable ([devBackendUrl]), with the saved demo token; else the
 *   baked one by the same rule, with no token (the saved token belongs to the saved URL: review T2 M6).
 * No language saved yet, or an unknown one, is English, as the screens already assume.
 */
internal fun effectiveConfigOf(
    savedUrl: String?,
    savedToken: String?,
    languageCode: String?,
    build: BuildSettings,
): BackendConfig? {
    val language = (Language.entries.firstOrNull { it.code == languageCode } ?: Language.EN).code
    if (!build.showDevSettings) {
        return backendConfigOf(build.defaultBackendUrl, null, language, allowCleartext = false)
    }
    val override = devBackendUrl(savedUrl, build.debug)
    val url = override ?: devBackendUrl(build.defaultBackendUrl, build.debug)
    return backendConfigOf(url, savedToken.takeIf { override != null }, language, allowCleartext = build.debug)
}

/**
 * The saved backend settings, or null until the URL and language are valid. The demo token may be
 * absent or empty (hosted user-key mode, where the server needs none: spec 13.1), and is then "".
 * A stored token that is present but not valid gives null, as before.
 */
internal fun backendConfigOf(
    url: String?,
    token: String?,
    languageCode: String?,
    allowCleartext: Boolean,
): BackendConfig? {
    val validUrl = BackendUrl.validate(url.orEmpty(), allowCleartext) ?: return null
    val validToken = token.orEmpty().takeIf { it.isEmpty() || DemoToken.isValid(it) } ?: return null
    val language = Language.entries.firstOrNull { it.code == languageCode } ?: return null
    return BackendConfig(validUrl, validToken, language)
}

/**
 * Spec 14.1: whether the listening sheet offers "Type" beside the microphone. A plain boolean, off by
 * default; anything else stored reads as off.
 */
class TypedRequestPreference internal constructor(private val prefs: SharedPreferences) {
    fun get(): Boolean = try {
        prefs.getBoolean(NAME, false)
    } catch (_: ClassCastException) {
        false
    }

    fun set(on: Boolean) {
        prefs.edit().putBoolean(NAME, on).apply()
    }

    private companion object {
        const val NAME = "typed_requests"
    }
}

/** A small text store: SharedPreferences in the app, a map in the JVM tests. */
interface KeyValueStore {
    fun get(name: String): String?

    fun put(name: String, value: String)

    fun remove(name: String)
}

private class PrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun get(name: String): String? = prefs.getString(name, null)

    override fun put(name: String, value: String) {
        prefs.edit().putString(name, value).apply()
    }

    override fun remove(name: String) {
        prefs.edit().remove(name).apply()
    }
}
