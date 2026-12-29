package app.nativeguide.core.screen

/**
 * A test-only [UiNode]. With [forbidTextRead] set, reading [text] fails the test: every password
 * and editable node, and every node inside their subtrees, is built with it.
 */
class FakeNode(
    text: String? = null,
    override val contentDescription: String? = null,
    override val hintText: String? = null,
    override val isPassword: Boolean = false,
    override val isVisibleToUser: Boolean = true,
    override val isClickable: Boolean = false,
    override val isCheckable: Boolean = false,
    override val isChecked: Boolean = false,
    override val isSelected: Boolean = false,
    override val isEditable: Boolean = false,
    override val isFocused: Boolean = false,
    override val isCollectionItem: Boolean = false,
    override val contentDescriptionIsTypedText: Boolean = false,
    override val isScrollable: Boolean = false,
    override val canScrollForward: Boolean = false,
    override val hasScrollDownAction: Boolean = false,
    override val collectionRows: Int? = null,
    override val collectionColumns: Int? = null,
    override val className: String? = null,
    override val rect: RawRect = RawRect(0, 0, 100, 50),
    override val drawingOrder: Int? = null,
    private val forbidTextRead: Boolean = false,
    private val kids: List<UiNode> = emptyList(),
) : UiNode {
    private val storedText = text

    /** How many times [children] was called on this node. */
    var childrenCalls = 0
        private set

    override val text: String?
        get() {
            if (forbidTextRead) throw AssertionError("text read")
            return storedText
        }

    override fun children(): List<UiNode> {
        childrenCalls++
        return kids
    }
}
