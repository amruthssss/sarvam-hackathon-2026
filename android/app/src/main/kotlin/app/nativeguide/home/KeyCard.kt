package app.nativeguide.home

import app.nativeguide.net.KeyCheckStatus
import app.nativeguide.settings.KeyStatus
import app.nativeguide.settings.KeyVault
import app.nativeguide.settings.SarvamKey

// What the key card says (spec 13.3, A6 fix round 1). Plain Kotlin, so the JVM tests cover it.

internal const val UNREADABLE_KEY = "Your saved key could not be opened. Please remove it and save it again."
internal const val WAKING_UP = "The server may be waking up; this can take a minute."

/** v2-D: the key card's test button, and its line while the test runs. */
internal const val TEST_KEY_LABEL = "Test key"
internal const val TESTING = "Testing\u2026"

/** v2-D: a passed test: the server and Sarvam accepted the key, and it is kept encrypted on this phone. */
internal val TESTED_AND_ENCRYPTED = KeyCheckStatus.OK.message
internal const val TESTED_DETAIL =
    "The NativeGuide server and Sarvam accepted your key. It is stored encrypted on this phone."

/** T2: the app has no usable server address. It never names the address. */
internal const val NO_SERVER_YET = "This app has no server set up yet."

/** T2: why Test key cannot run yet: no server. Only a dev-settings build points at Demo setup. */
internal fun needsServerNote(devSettings: Boolean): String = if (devSettings) DevSetupCopy.NEEDS_SERVER else NO_SERVER_YET

/** T2: the line for a key test's answer. Only a dev-settings build mentions the backend URL or Demo setup. */
internal fun keyCheckLine(status: KeyCheckStatus, devSettings: Boolean): String =
    (if (devSettings) DevSetupCopy.keyCheck(status) else null) ?: status.message

/** A free Render server sleeps when idle and takes about a minute to wake, so a slow test says so. */
internal const val WAKING_UP_AFTER_MS = 5_000L

/**
 * The key card's status line. [good] is null for a plain notice; a good line shows a check mark.
 * [detail] is a smaller line under it, or null. Neither ever holds any part of the key.
 */
internal data class KeyLine(val text: String, val good: Boolean?, val detail: String? = null)

/** One Test key press: the line to show, and what it found out about the saved key. */
internal data class KeyCheckResult(val line: KeyLine, val keyStatus: KeyStatus)

/** The card's first line. A key that cannot be opened is never shown as saved. */
internal fun keyStatusText(status: KeyStatus): String = when (status) {
    KeyStatus.NONE -> "No key saved yet"
    KeyStatus.SAVED -> "Key saved: ${SarvamKey.MASK}"
    KeyStatus.UNREADABLE -> UNREADABLE_KEY
}

/**
 * Opens the saved key and asks the server about it through [check], or says why it cannot. The server
 * is never asked without a key. Uses the Keystore and the network: run it off the main thread.
 */
internal fun checkSavedKey(vault: KeyVault, devSettings: Boolean = false, check: (String) -> KeyCheckStatus): KeyCheckResult {
    val key = vault.load()
    if (key == null) {
        return if (vault.hasKey()) {
            KeyCheckResult(KeyLine(UNREADABLE_KEY, good = false), KeyStatus.UNREADABLE)
        } else {
            KeyCheckResult(KeyLine(keyCheckLine(KeyCheckStatus.KEY_REQUIRED, devSettings), good = false), KeyStatus.NONE)
        }
    }
    val status = check(key)
    val passed = status == KeyCheckStatus.OK
    val line = KeyLine(keyCheckLine(status, devSettings), good = passed, detail = if (passed) TESTED_DETAIL else null)
    return KeyCheckResult(line, KeyStatus.SAVED)
}

/** The extra line under "Testing…" once a test has run for [elapsedMs], or null. */
internal fun checkingNote(elapsedMs: Long): String? = if (elapsedMs >= WAKING_UP_AFTER_MS) WAKING_UP else null
