package app.nativeguide.audio

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ClipTrackerTest {
    @Test
    fun onlyTheLatestClipIsCurrent() {
        val tracker = ClipTracker()
        val a = tracker.start()
        val b = tracker.start()
        assertFalse(tracker.isCurrent(a))
        assertTrue(tracker.isCurrent(b))
    }

    @Test
    fun invalidateMakesNoneCurrent() {
        val tracker = ClipTracker()
        val a = tracker.start()
        tracker.invalidate()
        assertFalse(tracker.isCurrent(a))
        val b = tracker.start()
        assertTrue(tracker.isCurrent(b))
        assertFalse(tracker.isCurrent(a))
    }
}
