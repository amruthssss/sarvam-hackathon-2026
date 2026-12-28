package app.nativeguide.core.verify

import app.nativeguide.core.contract.DoneWhen
import app.nativeguide.core.contract.DoneWhenKind
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.text.Labels

enum class Verdict { DONE, NOT_DONE, KEEP_WAITING }

/** What to make of the screen while the user is carrying out a step. */
object VerificationPolicy {
    const val WAIT_LIMIT_MS = 45_000L

    /**
     * A step without a `done_when` counts as done when the screen changes in the same app. In order:
     * a met condition is DONE; another app is NOT_DONE (P0-2c, CD-12); an empty read of the same app
     * (a loading frame) waits; a wrong screen, where the target is gone and the screen changed, is
     * NOT_DONE at once; anything else waits until [WAIT_LIMIT_MS].
     */
    fun verdict(
        doneWhen: DoneWhen?,
        stepSnapshot: ScreenSnapshot,
        targetElementId: String?,
        current: ScreenSnapshot,
        elapsedMs: Long,
    ): Verdict {
        val condition = doneWhen ?: DoneWhen(DoneWhenKind.SCREEN_CHANGED)
        if (DoneWhenEvaluator.isDone(condition, stepSnapshot, targetElementId, current)) return Verdict.DONE
        // Home, an app switch or a refused app: another package never completes a step that did not expect it.
        if (current.packageName != stepSnapshot.packageName) return Verdict.NOT_DONE
        val timedOut = elapsedMs >= WAIT_LIMIT_MS
        if (current.elements.isEmpty()) return if (timedOut) Verdict.NOT_DONE else Verdict.KEEP_WAITING // a loading frame
        if (leftTheTarget(stepSnapshot, targetElementId, current)) return Verdict.NOT_DONE
        return if (timedOut) Verdict.NOT_DONE else Verdict.KEEP_WAITING
    }

    /**
     * The step's target, named by a non-blank label on [stepSnapshot], is gone from [current], and the
     * screen changed. A blank label names no element, so it can never be gone.
     */
    private fun leftTheTarget(stepSnapshot: ScreenSnapshot, targetElementId: String?, current: ScreenSnapshot): Boolean {
        val id = targetElementId ?: return false
        val label = stepSnapshot.elements.firstOrNull { it.id == id }?.label ?: return false
        if (Labels.matches(label, "")) return false
        return current.elements.none { Labels.matches(it.label, label) } &&
            DoneWhenEvaluator.signature(current) != DoneWhenEvaluator.signature(stepSnapshot)
    }
}
