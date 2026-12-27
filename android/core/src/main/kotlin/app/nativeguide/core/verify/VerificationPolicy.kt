package app.nativeguide.core.verify

import app.nativeguide.core.contract.DoneWhen
import app.nativeguide.core.contract.DoneWhenKind
import app.nativeguide.core.contract.ScreenSnapshot

enum class Verdict { DONE, NOT_DONE, KEEP_WAITING }

/** What to make of the screen while the user is carrying out a step. */
object VerificationPolicy {
    const val WAIT_LIMIT_MS = 45_000L

    /** A step without a `done_when` counts as done when the screen changes. */
    fun verdict(
        doneWhen: DoneWhen?,
        stepSnapshot: ScreenSnapshot,
        targetElementId: String?,
        current: ScreenSnapshot,
        elapsedMs: Long,
    ): Verdict {
        val condition = doneWhen ?: DoneWhen(DoneWhenKind.SCREEN_CHANGED)
        val appSwitched = current.packageName != stepSnapshot.packageName
        return when {
            DoneWhenEvaluator.isDone(condition, stepSnapshot, targetElementId, current) -> Verdict.DONE
            appSwitched && condition.kind != DoneWhenKind.SCREEN_CHANGED -> Verdict.NOT_DONE
            elapsedMs >= WAIT_LIMIT_MS -> Verdict.NOT_DONE
            else -> Verdict.KEEP_WAITING
        }
    }
}
