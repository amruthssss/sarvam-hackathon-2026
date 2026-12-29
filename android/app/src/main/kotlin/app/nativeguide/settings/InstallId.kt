package app.nativeguide.settings

import java.util.UUID

/**
 * This install's anonymous id (spec 13.2), sent to the backend as `X-Install-Id` for its per-install
 * rate limit. It is a random UUID v4, made on first use and then kept. It is built from no device
 * identifier (no ANDROID_ID, IMEI, serial or MAC) and holds no personal data; reinstalling the app or
 * clearing its data gives a new one.
 */
class InstallId(
    private val store: KeyValueStore,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /**
     * Read-or-create under one process-wide lock, because the app screen and the guide service each
     * have their own InstallId over the same preferences: two first uses at once still make one id.
     */
    fun get(): String {
        synchronized(LOCK) {
            store.get(NAME)?.takeIf(V4::matches)?.let { return it }
            val id = newId()
            store.put(NAME, id)
            return id
        }
    }

    companion object {
        internal const val NAME = "install_id"

        private val LOCK = Any()

        private val V4 = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
    }
}
