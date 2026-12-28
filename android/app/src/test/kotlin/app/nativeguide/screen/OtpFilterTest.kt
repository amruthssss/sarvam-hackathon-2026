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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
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
        assertTrue(keptTexts("482913", "Wi-Fi", "48 29 13", "4829", "48291307") == listOf("Wi-Fi"), "standalone")
    }

    @Test
    fun dropsNonLatinDigits() {
        assertTrue(keptTexts("४८२९", "೪೮೨೯").isEmpty(), "non-Latin")
    }

    @Test
    fun keepsShortLongAndMixedNumbers() {
        val texts = listOf("100", "123456789", "12:30", "₹500", "Android 14")
        assertEquals(texts, keptTexts(*texts.toTypedArray()))
    }

    @Test
    fun dropsARunOfFourSingleDigitTexts() {
        assertTrue(keptTexts("Code", "4", "8", "2", "9", "Next") == listOf("Code", "Next"), "four digits")
        assertTrue(keptTexts("4", "8", "2") == listOf("4", "8", "2"), "three digits")
    }

    @Test
    fun aNonTextElementBreaksARunOfDigits() {
        val elements = arrayOf(
            element("4"), element("8"),
            element("5", role = "button", clickable = true),
            element("2"), element("9"),
        )
        assertTrue(kept(*elements) == listOf("4", "8", "5", "2", "9"), "broken run")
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
        assertTrue(OtpFilter.apply(snapshot) == snapshot.copy(elements = emptyList()), "other fields")
    }

    @Test
    fun everyFixtureKeyIsKnown() {
        // A new key must be added here, and read by a test, or this fails.
        val known = setOf("_comment", "drop_text", "keep_text", "drop_runs", "keep_runs", "drop_text_accepted_false_positive")
        assertEquals(known, cases.keys)
    }

    // Failure messages give the key and position, never the value.
    private fun droppedCases() = listOf("drop_text", "drop_text_accepted_false_positive")
        .flatMap { key -> strings(key).mapIndexed { index, label -> "$key #$index" to label } }

    @Test
    fun dropsEveryFixtureCodeInAnyRole() {
        for ((case, label) in droppedCases()) {
            for (e in listOf(element(label), element(label, role = "button", clickable = true), element(label, role = "switch"))) {
                assertTrue(kept(e).isEmpty(), "$case as ${e.role}")
            }
        }
    }

    @Test
    fun keepsOrdinaryLabels() {
        strings("keep_text").forEachIndexed { index, label ->
            assertTrue(keptTexts(label) == listOf(label), "keep_text #$index")
        }
    }

    @Test
    fun blanksATitleThatHoldsACode() {
        for ((case, label) in droppedCases()) assertTrue(titled(label) == null, "$case as title")
        strings("keep_text").forEachIndexed { index, label ->
            assertTrue(titled(label) == label, "keep_text #$index as title")
        }
    }

    @Test
    fun dropsACodeSplitAcrossTextNodes() {
        runs("drop_runs").forEachIndexed { index, run ->
            assertTrue(keptTexts("Code", *run.toTypedArray(), "Next") == listOf("Code", "Next"), "drop_runs #$index")
        }
        runs("keep_runs").forEachIndexed { index, run ->
            assertTrue(keptTexts(*run.toTypedArray()) == run, "keep_runs #$index")
        }
    }

    private val joining = listOf(
        ' ', '\u00A0', '\u202F', '-', '\u2010', '\u2011', '\u2012', '\u2013', '\u2212',
        '.', '/', ',', '_', '\n', '\r', '\t', '\u2009', '\u2014',
    )

    private fun hex(text: String) = text.map { "U+%04X".format(it.code) }.joinToString(" ")

    private fun joins(between: String) = OtpFilter.hasCode("48${between}29")

    @Test
    fun oneOrTwoSeparatorsJoinGroups() {
        for (separator in joining) {
            assertTrue(joins("$separator"), hex("$separator"))
            assertTrue(joins("$separator$separator"), "twice ${hex("$separator")}")
            assertFalse(joins("$separator$separator$separator"), "three times ${hex("$separator")}")
        }
    }

    @Test
    fun twoDifferentSeparatorsJoinGroups() {
        for (run in listOf(". ", " .", "\r\n", " \u2014", ", ")) assertTrue(joins(run), hex(run))
    }

    @Test
    fun threeSeparatorsBreakAChain() {
        for (run in listOf(" . ", "\r\n\t", "...")) assertFalse(joins(run), hex(run))
    }

    @Test
    fun formatCharactersDoNotLengthenASeparatorRun() = assertTrue(joins(" \u200B\u200B "))

    @Test
    fun nothingElseJoinsGroups() {
        for (other in listOf(":", ";", "|", "\\", "\u2007", "\u2002", "\u2015", "\u3002")) {
            assertFalse(joins(other), hex(other))
        }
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
        assertTrue(keptTexts("Code 48 29 13 100 minutes").isEmpty(), "part of a chain")
    }
}
