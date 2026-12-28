package app.nativeguide.core.verify

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement
import app.nativeguide.core.text.Labels
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StepTargetTest {
    private val row = Bounds(0, 100, 1080, 200)

    /** Labels go through [Labels.normalise], as the snapshot builder does. */
    private fun element(id: String, label: String, bounds: Bounds = row, role: String = "button") =
        UiElement(id, role, Labels.normalise(label), null, bounds, clickable = true)

    private fun screen(vararg elements: UiElement, packageName: String = "com.android.settings") =
        ScreenSnapshot(packageName, "Settings", elements = elements.toList())

    private val planned = screen(element("e1", "Network & internet", Bounds(0, 0, 1080, 90)), element("e2", "Display"))

    @Test
    fun unmovedTargetIsFound() {
        // Ids are renumbered on every read: the same element can come back under another id.
        val fresh = screen(element("e7", "Display"), element("e8", "Network & internet", Bounds(0, 0, 1080, 90)))
        assertEquals(fresh.elements[0], StepTarget.locate(planned, "e2", fresh))
    }

    @Test
    fun movedTargetIsNotFound() {
        val fresh = screen(element("e2", "Display", Bounds(0, 300, 1080, 400)))
        assertNull(StepTarget.locate(planned, "e2", fresh))
    }

    @Test
    fun relabelledTargetIsNotFound() {
        val fresh = screen(element("e2", "Sound"))
        assertNull(StepTarget.locate(planned, "e2", fresh))
    }

    @Test
    fun unknownIdIsNotFound() {
        assertNull(StepTarget.locate(planned, "e9", planned))
    }

    @Test
    fun joinerOnlyDifferenceStillMatches() {
        val kannada = screen(element("e1", "ಪಾಸ್\u200Cವರ್ಡ್"))
        val fresh = screen(element("e4", "ಪಾಸ್ವರ್ಡ್"))
        assertEquals(fresh.elements[0], StepTarget.locate(kannada, "e1", fresh))
    }

    @Test
    fun anotherRoleOrAnotherAppIsNotTheTarget() {
        assertNull(StepTarget.locate(planned, "e2", screen(element("e2", "Display", role = "switch"))), "role")
        assertNull(StepTarget.locate(planned, "e2", screen(element("e2", "Display"), packageName = "com.example.other")), "app")
    }
}
