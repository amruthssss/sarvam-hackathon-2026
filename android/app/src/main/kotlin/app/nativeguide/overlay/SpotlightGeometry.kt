package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds

/** A rectangle in the overlay window's own pixels. */
data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * A downward arrow in the overlay window's pixels: a stem at [x] from [top] to [tip], and a head
 * whose two strokes rise from [tip] to [halfWidth] either side of the stem.
 */
data class ScrollArrow(val x: Int, val top: Int, val tip: Int, val halfWidth: Int)

object SpotlightGeometry {
    /**
     * The hole to cut around [target], which is in screen pixels. The overlay's own on-screen origin
     * is subtracted, the margin added and the result clamped to the overlay. Null when the target
     * itself is entirely outside the overlay.
     */
    fun cutout(target: Bounds, originX: Int, originY: Int, marginPx: Int, width: Int, height: Int): IntRect? {
        val left = target.left - originX
        val top = target.top - originY
        val right = target.right - originX
        val bottom = target.bottom - originY
        if (right <= 0 || bottom <= 0 || left >= width || top >= height) return null
        return IntRect(
            left = (left - marginPx).coerceAtLeast(0),
            top = (top - marginPx).coerceAtLeast(0),
            right = (right + marginPx).coerceAtMost(width),
            bottom = (bottom + marginPx).coerceAtMost(height),
        )
    }

    /**
     * The scroll cue's arrow, centred in [hole]: [lengthPx] long, but never more than half the
     * hole's height or width. Null when the hole is too small to hold a readable arrow.
     */
    fun scrollArrow(hole: IntRect, lengthPx: Int): ScrollArrow? {
        val length = minOf(lengthPx, (hole.bottom - hole.top) / 2, (hole.right - hole.left) / 2)
        if (length < MIN_ARROW_PX) return null
        val top = (hole.top + hole.bottom) / 2 - length / 2
        return ScrollArrow(x = (hole.left + hole.right) / 2, top = top, tip = top + length, halfWidth = length / 3)
    }

    private const val MIN_ARROW_PX = 8

    /** False when the system's "remove animations" setting is on (scale 0). */
    fun pulseEnabled(animatorDurationScale: Float): Boolean = animatorDurationScale > 0f
}
