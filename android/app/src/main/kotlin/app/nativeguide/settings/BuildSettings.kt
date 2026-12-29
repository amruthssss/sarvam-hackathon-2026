package app.nativeguide.settings

import app.nativeguide.BuildConfig

/**
 * T2: what this build was made with, passed in so that both modes are testable on the JVM.
 *
 * [defaultBackendUrl] is the hosted backend baked in at build time (`nativeguide.backendUrl`). With
 * [showDevSettings] off (the person's build) it is the only backend, https only, and nothing on screen
 * shows or names it. With it on (`nativeguide.devSettings`), Demo setup may override it.
 * Not a secret: an APK can be unpacked. It is only kept off the screens.
 */
class BuildSettings(val defaultBackendUrl: String, val showDevSettings: Boolean, val debug: Boolean) {
    /** Never the URL. */
    override fun toString(): String = "BuildSettings(showDevSettings=$showDevSettings, debug=$debug)"

    companion object {
        val CURRENT = BuildSettings(BuildConfig.DEFAULT_BACKEND_URL, BuildConfig.SHOW_DEV_SETTINGS, BuildConfig.DEBUG)
    }
}
