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
    val rect: RawRect

    fun children(): List<UiNode>
}
