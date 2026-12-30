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
        // Same top and left. Each covers half of the other, so occlusion (60%) leaves both.
        val tree = container(
            FakeNode(text = "First", isClickable = true, rect = RawRect(0, 100, 200, 150)),
            FakeNode(text = "Second", isClickable = true, rect = RawRect(0, 100, 100, 200)),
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

    // List-continues signal (contract v0.3 more_below). The root is 1080 x 2400, so a quarter of
    // it is 648,000 square pixels. A list counts when it offers scroll-down, or scroll-forward with
    // clear vertical evidence; never from isScrollable alone (fix round 1 ruling).

    /** A vertical list: when it [continues], it offers scroll-forward and scroll-down, as vertical toolkits do. */
    private fun scroller(continues: Boolean, rect: RawRect, vararg kids: UiNode) = FakeNode(
        isScrollable = true,
        canScrollForward = continues,
        hasScrollDownAction = continues,
        rect = rect,
        kids = kids.toList(),
    )

    /** A scrollable node that offers scroll-forward only, with the given vertical evidence. */
    private fun forwardOnly(
        rect: RawRect,
        rows: Int? = null,
        columns: Int? = null,
        className: String? = null,
        kids: List<UiNode> = emptyList(),
    ) = FakeNode(
        isScrollable = true,
        canScrollForward = true,
        collectionRows = rows,
        collectionColumns = columns,
        className = className,
        rect = rect,
        kids = kids,
    )

    private fun rows(top: Int, count: Int, left: Int = 0, width: Int = 1080) = Array<UiNode>(count) { i ->
        FakeNode(text = "Row $i", isClickable = true, rect = RawRect(left, top + i * 150, left + width, top + i * 150 + 150))
    }

    private fun ScreenRead.assertNoMoreBelow() {
        assertFalse(snapshot.moreBelow, "more_below")
        assertNull(snapshot.moreBelowBounds)
    }

    @Test
    fun pageListThatScrollsSetsMoreBelow() {
        val toolbar = FakeNode(text = "Display", rect = RawRect(0, 0, 1080, 200))
        val page = read(container(toolbar, scroller(true, RawRect(0, 200, 1080, 2400), *rows(200, 14))))

        assertTrue(page.snapshot.moreBelow)
        assertEquals(Bounds(0, 200, 1080, 2400), page.snapshot.moreBelowBounds)
        assertTrue("Row 0" in page.labels(), "the list's rows are still read")
        assertTrue(page.json().contains("\"more_below\":true"), page.json())
    }

    @Test
    fun largestContinuingListIsReported() {
        val split = read(
            container(
                scroller(true, RawRect(0, 200, 1080, 1000), *rows(200, 5)),
                scroller(true, RawRect(0, 1000, 1080, 2400), *rows(1000, 9)),
            ),
        )
        assertTrue(split.snapshot.moreBelow)
        assertEquals(Bounds(0, 1000, 1080, 2400), split.snapshot.moreBelowBounds)
    }

    @Test
    fun reportedBoundsAreClippedToTheRoot() {
        val tall = read(container(scroller(true, RawRect(0, 200, 1080, 9000), *rows(200, 14))))

        assertTrue(tall.snapshot.moreBelow)
        assertEquals(Bounds(0, 200, 1080, 2400), tall.snapshot.moreBelowBounds)
    }

    @Test
    fun exactlyAQuarterOfTheRootCounts() {
        val quarter = read(container(scroller(true, RawRect(0, 0, 1080, 600), *rows(0, 4))))

        assertTrue(quarter.snapshot.moreBelow)
        assertEquals(Bounds(0, 0, 1080, 600), quarter.snapshot.moreBelowBounds)
    }

    @Test
    fun scrollDownActionSetsMoreBelow() {
        // Scroll-down alone is enough: no scroll-forward, no collection info, no class name.
        val list = FakeNode(isScrollable = true, hasScrollDownAction = true, rect = RawRect(0, 200, 1080, 2400), kids = rows(200, 14).toList())
        val result = read(container(list))

        assertTrue(result.snapshot.moreBelow)
        assertEquals(Bounds(0, 200, 1080, 2400), result.snapshot.moreBelowBounds)
    }

    @Test
    fun forwardOnVerticalCollectionSetsMoreBelow() {
        val list = forwardOnly(RawRect(0, 200, 1080, 2400), rows = 20, columns = 1, className = "androidx.recyclerview.widget.RecyclerView")
        val result = read(container(list))

        assertTrue(result.snapshot.moreBelow)
        assertEquals(Bounds(0, 200, 1080, 2400), result.snapshot.moreBelowBounds)
    }

    @Test
    fun forwardWithoutVerticalEvidenceDoesNotSetMoreBelow() {
        val tall = RawRect(0, 200, 1080, 2400)
        read(container(forwardOnly(tall))).assertNoMoreBelow() // no collection info
        read(container(forwardOnly(tall, rows = 1, columns = 8))).assertNoMoreBelow() // one row: horizontal
        read(container(forwardOnly(tall, rows = 20, columns = 2))).assertNoMoreBelow() // a grid
        read(container(forwardOnly(tall, rows = -1, columns = 1))).assertNoMoreBelow() // rows unknown
        read(container(forwardOnly(tall, rows = 20, columns = null))).assertNoMoreBelow() // columns unknown
        read(container(forwardOnly(RawRect(0, 200, 1080, 900), rows = 20, columns = 1))).assertNoMoreBelow() // wider than tall
        for (horizontal in listOf("android.widget.HorizontalScrollView", "androidx.viewpager.widget.ViewPager", "androidx.viewpager2.widget.ViewPager2")) {
            read(container(forwardOnly(tall, rows = 20, columns = 1, className = horizontal))).assertNoMoreBelow()
        }
    }

    /** A3 follow-up: Android reports an unknown count as -1, which is no evidence of one column. */
    @Test
    fun unknownColumnCountDoesNotSetMoreBelow() {
        val tall = RawRect(0, 200, 1080, 2400)
        read(container(forwardOnly(tall, rows = 20, columns = -1))).assertNoMoreBelow()
        assertTrue(read(container(forwardOnly(tall, rows = 20, columns = 0))).snapshot.moreBelow)
    }

    @Test
    fun scrollableAtBottomDoesNotSetMoreBelow() {
        // isScrollable stays true at the bottom of every list: alone, it proves nothing.
        val atBottom = FakeNode(
            isScrollable = true,
            collectionRows = 20,
            collectionColumns = 1,
            rect = RawRect(0, 200, 1080, 2400),
            kids = rows(200, 14).toList(),
        )
        read(container(atBottom)).assertNoMoreBelow()
    }

    @Test
    fun largeHorizontalPagerDoesNotSetMoreBelow() {
        val pagerClass = "androidx.viewpager.widget.ViewPager"
        // A wide pager that can page forward says nothing about content below.
        read(container(forwardOnly(RawRect(0, 200, 1080, 900), className = pagerClass, kids = rows(200, 4).toList()))).assertNoMoreBelow()

        // Nor does a full-page one, even when the vertical list on its page is at its end.
        val atEnd = scroller(false, RawRect(0, 300, 1080, 2400), *rows(300, 6))
        read(container(forwardOnly(RawRect(0, 200, 1080, 2400), className = pagerClass, kids = listOf(atEnd)))).assertNoMoreBelow()
    }

    @Test
    fun verticalListInsideHorizontalPagerStillCounts() {
        val list = scroller(true, RawRect(0, 300, 1080, 2400), *rows(300, 14))
        val pager = forwardOnly(RawRect(0, 200, 1080, 2400), className = "androidx.viewpager.widget.ViewPager", kids = listOf(list))
        val result = read(container(pager))

        assertTrue(result.snapshot.moreBelow)
        assertEquals(Bounds(0, 300, 1080, 2400), result.snapshot.moreBelowBounds, "the list's bounds, not the pager's")
    }

    @Test
    fun listAtEndDoesNotSetMoreBelow() {
        read(container(scroller(false, RawRect(0, 200, 1080, 2400), *rows(200, 14)))).assertNoMoreBelow()

        // Scroll actions on a node that is not scrollable do not count.
        val notScrollable = FakeNode(
            canScrollForward = true,
            hasScrollDownAction = true,
            rect = RawRect(0, 200, 1080, 2400),
            kids = rows(200, 14).toList(),
        )
        read(container(notScrollable)).assertNoMoreBelow()

        // A screen with no list at all.
        read(container(*rows(200, 3))).assertNoMoreBelow()
    }

    @Test
    fun smallNestedCarouselDoesNotMakePageScrollable() {
        // The page is at its end; a small scroller inside it can still scroll. It is too small to
        // count even if it claimed to scroll down.
        val carousel = scroller(true, RawRect(0, 800, 1080, 1100), *rows(800, 6, width = 300))
        read(container(scroller(false, RawRect(0, 200, 1080, 2400), carousel))).assertNoMoreBelow()

        // Only the carousel's on-screen part is measured, even when it reports a huge width.
        val wide = scroller(true, RawRect(0, 800, 20_000, 1100), *rows(800, 6, width = 300))
        read(container(scroller(false, RawRect(0, 200, 1080, 2400), wide))).assertNoMoreBelow()

        // Just under a quarter of the root does not count.
        read(container(scroller(true, RawRect(0, 0, 1080, 599), *rows(0, 3)))).assertNoMoreBelow()
    }

    @Test
    fun scrollableInsidePasswordSubtreeIgnored() {
        val inner = FakeNode(
            isScrollable = true,
            canScrollForward = true,
            hasScrollDownAction = true,
            rect = RawRect(0, 200, 1080, 2400),
            forbidTextRead = true,
        )
        val password = FakeNode(
            isPassword = true,
            isScrollable = true,
            canScrollForward = true,
            hasScrollDownAction = true,
            rect = RawRect(0, 200, 1080, 2400),
            forbidTextRead = true,
            kids = listOf(inner),
        )
        val behindPassword = read(container(password))
        behindPassword.assertNoMoreBelow()
        assertEquals(0, password.childrenCalls)

        // A long message box can scroll too; an editable node and its subtree are skipped first.
        val innerOfEditable = FakeNode(
            isScrollable = true,
            canScrollForward = true,
            hasScrollDownAction = true,
            rect = RawRect(0, 200, 1080, 2400),
            forbidTextRead = true,
        )
        val messageBox = FakeNode(
            text = "draft message 4821",
            hintText = "Message",
            isEditable = true,
            isScrollable = true,
            canScrollForward = true,
            hasScrollDownAction = true,
            rect = RawRect(0, 200, 1080, 2400),
            forbidTextRead = true,
            kids = listOf(innerOfEditable),
        )
        val editable = read(container(messageBox))
        editable.assertNoMoreBelow()
        assertEquals(0, messageBox.childrenCalls)
        editable.assertNoLabelContains("draft", "4821")
    }

    @Test
    fun hiddenOrUnmeasurableListDoesNotSetMoreBelow() {
        val hidden = FakeNode(
            isVisibleToUser = false,
            isScrollable = true,
            canScrollForward = true,
            hasScrollDownAction = true,
            rect = RawRect(0, 200, 1080, 2400),
        )
        read(container(hidden)).assertNoMoreBelow()

        // Without a measurable root there is nothing to compare against.
        val list = scroller(true, RawRect(0, 200, 1080, 2400), *rows(200, 3))
        read(container(list, rect = RawRect(0, 0, 0, 0))).assertNoMoreBelow()
    }

    @Test
    fun unlabelledIconButtonKept() {
        val element = read(container(FakeNode(isClickable = true, rect = RawRect(900, 100, 1000, 200))))
            .snapshot.elements.single()

        assertEquals("", element.label)
        assertEquals("button", element.role)
        assertEquals(UiElement("e1", "button", "", null, Bounds(900, 100, 1000, 200), true), element)
    }

    // ---- Occlusion: never offer what something drawn on top hides ---------------------------------

    private fun button(label: String, rect: RawRect, vararg kids: UiNode, order: Int? = null) =
        FakeNode(text = label, isClickable = true, rect = rect, drawingOrder = order, kids = kids.toList())

    private fun group(rect: RawRect, vararg kids: UiNode, order: Int? = null, clickable: Boolean = false) =
        FakeNode(rect = rect, isClickable = clickable, drawingOrder = order, kids = kids.toList())

    /**
     * The live Chrome case (Android 15, tab switcher): the page's toolbar, with its "Search or type URL"
     * box, is still in the tree and reported visible, under the tab switcher's own toolbar. The guide
     * pointed at the URL box where the person saw "New tab".
     */
    @Test
    fun chromeTabSwitcherHidesTheUrlBar() {
        val urlBar = FakeNode(
            text = "typed address",
            hintText = "Search or type URL",
            isEditable = true,
            rect = RawRect(210, 71, 671, 202),
            forbidTextRead = true,
        )
        val page = group(
            RawRect(0, 0, 1080, 2400),
            group(RawRect(0, 63, 1080, 210), button("Home", RawRect(0, 71, 200, 202)), urlBar),
            order = 1,
        )
        val switcher = group(
            RawRect(0, 0, 1080, 2400),
            group(RawRect(0, 63, 1080, 210), button("New tab", RawRect(0, 63, 324, 210)), clickable = true),
            button("Google", RawRect(40, 300, 520, 900)),
            order = 2,
        )

        val read = read(container(page, switcher))

        assertTrue("New tab" in read.labels(), read.labels().toString())
        assertTrue("Google" in read.labels())
        assertFalse("Search or type URL" in read.labels())
        assertFalse("Home" in read.labels())
        assertTrue(read.snapshot.elements.none { it.role == "edit" })
    }

    @Test
    fun dialogHidesTheContentUnderItButNotItsOwnButtons() {
        val content = group(
            RawRect(0, 0, 1080, 2400),
            button("Wi-Fi", RawRect(0, 300, 1080, 450)),
            button("Bluetooth", RawRect(0, 900, 1080, 1050)),
            FakeNode(text = "Connected devices", rect = RawRect(100, 1100, 600, 1160)),
            button("Battery", RawRect(0, 2000, 1080, 2150)),
        )
        val dialog = group(
            RawRect(90, 800, 990, 1500),
            FakeNode(text = "Turn off Bluetooth?", rect = RawRect(150, 850, 930, 950)),
            button("Cancel", RawRect(400, 1350, 650, 1450)),
            button("Turn off", RawRect(700, 1350, 950, 1450)),
            clickable = true,
        )

        val labels = read(container(content, dialog)).labels()

        // The clickable panel borrows its title (D1). Bluetooth (83% under) and the caption go; Wi-Fi and
        // Battery lie outside the dialog and stay.
        assertEquals(listOf("Wi-Fi", "Turn off Bluetooth?", "Cancel", "Turn off", "Battery"), labels)
    }

    @Test
    fun smallFabOverAListRowKeepsTheRow() {
        val list = group(
            RawRect(0, 0, 1080, 2400),
            button("Display", RawRect(0, 1780, 1080, 1980)),
            button("Battery", RawRect(0, 1980, 1080, 2180)),
        )
        val fab = button("Add", RawRect(880, 2000, 1040, 2160))

        val labels = read(container(list, fab)).labels()

        assertEquals(listOf("Display", "Battery", "Add"), labels)
    }

    /** An elevated app bar comes first in the tree but is drawn last: drawing order beats tree order. */
    @Test
    fun drawingOrderBeatsTreeOrder() {
        val appBar = group(
            RawRect(0, 0, 1080, 260),
            button("Search settings", RawRect(880, 60, 1060, 240)),
            order = 2,
            clickable = true,
        )
        val content = group(
            RawRect(0, 0, 1080, 2400),
            button("Wi-Fi", RawRect(0, 60, 1080, 240)), // scrolled up under the app bar
            button("Bluetooth", RawRect(0, 400, 1080, 550)),
            order = 1,
        )

        val labels = read(container(appBar, content)).labels()

        assertEquals(listOf("", "Search settings", "Bluetooth"), labels)
    }

    /**
     * Without drawing-order data (none, or 0 for every sibling), or when the siblings' orders are equal,
     * the later child is drawn on top.
     */
    @Test
    fun childIndexDecidesWithoutDrawingOrder() {
        for (order in listOf<Int?>(null, 0, 3)) {
            val appBar = group(
                RawRect(0, 0, 1080, 260),
                button("Search settings", RawRect(880, 60, 1060, 240)),
                order = order,
                clickable = true,
            )
            val content = group(
                RawRect(0, 0, 1080, 2400),
                button("Wi-Fi", RawRect(0, 60, 1080, 240)),
                button("Bluetooth", RawRect(0, 400, 1080, 550)),
                order = order,
            )

            val labels = read(container(appBar, content)).labels()

            assertEquals(listOf("Wi-Fi", "Bluetooth"), labels, "drawing order $order")
        }
    }

    @Test
    fun clickableCardAndItsClickableChildAreBothKept() {
        val card = group(
            RawRect(0, 300, 1080, 700),
            button("Buy now", RawRect(0, 300, 1080, 650)),
            clickable = true,
        )

        val elements = read(container(card)).snapshot.elements

        assertEquals(2, elements.size)
        assertEquals(listOf(Bounds(0, 300, 1080, 700), Bounds(0, 300, 1080, 650)), elements.map { it.bounds })
    }

    @Test
    fun hiddenEditableIsDroppedButAHiddenPasswordIsStillNoticed() {
        val form = group(
            RawRect(0, 0, 1080, 2400),
            editableNode(hint = "Search", rect = RawRect(0, 300, 1080, 420)),
            passwordNode(focused = true, rect = RawRect(0, 500, 1080, 620)),
        )
        val sheet = button("Sign in with Google", RawRect(0, 200, 1080, 800))

        val read = read(container(form, sheet))

        assertEquals(listOf("Sign in with Google"), read.labels())
        assertTrue(read.passwordFieldVisible)
        assertTrue(read.snapshot.hasFocusedPassword)
        assertEquals(Bounds(0, 500, 1080, 620), read.snapshot.focusedPasswordBounds)
        read.assertNoLabelContains("hunter2", "4821", "draft")
    }

    @Test
    fun hiddenCandidatesTakeNoElementSlots() {
        val rows = (0 until 80).map { button("Row $it", RawRect(0, it * 30, 1080, it * 30 + 30)) }
        val content = group(RawRect(0, 0, 1080, 2400), *rows.toTypedArray())
        val scrim = group(
            RawRect(0, 0, 1080, 2400),
            button("Allow", RawRect(100, 1800, 500, 1900)),
            button("Don't allow", RawRect(580, 1800, 980, 1900)),
            clickable = true,
        )

        val elements = read(container(content, scrim)).snapshot.elements

        assertEquals(listOf("", "Allow", "Don't allow"), elements.map { it.label })
        assertEquals(listOf("e1", "e2", "e3"), elements.map { it.id })
    }

    /**
     * A Compose screen with an embedded classic View (an AndroidView holding a player) and a Compose "Skip"
     * button drawn over it. The interop holder reports a drawing order of at least 1; a Compose node reports
     * 0, which means unknown, so child order decides and "Skip", the later child, is on top.
     */
    @Test
    fun composeOverlayOverAnAndroidViewIsKept() {
        for (composeOrder in listOf<Int?>(0, null)) {
            val holder = group(
                RawRect(0, 300, 1080, 900),
                button("Video player", RawRect(0, 300, 1080, 900)),
                order = 1,
            )
            val skip = button("Skip", RawRect(800, 760, 1040, 860), order = composeOrder)

            val labels = read(container(holder, skip)).labels()

            assertEquals(listOf("Video player", "Skip"), labels, "Compose drawing order $composeOrder")
        }
    }

    /**
     * Web pages report no drawing order, and DOM order says nothing about painting: a fixed header comes
     * first in the DOM but is painted over the content scrolling under it. So nothing inside web content
     * hides anything else in it, while a native view drawn over the web view still hides what it covers.
     */
    @Test
    fun stickyWebHeaderKeepsItsButtons() {
        val web = FakeNode(
            className = "android.webkit.WebView",
            rect = RawRect(0, 200, 1080, 2400),
            kids = listOf(
                group(RawRect(0, 200, 1080, 350), button("Menu", RawRect(20, 220, 140, 330))),
                group(
                    RawRect(0, 200, 1080, 2400),
                    button("Top stories", RawRect(0, 210, 1080, 700)), // scrolled up under the header
                    button("Read more", RawRect(0, 1800, 1080, 1950)),
                ),
            ),
        )
        val sheet = button("Translate", RawRect(0, 1700, 1080, 2400)) // Chrome's own native sheet

        val labels = read(container(web, sheet)).labels()

        assertEquals(listOf("Top stories", "Menu", "Translate"), labels)
    }

    /**
     * A web page can still be loading when the screen goes quiet, so the phone needs to know that a
     * read shows one. The flag stays on the phone: the snapshot sent is the same as without it.
     */
    @Test
    fun aReadShowingAWebPageIsFlaggedWeb() {
        val page = FakeNode(
            className = "android.webkit.WebView",
            rect = RawRect(0, 200, 1080, 2400),
            kids = listOf(button("Weather", RawRect(0, 300, 1080, 400))),
        )
        val toolbar = button("Search or type URL", RawRect(0, 0, 1080, 200))

        val read = read(container(toolbar, page))

        assertTrue(read.web)
        assertEquals(listOf("Search or type URL", "Weather"), read.labels())
    }

    /** A page that has not drawn anything yet is still a web page, and is the one most likely to change. */
    @Test
    fun aBlankWebPageIsFlaggedWeb() {
        val blank = FakeNode(className = "android.webkit.WebView", rect = RawRect(0, 200, 1080, 2400))

        val read = read(container(button("Search or type URL", RawRect(0, 0, 1080, 200)), blank))

        assertTrue(read.web)
    }

    @Test
    fun aNativeScreenIsNotWeb() {
        val read = read(container(button("Wi-Fi", RawRect(0, 0, 1080, 200)), button("Bluetooth", RawRect(0, 200, 1080, 400))))

        assertFalse(read.web)
    }

    /** A web view the person cannot see (a hidden tab, say) does not make the screen a web page. */
    @Test
    fun anInvisibleWebViewIsNotWeb() {
        val hidden = FakeNode(className = "android.webkit.WebView", isVisibleToUser = false, rect = RawRect(0, 200, 1080, 2400))

        val read = read(container(button("Wi-Fi", RawRect(0, 0, 1080, 200)), hidden))

        assertFalse(read.web)
    }

    /**
     * The click-overlay row: a FrameLayout holds the row's content and, drawn last, a full-size clickable
     * view with no label. The texts are not its descendants, so D1 cannot borrow them. An unlabelled
     * occluder does not hide plain text, which would only lose the names; it still hides a clickable, which
     * could not get the tap.
     */
    @Test
    fun unlabelledOverlayKeepsTheRowTexts() {
        val content = group(
            RawRect(0, 300, 1080, 450),
            FakeNode(className = "android.widget.ImageView", rect = RawRect(30, 335, 110, 415)),
            FakeNode(text = "Wi-Fi", rect = RawRect(150, 320, 600, 380)),
            FakeNode(text = "Connected", rect = RawRect(150, 385, 600, 430)),
            button("Details", RawRect(960, 330, 1050, 420)),
        )
        val overlay = FakeNode(isClickable = true, rect = RawRect(0, 300, 1080, 450))

        val labels = read(container(group(RawRect(0, 300, 1080, 450), content, overlay))).labels()

        assertEquals(listOf("", "Wi-Fi", "Connected"), labels)
    }

    /**
     * Only a bare overlay (no children) spares the text under it. A clickable toolbar or panel whose
     * children are all buttons also has an empty label (D1 skips buttons), but it is an opaque panel: the
     * text under it is hidden, so it can never be read out or highlighted there.
     */
    @Test
    fun unlabelledToolbarWithButtonsHidesTheTextUnderIt() {
        val page = group(
            RawRect(0, 0, 1080, 2400),
            FakeNode(text = "24 degrees", rect = RawRect(300, 90, 800, 180)), // scrolled up under the toolbar
            FakeNode(text = "Sunny", rect = RawRect(40, 400, 600, 480)),
            order = 1,
        )
        val toolbar = group(
            RawRect(0, 63, 1080, 210),
            button("New tab", RawRect(0, 63, 324, 210)),
            button("More options", RawRect(940, 63, 1080, 210)),
            order = 2,
            clickable = true,
        )

        val labels = read(container(page, toolbar)).labels()

        assertEquals(listOf("", "New tab", "More options", "Sunny"), labels)
    }

    /** A hidden clickable still hides what it covers: it is drawn over it, and it would take the tap. */
    @Test
    fun aHiddenClickableStillHidesWhatItCovers() {
        val wifi = button("Wi-Fi", RawRect(0, 300, 600, 400))
        val promo = button("Promo", RawRect(0, 300, 1080, 400)) // covers all of Wi-Fi
        val close = button("Close", RawRect(300, 300, 1080, 400)) // covers 72% of Promo, 50% of Wi-Fi

        assertEquals(listOf("Close"), read(container(wifi, promo, close)).labels())
    }

    @Test
    fun sixtyPercentCoverHidesAndFiftyNineKeeps() {
        val sixty = container(button("Wi-Fi", RawRect(0, 300, 1000, 400)), button("Close", RawRect(400, 300, 1000, 400)))
        val fiftyNine = container(button("Wi-Fi", RawRect(0, 300, 1000, 400)), button("Close", RawRect(410, 300, 1000, 400)))

        assertEquals(listOf("Close"), read(sixty).labels())
        assertEquals(listOf("Wi-Fi", "Close"), read(fiftyNine).labels())
    }
}
