package app.nativeguide.core.verify

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement
import app.nativeguide.core.text.Labels
import kotlin.math.abs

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

    /**
     * An answer's element (ANS) found again in [fresh], wherever the page has moved it: same app,
     * same role, matching non-blank label; among look-alikes, the one nearest its planned place. Null
     * if it is gone or its words changed. Only for a ring that shows information: a step's target
     * must not have moved ([locate]), but a page still loading, an ad or a toolbar sliding in moves an
     * answer without changing it, and the ring belongs where [fresh] shows it now (the returned
     * element's bounds and id).
     */
    fun follow(planned: ScreenSnapshot, elementId: String, fresh: ScreenSnapshot): UiElement? {
        val target = planned.elements.firstOrNull { it.id == elementId } ?: return null
        if (fresh.packageName != planned.packageName || Labels.matches(target.label, "")) return null
        return fresh.elements
            .filter { it.role == target.role && Labels.matches(it.label, target.label) }
            .minByOrNull { distance(it.bounds, target.bounds) }
    }

    /** The sum of how far each edge moved. */
    private fun distance(a: Bounds, b: Bounds): Long =
        abs(a.left.toLong() - b.left) + abs(a.top.toLong() - b.top) + abs(a.right.toLong() - b.right) + abs(a.bottom.toLong() - b.bottom)
}
