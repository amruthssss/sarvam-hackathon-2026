package app.nativeguide.apps

import app.nativeguide.screen.DenyList
import java.util.Locale

/** One launcher entry as Android gave it: the app's package and its label. Either may be missing. */
data class LauncherEntry(val packageName: String?, val label: CharSequence?) {
    /** A label is an app name: it must not reach a log through this. */
    override fun toString(): String = "LauncherEntry"
}

/**
 * v2-C: turns the phone's launcher entries into the short list of app names NativeGuide remembers.
 * Plain Kotlin, apart from the PackageManager call ([LauncherApps]), so the JVM tests cover every rule.
 * Nothing here logs.
 */
object AppList {
    const val MAX_NAME_LENGTH = 40
    const val MAX_APPS = 150

    /** Bidirectional embeddings, overrides and isolates: they can make a name read as another. */
    private val BIDI_CONTROLS: Set<Char> = setOf(
        '\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u2066', '\u2067', '\u2068', '\u2069',
    )

    /**
     * The names to keep: NativeGuide itself and every package [denyList] blocks (the banking and UPI
     * apps, and any entry with no package name, which fails closed) are left out. Each label is
     * cleaned ([cleanName]); empty ones go; the rest are de-duplicated, sorted and capped ([clean]).
     */
    fun build(entries: List<LauncherEntry>, ownPackage: String, denyList: DenyList): List<String> =
        clean(
            entries
                .filter { it.packageName != ownPackage && !denyList.blocks(it.packageName) }
                .mapNotNull { cleanName(it.label) },
        )

    /**
     * Cleans, de-duplicates (ignoring case), sorts (ignoring case) and keeps at most [MAX_APPS] names.
     * Also used for a list read back from storage, so a damaged one is held to the same rules.
     */
    fun clean(names: List<String>): List<String> =
        names
            .mapNotNull { cleanName(it) }
            .sortedWith(String.CASE_INSENSITIVE_ORDER.thenBy { it })
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(MAX_APPS)

    /**
     * One app name: every run of white space (line breaks and non-breaking spaces included) becomes one
     * space, control characters are dropped, the ends are trimmed, and at most [MAX_NAME_LENGTH]
     * characters are kept, never cutting a character pair (an emoji, say) in half. Null when nothing is left.
     * Joiners (ZWJ, ZWNJ) stay: they are part of the spelling of many Indic names.
     */
    fun cleanName(raw: CharSequence?): String? {
        if (raw == null) return null
        val text = StringBuilder()
        var space = false
        for (c in raw) {
            when {
                Character.isWhitespace(c) || Character.isSpaceChar(c) -> space = text.isNotEmpty()
                Character.isISOControl(c) || c in BIDI_CONTROLS -> Unit
                else -> {
                    if (space) text.append(' ')
                    space = false
                    text.append(c)
                }
            }
        }
        var name = text.toString()
        if (name.length > MAX_NAME_LENGTH) {
            val end = if (Character.isHighSurrogate(name[MAX_NAME_LENGTH - 1])) MAX_NAME_LENGTH - 1 else MAX_NAME_LENGTH
            name = name.substring(0, end).trimEnd()
        }
        return name.ifEmpty { null }
    }
}
