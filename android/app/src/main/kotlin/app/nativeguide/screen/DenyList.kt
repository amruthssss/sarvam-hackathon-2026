package app.nativeguide.screen

/**
 * Banking and UPI packages whose screens are never read (P3-B). `assets/denylist.txt` is a copy of
 * the backend's file, in the same format: one package per line, `#` starts a comment.
 */
class DenyList(private val packages: Set<String>) {
    fun contains(packageName: String?): Boolean = packageName != null && packageName in packages

    /**
     * True when a window must not be read: its package is listed, or it cannot be named at all
     * (null or blank). An unnamed window could be a listed app, so the check fails closed.
     */
    fun blocks(packageName: String?): Boolean = packageName.isNullOrBlank() || contains(packageName)

    companion object {
        fun parse(text: String): DenyList = DenyList(
            text.lineSequence()
                .map { it.substringBefore('#').trim() }
                .filter { it.isNotEmpty() }
                .toSet(),
        )
    }
}
