package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Feature B: the caption's Stop button takes touches, so, like the replay button, it never lies over
 * the highlighted target, its ring or its scroll arrow. It sits in the caption's bottom band, at the
 * start. Screen pixels of a 1080 x 2400 phone at 2.625 px per dp.
 */
class StopPlacementTest {
    private val width = 260
    private val height = 126 // 48 dp
    private val startInset = 84
    private val bottomInset = 21
    private val clearance = 32
    private val caption = Bounds(42, 100, 1038, 500)

    private fun spot(target: Bounds?, caption: Bounds = this.caption, slack: Int = 0) = StopPlacement.spot(
        caption = caption,
        target = target,
        clearancePx = clearance,
        widthPx = width,
        heightPx = height,
        startInsetPx = startInset,
        bottomInsetPx = bottomInset,
        slackPx = slack,
    )

    private fun overlaps(a: Bounds, b: Bounds) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun grown(b: Bounds, dx: Int, dy: Int) = Bounds(b.left - dx, b.top - dy, b.right + dx, b.bottom + dy)

    @Test
    fun withNoTargetItSitsAtTheBottomStartOfTheCaption() {
        assertEquals(Bounds(42 + 84, 500 - 21 - 126, 42 + 84 + 260, 500 - 21), spot(null))
    }

    @Test
    fun aTargetUnderTheSpotLeavesNoButton() {
        assertNull(spot(Bounds(0, 150, 1080, 2300))) // a scroll list under the whole caption
        assertNull(spot(Bounds(100, 360, 300, 420))) // a small target right where it would go
    }

    @Test
    fun aTargetElsewhereLeavesItAlone() {
        assertEquals(spot(null), spot(Bounds(600, 0, 1080, 2400))) // the end half, beside it
        assertEquals(spot(null), spot(Bounds(0, 700, 1080, 900))) // well below the caption
    }

    @Test
    fun slackWidensTheClearance() {
        val below = Bounds(0, 520, 1080, 2400)
        assertEquals(spot(null), spot(below, slack = 0))
        assertNull(spot(below, slack = 60))
    }

    @Test
    fun neverOverlapsTheTargetOrItsRing() {
        var placed = 0
        var dropped = 0
        val captions = buildList {
            for (top in 0..2000 step 125) for (h in listOf(220, 330, 480)) add(Bounds(42, top, 1038, top + h))
        }
        val targets = buildList {
            for (left in listOf(0, 90, 300, 420, 700)) for (w in listOf(30, 120, 500, 1080 - left)) {
                if (left + w > 1080) continue
                for (top in 0..2300 step 115) for (h in listOf(40, 200, 900, 2400 - top)) {
                    if (h <= 0 || top + h > 2400) continue
                    add(Bounds(left, top, left + w, top + h))
                }
            }
        }
        for (slack in listOf(0, 126)) for (box in captions) for (target in targets) {
            val button = spot(target, box, slack)
            if (button == null) {
                dropped++
                continue
            }
            placed++
            assertFalse(overlaps(grown(button, 0, slack), grown(target, clearance, clearance)), "$button over $target")
            assertEquals(width, button.right - button.left)
            assertEquals(height, button.bottom - button.top)
            assertTrue(button.left >= box.left && button.right <= box.right && button.top >= box.top && button.bottom <= box.bottom)
        }
        assertTrue(placed > 1_000 && dropped > 1_000, "both outcomes: $placed placed, $dropped dropped")
    }
}
