package app.nativeguide.core.verify

import app.nativeguide.core.contract.DoneWhen
import app.nativeguide.core.contract.DoneWhenKind
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.text.Labels

/** Decides from the screen alone whether a step's `done_when` condition holds. */
object DoneWhenEvaluator {
    /**
     * Package, title and each element's role and label, in order; not bounds or state. Every field
     * is length-prefixed, so no label can make two different screens look the same.
     */
    fun signature(s: ScreenSnapshot): String = buildString {
        fun field(value: String?) {
            if (value == null) append('-') else append(value.length).append(':').append(value)
        }
        field(s.packageName)
        field(s.title)
        for (element in s.elements) {
            field(element.role)
            field(element.label)
        }
    }

    /**
     * [targetElementId] is the step's element in [stepSnapshot]; only `toggle_state` needs it.
     * A blank label names no element, so a condition that rests on one is never met.
     *
     * `element_gone` and `toggle_state` are only read from the app the step was given in, and
     * `element_gone` only from a screen with elements: leaving the app, or an empty read (loading
     * or a secure window), is no proof. `text_visible` and `screen_changed` hold across apps.
     */
    fun isDone(
        doneWhen: DoneWhen,
        stepSnapshot: ScreenSnapshot,
        targetElementId: String?,
        current: ScreenSnapshot,
    ): Boolean {
        val sameApp = current.packageName == stepSnapshot.packageName
        return when (doneWhen.kind) {
            DoneWhenKind.TEXT_VISIBLE ->
                isLabel(doneWhen.value) && current.elements.any { Labels.matches(it.label, doneWhen.value) }
            DoneWhenKind.ELEMENT_GONE ->
                sameApp && current.elements.isNotEmpty() && isLabel(doneWhen.value) &&
                    current.elements.none { Labels.matches(it.label, doneWhen.value) }
            DoneWhenKind.SCREEN_CHANGED -> signature(current) != signature(stepSnapshot)
            DoneWhenKind.TOGGLE_STATE -> {
                // Element ids are renumbered on every read, so the target is found again by its label.
                val target = stepSnapshot.elements.firstOrNull { it.id == targetElementId }?.label
                sameApp && target != null && isLabel(target) &&
                    current.elements.any { Labels.matches(it.label, target) && it.state == doneWhen.value }
            }
        }
    }

    private fun isLabel(label: String): Boolean = !Labels.matches(label, "")
}
