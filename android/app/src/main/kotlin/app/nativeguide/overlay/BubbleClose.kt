package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds

/**
 * Feature G: the round close target shown at the bottom centre while the person drags the bubble. Letting
 * go of the bubble over it hides the bubble; anywhere else the bubble snaps to an edge as before. This
 * is the person's own drag: nothing is tapped or moved for them.
 */
object CloseTarget {
    /** At least 56 dp, so it is easy to hit with a bubble. */
    const val SIZE_DP = 64

    /** How far above the bottom of the overlay frame (above the navigation bar) it sits. */
    const val MARGIN_DP = 32

    /** How far outside the target the bubble's centre may still be let go. */
    const val SLOP_DP = 16

    /** The target in screen pixels: [sizePx] square, centred, [marginPx] above [frameBottom]. */
    fun bounds(screenWidth: Int, frameBottom: Int, sizePx: Int, marginPx: Int): Bounds {
        val left = (screenWidth - sizePx) / 2
        val bottom = frameBottom - marginPx
        return Bounds(left, bottom - sizePx, left + sizePx, bottom)
    }

    /** Whether the bubble's centre ([x], [y]) lies on [target] grown by [slopPx] on every side. */
    fun isOver(target: Bounds, x: Int, y: Int, slopPx: Int): Boolean =
        x >= target.left - slopPx && x <= target.right + slopPx && y >= target.top - slopPx && y <= target.bottom + slopPx
}

/**
 * Feature G: whether the person has hidden the bubble. Memory only: no setting is stored, so a service
 * that starts again (a new instance) shows the bubble. Main thread only.
 */
class BubbleVisibility {
    var hidden: Boolean = false
        private set

    /** The bubble was let go with its centre at ([x], [y]). True when that hid it now. */
    fun release(target: Bounds, x: Int, y: Int, slopPx: Int): Boolean {
        if (hidden || !CloseTarget.isOver(target, x, y, slopPx)) return false
        hidden = true
        return true
    }

    /** The person opened NativeGuide. True when the bubble was hidden and comes back now. */
    fun onOwnAppOpened(): Boolean {
        if (!hidden) return false
        hidden = false
        return true
    }
}
