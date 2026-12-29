package app.nativeguide.guide

import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.screen.ScreenObservation
import app.nativeguide.core.screen.ScreenRead
import app.nativeguide.core.session.Effect
import app.nativeguide.core.text.Labels
import app.nativeguide.core.verify.StepTarget

/**
 * The owner's rule for a finished task, within the same app (another app is told apart before any
 * read, I-1): its caption goes at once when the screen moves on to another screen; a change inside
 * the same screen (a clock, a playing video's time, a loading line) is not moving on. The answer's
 * ring (ANS) goes alone as soon as its element moves (m-1). The reads are local and never sent.
 */
internal object FinalScreen {
    /** Below this share of the first screen's labelled elements still there, it is another screen. */
    private const val KEPT_SHARE = 0.5

    /**
     * The caption's rule. [reference] is the screen read when the final arrived, null when that read
     * was protected. A protected window, or NativeGuide's own, is moving on. With nothing to compare,
     * only the read time ends it. (The controller tells another app apart before reading, I-1.)
     */
    fun movedOn(reference: ScreenSnapshot?, current: ScreenObservation): Boolean {
        val read = (current as? ScreenRead)?.snapshot ?: return true
        if (reference == null) return false
        if (read.packageName != reference.packageName || read.title != reference.title) return true
        val labelled = reference.elements.filter { it.label.isNotBlank() }
        if (labelled.isEmpty()) return false
        val kept = labelled.count { old -> read.elements.any { it.role == old.role && Labels.matches(it.label, old.label) } }
        return kept < labelled.size * KEPT_SHARE
    }

    /**
     * The ring's rule: the [answer]'s element is no longer where it was (a scroll, a new page, a
     * protected window), so a ring left in place would point at something else (m-1).
     */
    fun answerMoved(answer: Effect.HighlightAnswer, current: ScreenObservation): Boolean {
        val read = (current as? ScreenRead)?.snapshot ?: return true
        return StepTarget.locate(answer.snapshot, answer.elementId, read) == null
    }
}
