package app.nativeguide.home

import app.nativeguide.net.KeyCheckStatus

/**
 * T2: the only words that name the backend URL or Demo setup. A dev-settings build shows them; the
 * person's build never does (DevSettingsHomeTest scans the other sources for them).
 */
internal object DevSetupCopy {
    const val SECTION_TITLE = "Demo setup"
    const val SECTION_SUMMARY = "Backend URL and demo token"
    const val URL_LABEL = "Backend URL"
    const val NEEDS_SERVER = "Save the backend URL in Demo setup to check the key."

    /** The dev wording for the key check's answers that point at Demo setup, or null for the rest. */
    fun keyCheck(status: KeyCheckStatus): String? = when (status) {
        KeyCheckStatus.FAILED -> "Could not reach the NativeGuide server. Please check the backend URL and try again."
        KeyCheckStatus.UNAUTHORIZED -> "The server did not accept the demo token. Please check it in Demo setup."
        else -> null
    }
}
