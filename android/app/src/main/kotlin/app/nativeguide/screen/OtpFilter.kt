package app.nativeguide.screen

import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement

/**
 * Removes text that may hold a one-time code (P0-1b, blueprint D-33). The backend scrub applies
 * the same rule; `shared/contract/examples/otp-cases.json` pins both.
 *
 * For matching only, invisible format characters (Cf) are removed and digits of any script are
 * read as ASCII digits; a kept label is sent unchanged. A group is a maximal run of digits. Groups
 * joined by a run of 1 or 2 separators (space-like, hyphen-like, punctuation or line break) form a
 * chain. Text holds a code when a group, or consecutive groups of a chain, have 4 to 8 digits in
 * all. A group of 9 or more digits holds no code on its own.
 *
 * Any element whose label holds a code is dropped, whatever its role, and a title that holds one is
 * removed. A run of non-clickable text elements of 1 to 3 digits each is dropped when it has 4 or
 * more digits in all; clickable keypad keys are kept. Other fields, and the ids of kept elements,
 * are unchanged. Years, dates, prices, version and build numbers, IP and phone numbers may be
 * dropped too (accepted).
 */
object OtpFilter {
    private val codeLength = 4..8
    private val splitPartLength = 1..3
    private const val MIN_SPLIT_DIGITS = 4

    private const val MAX_SEPARATOR_RUN = 2

    /**
     * U+0020, U+00A0, U+202F, U+002D, U+2010, U+2011, U+2012, U+2013, U+2212, U+002E, U+002F,
     * U+002C, U+005F, U+000A, U+000D, U+0009, U+2009 and U+2014.
     */
    private val separators = setOf(
        ' ', '\u00A0', '\u202F', '-', '\u2010', '\u2011', '\u2012', '\u2013', '\u2212',
        '.', '/', ',', '_', '\n', '\r', '\t', '\u2009', '\u2014',
    )

    fun apply(snapshot: ScreenSnapshot): ScreenSnapshot {
        val elements = snapshot.elements
        val removed = BooleanArray(elements.size) { hasCode(elements[it].label) }

        var runStart = 0
        var runDigits = 0
        // One step past the end closes a run that reaches the last element.
        for (i in 0..elements.size) {
            val digits = if (i < elements.size) splitPartDigits(elements[i]) else 0
            if (digits > 0) {
                runDigits += digits
                continue
            }
            if (runDigits >= MIN_SPLIT_DIGITS) removed.fill(true, runStart, i)
            runStart = i + 1
            runDigits = 0
        }

        return snapshot.copy(
            title = snapshot.title?.takeUnless { hasCode(it) },
            elements = elements.filterIndexed { index, _ -> !removed[index] },
        )
    }

    /** The shared rule: whether [text] holds a group or chain of 4 to 8 digits. */
    fun hasCode(text: String): Boolean = chains(forMatching(text)).any { holdsCode(it) }

    /** The digit count of a non-clickable text that is only 1 to 3 digits, else 0. */
    private fun splitPartDigits(element: UiElement): Int {
        if (element.role != "text" || element.clickable) return 0
        val label = forMatching(element.label).trim()
        return if (label.length in splitPartLength && label.all { isAsciiDigit(it) }) label.length else 0
    }

    /** Without format characters, and with every decimal digit, of any script, as its ASCII digit. */
    private fun forMatching(text: String): String = buildString {
        // By code point, so digits outside the basic plane count too.
        text.codePoints().forEach { cp ->
            when (Character.getType(cp)) {
                Character.FORMAT.toInt() -> Unit
                Character.DECIMAL_DIGIT_NUMBER.toInt() -> append('0' + Character.digit(cp, 10))
                else -> appendCodePoint(cp)
            }
        }
    }

    /** Each chain as the digit counts of its groups, in order. */
    private fun chains(text: String): List<List<Int>> {
        val chains = mutableListOf<List<Int>>()
        var chain = mutableListOf<Int>()
        var i = 0
        while (i < text.length) {
            if (!isAsciiDigit(text[i])) {
                i++
                continue
            }
            val start = i
            while (i < text.length && isAsciiDigit(text[i])) i++
            chain.add(i - start)
            // A run of 1 or 2 separators followed by a digit carries the chain on to the next group.
            var next = i
            while (next < text.length && next - i < MAX_SEPARATOR_RUN && text[next] in separators) next++
            if (next > i && next < text.length && isAsciiDigit(text[next])) {
                i = next
            } else {
                chains.add(chain)
                chain = mutableListOf()
            }
        }
        return chains
    }

    /** Whether some consecutive groups of a chain, possibly one, have 4 to 8 digits in all. */
    private fun holdsCode(groups: List<Int>): Boolean {
        for (first in groups.indices) {
            var total = 0
            for (group in groups.subList(first, groups.size)) {
                total += group
                if (total in codeLength) return true
                if (total > codeLength.last) break
            }
        }
        return false
    }

    private fun isAsciiDigit(char: Char): Boolean = char in '0'..'9'
}
