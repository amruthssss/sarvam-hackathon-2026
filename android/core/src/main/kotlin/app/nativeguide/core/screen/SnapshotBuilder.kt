package app.nativeguide.core.screen

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.MAX_ELEMENTS
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement
import app.nativeguide.core.text.Labels
import java.util.Collections
import java.util.IdentityHashMap

/**
 * A screen as the phone read it. [passwordFieldVisible] and [complete] stay on the phone: they
 * are not part of the contract and are never serialized or sent.
 *
 * @property passwordFieldVisible true when a visible password field was found, focused or not.
 *   False proves nothing unless [complete] is true: a password field below
 *   [SnapshotBuilder.MAX_DEPTH] or beyond [SnapshotBuilder.MAX_VISITED] is never seen.
 * @property complete true when the whole tree was read; false when [SnapshotBuilder.MAX_DEPTH]
 *   stopped descent anywhere or [SnapshotBuilder.MAX_VISITED] stopped the walk. True for a null
 *   root or a secure window, where nothing needed reading. The screenshot fallback (spec 7.4) is
 *   allowed only when `complete && !passwordFieldVisible`.
 */
data class ScreenRead(val snapshot: ScreenSnapshot, val passwordFieldVisible: Boolean, val complete: Boolean) : ScreenObservation

/**
 * Turns an accessibility tree into the snapshot sent to the backend.
 *
 * Privacy rules: a password node and its whole subtree are skipped, and an editable node is
 * emitted without descending into it. Neither kind ever has its `text` read, nor does any node
 * inside them. A node's flags are always checked before its text.
 */
object SnapshotBuilder {
    const val MAX_DEPTH = 64

    /** Every node taken off a stack counts, by the traversal and the label search alike. */
    const val MAX_VISITED = 5000

    fun build(root: UiNode?, packageName: String, title: String?, secureWindow: Boolean = false): ScreenRead {
        if (secureWindow) {
            // No text at all from a secure window, not even its title.
            return ScreenRead(ScreenSnapshot(packageName, null, elements = emptyList()), passwordFieldVisible = false, complete = true)
        }
        val cleanTitle = Labels.normalise(title).ifEmpty { null }
        if (root == null) {
            return ScreenRead(ScreenSnapshot(packageName, cleanTitle, elements = emptyList()), passwordFieldVisible = false, complete = true)
        }
        return Walk().read(root, packageName, cleanTitle)
    }

    private class Entry(val node: UiNode, val depth: Int)

    private class Candidate(val node: UiNode, val role: String, val label: String, val bounds: Bounds)

    private class Walk {
        private var visited = 0

        /** Set when a limit left part of the tree unread. */
        private var truncated = false
        private var passwordFieldVisible = false
        private var focusedPasswordBounds: Bounds? = null
        private val candidates = ArrayList<Candidate>()

        /** Label sources taken by a clickable or checkable ancestor (D1), so not emitted again. */
        private val consumed: MutableSet<UiNode> = Collections.newSetFromMap(IdentityHashMap())

        /**
         * Each node's children, fetched once per build. An adapter may return new wrapper
         * instances on every `children()` call; with this cache both walks see the same ones,
         * so [consumed] works and nothing is fetched twice.
         */
        private val childCache = IdentityHashMap<UiNode, List<UiNode>>()

        fun read(root: UiNode, packageName: String, title: String?): ScreenRead {
            val stack = ArrayDeque<Entry>()
            stack.addLast(Entry(root, 0))
            while (stack.isNotEmpty() && takeVisit()) {
                val entry = stack.removeLast()
                val node = entry.node
                if (!node.isVisibleToUser) continue
                if (node.isPassword) {
                    notePassword(node)
                    continue
                }
                val bounds = node.rect.toBoundsOrNull()
                if (node.isEditable) {
                    if (bounds != null) candidates += Candidate(node, roleOf(node), editableLabel(node), bounds)
                    continue
                }
                val children = if (entry.depth < MAX_DEPTH) {
                    childrenOf(node)
                } else {
                    // Not descended into. Only whether anything lies below is checked.
                    if (node.children().isNotEmpty()) truncated = true
                    emptyList()
                }
                if (isInteractive(node)) {
                    if (bounds != null) {
                        val label = ownLabel(node).ifEmpty { borrowLabel(children, entry.depth + 1) }
                        candidates += Candidate(node, roleOf(node), label, bounds)
                    }
                } else if (bounds != null && node !in consumed) {
                    val label = ownLabel(node)
                    if (label.isNotEmpty()) candidates += Candidate(node, roleOf(node), label, bounds)
                }
                push(stack, children, entry.depth + 1)
            }
            val snapshot = ScreenSnapshot(
                packageName = packageName,
                title = title,
                hasFocusedPassword = focusedPasswordBounds != null,
                focusedPasswordBounds = focusedPasswordBounds,
                elements = elements(),
            )
            return ScreenRead(snapshot, passwordFieldVisible, complete = !truncated)
        }

        /**
         * D1: the first non-blank label among the descendants, in reading order. The search
         * skips invisible, password and editable subtrees and stops at interactive descendants,
         * which are emitted as elements of their own.
         */
        private fun borrowLabel(children: List<UiNode>, depth: Int): String {
            if (depth > MAX_DEPTH) return ""
            val stack = ArrayDeque<Entry>()
            push(stack, children, depth)
            while (stack.isNotEmpty() && takeVisit()) {
                val entry = stack.removeLast()
                val node = entry.node
                if (!node.isVisibleToUser) continue
                if (node.isPassword) {
                    // The traversal records focus and bounds when it gets here.
                    passwordFieldVisible = true
                    continue
                }
                if (node.isEditable || isInteractive(node)) continue
                val label = ownLabel(node)
                if (label.isNotEmpty()) {
                    consumed += node
                    return label
                }
                // Below MAX_DEPTH the traversal records the truncation when it gets there.
                if (entry.depth < MAX_DEPTH) push(stack, childrenOf(node), entry.depth + 1)
            }
            return ""
        }

        /** Only called with nodes still waiting, so a refusal means part of the tree is unread. */
        private fun takeVisit(): Boolean {
            if (visited >= MAX_VISITED) {
                truncated = true
                return false
            }
            visited++
            return true
        }

        /** Keeps no more children than the remaining budget could ever visit. */
        private fun childrenOf(node: UiNode): List<UiNode> = childCache.getOrPut(node) {
            val all = node.children()
            val reachable = all.take(MAX_VISITED - visited)
            if (reachable.size < all.size) truncated = true
            reachable
        }

        /** Pushes in reverse so the first child pops first. */
        private fun push(stack: ArrayDeque<Entry>, children: List<UiNode>, depth: Int) {
            for (i in children.indices.reversed()) stack.addLast(Entry(children[i], depth))
        }

        /** Only flags and bounds are read: never the text, never the subtree. */
        private fun notePassword(node: UiNode) {
            passwordFieldVisible = true
            if (focusedPasswordBounds == null && node.isFocused) {
                focusedPasswordBounds = node.rect.toBoundsOrNull()
            }
        }

        private fun elements(): List<UiElement> =
            candidates
                .sortedWith(compareBy<Candidate>({ it.bounds.top }, { it.bounds.left }))
                .take(MAX_ELEMENTS)
                .mapIndexed { index, c ->
                    UiElement(
                        id = "e${index + 1}",
                        role = c.role,
                        label = c.label,
                        state = stateOf(c.node),
                        bounds = c.bounds,
                        clickable = c.node.isClickable,
                    )
                }
    }

    private fun isInteractive(node: UiNode): Boolean = node.isClickable || node.isCheckable

    /** Only for nodes already known to be neither password nor editable. */
    private fun ownLabel(node: UiNode): String =
        Labels.normalise(node.text).ifEmpty { Labels.normalise(node.contentDescription) }

    /** D2, C2: the hint, else a content description that is not the typed content, else "". */
    private fun editableLabel(node: UiNode): String {
        val hint = Labels.normalise(node.hintText)
        if (hint.isNotEmpty()) return hint
        if (node.contentDescriptionIsTypedText) return ""
        return Labels.normalise(node.contentDescription)
    }

    private fun roleOf(node: UiNode): String = when {
        node.isEditable -> "edit"
        node.isCheckable -> "switch"
        node.isClickable && node.isCollectionItem -> "list_item"
        node.isClickable -> "button"
        else -> "text"
    }

    private fun stateOf(node: UiNode): String? = when {
        node.isCheckable -> if (node.isChecked) "on" else "off"
        node.isSelected -> "selected"
        else -> null
    }
}
