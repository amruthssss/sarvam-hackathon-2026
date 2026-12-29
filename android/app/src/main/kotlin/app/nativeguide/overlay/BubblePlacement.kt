package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds
import kotlin.math.abs

/**
 * Where the bubble goes while something it must not cover is showing (item 6): the typing card, whose
 * buttons span its width, with the field it is about, and the listen sheet. The bubble takes touches
 * and stands above every other window, so over a button it would take the person's tap. The idea is
 * [ReplayPlacement]'s: the first clear spot, else none.
 */
internal object BubblePlacement {
    /**
     * The bubble's top, for a bubble [sizePx] tall spanning [left] to [right], in the coordinates of
     * [keepClear]: the person's own [preferredTop] when the bubble there is clear of every area, each
     * grown by [gapPx]; else the nearest spot just above or just below an area that is clear, above on
     * a tie (the keyboard takes the bottom). Every spot lies within [minTop] to [maxTop]. Null when no
     * spot is clear: the bubble then hides until the areas go.
     */
    fun top(
        preferredTop: Int,
        left: Int,
        right: Int,
        sizePx: Int,
        keepClear: List<Bounds>,
        gapPx: Int,
        minTop: Int,
        maxTop: Int,
    ): Int? {
        if (maxTop < minTop) return null
        val preferred = preferredTop.coerceIn(minTop, maxTop)
        val candidates = listOf(preferred) + keepClear.flatMap { listOf(it.top - gapPx - sizePx, it.bottom + gapPx) }
        return candidates
            .filter { it in minTop..maxTop }
            .filter { top -> keepClear.none { covers(top, left, right, sizePx, it, gapPx) } }
            .minWithOrNull(compareBy<Int> { abs(it - preferred) }.thenBy { it })
    }

    /**
     * What the bubble keeps clear of, in the overlay frame, which starts [frameTop] px down the screen:
     * the typing [card] (already in the frame), the field it is about and the listen sheet's top (both
     * in screen pixels), and, while one of those shows, the keyboard's window (screen pixels; M1), so
     * the bubble does not land on its suggestion strip or top row. Empty when no card, field or sheet
     * shows: the keyboard alone, the person typing in the app, leaves the bubble where it is.
     */
    fun areas(
        card: Bounds?,
        fieldOnScreen: Bounds?,
        sheetTopOnScreen: Int?,
        keyboardOnScreen: Bounds?,
        frameTop: Int,
        screenWidth: Int,
        screenHeight: Int,
    ): List<Bounds> {
        if (card == null && fieldOnScreen == null && sheetTopOnScreen == null) return emptyList()
        return listOfNotNull(
            card,
            fieldOnScreen?.let { Bounds(it.left, it.top - frameTop, it.right, it.bottom - frameTop) },
            sheetTopOnScreen?.let { Bounds(0, it - frameTop, screenWidth, screenHeight) },
            keyboardOnScreen?.let { Bounds(it.left, it.top - frameTop, it.right, it.bottom - frameTop) },
        )
    }

    private fun covers(top: Int, left: Int, right: Int, sizePx: Int, area: Bounds, gapPx: Int): Boolean =
        left < area.right + gapPx &&
            area.left - gapPx < right &&
            top < area.bottom + gapPx &&
            area.top - gapPx < top + sizePx
}
