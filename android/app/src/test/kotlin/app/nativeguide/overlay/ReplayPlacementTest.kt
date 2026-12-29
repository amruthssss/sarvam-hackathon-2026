package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Review minor 1 (AN-1): the caption's touchable replay button never lies over the highlighted
 * target, its ring or its scroll arrow, so it never takes the person's own tap or swipe. With no free
 * spot there is no button. Screen pixels of a 1080 x 2400 phone at 2.625 px per dp.
 */
class ReplayPlacementTest {
    private val size = 126 // 48 dp
    private val inset = 21 // 8 dp
    private val clearance = 32 // the spotlight margin and its ring: 12 dp
    private val caption = Bounds(42, 100, 1038, 400)

    private fun spot(target: Bounds?, caption: Bounds = this.caption, slack: Int = 0) =
        ReplayPlacement.spot(caption, target, clearancePx = clearance, sizePx = size, insetPx = inset, slackPx = slack)

    /** Overlap with some area; touching edges do not overlap. */
    private fun overlaps(a: Bounds, b: Bounds) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun grown(b: Bounds, dx: Int, dy: Int) = Bounds(b.left - dx, b.top - dy, b.right + dx, b.bottom + dy)

    @Test
    fun withNoTargetItSitsCentredOnTheCaptionsEndEdge() {
        assertEquals(Bounds(1038 - 21 - 126, 100 + (300 - 126) / 2, 1038 - 21, 100 + (300 - 126) / 2 + 126), spot(null))
    }

    @Test
    fun aTallListUnderTheCaptionLeavesNoSpot() {
        // The review's case: a scroll list (0,150)-(1080,2300); the caption was moved to the top edge,
        // which still lies inside the list. Any button there would take the swipe meant for the list.
        assertNull(spot(Bounds(0, 150, 1080, 2300), caption = Bounds(42, 71, 1038, 321)))
    }

    @Test
    fun aTargetAwayFromTheEndColumnLeavesTheCentreFree() {
        assertEquals(spot(null), spot(Bounds(0, 0, 500, 2400))) // the left half, beside the caption
        assertEquals(spot(null), spot(Bounds(0, 600, 1080, 900))) // well below it
    }

    @Test
    fun aTargetAcrossTheCentreMovesTheButtonToTheTopOrBottom() {
        val low = spot(Bounds(800, 330, 1080, 380))!! // near the caption's bottom: the top is free
        assertEquals(100 + inset, low.top)
        val high = spot(Bounds(800, 160, 1080, 200))!! // near its top: the bottom is free
        assertEquals(400 - inset, high.bottom)
    }

    @Test
    fun aTargetJustBesideTheColumnStillCountsItsRing() {
        // The button's column is x 891-1017. A target ending 11 px to its left, or starting 13 px to its
        // right, has its ring over the column: no spot on a target that runs the full height.
        assertNull(spot(Bounds(860, 0, 880, 2400)))
        assertNull(spot(Bounds(1030, 0, 1080, 2400)))
        assertEquals(spot(null), spot(Bounds(800, 0, 858, 2400))) // 33 px away: clear
    }

    @Test
    fun slackWidensTheClearance() {
        val below = Bounds(0, 420, 1080, 2400)
        assertEquals(spot(null), spot(below, slack = 0))
        assertEquals(100 + inset, spot(below, slack = 90)!!.top) // centre too close once it may shift
        assertNull(spot(below, slack = 200))
    }

    @Test
    fun neverOverlapsTheTargetOrItsRing() {
        var placed = 0
        var dropped = 0
        val captions = buildList {
            for (top in 0..2200 step 110) for (height in listOf(150, 260, 400)) add(Bounds(42, top, 1038, top + height))
        }
        val targets = buildList {
            for (left in listOf(0, 300, 700, 870, 950, 1030)) for (width in listOf(20, 60, 400, 1080 - left)) {
                if (left + width > 1080) continue
                for (top in 0..2300 step 115) for (height in listOf(40, 180, 900, 2400 - top)) {
                    if (height <= 0 || top + height > 2400) continue
                    add(Bounds(left, top, left + width, top + height))
                }
            }
        }
        for (slack in listOf(0, 126)) for (box in captions) {
            assertTrue(spot(null, box, slack) != null, "no target: always a spot")
            for (target in targets) {
                val button = spot(target, box, slack)
                if (button == null) {
                    dropped++
                    continue
                }
                placed++
                assertFalse(
                    overlaps(grown(button, 0, slack), grown(target, clearance, clearance)),
                    "button $button (slack $slack) over target $target, caption $box",
                )
                assertEquals(size, button.right - button.left)
                assertEquals(size, button.bottom - button.top)
                assertTrue(button.right == box.right - inset && button.top >= box.top && button.bottom <= box.bottom, "$button inside $box")
            }
        }
        assertTrue(placed > 1_000 && dropped > 1_000, "the sweep reaches both outcomes: $placed placed, $dropped dropped")
    }
}
