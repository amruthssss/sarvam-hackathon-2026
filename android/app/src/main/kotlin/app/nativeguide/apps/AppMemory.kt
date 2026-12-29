package app.nativeguide.apps

import app.nativeguide.settings.KeyValueStore

/**
 * v2-C: the app names NativeGuide remembers, and the person's opt-in, in the app's own private settings
 * file (backups are off). There is no list without the opt-in: [apps] is empty until [remember] runs,
 * and [forget] deletes both. The app screen and the guide service each have one over the same file.
 * Nothing here logs, and [toString] names no app.
 */
class AppMemory(private val store: KeyValueStore) {
    fun optedIn(): Boolean = store.get(OPT_IN) == ON

    /** The remembered names, cleaned again on the way out; empty without the opt-in. */
    fun apps(): List<String> {
        if (!optedIn()) return emptyList()
        val stored = store.get(LIST) ?: return emptyList()
        return AppList.clean(stored.split(SEPARATOR))
    }

    /** Keeps [apps] (cleaned) and the opt-in. A refresh replaces the list. */
    fun remember(apps: List<String>) {
        // A cleaned name has no line break, so one per line is safe.
        store.put(LIST, AppList.clean(apps).joinToString(SEPARATOR))
        store.put(OPT_IN, ON)
    }

    /** "Forget my apps" and Withdraw consent: the list and the opt-in go. */
    fun forget() {
        store.remove(LIST)
        store.remove(OPT_IN)
    }

    override fun toString(): String = "AppMemory"

    internal companion object {
        const val LIST = "installed_apps"
        const val OPT_IN = "installed_apps_opt_in"
        private const val ON = "1"
        private const val SEPARATOR = "\n"
    }
}
