package app.nativeguide.guide

import app.nativeguide.core.contract.ConfirmedGoal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GoalGateTest {
    @Test
    fun fullTurnFollowsTheStates() {
        val gate = GoalGate()
        assertEquals(GateState.IDLE, gate.state)
        assertTrue(gate.begin("t-1", "step-1"))
        assertEquals(GateState.TRANSCRIBING, gate.state)
        assertEquals("t-1", gate.transcriptionId)
        assertEquals("step-1", gate.deferredStepId)
        assertTrue(gate.heard("t-1", "open settings"))
        assertEquals(GateState.AWAITING_CONFIRMATION, gate.state)
        assertEquals(ConfirmedGoal("t-1", "open settings"), gate.confirm())
        assertEquals(GateState.CONFIRMED, gate.state)
        assertEquals("step-1", gate.deferredStepId)
        gate.reset()
        assertEquals(GateState.IDLE, gate.state)
        assertNull(gate.transcriptionId)
        assertNull(gate.deferredStepId)
    }

    @Test
    fun confirmReturnsTheGoalOnlyOnce() {
        val gate = awaiting()
        assertEquals(ConfirmedGoal("t-1", "open settings"), gate.confirm())
        assertNull(gate.confirm())
        assertEquals(GateState.CONFIRMED, gate.state)
    }

    @Test
    fun heardForAnOldIdIsIgnored() {
        val gate = GoalGate()
        gate.begin("t-2", "step-2")
        assertFalse(gate.heard("t-1", "old words"))
        assertEquals(GateState.TRANSCRIBING, gate.state)
        assertEquals("t-2", gate.transcriptionId)
        assertNull(gate.confirm())
    }

    @Test
    fun confirmBeforeHeardIsIgnored() {
        val gate = GoalGate()
        assertNull(gate.confirm())
        assertEquals(GateState.IDLE, gate.state)
        gate.begin("t-1", "step-1")
        assertNull(gate.confirm())
        assertEquals(GateState.TRANSCRIBING, gate.state)
    }

    @Test
    fun rejectReturnsTheIdToCancelAndGoesIdle() {
        val transcribing = GoalGate()
        transcribing.begin("t-1", "step-1")
        assertEquals("t-1", transcribing.reject())
        assertEquals(GateState.IDLE, transcribing.state)
        assertNull(transcribing.transcriptionId)

        val confirming = awaiting()
        assertEquals("t-1", confirming.reject())
        assertEquals(GateState.IDLE, confirming.state)
        assertNull(confirming.reject())
    }

    @Test
    fun rejectAfterConfirmIsIgnored() {
        val gate = awaiting()
        gate.confirm()
        assertNull(gate.reject())
        assertEquals(GateState.CONFIRMED, gate.state)
    }

    @Test
    fun beginWhileBusyIsRefused() {
        val gate = GoalGate()
        gate.begin("t-1", "step-1")
        assertFalse(gate.begin("t-2", "step-2"))
        assertEquals("t-1", gate.transcriptionId)
        assertEquals("step-1", gate.deferredStepId)
        gate.heard("t-1", "open settings")
        assertFalse(gate.begin("t-2", "step-2"))
        gate.confirm()
        assertFalse(gate.begin("t-2", "step-2"))
        assertEquals(GateState.CONFIRMED, gate.state)
    }

    @Test
    fun heardAfterHeardIsIgnored() {
        val gate = awaiting()
        assertFalse(gate.heard("t-1", "something else"))
        assertEquals(ConfirmedGoal("t-1", "open settings"), gate.confirm())
    }

    private fun awaiting() = GoalGate().apply {
        begin("t-1", "step-1")
        heard("t-1", "open settings")
    }
}
