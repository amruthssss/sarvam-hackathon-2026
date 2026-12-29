package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds

/**
 * Where the caption's Stop button goes (Feature B). Like the replay button it takes touches, so it must
 * never lie over the highlighted target: a tap there would stop the task instead of reaching the app.
 */
object StopPlacement {
    /**
     * A [widthPx] x [heightPx] button in the [caption]'s bottom band, [startInsetPx] in from its start
     * edge and [bottomInsetPx] up from its bottom, in screen pixels. Null when it would come within
     * [clearancePx] of [target] (the spotlight ring and its scroll arrow lie inside that); [slackPx]
     * widens the test vertically when the caption's place on screen is only estimated. The caption then
     * shows no Stop button; the bubble's long press and its new-task sheet still stop the task.
     */
    fun spot(
        caption: Bounds,
        target: Bounds?,
        clearancePx: Int,
        widthPx: Int,
        heightPx: Int,
        startInsetPx: Int,
        bottomInsetPx: Int,
        slackPx: Int = 0,
    ): Bounds? {
        val left = caption.left + startInsetPx
        val bottom = caption.bottom - bottomInsetPx
        val button = Bounds(left, bottom - heightPx, left + widthPx, bottom)
        if (target == null) return button
        val clear = button.right <= target.left - clearancePx ||
            target.right + clearancePx <= button.left ||
            button.bottom + slackPx <= target.top - clearancePx ||
            target.bottom + clearancePx <= button.top - slackPx
        return if (clear) button else null
    }
}
