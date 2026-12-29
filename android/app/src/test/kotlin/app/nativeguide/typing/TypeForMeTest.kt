package app.nativeguide.typing

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.screen.RawRect
import app.nativeguide.core.screen.WindowKind
import app.nativeguide.screen.DenyList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A4: the one file that acts guards itself. JVM only, with fake platform nodes and windows: this pins
 * which checks [TypeForMe] runs and on what (fix round 2, Minor 5 and Minor 7), not what a device does
 * with the text. The JVM has no working `Bundle`, so the test's `setText` stands in for the one action.
 */
class TypeForMeTest {
    /** Never asked anything here: every fill under test ends before the service is used. */
    private val service = object : AccessibilityService() {
        override fun onAccessibilityEvent(event: AccessibilityEvent) = Unit

        override fun onInterrupt() = Unit
    }

    private val field = Bounds(40, 120, 1040, 240)
    private val youtube = "com.google.android.youtube"

    @Test
    fun refusesWordsWithALineBreakBeforeReadingAnything() {
        var lockChecks = 0
        val typer = TypeForMe(service, DenyList(emptySet()), keyguardLocked = {
            lockChecks += 1
            true // locked: a fill that gets this far reads nothing more
        })
        for (words in listOf("news\n", "news\r\n", "a\tb", "x\u2028", "y\u2029", "\u0000", "", "news\u200B", "\u202Enews")) {
            assertFalse(typer.fill(youtube, field, words))
        }
        assertEquals(0, lockChecks, "refused before the lock state, the window or the tree is touched")
        assertFalse(typer.fill(youtube, field, "news"))
        assertEquals(1, lockChecks)
    }

    @Test
    fun anUnknownLockStateRefuses() {
        assertFalse(TypeForMe(service, DenyList(emptySet()), null).fill(youtube, field, "news"))
    }

    /** Fix round 2 (Minor 5): the baseline. With every check passing, the one action reaches the step's field. */
    @Test
    fun typesIntoTheStepsFieldWhenEveryCheckPasses() {
        Screen().run {
            assertTrue(fill("cooking videos"))
            assertSame(search, typed.single().first)
            assertEquals("cooking videos", typed.single().second)
        }
        // A joiner in an Indic spelling reaches the field unchanged.
        Screen().run {
            assertTrue(fill("എന്\u200Dറെ പാട്ടുകൾ"))
            assertEquals("എന്\u200Dറെ പാട്ടുകൾ", typed.single().second)
        }
        // A harmless label node does not stop it.
        Screen().run {
            search.labelNode = FakeNode().apply { label = "Search" }
            assertTrue(fill())
        }
    }

    /**
     * Fix round 2 (Minor 5): TypeForMe's window check. The window policy must allow the window (not
     * the keyboard, not NativeGuide, phone still unlocked), and it must still be the step's app.
     */
    @Test
    fun refusesAnotherAppOrAProtectedWindow() {
        Screen().run {
            root.pkg = "com.whatsapp" // another app came to the front after the step was planned
            assertRefused()
        }
        Screen().run {
            windowKind = WindowKind.INPUT_METHOD // the keyboard's window
            assertRefused()
        }
        Screen().run {
            root.pkg = phone.ownPackage // NativeGuide's own screen, even as the step's "app"
            assertFalse(typer().fill(phone.ownPackage, field, "news"))
            assertTrue(typed.isEmpty())
        }
        Screen().run {
            var asks = 0
            lock = { asks++ > 0 } // unlocked at the first ask, locked when the window is judged
            assertRefused()
        }
        Screen().run {
            denied = setOf(youtube)
            assertRefused()
        }
    }

    /** Fix round 2 (Minor 5): a field that holds text at the tap is refused (read as a flag, after the refresh). */
    @Test
    fun refusesAFieldThatHoldsTextAtTheTap() {
        Screen().run {
            search.showingHint = false
            assertRefused()
        }
        Screen().run {
            search.atRefresh = { showingHint = false } // the person typed a draft before tapping
            assertRefused()
        }
    }

    /** Fix round 2 (Minor 5): the label node the app ties to the field, read after the refresh. */
    @Test
    fun refusesWhenTheLabelNodeNamesASecret() {
        Screen().run {
            search.labelNode = FakeNode().apply { label = "Verification code" }
            assertRefused()
        }
        Screen().run {
            search.labelNode = FakeNode().apply { description = "One-time password" }
            assertRefused()
        }
        Screen().run {
            search.labelNode = FakeNode().apply { editableField = true } // a "label" that holds typed content
            assertRefused()
        }
        Screen().run {
            search.atRefresh = { labelNode = FakeNode().apply { label = "Card number" } }
            assertRefused()
        }
    }

    /** The checks run on the node as it is at the tap: fetched again, and refused if it changed or went. */
    @Test
    fun refusesWhenTheFieldChangedOrWentAtTheRefresh() {
        Screen().run {
            search.atRefresh = { passwordField = true }
            assertRefused()
        }
        Screen().run {
            search.atRefresh = { hint = "Enter OTP" }
            assertRefused()
        }
        Screen().run {
            search.atRefresh = { area = RawRect(40, 900, 1040, 1020) } // moved away from the step's bounds
            assertRefused()
        }
        Screen().run {
            search.stillThere = false
            assertRefused()
        }
    }

    /**
     * Fix round 2 (Minor 7): from Android 16 (API 36), where a field can have several label nodes,
     * every one is read; before it, the one label node is.
     */
    @Test
    fun fromAndroid16EveryLabelNodeIsRead() {
        fun twoLabels(second: String) = Screen(android16 = true).apply {
            val name = FakeNode().apply { label = "Name" }
            search.labelNode = name // the platform's single label is the first of the list
            (search as Android16Node).labelList = listOf(name, FakeNode().apply { label = second })
        }
        twoLabels("Verification code").run {
            apiLevel = 36
            assertRefused()
        }
        twoLabels("Full name").run {
            apiLevel = 36
            assertTrue(fill())
        }
        // Before API 36 there is no list to read, and it is not looked for.
        twoLabels("Verification code").run {
            apiLevel = 35
            assertTrue(fill())
        }
        // A platform that should have the list but does not give it: refused.
        Screen().run {
            apiLevel = 36
            assertRefused()
        }
        Screen(android16 = true).run {
            apiLevel = 36
            (search as Android16Node).labelList = null
            assertRefused()
        }
    }

    /** YouTube's search box at the step's bounds, in YouTube's ordinary window, phone unlocked. */
    private inner class Screen(android16: Boolean = false) {
        val search: FakeNode = (if (android16) Android16Node() else FakeNode()).apply {
            editableField = true
            hint = "Search YouTube"
            area = RawRect(40, 120, 1040, 240)
        }
        val root = FakeNode().apply {
            pkg = youtube
            kids = listOf(FakeNode().apply { kids = listOf(search) })
        }
        val phone = Phone(root)
        var windowKind = WindowKind.APPLICATION
        var lock: () -> Boolean = { false }
        var denied: Set<String> = emptySet()
        var apiLevel = 34

        /** What the one action was given; nodes are compared by identity only. */
        val typed = mutableListOf<Pair<AccessibilityNodeInfo, String>>()

        fun typer() = TypeForMe(
            phone,
            DenyList(denied),
            keyguardLocked = lock,
            apiLevel = apiLevel,
            windowKindOf = { windowId -> if (windowId == WINDOW_ID) windowKind else WindowKind.UNKNOWN },
            setText = { node, words ->
                typed += node to words
                true
            },
        )

        fun fill(words: String = "news") = typer().fill(youtube, field, words)

        fun assertRefused() {
            assertFalse(fill())
            assertTrue(typed.isEmpty(), "the one action was not reached")
        }
    }

    /**
     * The accessibility service as TypeForMe sees it: the active window's root and NativeGuide's own
     * package. The window's type comes from the `windowKindOf` seam: the compile-time android.jar
     * makes `AccessibilityWindowInfo` final, so it cannot be faked.
     */
    private class Phone(private val root: AccessibilityNodeInfo) : AccessibilityService() {
        val ownPackage = "in.nativeguide.app"

        override fun onAccessibilityEvent(event: AccessibilityEvent) = Unit

        override fun onInterrupt() = Unit

        override fun getRootInActiveWindow(): AccessibilityNodeInfo = root

        override fun getPackageName(): String = ownPackage
    }

    /**
     * A platform node with only what TypeForMe may read. Reading a field's text fails the test, and so
     * does anything not faked here (the JVM's android.jar throws), which TypeForMe turns into a refusal.
     */
    open class FakeNode : AccessibilityNodeInfo() {
        var pkg: String? = null
        var editableField = false
        var passwordField = false
        var hint: String? = null
        var description: String? = null

        /** A static label's text; a field's text is never read. */
        var label: String? = null
        var area = RawRect(0, 0, 1080, 2400)
        var kids: List<AccessibilityNodeInfo> = emptyList()
        var showingHint = true
        var labelNode: AccessibilityNodeInfo? = null
        var stillThere = true
        var atRefresh: FakeNode.() -> Unit = {}

        override fun getPackageName(): CharSequence? = pkg

        override fun getWindowId() = WINDOW_ID

        override fun getChildCount() = kids.size

        override fun getChild(index: Int): AccessibilityNodeInfo = kids[index]

        override fun isVisibleToUser() = true

        override fun isEditable() = editableField

        override fun isPassword() = passwordField

        override fun getInputType() = 0

        override fun getHintText(): CharSequence? = hint

        override fun getContentDescription(): CharSequence? = description

        override fun getText(): CharSequence? =
            if (editableField || passwordField) throw AssertionError("a field's text must never be read") else label

        override fun getBoundsInScreen(outBounds: Rect) {
            outBounds.left = area.left
            outBounds.top = area.top
            outBounds.right = area.right
            outBounds.bottom = area.bottom
        }

        override fun refresh(): Boolean {
            atRefresh(this)
            return stillThere
        }

        override fun getLabeledBy(): AccessibilityNodeInfo? = labelNode

        override fun isShowingHintText() = showingHint

        override fun equals(other: Any?) = this === other

        override fun hashCode() = System.identityHashCode(this)

        override fun toString() = "FakeNode"
    }

    /**
     * A node of Android 16 (API 36), which may have several label nodes. The app compiles against
     * API 35, which does not have the method, so TypeForMe looks it up by name.
     */
    class Android16Node : FakeNode() {
        var labelList: List<AccessibilityNodeInfo>? = emptyList()

        @Suppress("unused") // found by reflection, as on the device
        fun getLabeledByList(): List<AccessibilityNodeInfo>? = labelList
    }

    private companion object {
        const val WINDOW_ID = 7
    }
}
