package app.nativeguide.core.screen

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.ContractJson
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SnapshotBuilderTest {
    private val pkg = "com.android.settings"

    private fun container(vararg kids: UiNode, rect: RawRect = RawRect(0, 0, 1080, 2400)) =
        FakeNode(rect = rect, kids = kids.toList())

    private fun read(root: UiNode?, secureWindow: Boolean = false): ScreenRead =
        SnapshotBuilder.build(root, pkg, "Settings", secureWindow)

    private fun ScreenRead.labels(): List<String> = snapshot.elements.map { it.label }

    private fun ScreenRead.json(): String = ContractJson.encodeToString(ScreenSnapshot.serializer(), snapshot)

    private fun ScreenRead.assertNoLabelContains(vararg secrets: String) {
        for (secret in secrets) {
            assertTrue(labels().none { it.contains(secret) }, "a label contains $secret: ${labels()}")
            assertFalse(json().contains(secret), "the JSON contains $secret")
        }
    }

    /** A password field holding "hunter2", with a child text node holding it too. */
    private fun passwordNode(focused: Boolean = false, rect: RawRect = RawRect(0, 400, 1080, 500)) = FakeNode(
        text = "hunter2",
        contentDescription = null,
        isPassword = true,
        isEditable = true,
        isFocused = focused,
        rect = rect,
        forbidTextRead = true,
        kids = listOf(FakeNode(text = "hunter2", rect = rect, forbidTextRead = true)),
    )

    /** An editable OTP box holding "4821", with a child text node holding a typed draft. */
    private fun editableNode(
        hint: String? = "Enter OTP",
        rect: RawRect = RawRect(0, 600, 1080, 700),
        draftChild: FakeNode = FakeNode(text = "draft message 4821", rect = rect, forbidTextRead = true),
    ) = FakeNode(
        text = "4821",
        hintText = hint,
        isEditable = true,
        rect = rect,
        forbidTextRead = true,
        kids = listOf(draftChild),
    )

    @Test
    fun settingsRowsUseTitleAsLabel() {
        val row = FakeNode(
            isClickable = true,
            isCollectionItem = true,
            rect = RawRect(0, 300, 1080, 450),
            kids = listOf(
                FakeNode(text = "Display", rect = RawRect(150, 320, 900, 370)),
                FakeNode(text = "Dark theme, font size", rect = RawRect(150, 380, 900, 430)),
            ),
        )
        val elements = read(container(row)).snapshot.elements

        assertEquals(2, elements.size)
        assertEquals("list_item", elements[0].role)
        assertEquals("Display", elements[0].label)
        assertEquals(Bounds(0, 300, 1080, 450), elements[0].bounds)
        assertTrue(elements[0].clickable)
        assertEquals("text", elements[1].role)
        assertEquals("Dark theme, font size", elements[1].label)
        assertFalse(elements[1].clickable)
        assertTrue(elements.none { it.label == "Display Dark theme, font size" })
        assertTrue(elements.count { it.label == "Display" } == 1, "the title is consumed by the row")
        assertTrue(read(container(row)).complete)
    }

    @Test
    fun passwordNodeNeverAppears() {
        val withSibling = container(
            FakeNode(
                isClickable = true,
                rect = RawRect(0, 300, 1080, 600),
                kids = listOf(passwordNode(), FakeNode(text = "Password", rect = RawRect(0, 300, 500, 350))),
            ),
        )
        val withSiblingRead = read(withSibling)
        withSiblingRead.assertNoLabelContains("hunter2")
        assertEquals(listOf("Password"), withSiblingRead.labels())

        val onlyChild = container(FakeNode(isClickable = true, rect = RawRect(0, 300, 1080, 600), kids = listOf(passwordNode())))
        val onlyChildRead = read(onlyChild)
        onlyChildRead.assertNoLabelContains("hunter2")
        assertEquals(listOf(""), onlyChildRead.labels())
        assertEquals("button", onlyChildRead.snapshot.elements.single().role)
    }

    @Test
    fun unfocusedPasswordDetected() {
        val visible = read(container(passwordNode(focused = false)))
        assertTrue(visible.passwordFieldVisible)
        assertFalse(visible.snapshot.hasFocusedPassword)
        assertNull(visible.snapshot.focusedPasswordBounds)
        assertTrue(visible.snapshot.elements.isEmpty())

        val invisible = FakeNode(
            text = "hunter2",
            isPassword = true,
            isVisibleToUser = false,
            rect = RawRect(0, 400, 1080, 500),
            forbidTextRead = true,
        )
        val hidden = read(container(invisible))
        assertFalse(hidden.passwordFieldVisible)
        assertFalse(hidden.snapshot.hasFocusedPassword)
        assertEquals(0, invisible.childrenCalls)
    }

    @Test
    fun passwordSubtreeSkipped() {
        val child = FakeNode(text = "hunter2", isClickable = true, rect = RawRect(0, 400, 500, 500), forbidTextRead = true)
        val password = FakeNode(
            isPassword = true,
            rect = RawRect(0, 400, 1080, 500),
            forbidTextRead = true,
            kids = listOf(child),
        )
        val result = read(container(password))

        assertTrue(result.snapshot.elements.isEmpty())
        result.assertNoLabelContains("hunter2")
        assertTrue(result.passwordFieldVisible)
        assertEquals(0, password.childrenCalls)
        assertEquals(0, child.childrenCalls)
    }

    @Test
    fun focusedPasswordReportsBoundsOnly() {
        val result = read(container(passwordNode(focused = true, rect = RawRect(40, 800, 1040, 900))))

        assertTrue(result.snapshot.hasFocusedPassword)
        assertEquals(Bounds(40, 800, 1040, 900), result.snapshot.focusedPasswordBounds)
        assertTrue(result.passwordFieldVisible)
        assertTrue(result.snapshot.elements.isEmpty())
        result.assertNoLabelContains("hunter2")
    }

    @Test
    fun firstFocusedPasswordWithValidBoundsWins() {
        val result = read(
            container(
                passwordNode(focused = true, rect = RawRect(0, 100, 0, 200)),
                passwordNode(focused = true, rect = RawRect(0, 300, 500, 400)),
                passwordNode(focused = true, rect = RawRect(0, 500, 500, 600)),
            ),
        )
        assertTrue(result.snapshot.hasFocusedPassword)
        assertEquals(Bounds(0, 300, 500, 400), result.snapshot.focusedPasswordBounds)
    }

    @Test
    fun focusedPasswordWithInvalidBounds() {
        val result = read(container(passwordNode(focused = true, rect = RawRect(0, 400, 0, 500))))

        assertFalse(result.snapshot.hasFocusedPassword)
        assertNull(result.snapshot.focusedPasswordBounds)
        assertTrue(result.passwordFieldVisible)
        assertTrue(result.snapshot.elements.isEmpty())
    }

    @Test
    fun editableUsesHintNeverTypedText() {
        val result = read(container(editableNode(hint = "Enter OTP")))

        val element = result.snapshot.elements.single()
        assertEquals("Enter OTP", element.label)
        assertEquals("edit", element.role)
        result.assertNoLabelContains("4821")
    }

    @Test
    fun editableSubtreeSkipped() {
        val draft = FakeNode(text = "draft message 4821", rect = RawRect(0, 600, 1080, 700), forbidTextRead = true)
        val editable = editableNode(hint = "Message", draftChild = draft)
        val result = read(container(editable))

        val element = result.snapshot.elements.single()
        assertEquals("edit", element.role)
        assertEquals("Message", element.label)
        result.assertNoLabelContains("draft", "4821")
        assertEquals(0, editable.childrenCalls)
        assertEquals(0, draft.childrenCalls)
    }

    @Test
    fun editableContentDescriptionThatIsTypedTextIgnored() {
        val typed = FakeNode(
            text = "4821",
            contentDescription = "4821",
            hintText = " ",
            isEditable = true,
            contentDescriptionIsTypedText = true,
            forbidTextRead = true,
        )
        val typedRead = read(container(typed))
        assertEquals(listOf(""), typedRead.labels())
        typedRead.assertNoLabelContains("4821")

        val search = FakeNode(
            text = "4821",
            contentDescription = "Search",
            hintText = null,
            isEditable = true,
            contentDescriptionIsTypedText = false,
            forbidTextRead = true,
        )
        assertEquals(listOf("Search"), read(container(search)).labels())
    }

    @Test
    fun clickableRowNeverBorrowsFromEditableOrPassword() {
        val row = FakeNode(
            isClickable = true,
            rect = RawRect(0, 300, 1080, 800),
            kids = listOf(
                editableNode(hint = null, rect = RawRect(0, 300, 1080, 400)),
                passwordNode(rect = RawRect(0, 450, 1080, 550)),
                FakeNode(text = "Wi-Fi name", rect = RawRect(0, 600, 1080, 700)),
            ),
        )
        val result = read(container(row))

        val rowElement = result.snapshot.elements.first { it.role == "button" }
        assertEquals("Wi-Fi name", rowElement.label)
        assertEquals(1, result.labels().count { it == "Wi-Fi name" })
        result.assertNoLabelContains("hunter2", "4821", "draft")
    }

    @Test
    fun clickableLabelSearchStopsAtInteractiveDescendants() {
        val innerButton = FakeNode(
            isClickable = true,
            rect = RawRect(800, 300, 1000, 400),
            kids = listOf(FakeNode(text = "Inner", rect = RawRect(800, 300, 1000, 400))),
        )
        val row = FakeNode(
            isClickable = true,
            rect = RawRect(0, 300, 1080, 500),
            kids = listOf(innerButton, FakeNode(text = "Outer", rect = RawRect(0, 420, 500, 480))),
        )
        val elements = read(container(row)).snapshot.elements

        assertEquals("Outer", elements.single { it.bounds == Bounds(0, 300, 1080, 500) }.label)
        assertEquals("Inner", elements.single { it.bounds == Bounds(800, 300, 1000, 400) }.label)
        assertEquals(2, elements.size)
    }

    @Test
    fun serializedSnapshotHasNoSecrets() {
        val tree = container(
            passwordNode(focused = true, rect = RawRect(0, 100, 1080, 200)),
            passwordNode(focused = false, rect = RawRect(0, 250, 1080, 350)),
            editableNode(hint = "Enter OTP", rect = RawRect(0, 400, 1080, 500)),
            FakeNode(
                text = "4821",
                contentDescription = "4821",
                isEditable = true,
                contentDescriptionIsTypedText = true,
                rect = RawRect(0, 550, 1080, 650),
                forbidTextRead = true,
            ),
            FakeNode(
                isClickable = true,
                rect = RawRect(0, 700, 1080, 900),
                kids = listOf(editableNode(hint = null, rect = RawRect(0, 700, 1080, 800)), passwordNode()),
            ),
        )
        val result = read(tree)
        val json = result.json()

        for (secret in listOf("hunter2", "4821", "draft")) assertFalse(json.contains(secret), "JSON has $secret")
        assertFalse(json.contains("passwordFieldVisible"))
        assertFalse(json.contains("password_field_visible"))
        assertTrue(json.contains("\"has_focused_password\":true"))
        assertTrue(result.passwordFieldVisible)
    }

    @Test
    fun invisibleSubtreeSkipped() {
        val hiddenChild = FakeNode(text = "Hidden", isClickable = true)
        val parent = FakeNode(isVisibleToUser = false, kids = listOf(hiddenChild))
        val result = read(container(parent))

        assertTrue(result.snapshot.elements.isEmpty())
        assertEquals(0, parent.childrenCalls)
    }

    @Test
    fun invalidBoundsDropped() {
        val tree = container(
            FakeNode(text = "Zero width", isClickable = true, rect = RawRect(0, 0, 0, 10)),
            FakeNode(text = "Inverted", isClickable = true, rect = RawRect(10, 0, 5, 10)),
            FakeNode(text = "Zero height", isClickable = true, rect = RawRect(0, 10, 10, 10)),
            FakeNode(text = "Kept", isClickable = true, rect = RawRect(0, 20, 10, 30)),
            rect = RawRect(0, 0, 0, 0),
        )
        val result = read(tree)

        assertEquals(listOf("Kept"), result.labels())
        val decoded = ContractJson.decodeFromString(ScreenSnapshot.serializer(), result.json())
        assertEquals(result.snapshot, decoded)
    }

    @Test
    fun rawRectToBounds() {
        assertEquals(Bounds(1, 2, 3, 4), RawRect(1, 2, 3, 4).toBoundsOrNull())
        assertNull(RawRect(0, 0, 0, 10).toBoundsOrNull())
        assertNull(RawRect(10, 0, 5, 10).toBoundsOrNull())
        assertNull(RawRect(0, 10, 10, 10).toBoundsOrNull())
    }

    @Test
    fun readingOrderIds() {
        val tree = container(
            FakeNode(text = "C", isClickable = true, rect = RawRect(0, 300, 100, 350)),
            FakeNode(text = "B", isClickable = true, rect = RawRect(500, 100, 600, 150)),
            FakeNode(text = "A", isClickable = true, rect = RawRect(0, 100, 100, 150)),
        )
        val elements = read(tree).snapshot.elements

        assertEquals(listOf("e1", "e2", "e3"), elements.map { it.id })
        assertEquals(listOf("A", "B", "C"), elements.map { it.label })
    }

    @Test
    fun tiesKeepTraversalOrder() {
        val tree = container(
            FakeNode(text = "First", isClickable = true, rect = RawRect(0, 100, 100, 150)),
            FakeNode(text = "Second", isClickable = true, rect = RawRect(0, 100, 200, 160)),
        )
        assertEquals(listOf("First", "Second"), read(tree).labels())
    }

    @Test
    fun capsAt60() {
        val nodes = (0 until 100).map { i ->
            FakeNode(text = "Item $i", isClickable = true, rect = RawRect(0, (99 - i) * 10, 100, (99 - i) * 10 + 10))
        }
        val elements = read(container(*nodes.toTypedArray())).snapshot.elements

        assertEquals(60, elements.size)
        assertEquals((0 until 60).map { it * 10 }, elements.map { it.bounds.top })
        assertEquals("e60", elements.last().id)
    }

    @Test
    fun deepChainNoStackOverflow() {
        var node: FakeNode = FakeNode(text = "Leaf", isClickable = true)
        repeat(10_000) { node = FakeNode(kids = listOf(node)) }
        val result = read(node)

        assertTrue(result.snapshot.elements.isEmpty(), "the leaf is beyond MAX_DEPTH")
        assertFalse(result.complete)
    }

    @Test
    fun nodesBeyondMaxDepthIgnored() {
        fun chain(levels: Int, leaf: FakeNode): FakeNode {
            var node = leaf
            repeat(levels) { node = FakeNode(kids = listOf(node)) }
            return node
        }
        val atLimit = read(chain(SnapshotBuilder.MAX_DEPTH, FakeNode(text = "At limit", isClickable = true)))
        assertEquals(listOf("At limit"), atLimit.labels())
        assertTrue(atLimit.complete, "nothing lies below MAX_DEPTH")

        val beyond = read(chain(SnapshotBuilder.MAX_DEPTH + 1, FakeNode(text = "Beyond", isClickable = true)))
        assertTrue(beyond.snapshot.elements.isEmpty())
        assertFalse(beyond.complete)
    }

    @Test
    fun hugeTreeBounded() {
        val kids = (0 until 20_000).map { i ->
            FakeNode(text = "Item $i", isClickable = true, rect = RawRect(0, i, 100, i + 10))
        }
        val root = container(*kids.toTypedArray())
        val result = read(root)

        assertTrue(result.snapshot.elements.size <= 60)
        val calls = root.childrenCalls + kids.sumOf { it.childrenCalls }
        assertTrue(calls <= SnapshotBuilder.MAX_VISITED, "children() called $calls times")
        assertFalse(result.complete)
    }

    @Test
    fun completeOnlyWhenTheWholeTreeWasRead() {
        fun leaves(count: Int) = (0 until count).map { FakeNode(text = "Item $it", rect = RawRect(0, it, 100, it + 10)) }
        val exactlyBudget = container(*leaves(SnapshotBuilder.MAX_VISITED - 1).toTypedArray())
        assertTrue(read(exactlyBudget).complete)

        val oneOver = container(*leaves(SnapshotBuilder.MAX_VISITED).toTypedArray())
        assertFalse(read(oneOver).complete)

        assertTrue(read(container(FakeNode(text = "Wi-Fi", isClickable = true))).complete)
        assertTrue(read(null).complete)
        assertTrue(read(FakeNode(), secureWindow = true).complete)
    }

    @Test
    fun passwordBeyondTheBudgetIsReportedAsIncomplete() {
        val password = FakeNode(text = "hunter2", isPassword = true, rect = RawRect(0, 9000, 1080, 9100), forbidTextRead = true)
        val kids = (0 until 6000).map { FakeNode(text = "Item $it", rect = RawRect(0, it, 100, it + 10)) } + password
        val result = read(container(*kids.toTypedArray()))

        assertFalse(result.passwordFieldVisible, "the password lies beyond MAX_VISITED")
        assertFalse(result.complete, "so passwordFieldVisible == false proves nothing")

        // No child list is cut short here: the budget runs out inside the first subtree, while the
        // password sibling is still waiting.
        val bigSubtree = FakeNode(
            kids = (0 until SnapshotBuilder.MAX_VISITED - 2).map { FakeNode(text = "Row $it", rect = RawRect(0, it, 100, it + 10)) },
        )
        val sibling = FakeNode(text = "hunter2", isPassword = true, forbidTextRead = true)
        val afterSubtree = read(container(bigSubtree, sibling))
        assertFalse(afterSubtree.passwordFieldVisible)
        assertFalse(afterSubtree.complete)
    }

    @Test
    fun passwordBelowMaxDepthIsReportedAsIncomplete() {
        var node: FakeNode = FakeNode(text = "hunter2", isPassword = true, forbidTextRead = true)
        repeat(SnapshotBuilder.MAX_DEPTH + 1) { node = FakeNode(kids = listOf(node)) }
        val result = read(node)

        assertFalse(result.passwordFieldVisible)
        assertFalse(result.complete)
    }

    /**
     * Wraps [target] as an adapter over the platform's nodes does: every `children()` call
     * returns new wrapper instances. [calls] counts `children()` per wrapped node.
     */
    private class FreshWrapper(private val target: FakeNode, private val calls: MutableMap<FakeNode, Int>) :
        UiNode by target {
        override fun children(): List<UiNode> {
            calls.merge(target, 1, Int::plus)
            return target.children().map { FreshWrapper(it as FakeNode, calls) }
        }
    }

    @Test
    fun freshChildWrappersStillConsumeTheNestedTitle() {
        val row = FakeNode(
            isClickable = true,
            isCollectionItem = true,
            rect = RawRect(0, 300, 1080, 450),
            kids = listOf(
                FakeNode(
                    rect = RawRect(150, 300, 900, 450),
                    kids = listOf(
                        FakeNode(text = "Display", rect = RawRect(150, 320, 900, 370)),
                        FakeNode(text = "Dark theme, font size", rect = RawRect(150, 380, 900, 430)),
                    ),
                ),
            ),
        )
        val calls = java.util.IdentityHashMap<FakeNode, Int>()
        val result = read(FreshWrapper(container(row), calls))

        assertEquals(listOf("Display", "Dark theme, font size"), result.labels())
        assertEquals("list_item", result.snapshot.elements[0].role)
        assertEquals(1, result.labels().count { it == "Display" })
        assertTrue(calls.values.all { it <= 1 }, "children() called more than once on a node: ${calls.values}")
        assertTrue(result.complete)
    }

    @Test
    fun labelSearchSharesTheVisitBudget() {
        // Unlabelled clickable rows, each over a long chain of empty wrappers: the label search
        // and the traversal together must stay within one budget.
        val all = mutableListOf<FakeNode>()
        fun track(node: FakeNode) = node.also { all += it }
        val rows = (0 until 200).map {
            var node: FakeNode = track(FakeNode(text = "Deep label"))
            repeat(60) { node = track(FakeNode(kids = listOf(node))) }
            track(FakeNode(isClickable = true, kids = listOf(node)))
        }
        val root = track(container(*rows.toTypedArray()))
        assertTrue(all.size > 2 * SnapshotBuilder.MAX_VISITED)

        read(root)
        val calls = all.sumOf { it.childrenCalls }
        assertTrue(calls <= SnapshotBuilder.MAX_VISITED, "children() called $calls times")
    }

    @Test
    fun checkableState() {
        val tree = container(
            FakeNode(text = "Wi-Fi", isCheckable = true, isChecked = true, isClickable = true, rect = RawRect(0, 100, 100, 150)),
            FakeNode(text = "Bluetooth", isCheckable = true, isChecked = false, rect = RawRect(0, 200, 100, 250)),
            FakeNode(text = "Calls", isClickable = true, isSelected = true, rect = RawRect(0, 300, 100, 350)),
            FakeNode(text = "Plain", rect = RawRect(0, 400, 100, 450)),
        )
        val elements = read(tree).snapshot.elements

        assertEquals(listOf("switch", "switch", "button", "text"), elements.map { it.role })
        assertEquals(listOf("on", "off", "selected", null), elements.map { it.state })
        assertEquals(listOf(true, false, true, false), elements.map { it.clickable })
    }

    @Test
    fun ordinaryNodeFallsBackToContentDescription() {
        val tree = container(
            FakeNode(text = "  ", contentDescription = "Navigate up", isClickable = true, rect = RawRect(0, 0, 100, 100)),
            FakeNode(text = "Wi\u2011Fi\n  calling", contentDescription = "ignored", rect = RawRect(0, 200, 100, 300)),
            FakeNode(text = " ", contentDescription = " ", rect = RawRect(0, 400, 100, 500)),
        )
        assertEquals(listOf("Navigate up", "Wi\u2011Fi calling"), read(tree).labels())
    }

    @Test
    fun secureWindowSendsNothing() {
        val root = FakeNode(text = "secret", isClickable = true, forbidTextRead = true, kids = listOf(passwordNode()))
        val result = read(root, secureWindow = true)
        assertNull(result.snapshot.title, "no text from a secure window, not even its title")

        assertTrue(result.snapshot.elements.isEmpty())
        assertFalse(result.snapshot.hasFocusedPassword)
        assertFalse(result.passwordFieldVisible)
        assertEquals(0, root.childrenCalls)
        assertEquals(pkg, result.snapshot.packageName)
    }

    @Test
    fun nullRootSendsNothing() {
        val result = read(null)

        assertTrue(result.snapshot.elements.isEmpty())
        assertFalse(result.snapshot.hasFocusedPassword)
        assertFalse(result.passwordFieldVisible)
    }

    @Test
    fun titleIsNormalisedAndNullWhenBlank() {
        assertEquals("Network & internet", SnapshotBuilder.build(null, pkg, " Network\n& internet ").snapshot.title)
        assertNull(SnapshotBuilder.build(null, pkg, "  \t").snapshot.title)
        assertNull(SnapshotBuilder.build(null, pkg, null).snapshot.title)
    }

    @Test
    fun unlabelledIconButtonKept() {
        val element = read(container(FakeNode(isClickable = true, rect = RawRect(900, 100, 1000, 200))))
            .snapshot.elements.single()

        assertEquals("", element.label)
        assertEquals("button", element.role)
        assertEquals(UiElement("e1", "button", "", null, Bounds(900, 100, 1000, 200), true), element)
    }
}
