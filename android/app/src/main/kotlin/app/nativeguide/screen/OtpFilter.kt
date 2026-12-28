package app.nativeguide.screen

import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement

/**
 * Removes text that looks like a one-time code shown in an ordinary view (P3-D): a standalone
 * group of 4 to 8 digits, or 4 or more single-digit texts in a row. Digits of any script count.
 * Only non-clickable text elements are removed; the others keep their ids.
 */
object OtpFilter {
    private val codeLength = 4..8
    private const val MIN_DIGIT_RUN = 4

    fun apply(snapshot: ScreenSnapshot): ScreenSnapshot {
        val elements = snapshot.elements
        val removed = BooleanArray(elements.size) { isStandaloneCode(elements[it]) }

        var runStart = 0
        // One step past the end closes a run that reaches the last element.
        for (i in 0..elements.size) {
            if (i < elements.size && isSingleDigit(elements[i])) continue
            if (i - runStart >= MIN_DIGIT_RUN) removed.fill(true, runStart, i)
            runStart = i + 1
        }

        return snapshot.copy(elements = elements.filterIndexed { index, _ -> !removed[index] })
    }

    private fun isText(element: UiElement): Boolean = element.role == "text" && !element.clickable

    private fun isStandaloneCode(element: UiElement): Boolean {
        if (!isText(element)) return false
        val compact = element.label.filterNot { it.isWhitespace() }
        return isDigits(compact) && compact.codePointCount(0, compact.length) in codeLength
    }

    private fun isSingleDigit(element: UiElement): Boolean {
        if (!isText(element)) return false
        val label = element.label.trim()
        return isDigits(label) && label.codePointCount(0, label.length) == 1
    }

    /** By code point, so digits outside the basic plane count too. */
    private fun isDigits(value: String): Boolean = value.codePoints().allMatch { Character.isDigit(it) }
}
