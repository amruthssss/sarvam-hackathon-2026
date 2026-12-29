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

    /**
     * Feature B: the sheet opened during a task asks "Start a new task?" and offers "Keep going" in
     * place of Cancel, until the person chooses Speak or Type; from then on it is an ordinary sheet.
     */
    @Test
    fun theNewTaskSheetAsksAndKeepsGoingUntilAChoice() {
        val labels = SheetText.forLanguage(app.nativeguide.core.contract.Language.EN)
        for (typingAllowed in listOf(false, true)) {
            val start = ListenSheetLayout.controls(typingAllowed, listening = false, typing = false)
            assertEquals(labels.newTaskTitle, ListenSheetLayout.title(labels, start, newTask = true))
            assertEquals(labels.keepGoing, ListenSheetLayout.cancelLabel(labels, newTask = true, listening = false, typing = false))
            assertTrue(SheetControl.SPEAK in start, "the same Tap to speak as now")
            assertEquals(typingAllowed, SheetControl.TYPE in start, "Type only where typing is allowed")
        }
        val listening = ListenSheetLayout.controls(typingAllowed = true, listening = true, typing = false)
        assertEquals(labels.title, ListenSheetLayout.title(labels, listening, newTask = true))
        assertEquals(labels.cancel, ListenSheetLayout.cancelLabel(labels, newTask = true, listening = true, typing = false))
        val typing = ListenSheetLayout.controls(typingAllowed = true, listening = false, typing = true)
        assertEquals(labels.titleTyping, ListenSheetLayout.title(labels, typing, newTask = true))
        assertEquals(labels.cancel, ListenSheetLayout.cancelLabel(labels, newTask = true, listening = false, typing = true))
        // An ordinary sheet is as before.
        val plain = ListenSheetLayout.controls(typingAllowed = false, listening = false, typing = false)
        assertEquals(labels.title, ListenSheetLayout.title(labels, plain, newTask = false))
        assertEquals(labels.cancel, ListenSheetLayout.cancelLabel(labels, newTask = false, listening = false, typing = false))
    }

    /** Feature B: the bridge carries the new-task flag, and hands the "Type" choice over while the sheet stays open. */
    @Test
    fun theBridgeCarriesTheNewTaskModeAndTheTypeChoice() {
        var chosen = 0
        val gen = ListenSheetBridge.open(
            ListenSheetBridge.Callbacks({}, {}, {}, {}, typingAllowed = true, newTask = true, onChooseType = { chosen++ }),
        )
        assertTrue(ListenSheetBridge.newTask(gen))
        assertFalse(ListenSheetBridge.newTask(gen + 1))
        ListenSheetBridge.chooseType(gen + 1) // another sheet's activity reaches nothing
        assertEquals(0, chosen)
        ListenSheetBridge.chooseType(gen)
        assertEquals(1, chosen)
        assertTrue(ListenSheetBridge.isOpen, "choosing Type keeps the sheet open")
        ListenSheetBridge.close()
        ListenSheetBridge.chooseType(gen)
        assertEquals(1, chosen)
        assertFalse(ListenSheetBridge.newTask(gen))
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
