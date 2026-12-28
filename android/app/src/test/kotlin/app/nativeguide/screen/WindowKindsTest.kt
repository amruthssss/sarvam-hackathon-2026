package app.nativeguide.screen

import android.view.accessibility.AccessibilityWindowInfo
import app.nativeguide.core.screen.WindowKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WindowKindsTest {
    @Test
    fun theSixPlatformTypesMapToTheirKinds() {
        assertEquals(WindowKind.APPLICATION, WindowKinds.of(1))
        assertEquals(WindowKind.INPUT_METHOD, WindowKinds.of(2))
        assertEquals(WindowKind.SYSTEM, WindowKinds.of(3))
        assertEquals(WindowKind.ACCESSIBILITY_OVERLAY, WindowKinds.of(4))
        assertEquals(WindowKind.SPLIT_SCREEN_DIVIDER, WindowKinds.of(5))
        assertEquals(WindowKind.MAGNIFICATION_OVERLAY, WindowKinds.of(6))
    }

    /** The literals match the compileSdk's constants, which the compiler inlines (no stub is called). */
    @Test
    fun theLiteralsAreThePlatformConstants() {
        assertEquals(WindowKind.APPLICATION, WindowKinds.of(AccessibilityWindowInfo.TYPE_APPLICATION))
        assertEquals(WindowKind.INPUT_METHOD, WindowKinds.of(AccessibilityWindowInfo.TYPE_INPUT_METHOD))
        assertEquals(WindowKind.SYSTEM, WindowKinds.of(AccessibilityWindowInfo.TYPE_SYSTEM))
        assertEquals(WindowKind.ACCESSIBILITY_OVERLAY, WindowKinds.of(AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY))
        assertEquals(WindowKind.SPLIT_SCREEN_DIVIDER, WindowKinds.of(AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER))
        assertEquals(WindowKind.MAGNIFICATION_OVERLAY, WindowKinds.of(AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY))
    }

    @Test
    fun anyOtherTypeIsUnknown() {
        for (type in listOf(0, -1, 7, 99, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertEquals(WindowKind.UNKNOWN, WindowKinds.of(type), "$type")
        }
    }
}
