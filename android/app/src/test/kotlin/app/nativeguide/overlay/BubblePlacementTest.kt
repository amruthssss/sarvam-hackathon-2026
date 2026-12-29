package app.nativeguide.overlay

import app.nativeguide.core.contract.Bounds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Item 6: while the typing card or the listen sheet shows, the bubble keeps off it: off the card's
 * buttons and the field it is about, and off the sheet. It stays at the person's own place when that
 * is clear, else moves to the nearest clear spot on its edge; with none it hides, as the caption's
 * replay button does (ReplayPlacement). Pixels of a 1080 x 2400 phone at 2.625 px per dp.
 */
class BubblePlacementTest {
    private val size = 168 // 64 dp
    private val gap = 21 // 8 dp
    private val maxTop = 2400 - size
    private val right = 912 to 1080 // the bubble on the right edge
    private val left = 0 to 168

    private fun top(preferred: Int, vararg keepClear: Bounds, edge: Pair<Int, Int> = right) =
        BubblePlacement.top(
            preferredTop = preferred,
            left = edge.first,
            right = edge.second,
            sizePx = size,
            keepClear = keepClear.toList(),
            gapPx = gap,
            minTop = 0,
            maxTop = maxTop,
        )

    /** The bubble at [top] overlaps [area] grown by the gap; touching edges do not overlap. */
    private fun covers(top: Int, area: Bounds, edge: Pair<Int, Int> = right) =
        edge.first < area.right + gap && area.left - gap < edge.second &&
            top < area.bottom + gap && area.top - gap < top + size

    @Test
    fun withNothingShowingItStaysWhereThePersonPutIt() {
        assertEquals(800, top(800))
        assertEquals(maxTop, top(2_300)) // and on screen
    }

    @Test
    fun aCardElsewhereLeavesItInPlace() {
        assertEquals(800, top(800, Bounds(42, 1_200, 1_038, 1_900)))
    }

    @Test
    fun aTypingCardOverItsPlaceMovesItToTheNearestFreeSide() {
        // The live case: the bubble lay over the right end of "Type it for me".
        val card = Bounds(42, 600, 1_038, 1_400)
        val spot = top(800, card)!!
        assertEquals(600 - gap - size, spot) // above the card: nearer than below it
        assertFalse(covers(spot, card))
        assertEquals(1_400 + gap, top(1_300, card)) // nearer the card's bottom: below it
    }

    @Test
    fun itKeepsOffTheFieldTheCardIsAboutToo() {
        // A search box at the top, the card just below it: the gap between them is too small.
        val field = Bounds(0, 200, 1_080, 380)
        val card = Bounds(42, 401, 1_038, 1_100)
        val spot = top(800, field, card)!!
        assertEquals(1_100 + gap, spot)
        assertFalse(covers(spot, field) || covers(spot, card))
    }

    @Test
    fun itSitsAboveTheListenSheet() {
        // The live case: the bubble lay over the sheet's top right, beside its title.
        val sheet = Bounds(0, 1_300, 1_080, 2_400)
        assertEquals(1_300 - gap - size, top(1_500, sheet))
        assertEquals(500, top(500, sheet)) // already above it
    }

    @Test
    fun aSheetThatLeavesNoRoomAboveItHidesTheBubble() {
        // The keyboard pushed a tall sheet to near the top: no spot on screen is clear.
        assertNull(top(800, Bounds(0, 150, 1_080, 2_400)))
    }

    @Test
    fun anAreaOnTheOtherSideDoesNotMoveIt() {
        assertEquals(700, top(700, Bounds(600, 650, 1_080, 800), edge = left))
        assertEquals(800 + gap, top(700, Bounds(100, 650, 500, 800), edge = left)) // reaches its column: below is nearer
    }

    @Test
    fun aTieGoesAbove() {
        // Above and below the card are equally near: above wins, as the keyboard takes the bottom.
        val card = Bounds(42, 1_000, 1_038, 1_200)
        val above = 1_000 - gap - size
        val below = 1_200 + gap
        assertEquals(above, top((above + below) / 2, card))
    }

    @Test
    fun theKeyboardIsKeptClearWhileTheCardOrSheetShows() {
        // M1: a small phone, large text, the keyboard up under the typing card. The keyboard's window
        // comes in screen pixels; the overlay frame starts 63 px down (the status bar).
        val card = Bounds(42, 600, 1_038, 1_300)
        val keyboardOnScreen = Bounds(0, 1_500, 1_080, 2_400)
        val keyboard = Bounds(0, 1_437, 1_080, 2_337)
        fun areas(card: Bounds?, field: Bounds? = null, sheetTop: Int? = null, keyboardOnScreen: Bounds?) =
            BubblePlacement.areas(card, field, sheetTop, keyboardOnScreen, frameTop = 63, screenWidth = 1_080, screenHeight = 2_400)

        assertEquals(listOf(card, keyboard), areas(card, keyboardOnScreen = keyboardOnScreen))
        // The card's field and the sheet are converted from the screen as before.
        assertEquals(
            listOf(Bounds(0, 137, 1_080, 317), Bounds(0, 1_237, 1_080, 2_400), keyboard),
            areas(null, field = Bounds(0, 200, 1_080, 380), sheetTop = 1_300, keyboardOnScreen = keyboardOnScreen),
        )
        // The keyboard alone (the person typing in the app, no card) does not move the bubble.
        assertEquals(emptyList<Bounds>(), areas(null, keyboardOnScreen = keyboardOnScreen))
        assertEquals(listOf(card), areas(card, keyboardOnScreen = null))

        // Just below the card was nearest, but it lies on the keyboard's top row: above the card instead.
        val withKeyboard = areas(card, keyboardOnScreen = keyboardOnScreen).toTypedArray()
        assertEquals(1_300 + gap, top(1_250, card))
        val spot = top(1_250, *withKeyboard)!!
        assertEquals(600 - gap - size, spot)
        assertFalse(withKeyboard.any { covers(spot, it) })
        // A card near the top with the keyboard under it leaves no room: the bubble hides.
        val highCard = Bounds(42, 100, 1_038, 1_300)
        assertNull(top(1_250, *areas(highCard, keyboardOnScreen = keyboardOnScreen).toTypedArray()))
    }

    @Test
    fun everySpotItReturnsIsClear() {
        val areas = listOf(
            Bounds(42, 600, 1_038, 1_400),
            Bounds(0, 200, 1_080, 380),
            Bounds(0, 1_800, 1_080, 2_400),
        )
        for (preferred in 0..maxTop step 37) {
            val spot = top(preferred, *areas.toTypedArray()) ?: continue
            assertFalse(areas.any { covers(spot, it) }, "top $preferred -> $spot")
            assertEquals(true, spot in 0..maxTop)
        }
    }
}
