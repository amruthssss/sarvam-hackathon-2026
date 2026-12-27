package app.nativeguide.core.text

import java.text.Normalizer

/** How screen labels are cleaned up and compared, mirroring the backend. */
object Labels {
    /** The contract's label limit, counted in code points as the backend counts it. */
    const val MAX_LABEL_CODE_POINTS = 300

    private val joiners = Regex("[\u200C\u200D]")

    /** NFC, single spaces, trimmed, and at most [MAX_LABEL_CODE_POINTS] code points. */
    fun normalise(raw: String?): String {
        if (raw == null) return ""
        val collapsed = buildString {
            for (char in Normalizer.normalize(raw, Normalizer.Form.NFC)) {
                if (!isSpace(char)) append(char) else if (!endsWith(' ')) append(' ')
            }
        }.trim()
        if (collapsed.codePointCount(0, collapsed.length) <= MAX_LABEL_CODE_POINTS) return collapsed
        return collapsed.substring(0, collapsed.offsetByCodePoints(0, MAX_LABEL_CODE_POINTS)).trimEnd()
    }

    /** As Python's `str.split()` on the backend, which also splits on NEL (U+0085). */
    private fun isSpace(char: Char): Boolean = char.isWhitespace() || char == '\u0085'

    /** Equality that ignores the zero-width (non-)joiners, which are optional in Indic spelling. */
    fun matches(a: String, b: String): Boolean = joinerless(a) == joinerless(b)

    private fun joinerless(label: String): String = normalise(label).replace(joiners, "")
}
