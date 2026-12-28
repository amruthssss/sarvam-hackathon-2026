package app.nativeguide.core.screen

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class WindowPolicyTest {
    private val own = "in.nativeguide.app"

    private fun classify(pkg: String?, kind: WindowKind = WindowKind.APPLICATION, locked: Boolean = false) =
        WindowPolicy.classify(WindowFacts(pkg, kind, locked, own))

    @Test
    fun anotherAppsApplicationWindowIsReadable() = assertNull(classify("com.android.settings"))

    @Test
    fun systemUiIsBlockedWhateverItsWindowType() {
        for (kind in WindowKind.values()) assertEquals(BlockKind.SYSTEM_UI, classify("com.android.systemui", kind), "$kind")
    }

    @Test
    fun aLockedKeyguardBlocksEvenAnAppWindow() =
        assertEquals(BlockKind.KEYGUARD, classify("com.android.settings", locked = true))

    /** The lock screen itself is a System UI window: it must get the unlock caption, not the panel one. */
    @Test
    fun aLockedKeyguardOutranksSystemUiAndOwnWindows() {
        assertEquals(BlockKind.KEYGUARD, classify("com.android.systemui", WindowKind.SYSTEM, locked = true))
        assertEquals(BlockKind.KEYGUARD, classify(own, locked = true))
        assertEquals(BlockKind.UNKNOWN, classify(null, locked = true))
    }

    @Test
    fun ownWindowsAreBlocked() {
        assertEquals(BlockKind.OWN_APP, classify(own))
        assertEquals(BlockKind.OWN_APP, classify(own, WindowKind.ACCESSIBILITY_OVERLAY))
    }

    @Test
    fun keyboardSystemAndOverlayWindowsAreBlocked() {
        assertEquals(BlockKind.INPUT_METHOD, classify("com.google.android.inputmethod.latin", WindowKind.INPUT_METHOD))
        assertEquals(BlockKind.SYSTEM_WINDOW, classify("android", WindowKind.SYSTEM))
        assertEquals(BlockKind.SYSTEM_WINDOW, classify("com.android.settings", WindowKind.SPLIT_SCREEN_DIVIDER))
        assertEquals(BlockKind.SYSTEM_WINDOW, classify("com.android.settings", WindowKind.MAGNIFICATION_OVERLAY))
        assertEquals(BlockKind.ACCESSIBILITY_OVERLAY, classify("com.example.a11y", WindowKind.ACCESSIBILITY_OVERLAY))
    }

    @Test
    fun missingInformationFailsClosed() {
        assertEquals(BlockKind.UNKNOWN, classify(null))
        assertEquals(BlockKind.UNKNOWN, classify(""))
        assertEquals(BlockKind.UNKNOWN, classify("   "))
        assertEquals(BlockKind.UNKNOWN, classify("com.android.settings", WindowKind.UNKNOWN))
    }

    @ParameterizedTest
    @EnumSource(WindowKind::class)
    fun onlyAnApplicationWindowIsEverReadable(kind: WindowKind) =
        assertEquals(kind == WindowKind.APPLICATION, classify("com.android.settings", kind) == null)
}
