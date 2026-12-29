package app.nativeguide.home

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** v2-C: what the home screen's "Your apps" card says, worked out without the screen. */
class AppsCardTest {
    @Test
    fun beforeTheOptInTheCardExplainsInPlainWords() {
        assertEquals("YOUR APPS", AppsCopy.TITLE)
        assertEquals(
            "NativeGuide can know which apps are on this phone, so it can tell you which app to open.",
            AppsCopy.INTRO,
        )
        assertEquals(
            listOf(
                "Only the app names are used.",
                "Known banking and payment apps are left out.",
                "The list stays on this phone. It goes with your requests to the NativeGuide server and " +
                    "Sarvam AI, only to plan the steps.",
                "You can forget it at any time.",
            ),
            AppsCopy.POINTS,
        )
        assertEquals("Let NativeGuide know my apps", AppsCopy.OPT_IN)
        assertEquals("Refresh", AppsCopy.REFRESH)
        assertEquals("Forget my apps", AppsCopy.FORGET)
    }

    @Test
    fun theCountLineSaysHowManyAppsNativeGuideKnows() {
        assertEquals("NativeGuide knows 42 apps", appsCountLine(42))
        assertEquals("NativeGuide knows 1 app", appsCountLine(1))
        assertEquals("NativeGuide found no apps to remember", appsCountLine(0))
    }

    @Test
    fun thePreviewShowsTheFirstFewNamesThenHowManyMore() {
        val apps = listOf("Calculator", "Camera", "Chrome", "Clock", "Gmail", "Maps", "Ola", "YouTube")

        assertEquals("Calculator, Camera, Chrome, Clock, Gmail and 3 more", appsPreview(apps, expanded = false))
        assertEquals(apps.joinToString(", "), appsPreview(apps, expanded = true))
        assertEquals("Ola, YouTube", appsPreview(listOf("Ola", "YouTube"), expanded = false))
        assertEquals("", appsPreview(emptyList(), expanded = false))
        assertEquals(5, APPS_PREVIEW_COUNT)
        // "Show all" only when something is folded away.
        assertTrue(canExpand(apps))
        assertFalse(canExpand(apps.take(APPS_PREVIEW_COUNT)))
    }

    /** Withdraw consent also deletes the app list, and the privacy screen says so. */
    @Test
    fun withdrawNotesNameTheAppList() {
        assertEquals(
            "This removes your saved key, your app list and your agreement from this phone. To stop " +
                "NativeGuide completely, also turn it off in Accessibility settings.",
            WITHDRAW_NOTE,
        )
        assertEquals(
            "Consent withdrawn. Your key and your app list were removed from this phone. To stop NativeGuide " +
                "completely, turn it off in Accessibility settings.",
            WITHDRAWN_NOTE,
        )
    }

    @Test
    fun theCardsOtherLines() {
        assertEquals("Your app list was removed from this phone.", AppsCopy.FORGOTTEN)
        assertEquals("Could not read your apps. Please try again.", AppsCopy.READ_FAILED)
        assertEquals("Reading your apps\u2026", AppsCopy.READING)
        assertEquals("Show all", AppsCopy.SHOW_ALL)
        assertEquals("Show fewer", AppsCopy.SHOW_FEWER)
        for (line in AppsCopy.all()) {
            assertFalse("http" in line.lowercase(), line)
            assertFalse("backend url" in line.lowercase() || "demo setup" in line.lowercase(), line)
        }
    }
}
