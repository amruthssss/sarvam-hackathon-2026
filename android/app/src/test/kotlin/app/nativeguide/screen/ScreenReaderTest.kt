package app.nativeguide.screen

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import app.nativeguide.core.screen.BlockKind
import app.nativeguide.core.screen.Blocked
import app.nativeguide.guide.WindowProbe
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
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

    /**
     * Spec 14.1: NativeGuide's own window (the listening sheet with the person's typed words in its
     * field) is never part of a snapshot. It is blocked from its package alone, before any of its
     * content is touched. JVM only: the platform's real window list is not exercised.
     */
    @Test
    fun ownWindowNeverInSnapshot() {
        val touched = mutableListOf<String>()
        val sheet = object : AccessibilityNodeInfo() {
            override fun getPackageName(): CharSequence = OWN

            override fun getWindowId() = 7

            override fun getChildCount(): Int = 1.also { touched += "children" }

            override fun getText(): CharSequence = "open youtube".also { touched += "text" }

            override fun getContentDescription(): CharSequence? = null.also { touched += "description" }
        }
        val own = object : AccessibilityService() {
            override fun onAccessibilityEvent(event: AccessibilityEvent) = Unit

            override fun onInterrupt() = Unit

            override fun getPackageName(): String = OWN

            override fun getWindows(): List<AccessibilityWindowInfo> = emptyList()
        }
        val read = ScreenReader(own, DenyList(emptySet()), { false }) { sheet }.read()
        assertEquals(Blocked(BlockKind.OWN_APP), read)
        assertTrue(touched.isEmpty(), "the own window's content was read: $touched")
    }

    /**
     * I-1: the probe after a final end says which app is in front, or why it is protected, from the
     * same checks a read makes first. It never touches a window's title or content.
     */
    @Test
    fun theProbeNeverTouchesContent() {
        assertEquals(WindowProbe.Protected(BlockKind.KEYGUARD), reader { true }.activeWindow())
        assertEquals(WindowProbe.Protected(BlockKind.UNKNOWN), reader(null).activeWindow())
        assertEquals(WindowProbe.Protected(BlockKind.UNKNOWN), reader { throw IllegalStateException() }.activeWindow())
        assertEquals(0, rootFetches)

        val touched = mutableListOf<String>()
        fun root(packageName: String) = object : AccessibilityNodeInfo() {
            override fun getPackageName(): CharSequence = packageName

            override fun getWindowId() = 7

            override fun getChildCount(): Int = 1.also { touched += "children" }

            override fun getText(): CharSequence = "a chat message".also { touched += "text" }

            override fun getContentDescription(): CharSequence? = null.also { touched += "description" }
        }
        val windowsAsked = mutableListOf<String>()
        val own = object : AccessibilityService() {
            override fun onAccessibilityEvent(event: AccessibilityEvent) = Unit

            override fun onInterrupt() = Unit

            override fun getPackageName(): String = OWN

            override fun getWindows(): List<AccessibilityWindowInfo> = emptyList<AccessibilityWindowInfo>().also { windowsAsked += "windows" }
        }
        // Without its window's type the chat app counts as unknown, exactly as a read would say.
        val chat = ScreenReader(own, DenyList(emptySet()), { false }) { root("com.whatsapp") }
        assertEquals(WindowProbe.Protected(BlockKind.UNKNOWN), chat.activeWindow())
        assertEquals(Blocked(BlockKind.UNKNOWN), chat.read())
        assertEquals(
            WindowProbe.Protected(BlockKind.OWN_APP),
            ScreenReader(own, DenyList(emptySet()), { false }) { root(OWN) }.activeWindow(),
        )
        assertTrue(touched.isEmpty(), "the probe read content: $touched")
        assertTrue(windowsAsked.isNotEmpty(), "the probe asks the window type")
    }

    private companion object {
        const val OWN = "in.nativeguide.app"
    }
}
