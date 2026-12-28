package app.nativeguide.guide

import app.nativeguide.core.contract.ConfirmedGoal

enum class GateState { IDLE, TRANSCRIBING, AWAITING_CONFIRMATION, CONFIRMED }

/**
 * One spoken goal's way to the planner (P3-L): transcribed, shown, and released only by the user's
 * "Yes", exactly once. Any call that does not fit the current state changes nothing.
 */
class GoalGate {
    var state: GateState = GateState.IDLE
        private set
    var transcriptionId: String? = null
        private set

    /** The machine's `SendStep` id, held back until the user confirms. */
    var deferredStepId: String? = null
        private set
    private var transcript: String? = null

    fun begin(transcriptionId: String, stepId: String): Boolean {
        if (state != GateState.IDLE) return false
        state = GateState.TRANSCRIBING
        this.transcriptionId = transcriptionId
        deferredStepId = stepId
        return true
    }

    fun heard(transcriptionId: String, transcript: String): Boolean {
        if (state != GateState.TRANSCRIBING || transcriptionId != this.transcriptionId) return false
        state = GateState.AWAITING_CONFIRMATION
        this.transcript = transcript
        return true
    }

    fun confirm(): ConfirmedGoal? {
        if (state != GateState.AWAITING_CONFIRMATION) return null
        val id = transcriptionId ?: return null
        val text = transcript ?: return null
        state = GateState.CONFIRMED
        transcript = null
        return ConfirmedGoal(id, text)
    }

    /** Returns the id the backend should cancel, or null when there is nothing to reject. */
    fun reject(): String? {
        if (state != GateState.TRANSCRIBING && state != GateState.AWAITING_CONFIRMATION) return null
        val id = transcriptionId
        reset()
        return id
    }

    fun reset() {
        state = GateState.IDLE
        transcriptionId = null
        deferredStepId = null
        transcript = null
    }
}
