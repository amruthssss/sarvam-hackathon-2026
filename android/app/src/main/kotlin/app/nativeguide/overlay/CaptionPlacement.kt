package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds

/** Where the caption goes: beside the bubble, or against the top or bottom of the screen. */
enum class CaptionSpot { NEAR_BUBBLE, TOP, BOTTOM }

/** How the caption window is anchored: [y] from the frame's top if [atTop], else from its bottom. */
data class CaptionWindow(val atTop: Boolean, val y: Int)

object CaptionPlacement {
    /**
     * The caption stays beside the bubble unless it would cover the highlighted [target] or its
     * margin there, and then goes to the edge with more room. [target] is in screen pixels;
     * [captionTop] and [captionBottom] are the beside-the-bubble extent in the window frame, which
     * starts at [originY]. The caption is nearly full width, so only the vertical extent counts.
     */
    fun spot(
        target: Bounds?,
        originY: Int,
        marginPx: Int,
        captionTop: Int,
        captionBottom: Int,
        screenHeight: Int,
    ): CaptionSpot {
        if (target == null) return CaptionSpot.NEAR_BUBBLE
        val top = target.top - originY
        val bottom = target.bottom - originY
        val covered = top - marginPx < captionBottom && bottom + marginPx > captionTop
        return when {
            !covered -> CaptionSpot.NEAR_BUBBLE
            top < screenHeight - bottom -> CaptionSpot.BOTTOM
            else -> CaptionSpot.TOP
        }
    }

    /** The anchoring for a caption of [captionHeight]: below a bubble in the top half, else above it. */
    fun window(
        target: Bounds?,
        originY: Int,
        marginPx: Int,
        bubbleY: Int,
        bubbleHeight: Int,
        captionHeight: Int,
        gapPx: Int,
        screenHeight: Int,
    ): CaptionWindow {
        val below = bubbleY < screenHeight / 2
        // Anchored from the top in both halves: a bottom anchor is measured from the frame's height,
        // which is not screenHeight, and would draw the caption away from the extent tested here.
        val top = (if (below) bubbleY + bubbleHeight + gapPx else bubbleY - gapPx - captionHeight)
            .coerceAtLeast(0)
        val spot = spot(target, originY, marginPx, top, top + captionHeight, screenHeight)
        return when (spot) {
            CaptionSpot.NEAR_BUBBLE -> CaptionWindow(atTop = true, y = top)
            CaptionSpot.TOP -> CaptionWindow(atTop = true, y = gapPx)
            CaptionSpot.BOTTOM -> CaptionWindow(atTop = false, y = gapPx)
        }
    }
}
