package app.nativeguide.screen

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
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

    override val isScrollable: Boolean get() = info.isScrollable

    // The scroll properties only look at what the node reports about itself; no action is ever performed.

    override val canScrollForward: Boolean
        get() = info.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }

    override val hasScrollDownAction: Boolean
        get() = info.actionList.any { it.id == AccessibilityAction.ACTION_SCROLL_DOWN.id }

    override val collectionRows: Int? get() = info.collectionInfo?.rowCount
    override val collectionColumns: Int? get() = info.collectionInfo?.columnCount
    override val className: String? get() = info.className?.toString()

    override val rect: RawRect
        get() {
            val bounds = Rect().also(info::getBoundsInScreen)
            return RawRect(bounds.left, bounds.top, bounds.right, bounds.bottom)
        }

    /**
     * The drawing order among siblings (API 24+; minSdk is 26, so always asked). The platform gives 0
     * when it does not know; `SnapshotBuilder` treats 0 for every sibling as no data and uses child order.
     */
    override val drawingOrder: Int? get() = info.drawingOrder

    override fun children(): List<UiNode> =
        (0 until info.childCount).mapNotNull { index -> info.getChild(index)?.let(::A11yUiNode) }
}
