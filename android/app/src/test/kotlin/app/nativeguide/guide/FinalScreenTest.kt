package app.nativeguide.guide

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement
import app.nativeguide.core.screen.BlockKind
import app.nativeguide.core.screen.Blocked
import app.nativeguide.core.screen.ScreenRead
import app.nativeguide.core.session.Effect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The owner's rule for a finished task: its caption goes at once when the screen moves on to another
 * screen or app; a change inside the same screen (a clock, a playing video's time, a loading line) is
 * not moving on. The answer's ring (ANS) follows its element on the same page and goes once the
 * element is gone (Feature I; m-1: the caption then stays on its own rule). Another app is told apart
 * before any read (I-1, controller).
 */
class FinalScreenTest {
    private fun element(id: String, label: String, top: Int) = UiElement(id, "text", label, null, Bounds(0, top, 1080, top + 90), false)

    private fun snapshot(vararg labels: String, packageName: String = CHROME, title: String? = "Chrome") = ScreenSnapshot(
        packageName,
        title,
        elements = labels.mapIndexed { i, label -> element("e${i + 1}", label, i * 100) },
    )

    private fun read(snapshot: ScreenSnapshot) = ScreenRead(snapshot, passwordFieldVisible = false, complete = true)

    private val results = snapshot("Search", "AI Overview", "It is 24 degrees in Bengaluru", "0:12", "More results")
    private val answer = Effect.HighlightAnswer(Bounds(0, 200, 1080, 290), results, "e3")

    @Test
    fun theSameScreenWithALiveChangeIsNotMovingOn() {
        val ticking = snapshot("Search", "AI Overview", "It is 24 degrees in Bengaluru", "0:13", "More results")
        assertFalse(FinalScreen.movedOn(results, read(ticking)))
        assertEquals(answer.copy(snapshot = ticking), FinalScreen.answerNow(answer, read(ticking)))
        assertFalse(FinalScreen.movedOn(results, read(results)))
    }

    @Test
    fun anotherAppOrScreenIsMovingOn() {
        assertTrue(FinalScreen.movedOn(results, read(snapshot("Wi-Fi", packageName = SETTINGS))))
        assertTrue(FinalScreen.movedOn(results, read(results.copy(title = "Downloads"))))
        val otherPage = snapshot("Search", "Images", "Videos", "News", "Shopping")
        assertTrue(FinalScreen.movedOn(results, read(otherPage)))
        assertNull(FinalScreen.answerNow(answer, read(otherPage)))
    }

    @Test
    fun aProtectedOrOwnWindowIsMovingOn() {
        assertTrue(FinalScreen.movedOn(results, Blocked(BlockKind.SYSTEM_UI)))
        assertNull(FinalScreen.answerNow(answer, Blocked(BlockKind.OWN_APP)))
    }

    /** Feature I: scrolled, the ring follows its element; gone (the page changed its answer), it goes. */
    @Test
    fun theAnswerFollowsItsElementAndGoesWhenItIsGone() {
        val scrolled = results.copy(elements = results.elements.map { it.copy(bounds = Bounds(0, it.bounds.top - 50, 1080, it.bounds.bottom - 50)) })
        val now = FinalScreen.answerNow(answer, read(scrolled))!!
        assertEquals(Bounds(0, 150, 1080, 240), now.bounds)
        assertEquals("e3", now.elementId)
        assertEquals(scrolled, now.snapshot) // the next look follows it from where it is now
        assertFalse(FinalScreen.movedOn(results, read(scrolled))) // m-1: the caption stays on the same page
        val changed = snapshot("Search", "AI Overview", "It is 31 degrees in Chennai", "0:12", "More results")
        assertNull(FinalScreen.answerNow(answer, read(changed)))
    }

    @Test
    fun withNoScreenToCompareOnlyTheTimerEndsIt() {
        assertFalse(FinalScreen.movedOn(null, read(snapshot("Wi-Fi"))))
        assertTrue(FinalScreen.movedOn(null, Blocked(BlockKind.SYSTEM_UI)))
    }

    @Test
    fun aScreenWithNoLabelsChangesOnlyWithItsAppOrTitle() {
        val blank = snapshot("", "")
        assertFalse(FinalScreen.movedOn(blank, read(snapshot("Anything"))))
        assertTrue(FinalScreen.movedOn(blank, read(snapshot("Anything", packageName = SETTINGS))))
    }

    private companion object {
        const val CHROME = "com.android.chrome"
    }
}
