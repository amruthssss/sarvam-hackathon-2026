package app.nativeguide.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The marker rule is the backend's (domain/labels.py): only a balanced, non-empty, non-nested ⟦…⟧ is a label. */
class CaptionTextTest {
    private fun plain(text: String) = CaptionSegment(text, isLabel = false)

    private fun label(text: String) = CaptionSegment(text, isLabel = true)

    @Test
    fun labelsLoseTheirBrackets() {
        assertEquals(
            listOf(plain("Tap "), label("Display"), plain(" then "), label("Dark theme")),
            captionSegments("Tap ⟦Display⟧ then ⟦Dark theme⟧"),
        )
    }

    @Test
    fun textAfterTheLastLabelIsKept() {
        assertEquals(
            listOf(label("Use Bluetooth"), plain(" ಸ್ವಿಚ್ ಆನ್ ಮಾಡಿ.")),
            captionSegments("⟦Use Bluetooth⟧ ಸ್ವಿಚ್ ಆನ್ ಮಾಡಿ."),
        )
    }

    @Test
    fun textWithoutMarkersIsOnePlainSegment() {
        assertEquals(listOf(plain("Tap [OK].")), captionSegments("Tap [OK]."))
    }

    @Test
    fun unmatchedBracketsStayPlainText() {
        assertEquals(listOf(plain("Tap ⟦Display")), captionSegments("Tap ⟦Display"))
        assertEquals(listOf(plain("Tap Display⟧")), captionSegments("Tap Display⟧"))
        assertEquals(listOf(plain("⟧ then ⟦")), captionSegments("⟧ then ⟦"))
    }

    @Test
    fun emptyInputGivesNoSegments() {
        assertEquals(emptyList<CaptionSegment>(), captionSegments(""))
    }

    @Test
    fun emptyBracketsStayPlainText() {
        assertEquals(listOf(plain("PI⟦⟧N")), captionSegments("PI⟦⟧N"))
    }

    @Test
    fun onlyTheInnerPairOfNestedBracketsIsALabel() {
        // As the backend reads it: an outer pair that holds another bracket is not a marker.
        assertEquals(
            listOf(plain("⟦a "), label("b"), plain(" c⟧")),
            captionSegments("⟦a ⟦b⟧ c⟧"),
        )
        assertEquals(listOf(plain("⟦⟦⟧⟧")), captionSegments("⟦⟦⟧⟧"))
    }
}
