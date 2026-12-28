package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpotlightGeometryTest {
    private fun cutout(target: Bounds, originX: Int = 0, originY: Int = 0) =
        SpotlightGeometry.cutout(target, originX, originY, marginPx = 21, width = 1080, height = 2337)

    @Test
    fun subtractsOriginAndAddsMargin() {
        assertEquals(IntRect(79, 416, 321, 558), cutout(Bounds(100, 500, 300, 600), originY = 63))
    }

    @Test
    fun landscapeCutoutOffset() {
        assertEquals(IntRect(291, 479, 533, 621), cutout(Bounds(400, 500, 600, 600), originX = 88))
    }

    @Test
    fun clampsToTheOverlay() {
        assertEquals(IntRect(0, 0, 71, 71), cutout(Bounds(0, 0, 50, 50)))
        assertEquals(IntRect(979, 2279, 1080, 2337), cutout(Bounds(1000, 2300, 1200, 2500)))
    }

    @Test
    fun offOverlayIsNull() {
        assertNull(cutout(Bounds(1100, 500, 1200, 600)))
        assertNull(cutout(Bounds(100, 2400, 300, 2500)))
        // Entirely above the overlay, although its margin would reach into it.
        assertNull(cutout(Bounds(100, 0, 300, 60), originY = 63))
    }

    @Test
    fun pulseOffWhenAnimationsRemoved() {
        assertFalse(SpotlightGeometry.pulseEnabled(0f))
        assertTrue(SpotlightGeometry.pulseEnabled(1f))
    }
}
