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
 * @property web true when a visible web view lies on the screen, drawn or still blank: a page that
 *   may still be loading although the screen has gone quiet. Stays on the phone, like the others.
 */
data class ScreenRead(
    val snapshot: ScreenSnapshot,
    val passwordFieldVisible: Boolean,
    val complete: Boolean,
    val web: Boolean = false,
) : ScreenObservation

/**
 * Turns an accessibility tree into the snapshot sent to the backend.
 *
 * Privacy rules: a password node and its whole subtree are skipped, and an editable node is
 * emitted without descending into it. Neither kind ever has its `text` read, nor does any node
 * inside them. A node's flags are always checked before its text. The list-continues signal
 * (`more_below`) is taken only from visible nodes outside those subtrees, from flags and bounds.
 *
 * Occlusion: Android reports a node as visible even when something drawn later covers it (a hidden
 * page toolbar under Chrome's tab switcher, content under a dialog). A candidate is dropped before
 * the elements are numbered when one clickable candidate covers at least [COVER_PERCENT] of its area
 * and is drawn after it: at their lowest common ancestor, its branch has the higher drawing order,
 * else the later child index. A candidate is never dropped for its own ancestor or descendant, nor
 * when their lowest common ancestor is inside web content, nor when it is plain text and the
 * occluder is a bare view with no label and no children. Password detection is not affected: a
 * covered password field is still noticed.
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

    /** [place] is set by the main traversal only; the label search does not need it. */
    private class Entry(val node: UiNode, val depth: Int, val place: Place? = null)

    /**
     * A node's place in the tree: its parent's place, its child index, and its drawing order when it
     * reports a real one (else null). [web] is true when the node or an ancestor is a WebView. Shared
     * by siblings, so finding a common ancestor is cheap.
     */
    private class Place(val parent: Place?, val index: Int, val order: Int?, val depth: Int, val web: Boolean)

    /**
     * [leaf] is true only when the node was seen to have no children: a bare view. An editable's children
     * are never fetched, so it is never a known leaf.
     */
    private class Candidate(
        val node: UiNode,
        val role: String,
        val label: String,
        val bounds: Bounds,
        val place: Place,
        val leaf: Boolean = false,
    )

    private class Walk {
        private var visited = 0

        /** Set when a limit left part of the tree unread. */
        private var truncated = false
        private var passwordFieldVisible = false

        /** Set when a visible node is a web view or lies inside one. */
        private var web = false
        private var focusedPasswordBounds: Bounds? = null
        private val candidates = ArrayList<Candidate>()

        /** The largest list that can still scroll forward, clipped to the root (v0.3 `more_below`). */
        private var moreBelowBounds: Bounds? = null

        /** Label sources taken by a clickable or checkable ancestor (D1), so not emitted again. */
        private val consumed: MutableSet<UiNode> = Collections.newSetFromMap(IdentityHashMap())

        /**
         * Each node's children, fetched once per build. An adapter may return new wrapper
         * instances on every `children()` call; with this cache both walks see the same ones,
         * so [consumed] works and nothing is fetched twice.
         */
        private val childCache = IdentityHashMap<UiNode, List<UiNode>>()

        fun read(root: UiNode, packageName: String, title: String?): ScreenRead {
            val screen = root.rect.toBoundsOrNull()
            val stack = ArrayDeque<Entry>()
            stack.addLast(Entry(root, 0, Place(null, 0, null, 0, isWebView(root.className))))
            while (stack.isNotEmpty() && takeVisit()) {
                val entry = stack.removeLast()
                val node = entry.node
                val place = checkNotNull(entry.place)
                if (!node.isVisibleToUser) continue
                if (place.web) web = true
                if (node.isPassword) {
                    notePassword(node)
                    continue
                }
                val bounds = node.rect.toBoundsOrNull()
                if (node.isEditable) {
                    if (bounds != null) candidates += Candidate(node, roleOf(node), editableLabel(node), bounds, place)
                    continue
                }
                if (screen != null) noteScroller(node, screen)
                val children: List<UiNode>
                val leaf: Boolean
                if (entry.depth < MAX_DEPTH) {
                    children = childrenOf(node)
                    // With the budget spent, the list comes back empty whatever lies below: not a known leaf.
                    leaf = children.isEmpty() && visited < MAX_VISITED
                } else {
                    // Not descended into. Only whether anything lies below is checked.
                    leaf = node.children().isEmpty()
                    if (!leaf) truncated = true
                    children = emptyList()
                }
                if (isInteractive(node)) {
                    if (bounds != null) {
                        val label = ownLabel(node).ifEmpty { borrowLabel(children, entry.depth + 1) }
                        candidates += Candidate(node, roleOf(node), label, bounds, place, leaf)
                    }
                } else if (bounds != null && node !in consumed) {
                    val label = ownLabel(node)
                    if (label.isNotEmpty()) candidates += Candidate(node, roleOf(node), label, bounds, place, leaf)
                }
                pushPlaced(stack, children, entry.depth + 1, place)
            }
            val snapshot = ScreenSnapshot(
                packageName = packageName,
                title = title,
                hasFocusedPassword = focusedPasswordBounds != null,
                focusedPasswordBounds = focusedPasswordBounds,
                elements = elements(),
                moreBelow = moreBelowBounds != null,
                moreBelowBounds = moreBelowBounds,
            )
            return ScreenRead(snapshot, passwordFieldVisible, complete = !truncated, web = web)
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

        /**
         * Like [push], and gives each child its [Place]. A drawing order of 0 means unknown (the platform
         * gives 0 when it does not know, as Compose and web nodes do), even next to non-zero siblings, so
         * it is kept as null and child order decides for it, as for no data at all.
         */
        private fun pushPlaced(stack: ArrayDeque<Entry>, children: List<UiNode>, depth: Int, parent: Place) {
            for (i in children.indices.reversed()) {
                val child = children[i]
                val order = child.drawingOrder?.takeIf { it != 0 }
                val web = parent.web || isWebView(child.className)
                stack.addLast(Entry(child, depth, Place(parent, i, order, parent.depth + 1, web)))
            }
        }

        /**
         * A visible scrollable node counts when its on-screen part covers at least a quarter of the
         * root, so a small nested carousel never makes the page count as scrollable, and it shows
         * that more lies below ([continuesDown]). Being scrollable alone proves nothing: it stays
         * true at the bottom of every list. Only flags, shape and bounds are read; nothing is scrolled.
         */
        private fun noteScroller(node: UiNode, screen: Bounds) {
            if (!node.isScrollable) return
            val onScreen = node.rect.clippedTo(screen) ?: return
            if (onScreen.area() * ROOT_SHARE_DIVISOR < screen.area()) return
            if (!continuesDown(node, onScreen)) return
            val best = moreBelowBounds
            if (best == null || onScreen.area() > best.area()) moreBelowBounds = onScreen
        }

        /**
         * Vertical toolkits offer scroll-down while more lies below. Scroll-forward alone also fires
         * on sideways scrollers (pagers, carousels), so it counts only for a clearly vertical list: a
         * collection of more than one row and at most one column, not a sideways class, taller than
         * wide on screen. Android reports an unknown count as -1, which is no evidence of one column.
         */
        private fun continuesDown(node: UiNode, onScreen: Bounds): Boolean {
            if (node.hasScrollDownAction) return true
            if (!node.canScrollForward) return false
            val rows = node.collectionRows ?: return false
            val columns = node.collectionColumns ?: return false
            return rows > 1 && columns in 0..1 && !isSidewaysClass(node.className) &&
                onScreen.bottom - onScreen.top > onScreen.right - onScreen.left
        }

        /** Only flags and bounds are read: never the text, never the subtree. */
        private fun notePassword(node: UiNode) {
            passwordFieldVisible = true
            if (focusedPasswordBounds == null && node.isFocused) {
                focusedPasswordBounds = node.rect.toBoundsOrNull()
            }
        }

        /**
         * Hidden candidates are dropped before the cap and the numbering, so they take no slot. Every
         * clickable candidate may hide others, even one that is itself hidden: what it covers is covered.
         * At most every candidate is checked against every clickable one. The clickables are scanned last
         * first: scrims, dialogs and sheets come late in the tree, so a hidden candidate meets its hider soon.
         */
        private fun elements(): List<UiElement> {
            val occluders = candidates.filter { it.node.isClickable }.asReversed()
            return candidates
                .sortedWith(compareBy<Candidate>({ it.bounds.top }, { it.bounds.left }))
                .asSequence()
                .filterNot { c -> occluders.any { it.hides(c) } }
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
                .toList()
        }
    }

    /**
     * This (clickable) candidate covers at least [COVER_PERCENT] of [other] and is drawn after it. A bare
     * occluder, with no label and no children, never hides plain text (the click-overlay row: a bare
     * clickable view laid over a row's texts). Dropping the text would only lose its name, while the
     * overlay gets the tap either way. It still hides clickables and editables, which could not get the
     * tap. A clickable panel or toolbar whose children are all buttons also has an empty label (D1 skips
     * buttons), but it is opaque, so it hides the text under it too.
     */
    private fun Candidate.hides(other: Candidate): Boolean =
        this !== other &&
            !(label.isEmpty() && leaf && other.role == ROLE_TEXT) &&
            covers(bounds, other.bounds) &&
            drawnAfter(other.place, place)

    /** [top] covers at least [COVER_PERCENT] of [under]'s area. */
    private fun covers(top: Bounds, under: Bounds): Boolean {
        val width = minOf(top.right, under.right) - maxOf(top.left, under.left)
        val height = minOf(top.bottom, under.bottom) - maxOf(top.top, under.top)
        if (width <= 0 || height <= 0) return false
        return width.toLong() * height * 100 >= under.area() * COVER_PERCENT
    }

    /**
     * True when [later]'s branch is drawn after [earlier]'s at their lowest common ancestor: the higher
     * drawing order when both siblings have one and they differ, else the later child index. False when
     * one place is the other's ancestor, or the same node, or when the lowest common ancestor is inside
     * web content: there child order is DOM order, and a fixed or sticky header that comes first in the
     * DOM is painted over the content scrolling under it. Native UI around a web view is unaffected.
     *
     * The child-index fallback means "drawn later" for Compose, whose semantics children are in drawing
     * order. It does not for native Views, whose accessibility children are sorted by position, so for
     * two View siblings with the same drawing order (rare) the index is only a guess.
     *
     * With mixed data (some siblings with an order, some without) the relation is not transitive: X
     * (order 5, index 0), Y (no order, index 1) and Z (order 2, index 2) give X over Z, Z over Y and Y
     * over X. Each pair is still decided one way only, so two candidates never hide each other.
     */
    private fun drawnAfter(earlier: Place, later: Place): Boolean {
        var a = earlier
        var b = later
        while (a.depth > b.depth) a = a.parent ?: return false
        while (b.depth > a.depth) b = b.parent ?: return false
        if (a === b) return false
        while (a.parent !== b.parent) {
            a = a.parent ?: return false
            b = b.parent ?: return false
        }
        val ancestor = a.parent ?: return false
        if (ancestor.web) return false
        val orderA = a.order
        val orderB = b.order
        return if (orderA != null && orderB != null && orderA != orderB) orderB > orderA else b.index > a.index
    }

    /** Chrome reports its root web node as `android.webkit.WebView`, as an in-app WebView does. */
    private fun isWebView(className: String?): Boolean = className != null && "WebView" in className

    /** The role [roleOf] gives a candidate that is neither clickable, checkable nor editable. */
    private const val ROLE_TEXT = "text"

    /** A candidate covered this much by one clickable candidate drawn after it is hidden. */
    private const val COVER_PERCENT = 60L

    /** A list must cover at least 1/4 of the root's area to count for `more_below`. */
    private const val ROOT_SHARE_DIVISOR = 4L

    private fun Bounds.area(): Long = (right - left).toLong() * (bottom - top)

    /** HorizontalScrollView, ViewPager and any class whose name contains "ViewPager" scroll sideways. */
    private fun isSidewaysClass(className: String?): Boolean =
        className != null && ("HorizontalScrollView" in className || "ViewPager" in className)

    /** The part of this rectangle inside [screen], or null when none of it is. */
    private fun RawRect.clippedTo(screen: Bounds): Bounds? =
        RawRect(
            maxOf(left, screen.left),
            maxOf(top, screen.top),
            minOf(right, screen.right),
            minOf(bottom, screen.bottom),
        ).toBoundsOrNull()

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
        else -> ROLE_TEXT
    }

    private fun stateOf(node: UiNode): String? = when {
        node.isCheckable -> if (node.isChecked) "on" else "off"
        node.isSelected -> "selected"
        else -> null
    }
}
