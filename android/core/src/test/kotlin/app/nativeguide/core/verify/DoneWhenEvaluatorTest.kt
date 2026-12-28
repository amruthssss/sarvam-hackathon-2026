package app.nativeguide.core.verify

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.DoneWhen
import app.nativeguide.core.contract.DoneWhenKind
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement
import app.nativeguide.core.text.Labels
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DoneWhenEvaluatorTest {
    /** Labels go through [Labels.normalise], as the snapshot builder does. */
    private fun element(id: String, label: String, role: String = "button", state: String? = null, top: Int = 0) =
        UiElement(id, role, Labels.normalise(label), state, Bounds(0, top, 100, top + 10), clickable = true)

    private fun screen(vararg elements: UiElement, packageName: String = "com.android.settings", title: String? = "Settings") =
        ScreenSnapshot(packageName, title, elements = elements.toList())

    private fun isDone(
        kind: DoneWhenKind,
        value: String,
        current: ScreenSnapshot,
        step: ScreenSnapshot = screen(),
        target: String? = null,
    ) = DoneWhenEvaluator.isDone(DoneWhen(kind, value), step, target, current)

    @Test
    fun textVisible() {
        val current = screen(element("e1", "Display"), element("e2", "Font size"))
        assertTrue(isDone(DoneWhenKind.TEXT_VISIBLE, "Font size", current))
        assertFalse(isDone(DoneWhenKind.TEXT_VISIBLE, "Dark theme", current))
    }

    @Test
    fun elementGone() {
        assertTrue(isDone(DoneWhenKind.ELEMENT_GONE, "Connect", screen(element("e1", "Disconnect")), step = screen(element("e1", "Connect"))))
        assertFalse(isDone(DoneWhenKind.ELEMENT_GONE, "Connect", screen(element("e1", "Connect"))))
    }

    /** CD-17: the step snapshot is the screen read when the step arrived. */
    @Test
    fun textAlreadyVisibleAtTheBaselineNeverCompletesAStep() {
        val step = screen(element("e1", "Display"), element("e2", "Font size"))
        assertFalse(isDone(DoneWhenKind.TEXT_VISIBLE, "Font size", step, step))
        assertFalse(isDone(DoneWhenKind.TEXT_VISIBLE, "Font size", screen(element("e1", "Font size")), step))
    }

    /** CD-17 */
    @Test
    fun anElementAbsentAtTheBaselineCannotBeGone() =
        assertFalse(isDone(DoneWhenKind.ELEMENT_GONE, "Connect", screen(element("e1", "Disconnect")), screen(element("e1", "Wi-Fi"))))

    /** The baseline checks compare labels as the screen checks do (Review Focus 5). */
    @Test
    fun baselineChecksKeepJoinerParity() {
        val withJoiner = "ಪಾಸ್\u200Cವರ್ಡ್"
        val baseline = screen(element("e1", "ಪಾಸ್ವರ್ಡ್"))
        assertFalse(isDone(DoneWhenKind.TEXT_VISIBLE, withJoiner, baseline, baseline), "visible at the baseline")
        assertTrue(isDone(DoneWhenKind.ELEMENT_GONE, withJoiner, screen(element("e1", "Wi-Fi")), baseline), "gone since the baseline")
        assertFalse(isDone(DoneWhenKind.ELEMENT_GONE, withJoiner, baseline, baseline), "still there")
    }

    @Test
    fun screenChanged() {
        val step = screen(element("e1", "Wi-Fi", state = "off"))
        fun changed(current: ScreenSnapshot) = isDone(DoneWhenKind.SCREEN_CHANGED, "", current, step)

        assertTrue(changed(step.copy(title = "Internet")), "title")
        assertTrue(changed(step.copy(title = null)), "title removed")
        assertFalse(changed(step.copy(packageName = "com.example.other")), "another app") // CD-12
        assertTrue(changed(step.copy(elements = step.elements + element("e2", "Saved networks"))), "added element")
        assertFalse(changed(step), "same screen")
        assertFalse(changed(screen(element("e1", "Wi-Fi", state = "off", top = 50))), "bounds only")
        assertFalse(changed(screen(element("e1", "Wi-Fi", state = "on"))), "state only")
    }

    @Test
    fun signatureCannotBeForgedBySeparatorsInLabels() {
        val oneElement = screen(element("e1", "a|text|b"))
        val twoElements = screen(element("e1", "a"), element("e2", "b", role = "text"))
        // What a naive join would see: both are "button|a|text|b".
        fun naive(s: ScreenSnapshot) = s.elements.joinToString("|") { "${it.role}|${it.label}" }
        assertEquals(naive(oneElement), naive(twoElements))

        assertNotEquals(DoneWhenEvaluator.signature(oneElement), DoneWhenEvaluator.signature(twoElements))
        assertNotEquals(
            DoneWhenEvaluator.signature(screen(title = null)),
            DoneWhenEvaluator.signature(screen(title = "")),
        )
    }

    @Test
    fun toggleState() {
        val step = screen(element("e1", "Bluetooth", state = "on"), element("e2", "Wi-Fi", "switch", state = "off"))
        val on = screen(element("e1", "Wi-Fi", "switch", state = "on"))

        assertTrue(isDone(DoneWhenKind.TOGGLE_STATE, "on", on, step, "e2"))
        assertFalse(isDone(DoneWhenKind.TOGGLE_STATE, "on", step, step, "e2"), "still off")
        assertFalse(isDone(DoneWhenKind.TOGGLE_STATE, "on", on, step, "e9"), "unknown target")
        assertFalse(isDone(DoneWhenKind.TOGGLE_STATE, "on", on, step, null), "no target")
    }

    @Test
    fun toggleStateMatchIgnoresCaseAndSurroundingSpace() {
        val step = screen(element("e1", "Wi-Fi", "switch", state = "off"))
        val on = screen(element("e1", "Wi-Fi", "switch", state = "on"))

        assertTrue(isDone(DoneWhenKind.TOGGLE_STATE, "On ", on, step, "e1"), "trailing space")
        assertTrue(isDone(DoneWhenKind.TOGGLE_STATE, "ON", on, step, "e1"), "upper case")
    }

    /** Proposal 2: a switch already in the wanted state when the step arrived proves nothing about the tap. */
    @Test
    fun toggleAlreadyInTheWantedStateNeverCompletes() {
        val step = screen(element("e1", "Wi-Fi", "switch", state = "on"))
        val reread = screen(element("e1", "Display"), element("e2", "Wi-Fi", "switch", state = "on"))

        assertFalse(isDone(DoneWhenKind.TOGGLE_STATE, "on", step, step, "e1"), "unchanged")
        assertFalse(isDone(DoneWhenKind.TOGGLE_STATE, "ON ", step, step, "e1"), "case and space")
        assertFalse(isDone(DoneWhenKind.TOGGLE_STATE, "on", reread, step, "e1"), "renumbered ids")
        val spaced = screen(element("e1", "Wi-Fi", "switch", state = " On "))
        assertFalse(isDone(DoneWhenKind.TOGGLE_STATE, "on", step, spaced, "e1"), "state with spaces")
    }

    @Test
    fun toggleThatChangesToTheWantedStateCompletes() {
        val on = screen(element("e1", "Wi-Fi", "switch", state = "on"))
        val off = screen(element("e1", "Wi-Fi", "switch", state = "off"))
        val stateless = screen(element("e1", "Wi-Fi", "switch"))

        assertTrue(isDone(DoneWhenKind.TOGGLE_STATE, "on", on, off, "e1"), "off to on")
        assertTrue(isDone(DoneWhenKind.TOGGLE_STATE, "off", off, on, "e1"), "on to off")
        assertTrue(isDone(DoneWhenKind.TOGGLE_STATE, "on", on, stateless, "e1"), "no state to on")
    }

    @Test
    fun whitespaceOnlyToggleValueIsNeverDone() {
        val step = screen(element("e1", "Wi-Fi", "switch", state = "off"))
        val stateless = screen(element("e1", "Wi-Fi", "switch"))
        val blankState = screen(element("e1", "Wi-Fi", "switch", state = "   "))

        assertFalse(isDone(DoneWhenKind.TOGGLE_STATE, "   ", stateless, step, "e1"), "no state")
        assertFalse(isDone(DoneWhenKind.TOGGLE_STATE, "   ", blankState, step, "e1"), "blank state")
    }

    /** A blank label names no element, so it must not match the unlabelled ones. */
    @Test
    fun blankLabelsIdentifyNothing() {
        val step = screen(element("e1", "", "switch", state = "off"))
        val current = screen(element("e1", "", state = "selected"), element("e2", "", "switch", state = "on"))

        assertFalse(isDone(DoneWhenKind.TEXT_VISIBLE, "", current, step))
        assertFalse(isDone(DoneWhenKind.ELEMENT_GONE, " ", screen(element("e1", "Wi-Fi")), step))
        assertFalse(isDone(DoneWhenKind.TOGGLE_STATE, "on", current, step, "e1"))
    }

    /** Review Focus 5. */
    @Test
    fun joinerAndWhitespaceParity() {
        assertTrue(isDone(DoneWhenKind.TEXT_VISIBLE, "ಪಾಸ್\u200Cವರ್ಡ್", screen(element("e1", "ಪಾಸ್ವರ್ಡ್"))))
        assertTrue(isDone(DoneWhenKind.TEXT_VISIBLE, "Font size", screen(element("e1", "Font\u00A0size"))))
        assertTrue(isDone(DoneWhenKind.TEXT_VISIBLE, "Font size", screen(element("e1", "Font\nsize"))))
        assertFalse(isDone(DoneWhenKind.ELEMENT_GONE, "ಪಾಸ್\u200Cವರ್ಡ್", screen(element("e1", "ಪಾಸ್ವರ್ಡ್"))))
    }

    /** R4: leaving the app, or reading nothing, is no proof that a step was done. */
    @Test
    fun elementGoneNeedsANonEmptyReadOfTheSameApp() {
        val step = screen(element("e1", "Connect"))
        val otherApp = screen(element("e1", "Inbox"), packageName = "com.example.mail")

        assertFalse(isDone(DoneWhenKind.ELEMENT_GONE, "Connect", otherApp, step), "app switch")
        assertFalse(isDone(DoneWhenKind.ELEMENT_GONE, "Connect", screen(), step), "empty read")
    }

    /** R4 */
    @Test
    fun toggleStateIsNotReadFromAnotherApp() {
        val step = screen(element("e1", "Wi-Fi", "switch", state = "off"))
        val otherApp = screen(element("e1", "Wi-Fi", "switch", state = "on"), packageName = "com.example.other")

        assertFalse(isDone(DoneWhenKind.TOGGLE_STATE, "on", otherApp, step, "e1"))
    }

    /** R6: a null root, a secure window or a loading frame reads as empty. */
    @Test
    fun screenChangedNeedsANonEmptyRead() {
        val step = screen(element("e1", "Wi-Fi"))

        assertFalse(isDone(DoneWhenKind.SCREEN_CHANGED, "", screen(), step), "same app")
        assertFalse(
            isDone(DoneWhenKind.SCREEN_CHANGED, "", screen(packageName = "com.example.other", title = null), step),
            "app switch",
        )
    }
}
