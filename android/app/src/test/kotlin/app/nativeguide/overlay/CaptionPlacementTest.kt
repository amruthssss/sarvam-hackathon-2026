package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CaptionPlacementTest {
    /** A bubble-relative caption covering y 850..1100 on a 2400 px screen. */
    private fun spot(target: Bounds?, originY: Int = 0, captionTop: Int = 850, captionBottom: Int = 1100) =
        CaptionPlacement.spot(target, originY, marginPx = 21, captionTop, captionBottom, screenHeight = 2400)

    private fun target(top: Int, bottom: Int) = Bounds(100, top, 300, bottom)

    @Test
    fun noTargetStaysByTheBubble() {
        assertEquals(CaptionSpot.NEAR_BUBBLE, spot(null))
    }

    @Test
    fun aTargetClearOfTheCaptionLeavesItByTheBubble() {
        assertEquals(CaptionSpot.NEAR_BUBBLE, spot(target(500, 600)))
        assertEquals(CaptionSpot.NEAR_BUBBLE, spot(target(1500, 1600)))
    }

    @Test
    fun aCoveredTargetInTheTopHalfMovesTheCaptionToTheBottom() {
        assertEquals(CaptionSpot.BOTTOM, spot(target(900, 1000)))
    }

    @Test
    fun aCoveredTargetInTheBottomHalfMovesTheCaptionToTheTop() {
        assertEquals(CaptionSpot.TOP, spot(target(1600, 1700), captionTop = 1500, captionBottom = 1750))
    }

    @Test
    fun coveringOnlyTheSpotlightMarginCountsAsCovering() {
        assertEquals(CaptionSpot.BOTTOM, spot(target(750, 840)))
        assertEquals(CaptionSpot.NEAR_BUBBLE, spot(target(700, 829)))
    }

    @Test
    fun theTargetIsMovedByTheWindowOrigin() {
        // Screen 1110..1200 is 1047..1137 in a window starting at 63, which reaches the caption.
        assertEquals(CaptionSpot.NEAR_BUBBLE, spot(target(1125, 1200)))
        assertEquals(CaptionSpot.BOTTOM, spot(target(1125, 1200), originY = 63))
    }

    @Test
    fun aTargetFillingMostOfTheScreenPicksTheSideWithMoreRoom() {
        assertEquals(CaptionSpot.BOTTOM, spot(target(100, 2100)))
        assertEquals(CaptionSpot.TOP, spot(target(300, 2300)))
        // Equal room on both sides.
        assertEquals(CaptionSpot.TOP, spot(target(100, 2300)))
    }

    // The window starts 63 px down a 2400 px screen, so its frame is 2337 px tall.
    private fun window(target: Bounds?, bubbleY: Int, captionHeight: Int = 250) = CaptionPlacement.window(
        target, originY = 63, marginPx = 21, bubbleY, bubbleHeight = 147, captionHeight, gapPx = 21,
        screenHeight = 2400,
    )

    /** Where Android draws a window anchored as [window] says, in frame coordinates. */
    private fun drawn(window: CaptionWindow, captionHeight: Int = 250): IntRange {
        val top = if (window.atTop) window.y else 2337 - window.y - captionHeight
        return top..(top + captionHeight)
    }

    @Test
    fun aboveTheBubbleIsDrawnWhereCoverageWasTested() {
        assertEquals(1329..1579, drawn(window(null, bubbleY = 1600)))
    }

    @Test
    fun aTargetJustAboveACaptionInTheLowerHalfIsNotCovered() {
        // Frame 1200..1290.
        val window = window(target(1263, 1353), bubbleY = 1600)
        val caption = drawn(window)
        assertTrue(1290 + 21 <= caption.first || 1200 - 21 >= caption.last, "caption $caption covers the target")
    }

    @Test
    fun belowTheBubbleIsDrawnWhereCoverageWasTested() {
        assertEquals(968..1218, drawn(window(null, bubbleY = 800)))
    }

    @Test
    fun aCaptionTallerThanTheSpaceAboveTheBubbleStartsAtTheTop() {
        assertEquals(0..1300, drawn(window(null, bubbleY = 1250, captionHeight = 1300), captionHeight = 1300))
    }

    @Test
    fun aMovedCaptionSitsAgainstTheEdge() {
        assertEquals(CaptionWindow(atTop = false, y = 21), window(target(900, 1100), bubbleY = 800))
        assertEquals(CaptionWindow(atTop = true, y = 21), window(target(1450, 1550), bubbleY = 1600))
    }
}
