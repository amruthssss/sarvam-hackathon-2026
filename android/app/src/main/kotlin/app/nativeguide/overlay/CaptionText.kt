package app.nativeguide.overlay

/** A run of an instruction: plain text, or a quoted on-screen label without its ⟦…⟧ brackets. */
data class CaptionSegment(val text: String, val isLabel: Boolean)

// The backend's rule (domain/labels.py): a balanced, non-empty, non-nested pair; any other bracket is text.
private val MARKER = Regex("⟦([^⟦⟧]+)⟧")

/** [instruction] in order, split at its label markers. Empty for empty input. */
fun captionSegments(instruction: String): List<CaptionSegment> {
    val segments = mutableListOf<CaptionSegment>()
    var end = 0
    fun addPlain(until: Int) {
        if (until > end) segments += CaptionSegment(instruction.substring(end, until), isLabel = false)
    }
    for (match in MARKER.findAll(instruction)) {
        addPlain(match.range.first)
        segments += CaptionSegment(match.groupValues[1], isLabel = true)
        end = match.range.last + 1
    }
    addPlain(instruction.length)
    return segments
}
