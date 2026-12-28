package app.nativeguide.screen

import app.nativeguide.core.screen.WindowKind

/**
 * `AccessibilityWindowInfo.TYPE_*` as plain numbers, so this runs on the JVM. Checked against the
 * compileSdk 35 `android.jar`: APPLICATION 1, INPUT_METHOD 2, SYSTEM 3, ACCESSIBILITY_OVERLAY 4,
 * SPLIT_SCREEN_DIVIDER 5, MAGNIFICATION_OVERLAY 6. Any other number is [WindowKind.UNKNOWN], which blocks.
 */
object WindowKinds {
    fun of(type: Int): WindowKind = when (type) {
        1 -> WindowKind.APPLICATION
        2 -> WindowKind.INPUT_METHOD
        3 -> WindowKind.SYSTEM
        4 -> WindowKind.ACCESSIBILITY_OVERLAY
        5 -> WindowKind.SPLIT_SCREEN_DIVIDER
        6 -> WindowKind.MAGNIFICATION_OVERLAY
        else -> WindowKind.UNKNOWN
    }
}
