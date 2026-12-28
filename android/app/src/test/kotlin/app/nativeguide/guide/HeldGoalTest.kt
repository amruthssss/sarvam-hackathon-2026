package app.nativeguide.guide

import app.nativeguide.core.contract.ConfirmedGoal
import app.nativeguide.core.contract.StepStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class HeldGoalTest {
    private val g = ConfirmedGoal("t-1", "open settings")

    @Test
    fun cannotSeeAndUserInputRetain() {
        for (status in listOf(StepStatus.CANNOT_SEE, StepStatus.USER_INPUT)) {
            val held = HeldGoal()
            held.hold(g)
            held.onResponse(status)
            assertEquals(g, held.goal, "$status")
            assertNull(held.lastDropReason, "$status")
        }
    }

    @Test
    fun nextStepTaskDoneNeedUserAndRefusedDrop() {
        for (status in listOf(StepStatus.NEXT_STEP, StepStatus.TASK_DONE, StepStatus.NEED_USER, StepStatus.REFUSED)) {
            val held = HeldGoal()
            held.hold(g)
            held.onResponse(status)
            assertNull(held.goal, "$status")
            assertEquals(DropReason.RESPONSE, held.lastDropReason, "$status")
        }
    }

    @Test
    fun failureDropsAndReturnsTheGoal() {
        val held = HeldGoal()
        held.hold(g)
        assertEquals(g, held.onFailed())
        assertNull(held.goal)
        assertEquals(DropReason.FAILED, held.lastDropReason)
        assertNull(held.onFailed())
    }

    @Test
    fun sessionEndDiscardsAndReturnsTheGoal() {
        val held = HeldGoal()
        held.hold(g)
        assertEquals(g, held.onSessionEnded())
        assertNull(held.goal)
        assertEquals(DropReason.SESSION_ENDED, held.lastDropReason)
        assertNull(held.onSessionEnded())
        assertEquals(DropReason.SESSION_ENDED, held.lastDropReason)
    }

    @Test
    fun aDropWithNothingHeldKeepsTheLastReason() {
        val held = HeldGoal()
        held.hold(g)
        held.onResponse(StepStatus.REFUSED)
        assertNull(held.onSessionEnded())
        assertEquals(DropReason.RESPONSE, held.lastDropReason)
    }

    @Test
    fun newGoalReplaces() {
        val held = HeldGoal()
        held.hold(g)
        val newer = ConfirmedGoal("t-2", "turn on wifi")
        held.hold(newer)
        assertEquals(newer, held.goal)
        assertEquals(DropReason.REPLACED, held.lastDropReason)
    }

    @Test
    fun retainsMatchesTheContract() {
        for (status in StepStatus.entries) {
            val expected = status == StepStatus.CANNOT_SEE || status == StepStatus.USER_INPUT
            assertEquals(expected, HeldGoal.retains(status), "$status")
        }
    }
}
