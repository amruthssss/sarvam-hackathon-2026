package app.nativeguide.screen

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import app.nativeguide.core.screen.RawRect
import app.nativeguide.core.screen.UiNode

/**
 * One [AccessibilityNodeInfo] as `:core` sees it. Every property is read only when asked for, so
 * `SnapshotBuilder`'s rules decide what is read: nothing else in `:app` may call [text].
 */
class A11yUiNode(private val info: AccessibilityNodeInfo) : UiNode {
    /** The only place `info.text` is touched. */
    override val text: String? get() = info.text?.toString()
    override val contentDescription: String? get() = info.contentDescription?.toString()
    override val hintText: String? get() = info.hintText?.toString()

    override val isPassword: Boolean get() = info.isPassword || PasswordInputTypes.isPassword(info.inputType)
    override val isVisibleToUser: Boolean get() = info.isVisibleToUser
    override val isClickable: Boolean get() = info.isClickable
    override val isCheckable: Boolean get() = info.isCheckable
    override val isChecked: Boolean get() = info.isChecked
    override val isSelected: Boolean get() = info.isSelected
    override val isEditable: Boolean get() = info.isEditable
    override val isFocused: Boolean get() = info.isFocused
    override val isCollectionItem: Boolean get() = info.collectionItemInfo != null

    /**
     * An editable node's description may repeat what was typed. Telling would mean reading the
     * typed text, so every editable node's description is treated that way (P3-C).
     */
    override val contentDescriptionIsTypedText: Boolean get() = info.isEditable

    override val rect: RawRect
        get() {
            val bounds = Rect().also(info::getBoundsInScreen)
            return RawRect(bounds.left, bounds.top, bounds.right, bounds.bottom)
        }

    override fun children(): List<UiNode> =
        (0 until info.childCount).mapNotNull { index -> info.getChild(index)?.let(::A11yUiNode) }
}
