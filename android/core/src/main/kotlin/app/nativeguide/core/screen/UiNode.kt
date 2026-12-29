package app.nativeguide.core.screen

import app.nativeguide.core.contract.Bounds

/** A node's on-screen rectangle as the platform reports it, which may be empty or inverted. */
data class RawRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    /** The contract's bounds, or null when the rectangle has no area. */
    fun toBoundsOrNull(): Bounds? =
        if (left < right && top < bottom) Bounds(left, top, right, bottom) else null
}

/**
 * One node of the accessibility tree, as `:app` adapts it for `:core`.
 *
 * [SnapshotBuilder] reads a node's flags before anything else, and never reads [text] on a
 * password or editable node, or on any node inside one.
 */
interface UiNode {
    /** The node's text. For an editable node this is what the user typed, so it is never read. */
    val text: String?
    val contentDescription: String?
    val hintText: String?

    /** Any password-type field: `:app` maps the platform's password flag and password input types onto it. */
    val isPassword: Boolean
    val isVisibleToUser: Boolean
    val isClickable: Boolean
    val isCheckable: Boolean
    val isChecked: Boolean
    val isSelected: Boolean
    val isEditable: Boolean
    val isFocused: Boolean
    val isCollectionItem: Boolean

    /**
     * True when an editable node's content description is its typed content. `:app` works this
     * out on the device; `:core` never compares against [text].
     */
    val contentDescriptionIsTypedText: Boolean

    /** The node is a scrolling container. Read only; nothing is ever scrolled. */
    val isScrollable: Boolean

    /** The node offers to scroll forward, so its content continues past what is on screen. Read only. */
    val canScrollForward: Boolean

    /** The node offers to scroll down, which vertical toolkits add while more lies below. Read only. */
    val hasScrollDownAction: Boolean

    /** The node's collection shape (rows, columns) when it reports one, else null. Read only. */
    val collectionRows: Int?
    val collectionColumns: Int?

    /** The node's widget class name, used only to tell sideways scrollers. Never sent. */
    val className: String?
    val rect: RawRect

    /**
     * Where the node is drawn among its siblings (higher is drawn later, on top), or null when the
     * platform does not say. [SnapshotBuilder] treats 0 for every sibling as no data, and then falls
     * back to child order. Read only, never sent. Defaults to null for adapters that cannot tell.
     */
    val drawingOrder: Int? get() = null

    fun children(): List<UiNode>
}
