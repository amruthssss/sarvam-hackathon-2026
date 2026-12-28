package app.nativeguide.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class EdgeSnapTest {
    @Test
    fun leftHalfSnapsLeft() {
        assertEquals(0, EdgeSnap.snapX(300, 1080, 168))
    }

    @Test
    fun rightHalfSnapsRight() {
        assertEquals(912, EdgeSnap.snapX(700, 1080, 168))
    }
}
