package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds

/** A rectangle in the overlay window's own pixels. */
data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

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

    /** False when the system's "remove animations" setting is on (scale 0). */
    fun pulseEnabled(animatorDurationScale: Float): Boolean = animatorDurationScale > 0f
}
