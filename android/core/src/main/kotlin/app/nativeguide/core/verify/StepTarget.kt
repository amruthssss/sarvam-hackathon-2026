package app.nativeguide.core.verify

import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement
import app.nativeguide.core.text.Labels

/** Finds a step's target again in a later read of the screen (P0-2b, CD-16). */
object StepTarget {
    /**
     * The planned target found again in [fresh]: same app, same role and bounds, matching label.
     * Null if it moved or is gone. Element ids are renumbered on every read, so the returned
     * element's id, not [elementId], names the target in [fresh].
     */
    fun locate(planned: ScreenSnapshot, elementId: String, fresh: ScreenSnapshot): UiElement? {
        val target = planned.elements.firstOrNull { it.id == elementId } ?: return null
        if (fresh.packageName != planned.packageName) return null
        return fresh.elements.firstOrNull {
            it.role == target.role && it.bounds == target.bounds && Labels.matches(it.label, target.label)
        }
    }
}
