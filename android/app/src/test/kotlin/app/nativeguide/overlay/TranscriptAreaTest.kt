package app.nativeguide.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The user must be able to read every word they are asked to confirm. */
class TranscriptAreaTest {
    /**
     * The compiled card, read as bytes: an Android view cannot be run on the JVM, but the names of
     * the methods it calls are in its class file.
     */
    private fun compiledCard(): String {
        val stream = javaClass.classLoader!!.getResourceAsStream("app/nativeguide/overlay/ConfirmationCard.class")
        return stream!!.use { String(it.readBytes(), Charsets.ISO_8859_1) }
    }

    @Test
    fun theCardNeverTruncatesTheTranscript() {
        val card = compiledCard()
        assertTrue("setTextSize" in card, "the class file should name the text calls it makes")
        for (call in listOf("setMaxLines", "setEllipsize", "setSingleLine", "setLines")) {
            assertFalse(call in card, "the confirmation card calls $call")
        }
    }

    private fun cap(screenHeight: Int, restOfCard: Int) =
        TranscriptArea.maxHeight(screenHeight, restOfCard, reservePx = 126, lineHeightPx = 110)

    @Test
    fun inLandscapeAtALargeFontTheButtonsStayOnScreen() {
        // 1080 px high; padding, the heading and two buttons at twice the font size take 640 px.
        val cap = cap(screenHeight = 1080, restOfCard = 640)
        assertEquals(314, cap)
        assertTrue(cap + 640 + 126 <= 1080)
    }

    @Test
    fun onATallScreenTheTranscriptTakesAtMostAThird() {
        assertEquals(800, cap(screenHeight = 2400, restOfCard = 500))
    }

    @Test
    fun atLeastOneLineIsAlwaysShown() {
        assertEquals(110, cap(screenHeight = 720, restOfCard = 700))
    }
}
