package app.nativeguide.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Spec 14.1: the optional typed request in the listening sheet. JVM only: the sheet's model and bridge, not its views. */
class ListenSheetTypingTest {
    private val typingControls = setOf(SheetControl.TYPE, SheetControl.TEXT_FIELD, SheetControl.SEND)

    @Test
    fun noTypingControlEverShowsWhenTypingIsNotAllowed() {
        for (listening in listOf(false, true)) for (typing in listOf(false, true)) {
            val controls = ListenSheetLayout.controls(typingAllowed = false, listening = listening, typing = typing)
            assertTrue(controls.none { it in typingControls }, "listening=$listening typing=$typing: $controls")
        }
        assertEquals(listOf(SheetControl.SPEAK, SheetControl.CANCEL), ListenSheetLayout.controls(false, listening = false, typing = false))
    }

    @Test
    fun typeSitsBesideTheMicrophoneWhenAllowed() {
        assertEquals(
            listOf(SheetControl.SPEAK, SheetControl.TYPE, SheetControl.CANCEL),
            ListenSheetLayout.controls(typingAllowed = true, listening = false, typing = false),
        )
        assertEquals(
            listOf(SheetControl.TEXT_FIELD, SheetControl.SEND, SheetControl.CANCEL),
            ListenSheetLayout.controls(typingAllowed = true, listening = false, typing = true),
        )
        // Once the person speaks, typing is no longer offered for this turn.
        assertEquals(
            listOf(SheetControl.LISTENING_NOTE, SheetControl.DONE, SheetControl.CANCEL),
            ListenSheetLayout.controls(typingAllowed = true, listening = true, typing = false),
        )
    }

    @Test
    fun sendNeedsVisibleWordsAndKeepsAtMost500Characters() {
        assertNull(TypedRequest.toSend(""))
        assertNull(TypedRequest.toSend("   \n\t "))
        assertNull(TypedRequest.toSend("\u200B\u200D\u00A0")) // nothing visible: the backend would refuse it
        assertEquals("open YouTube", TypedRequest.toSend("  open YouTube \n"))
        assertEquals("ಯೂಟ್ಯೂಬ್ ತೆರೆಯಿರಿ", TypedRequest.toSend("ಯೂಟ್ಯೂಬ್ ತೆರೆಯಿರಿ"))
        assertEquals("\uD83D\uDE95", TypedRequest.toSend("\uD83D\uDE95")) // an emoji alone is visible
        assertEquals(500, TypedRequest.toSend("a".repeat(600))!!.length)
        assertEquals(500, TypedRequest.MAX_CHARS)
        // A cut that split an emoji leaves no half of it behind.
        assertEquals("ab", TypedRequest.toSend("ab\uD83D"))
        // The backend counts after NFC, which splits some precomposed letters (Devanagari qa): count the same way.
        assertEquals("\u0915\u093C", TypedRequest.toSend("\u0958"))
        assertEquals(500, TypedRequest.toSend("\u0958".repeat(300))!!.length)
    }

    @Test
    fun theBridgeDeliversTypedWordsOnceAndOnlyWhenAllowed() {
        val typed = mutableListOf<String>()
        var cancels = 0
        fun open(allowed: Boolean) = ListenSheetBridge.open(
            ListenSheetBridge.Callbacks({}, {}, {}, { cancels++ }, typingAllowed = allowed, onTyped = { typed += it }),
        )

        val off = open(allowed = false)
        assertFalse(ListenSheetBridge.typingAllowed(off))
        ListenSheetBridge.typed(off, "open youtube")
        assertTrue(typed.isEmpty(), "typing was not allowed")

        val on = open(allowed = true)
        assertTrue(ListenSheetBridge.typingAllowed(on))
        assertFalse(ListenSheetBridge.typingAllowed(off), "an older sheet learns nothing")
        ListenSheetBridge.typed(on, "   ") // blank: Send does nothing
        assertTrue(typed.isEmpty())
        ListenSheetBridge.typed(on, " open youtube ")
        assertEquals(listOf("open youtube"), typed)
        ListenSheetBridge.typed(on, "again") // the generation has ended
        ListenSheetBridge.cancel(on)
        assertEquals(listOf("open youtube"), typed)
        assertEquals(0, cancels)
        ListenSheetBridge.close()
    }

    /** Item 6: the open sheet's top edge goes to the controller, which keeps the bubble off the sheet. */
    @Test
    fun theBridgeReportsTheOpenSheetsTopOnly() {
        val tops = mutableListOf<Int>()
        fun open() = ListenSheetBridge.open(ListenSheetBridge.Callbacks({}, {}, {}, {}, onSheetTop = { tops += it }))

        val first = open()
        ListenSheetBridge.sheetTop(first, 1_400)
        val second = open()
        ListenSheetBridge.sheetTop(first, 1_000) // an older sheet reaches nothing
        ListenSheetBridge.sheetTop(second, 900)
        assertEquals(listOf(1_400, 900), tops)
        ListenSheetBridge.cancel(second)
        ListenSheetBridge.sheetTop(second, 800) // nor does one that has closed
        assertEquals(listOf(1_400, 900), tops)
        ListenSheetBridge.close()
    }
}
