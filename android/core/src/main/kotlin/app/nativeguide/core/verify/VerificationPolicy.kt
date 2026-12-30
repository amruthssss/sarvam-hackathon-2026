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
     * a met condition is DONE; another app is NOT_DONE (P0-2c, CD-12), unless the step's target is
     * named like that app ([currentAppNames]: its app and launcher names, looked up on the phone);
     * an empty read (a loading frame) of the same app, or of the app the target names, waits; a wrong
     * screen, where the target is gone and the screen changed, is NOT_DONE at once; anything else
     * waits until [WAIT_LIMIT_MS].
     *
     * 30 Dec: "Tap Chrome" on the home screen was planned with `screen_changed`, the only fair choice
     * when an app may open anywhere, and CD-12 made it NOT_DONE every time Chrome opened. The app the
     * tapped icon names coming to the front is that step done. Home, or an app the target does not
     * name, still never is.
     */
    fun verdict(
        doneWhen: DoneWhen?,
        stepSnapshot: ScreenSnapshot,
        targetElementId: String?,
        current: ScreenSnapshot,
        elapsedMs: Long,
        currentAppNames: List<String> = emptyList(),
    ): Verdict {
        val condition = doneWhen ?: DoneWhen(DoneWhenKind.SCREEN_CHANGED)
        if (DoneWhenEvaluator.isDone(condition, stepSnapshot, targetElementId, current)) return Verdict.DONE
        val timedOut = elapsedMs >= WAIT_LIMIT_MS
        if (current.packageName != stepSnapshot.packageName) {
            // Home, an app switch or a refused app: another package never completes a step that did not
            // expect it. A tap on an app's icon expected that app.
            if (!targetNamesApp(stepSnapshot, targetElementId, currentAppNames)) return Verdict.NOT_DONE
            if (current.elements.isNotEmpty()) return Verdict.DONE
        }
        if (current.elements.isEmpty()) return if (timedOut) Verdict.NOT_DONE else Verdict.KEEP_WAITING // a loading frame
        if (leftTheTarget(stepSnapshot, targetElementId, current)) return Verdict.NOT_DONE
        return if (timedOut) Verdict.NOT_DONE else Verdict.KEEP_WAITING
    }

    /** The step's target has a non-blank label equal to one of [appNames] (after [Labels.normalise]). */
    private fun targetNamesApp(stepSnapshot: ScreenSnapshot, targetElementId: String?, appNames: List<String>): Boolean {
        val id = targetElementId ?: return false
        val label = stepSnapshot.elements.firstOrNull { it.id == id }?.label ?: return false
        if (Labels.matches(label, "")) return false
        return appNames.any { Labels.matches(it, label) }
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
