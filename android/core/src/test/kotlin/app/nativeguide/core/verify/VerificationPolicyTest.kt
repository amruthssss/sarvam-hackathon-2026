package app.nativeguide.core.verify

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.DoneWhen
import app.nativeguide.core.contract.DoneWhenKind
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class VerificationPolicyTest {
    private fun screen(label: String, packageName: String = "com.android.settings") = ScreenSnapshot(
        packageName,
        "Settings",
        elements = listOf(UiElement("e1", "button", label, null, Bounds(0, 0, 100, 10), clickable = true)),
    )

    private val step = screen("Display")
    private val fontSize = DoneWhen(DoneWhenKind.TEXT_VISIBLE, "Font size")

    private fun verdict(doneWhen: DoneWhen?, current: ScreenSnapshot, elapsedMs: Long) =
        VerificationPolicy.verdict(doneWhen, step, "e1", current, elapsedMs)

    @Test
    fun doneIsDoneEvenAfterTheWaitLimit() {
        assertEquals(Verdict.DONE, verdict(fontSize, screen("Font size"), 1_000))
        assertEquals(Verdict.DONE, verdict(fontSize, screen("Font size"), 60_000))
    }

    @Test
    fun keepsWaitingUntilTheLimit() {
        assertEquals(Verdict.KEEP_WAITING, verdict(fontSize, step, 10_000))
        assertEquals(Verdict.KEEP_WAITING, verdict(fontSize, step, 44_999))
        assertEquals(Verdict.NOT_DONE, verdict(fontSize, step, 45_000))
    }

    @Test
    fun unexpectedAppSwitchIsNotDone() {
        assertEquals(Verdict.NOT_DONE, verdict(fontSize, screen("Inbox", "com.example.mail"), 1_000))
    }

    /** CD-12: Home, an app switch or a refused app never completes a step that did not expect it. */
    @Test
    fun appSwitchNeverCompletesAScreenChangedStep() {
        val changed = DoneWhen(DoneWhenKind.SCREEN_CHANGED)
        assertEquals(Verdict.NOT_DONE, verdict(changed, screen("Inbox", "com.example.mail"), 1_000))
        assertEquals(Verdict.NOT_DONE, verdict(null, screen("Search apps", "com.android.launcher3"), 1_000))
    }

    /** CD-12: the target is gone and the screen changed, but not to the expected one. */
    @Test
    fun aWrongScreenInTheSameAppIsNotDone() =
        assertEquals(Verdict.NOT_DONE, verdict(fontSize, screen("Sound & vibration"), 1_000))

    /** An unchanged or scrolled screen that still shows the target is no wrong screen. */
    @Test
    fun theTargetStillOnScreenKeepsWaiting() {
        val scrolled = step.copy(elements = step.elements + UiElement("e2", "button", "Battery", null, Bounds(0, 20, 100, 30), true))
        assertEquals(Verdict.KEEP_WAITING, verdict(fontSize, scrolled, 1_000))
    }

    /** A blank label names no element, so it can never be "gone". */
    @Test
    fun aBlankTargetLabelNeverRaisesAWrongScreen() =
        assertEquals(Verdict.KEEP_WAITING, VerificationPolicy.verdict(fontSize, screen(""), "e1", screen("Sound & vibration"), 1_000))

    /** Residual CD-14: without a predicted destination, any same-app change completes a screen_changed step. */
    @Test
    fun aSameAppChangeStillCompletesAScreenChangedStep() =
        assertEquals(Verdict.DONE, verdict(DoneWhen(DoneWhenKind.SCREEN_CHANGED), screen("Sound & vibration"), 1_000))

    @Test
    fun missingDoneWhenMeansScreenChanged() {
        assertEquals(Verdict.KEEP_WAITING, verdict(null, step, 1_000))
        assertEquals(Verdict.DONE, verdict(null, screen("Font size"), 1_000))
    }

    /** R4 */
    @Test
    fun elementGoneAfterAnAppSwitchIsNotDone() {
        val gone = DoneWhen(DoneWhenKind.ELEMENT_GONE, "Display")
        assertEquals(Verdict.NOT_DONE, verdict(gone, screen("Inbox", "com.example.mail"), 1_000))
    }

    /** R4: a loading or secure screen reads as empty. */
    @Test
    fun elementGoneWaitsOutAnEmptyRead() {
        val gone = DoneWhen(DoneWhenKind.ELEMENT_GONE, "Display")
        val empty = step.copy(elements = emptyList())
        assertEquals(Verdict.KEEP_WAITING, verdict(gone, empty, 10_000))
        assertEquals(Verdict.NOT_DONE, verdict(gone, empty, 45_000))
    }

    @Test
    fun elementGoneFromTheSameAppIsDone() {
        val gone = DoneWhen(DoneWhenKind.ELEMENT_GONE, "Display")
        assertEquals(Verdict.DONE, verdict(gone, screen("Font size"), 1_000))
    }

    /** R4 */
    @Test
    fun toggleStateInAnotherAppIsNotDone() {
        val on = DoneWhen(DoneWhenKind.TOGGLE_STATE, "on")
        val other = screen("Display", "com.example.other")
        val current = other.copy(elements = other.elements.map { it.copy(state = "on") })
        assertEquals(Verdict.NOT_DONE, verdict(on, current, 1_000))
    }

    @Test
    fun visibleTextCompletesAStepAcrossApps() {
        assertEquals(Verdict.DONE, verdict(fontSize, screen("Font size", "com.example.other"), 1_000))
    }

    /**
     * R6. An empty read of another app ends the step at once: a deny-listed app reads as an empty
     * snapshot under its own package, and leaving for it must reach the backend, which refuses.
     */
    @Test
    fun screenChangedWaitsOutAnEmptyRead() {
        val changed = DoneWhen(DoneWhenKind.SCREEN_CHANGED)
        val empty = step.copy(title = null, elements = emptyList())
        assertEquals(Verdict.KEEP_WAITING, verdict(changed, empty, 10_000))
        assertEquals(Verdict.NOT_DONE, verdict(changed, empty, 45_000))
        assertEquals(Verdict.NOT_DONE, verdict(changed, empty.copy(packageName = "com.example.other"), 10_000))
        assertEquals(Verdict.KEEP_WAITING, verdict(null, empty, 10_000))
    }
}
