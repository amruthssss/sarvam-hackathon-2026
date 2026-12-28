package app.nativeguide.screen

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OtpFilterTest {
    private fun element(label: String, role: String = "text", clickable: Boolean = false) =
        UiElement(id = "e1", role = role, label = label, bounds = Bounds(0, 0, 10, 10), clickable = clickable)

    private fun kept(vararg elements: UiElement): List<String> =
        OtpFilter.apply(ScreenSnapshot("a.b", elements = elements.toList())).elements.map { it.label }

    private fun keptTexts(vararg labels: String): List<String> =
        kept(*labels.map { element(it) }.toTypedArray())

    @Test
    fun dropsStandaloneFourToEightDigitText() {
        assertEquals(listOf("Wi-Fi"), keptTexts("482913", "Wi-Fi", "48 29 13", "4829", "48291307"))
    }

    @Test
    fun dropsNonLatinDigits() {
        assertEquals(emptyList<String>(), keptTexts("४८२९", "೪೮೨೯"))
    }

    @Test
    fun keepsShortLongMixedAndClickableNumbers() {
        val texts = listOf("100", "123456789", "12:30", "₹500", "Android 14")
        val elements = texts.map { element(it) } + element("1234", role = "button", clickable = true)
        assertEquals(texts + "1234", kept(*elements.toTypedArray()))
    }

    @Test
    fun dropsARunOfFourSingleDigitTexts() {
        assertEquals(listOf("Code", "Next"), keptTexts("Code", "4", "8", "2", "9", "Next"))
        assertEquals(listOf("4", "8", "2"), keptTexts("4", "8", "2"))
    }

    @Test
    fun aNonTextElementBreaksARunOfDigits() {
        val elements = arrayOf(
            element("4"), element("8"),
            element("5", role = "button", clickable = true),
            element("2"), element("9"),
        )
        assertEquals(listOf("4", "8", "5", "2", "9"), kept(*elements))
    }

    @Test
    fun keepsSnapshotFieldsOtherThanElements() {
        val snapshot = ScreenSnapshot(
            packageName = "a.b",
            title = "Verify",
            hasFocusedPassword = true,
            focusedPasswordBounds = Bounds(1, 2, 3, 4),
            elements = listOf(element("482913")),
        )
        assertEquals(snapshot.copy(elements = emptyList()), OtpFilter.apply(snapshot))
    }
}
