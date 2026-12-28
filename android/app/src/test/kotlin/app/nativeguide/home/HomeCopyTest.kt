package app.nativeguide.home

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HomeCopyTest {
    /**
     * Final review F4 (app review I-1): the first line no longer invites speaking the task on
     * NativeGuide's own home screen. The owner approved this one change on 28 Dec 2026; the other two
     * lines are the approved design's.
     */
    @Test
    fun howItWorksStartsInTheAppTheUserNeedsHelpWith() {
        assertEquals(
            listOf(
                "Open the app you need help with, then tap the bubble",
                "Tap the button that glows",
                "NativeGuide checks each step",
            ),
            HOW_IT_WORKS,
        )
    }
}
