package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Feature G: drag the bubble onto the close target to hide it; it comes back when NativeGuide is opened. */
class BubbleCloseTest {
    private val target = Bounds(456, 2100, 624, 2268) // 64 dp at 2.625 px per dp, bottom centre
    private val slop = 42

    @Test
    fun theCloseTargetSitsAtTheBottomCentreAndIsAtLeast56Dp() {
        assertTrue(CloseTarget.SIZE_DP >= 56)
        val placed = CloseTarget.bounds(screenWidth = 1080, frameBottom = 2300, sizePx = 168, marginPx = 32)
        assertEquals(Bounds(456, 2300 - 32 - 168, 624, 2300 - 32), placed)
    }

    @Test
    fun aReleaseCountsOnlyWhenTheBubblesCentreIsOverTheTarget() {
        assertTrue(CloseTarget.isOver(target, 540, 2184, slop))
        assertTrue(CloseTarget.isOver(target, 456 - slop, 2100 - slop, slop)) // the corner of the slop
        assertFalse(CloseTarget.isOver(target, 456 - slop - 1, 2184, slop))
        assertFalse(CloseTarget.isOver(target, 540, 2268 + slop + 1, slop))
        assertFalse(CloseTarget.isOver(target, 540, 1200, slop)) // the middle of the screen
    }

    @Test
    fun releasedOverTheTargetHidesTheBubbleOnce() {
        val visibility = BubbleVisibility()
        assertFalse(visibility.hidden)
        assertFalse(visibility.release(target, 540, 1200, slop)) // elsewhere: today's snap, still shown
        assertFalse(visibility.hidden)
        assertTrue(visibility.release(target, 540, 2184, slop))
        assertTrue(visibility.hidden)
        assertFalse(visibility.release(target, 540, 2184, slop)) // already hidden: no second close
    }

    @Test
    fun openingNativeGuideBringsTheBubbleBack() {
        val visibility = BubbleVisibility()
        assertFalse(visibility.onOwnAppOpened(), "already shown: nothing to bring back")
        visibility.release(target, 540, 2184, slop)
        assertTrue(visibility.onOwnAppOpened())
        assertFalse(visibility.hidden)
        assertFalse(visibility.onOwnAppOpened())
    }

    /** Memory only: a new service (a restart) starts with the bubble shown. */
    @Test
    fun aRestartedServiceShowsTheBubble() {
        val before = BubbleVisibility()
        before.release(target, 540, 2184, slop)
        assertTrue(before.hidden)
        assertFalse(BubbleVisibility().hidden)
    }
}
