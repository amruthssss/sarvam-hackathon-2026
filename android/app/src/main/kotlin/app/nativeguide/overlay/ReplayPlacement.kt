package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds

/**
 * Where the caption's replay button goes (A5, review minor 1). The button takes touches, so it must
 * never lie over the highlighted target: a tap or swipe there would replay speech instead of
 * reaching the app.
 */
object ReplayPlacement {
    /**
     * A [sizePx] square on the [caption]'s end edge, [insetPx] in from it, in screen pixels: centred
     * on the caption's height, else against its top, else against its bottom, whichever first stays
     * clear of [target] grown by [clearancePx] on every side (the spotlight ring and its scroll arrow
     * lie inside that). [slackPx] is how far the caption may really sit above or below [caption]
     * when its place on screen is only estimated; the clearance test widens the button by it.
     * Null when no spot is clear: the caption then shows no button.
     */
    fun spot(caption: Bounds, target: Bounds?, clearancePx: Int, sizePx: Int, insetPx: Int, slackPx: Int = 0): Bounds? {
        val right = caption.right - insetPx
        val left = right - sizePx
        val tops = listOf(
            caption.top + ((caption.bottom - caption.top - sizePx) / 2).coerceAtLeast(0),
            caption.top + insetPx,
            caption.bottom - insetPx - sizePx,
        )
        return tops.asSequence()
            .map { Bounds(left, it, right, it + sizePx) }
            .firstOrNull { target == null || !overlaps(it, slackPx, target, clearancePx) }
    }

    private fun overlaps(button: Bounds, slackPx: Int, target: Bounds, clearancePx: Int): Boolean =
        button.left < target.right + clearancePx &&
            target.left - clearancePx < button.right &&
            button.top - slackPx < target.bottom + clearancePx &&
            target.top - clearancePx < button.bottom + slackPx
}
