package app.nativeguide.screen

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import app.nativeguide.core.screen.BlockKind
import app.nativeguide.core.screen.Blocked
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Final review F2: the lock state is checked before the active window's root is fetched, so a lock
 * screen's root (and whatever the platform prefetches with it) never reaches the process. JVM only:
 * this pins the order of the calls, not device behaviour.
 */
class ScreenReaderTest {
    /** Never asked anything here: every read under test ends before the service is used. */
    private val service = object : AccessibilityService() {
        override fun onAccessibilityEvent(event: AccessibilityEvent) = Unit

        override fun onInterrupt() = Unit
    }

    private var rootFetches = 0

    /** The root provider counts its calls and finds no root. */
    private fun reader(keyguardLocked: (() -> Boolean)?) =
        ScreenReader(service, DenyList(emptySet()), keyguardLocked) {
            rootFetches += 1
            null
        }

    @Test
    fun aLockedPhoneIsBlockedWithoutFetchingTheRoot() {
        assertEquals(Blocked(BlockKind.KEYGUARD), reader { true }.read())
        assertEquals(0, rootFetches)
    }

    @Test
    fun anUnknownLockStateIsBlockedWithoutFetchingTheRoot() {
        assertEquals(Blocked(BlockKind.UNKNOWN), reader(null).read())
        assertEquals(0, rootFetches)
    }

    @Test
    fun aFailedLockQueryFailsClosedWithoutFetchingTheRoot() {
        assertEquals(Blocked(BlockKind.UNKNOWN), reader { throw IllegalStateException() }.read())
        assertEquals(0, rootFetches)
    }

    @Test
    fun anUnlockedPhoneFetchesTheRoot() {
        assertEquals(Blocked(BlockKind.UNKNOWN), reader { false }.read()) // no root: blocked, as before
        assertEquals(1, rootFetches)
    }
}
