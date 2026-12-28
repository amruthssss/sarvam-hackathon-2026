package app.nativeguide.guide

import app.nativeguide.core.contract.ConfirmedGoal
import app.nativeguide.core.contract.StepStatus

enum class DropReason { RESPONSE, FAILED, SESSION_ENDED, REPLACED }

/**
 * The goal the user confirmed, attached as `confirmed_goal` to every step request while it is held
 * (P3-J). Only a `cannot_see` or `user_input` response keeps it, for the retry that follows.
 */
class HeldGoal {
    var goal: ConfirmedGoal? = null
        private set

    /** Why the last goal was dropped; unchanged by a drop with nothing held. */
    var lastDropReason: DropReason? = null
        private set

    fun hold(goal: ConfirmedGoal) {
        if (this.goal != null) lastDropReason = DropReason.REPLACED
        this.goal = goal
    }

    fun onResponse(status: StepStatus) {
        if (!retains(status)) drop(DropReason.RESPONSE)
    }

    /** The request carrying the goal failed for good. Returns the dropped goal, so it can be cancelled. */
    fun onFailed(): ConfirmedGoal? = drop(DropReason.FAILED)

    /** Returns the dropped goal, so it can be cancelled. */
    fun onSessionEnded(): ConfirmedGoal? = drop(DropReason.SESSION_ENDED)

    private fun drop(reason: DropReason): ConfirmedGoal? {
        val dropped = goal ?: return null
        goal = null
        lastDropReason = reason
        return dropped
    }

    companion object {
        /** Decided from the screen alone, so the backend keeps the confirmation usable (contract v0.2). */
        fun retains(status: StepStatus): Boolean =
            status == StepStatus.CANNOT_SEE || status == StepStatus.USER_INPUT
    }
}
