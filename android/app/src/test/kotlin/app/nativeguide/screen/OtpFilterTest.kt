package app.nativeguide.screen

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.ContractJson
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.UiElement
import java.io.File
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OtpFilterTest {
    private fun element(label: String, role: String = "text", clickable: Boolean = false) =
        UiElement(id = "e1", role = role, label = label, bounds = Bounds(0, 0, 10, 10), clickable = clickable)

    private fun kept(vararg elements: UiElement): List<String> =
        OtpFilter.apply(ScreenSnapshot("a.b", elements = elements.toList())).elements.map { it.label }

    private fun keptTexts(vararg labels: String): List<String> =
        kept(*labels.map { element(it) }.toTypedArray())

    // Shared with the backend scrub, so both sides apply the same rule (P0-1b, P0-1c).
    private val cases = ContractJson.parseToJsonElement(
        File(System.getProperty("repo.dir"), "shared/contract/examples/otp-cases.json").readText()
    ).jsonObject
    private fun strings(key: String) = cases.getValue(key).jsonArray.map { it.jsonPrimitive.content }
    private fun runs(key: String) = cases.getValue(key).jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } }
    private fun titled(title: String) = OtpFilter.apply(ScreenSnapshot("a.b", title = title, elements = emptyList())).title

    @Test
    fun dropsStandaloneFourToEightDigitText() {
        assertEquals(listOf("Wi-Fi"), keptTexts("482913", "Wi-Fi", "48 29 13", "4829", "48291307"))
    }

    @Test
    fun dropsNonLatinDigits() {
        assertEquals(emptyList<String>(), keptTexts("४८२९", "೪೮೨೯"))
    }

    @Test
    fun keepsShortLongAndMixedNumbers() {
        val texts = listOf("100", "123456789", "12:30", "₹500", "Android 14")
        assertEquals(texts, keptTexts(*texts.toTypedArray()))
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

    @Test
    fun dropsEveryFixtureCodeInAnyRole() {
        for (label in strings("drop_text")) {
            for (e in listOf(element(label), element(label, role = "button", clickable = true), element(label, role = "switch"))) {
                assertEquals(emptyList<String>(), kept(e), "${e.role}: ${label.codePoints().toArray().joinToString { "U+%04X".format(it) }}")
            }
        }
    }

    @Test
    fun keepsOrdinaryLabels() {
        for (label in strings("keep_text")) assertEquals(listOf(label), keptTexts(label), label)
    }

    @Test
    fun blanksATitleThatHoldsACode() {
        for (label in strings("drop_text")) assertNull(titled(label), label)
        for (label in strings("keep_text")) assertEquals(label, titled(label))
    }

    @Test
    fun dropsACodeSplitAcrossTextNodes() {
        for (run in runs("drop_runs")) assertEquals(listOf("Code", "Next"), keptTexts("Code", *run.toTypedArray(), "Next"), "$run")
        for (run in runs("keep_runs")) assertEquals(run, keptTexts(*run.toTypedArray()), "$run")
    }

    @Test
    fun keepsSingleDigitKeypadKeys() {
        val keys = (0..9).map { element("$it", role = "button", clickable = true) }
        assertEquals((0..9).map { "$it" }, kept(*keys.toTypedArray()))
    }

    @Test
    fun aKeptLabelIsSentUnchanged() = assertEquals(listOf("Wi\u200B-Fi"), keptTexts("Wi\u200B-Fi"))

    @Test
    fun findsACodeInPartOfALongerChain() {
        // "48 29 13" has 6 digits, although the whole chain, with "100", has 9.
        assertEquals(emptyList<String>(), keptTexts("Code 48 29 13 100 minutes"))
    }
}
