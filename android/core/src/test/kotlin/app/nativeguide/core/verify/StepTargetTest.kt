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

    // --- follow: an answer's element, wherever the page has moved it (report 2) ---

    private val answerRow = Bounds(40, 440, 1040, 640)
    private val weather = screen(
        element("e1", "Weather in Bengaluru", Bounds(40, 260, 1040, 360), role = "text"),
        element("e2", "Currently: 23 °C. Passing clouds.", answerRow, role = "text"),
        packageName = "com.android.chrome",
    )

    /** A page still loading pushes the answer down while the step is planned: [StepTarget.locate] loses it. */
    @Test
    fun anAnswerPushedDownByTheLoadingPageIsFollowed() {
        val pushed = screen(
            element("e3", "AI Overview", Bounds(40, 260, 1040, 700), role = "text"),
            element("e4", "Currently: 23 °C. Passing clouds.", Bounds(40, 740, 1040, 940), role = "text"),
            packageName = "com.android.chrome",
        )
        assertNull(StepTarget.locate(weather, "e2", pushed), "the step rule: a moved target is not found")
        assertEquals(pushed.elements[1], StepTarget.follow(weather, "e2", pushed))
    }

    @Test
    fun anUnmovedAnswerIsFollowedInPlace() {
        val renumbered = weather.copy(elements = weather.elements.map { it.copy(id = "x" + it.id) })
        assertEquals(renumbered.elements[1], StepTarget.follow(weather, "e2", renumbered))
    }

    @Test
    fun amongLookAlikesTheNearestIsFollowed() {
        val twice = screen(
            element("e1", "Currently: 23 °C. Passing clouds.", Bounds(40, 1500, 1040, 1700), role = "text"),
            element("e2", "Currently: 23 °C. Passing clouds.", Bounds(40, 470, 1040, 670), role = "text"),
            packageName = "com.android.chrome",
        )
        assertEquals(twice.elements[1], StepTarget.follow(weather, "e2", twice))
    }

    /** The ring shows only the words that were said: a changed, blank or other kind of element is never followed. */
    @Test
    fun aChangedAnswerIsNotFollowed() {
        val chrome = "com.android.chrome"
        assertNull(StepTarget.follow(weather, "e2", screen(element("e2", "Currently: 31 °C. Sunny.", answerRow, "text"), packageName = chrome)), "label")
        assertNull(StepTarget.follow(weather, "e2", screen(element("e2", "Currently: 23 °C. Passing clouds.", answerRow, "button"), packageName = chrome)), "role")
        assertNull(StepTarget.follow(weather, "e2", weather.copy(packageName = "com.example.other")), "app")
        assertNull(StepTarget.follow(weather, "e9", weather), "unknown id")
        val blank = screen(element("e1", " ", answerRow, "text"), packageName = chrome)
        assertNull(StepTarget.follow(blank, "e1", blank), "a blank label names no element")
    }

    @Test
    fun aJoinerOnlyDifferenceIsStillFollowed() {
        val kannada = screen(element("e1", "ಮೋಡ\u200Cಕವಿದ"))
        val moved = screen(element("e4", "ಮೋಡಕವಿದ", Bounds(0, 400, 1080, 500)))
        assertEquals(moved.elements[0], StepTarget.follow(kannada, "e1", moved))
    }
}
