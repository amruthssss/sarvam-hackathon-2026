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
     * [stepSnapshot] is the screen read when the step arrived (P0-2b), and [targetElementId] is the
     * step's element in it; only `toggle_state` needs the element. A blank label names no element,
     * so a condition that rests on one is never met.
     *
     * A condition that already held on [stepSnapshot] proves nothing about the step (CD-17): a
     * `text_visible` value must be absent there, and an `element_gone` value present. Likewise a
     * `toggle_state` is never done while the target on [stepSnapshot] already had the wanted state
     * (trimmed, any case): only a change to that state counts.
     *
     * An empty read (no root, a secure window or a loading frame) is no proof of anything, so
     * `element_gone` and `screen_changed` need a screen with elements. `element_gone`,
     * `toggle_state` and `screen_changed` are also only read from the app the step was given in,
     * since leaving it proves nothing (Home is a change of screen too, CD-12); only `text_visible`
     * holds across apps, which "open the app" steps need.
     */
    fun isDone(
        doneWhen: DoneWhen,
        stepSnapshot: ScreenSnapshot,
        targetElementId: String?,
        current: ScreenSnapshot,
    ): Boolean {
        val sameApp = current.packageName == stepSnapshot.packageName
        fun shows(screen: ScreenSnapshot) = screen.elements.any { Labels.matches(it.label, doneWhen.value) }
        return when (doneWhen.kind) {
            DoneWhenKind.TEXT_VISIBLE ->
                isLabel(doneWhen.value) && !shows(stepSnapshot) && shows(current)
            DoneWhenKind.ELEMENT_GONE ->
                sameApp && current.elements.isNotEmpty() && isLabel(doneWhen.value) &&
                    shows(stepSnapshot) && !shows(current)
            DoneWhenKind.SCREEN_CHANGED ->
                sameApp && current.elements.isNotEmpty() && signature(current) != signature(stepSnapshot)
            DoneWhenKind.TOGGLE_STATE -> {
                // Element ids are renumbered on every read, so the target is found again by its label.
                val target = stepSnapshot.elements.firstOrNull { it.id == targetElementId }
                val wanted = doneWhen.value.trim()
                fun isWanted(state: String?) = state?.trim().equals(wanted, ignoreCase = true)
                sameApp && target != null && isLabel(target.label) && wanted.isNotEmpty() &&
                    !isWanted(target.state) &&
                    current.elements.any { Labels.matches(it.label, target.label) && isWanted(it.state) }
            }
        }
    }

    private fun isLabel(label: String): Boolean = !Labels.matches(label, "")
}
