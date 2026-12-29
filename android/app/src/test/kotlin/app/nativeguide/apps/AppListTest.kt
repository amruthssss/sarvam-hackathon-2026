package app.nativeguide.apps

import app.nativeguide.screen.DenyList
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** v2-C: the installed-app list is cleaned and filtered in plain Kotlin, apart from the PackageManager call. */
class AppListTest {
    private val own = "in.nativeguide.app"

    // The app's own deny list file, so the test follows it: no copy of the list lives here.
    private val denyList = DenyList.parse(
        File(System.getProperty("repo.dir"), "android/app/src/main/assets/denylist.txt").readText(),
    )

    private fun entry(pkg: String?, label: CharSequence?) = LauncherEntry(pkg, label)

    @Test
    fun cleanNameTrimsCollapsesSpacesAndDropsControlCharacters() {
        assertEquals("Google Maps", AppList.cleanName("  Google \t\n Maps  "))
        assertEquals("Ola", AppList.cleanName("O\u0000la\u0007"))
        assertEquals("My App", AppList.cleanName("My\u00A0\u2028App")) // non-breaking and line separators are spaces
        assertEquals("Files", AppList.cleanName("\u202EFiles\u202C")) // bidi overrides could disguise a name
        // Indic names keep their joiners (ZWJ / ZWNJ are part of the spelling).
        assertEquals("\u0D15\u0D4D\u200D", AppList.cleanName("\u0D15\u0D4D\u200D"))
        assertNull(AppList.cleanName("   \u0000 \n "))
        assertNull(AppList.cleanName(""))
        assertNull(AppList.cleanName(null))
    }

    @Test
    fun cleanNameKeepsAtMostFortyCharactersWithoutSplittingAPair() {
        val long = "A".repeat(60)
        assertEquals("A".repeat(AppList.MAX_NAME_LENGTH), AppList.cleanName(long))
        assertEquals(40, AppList.MAX_NAME_LENGTH)
        // A space at the cut is not left dangling.
        assertEquals("A".repeat(39), AppList.cleanName("A".repeat(39) + " " + "B".repeat(10)))
        // An emoji (a surrogate pair) across the limit is dropped whole, never cut in half.
        val emoji = "\uD83D\uDE00"
        val cut = AppList.cleanName("A".repeat(39) + emoji + "B")!!
        assertEquals("A".repeat(39), cut)
        assertTrue(cut.none { Character.isSurrogate(it) })
    }

    @Test
    fun buildLeavesOutNativeGuideAndEveryDenyListedPackage() {
        val banking = File(System.getProperty("repo.dir"), "android/app/src/main/assets/denylist.txt").readText()
            .lineSequence().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.toList()
        assertTrue(banking.isNotEmpty())
        val entries = banking.mapIndexed { i, pkg -> entry(pkg, "Bank $i") } + listOf(
            entry(own, "NativeGuide"),
            entry("com.olacabs.customer", "Ola"),
            entry("com.android.chrome", "Chrome"),
        )

        assertEquals(listOf("Chrome", "Ola"), AppList.build(entries, own, denyList))
    }

    @Test
    fun buildFailsClosedForAnEntryWithNoPackage() {
        val entries = listOf(entry(null, "Mystery"), entry("  ", "Blank"), entry("com.android.settings", "Settings"))

        assertEquals(listOf("Settings"), AppList.build(entries, own, denyList))
    }

    @Test
    fun buildDropsEmptiesDeduplicatesAndSorts() {
        val entries = listOf(
            entry("com.b", "  YouTube "),
            entry("com.a", "Camera"),
            entry("com.c", "camera"), // the same name in other case
            entry("com.d", "YouTube"), // a second launcher activity
            entry("com.e", "   "),
            entry("com.f", null),
            entry("com.g", "\u0000"),
            entry("com.h", "Ola"),
            entry("com.i", "\u0CAE\u0CC6\u0CB8\u0CC7\u0C9C\u0CCD"), // a Kannada name
        )

        val apps = AppList.build(entries, own, denyList)

        assertEquals(listOf("Camera", "Ola", "YouTube", "\u0CAE\u0CC6\u0CB8\u0CC7\u0C9C\u0CCD"), apps)
    }

    @Test
    fun buildKeepsAtMostOneHundredFifty() {
        val entries = (0 until 400).map { entry("com.app$it", "App " + it.toString().padStart(3, '0')) }

        val apps = AppList.build(entries, own, denyList)

        assertEquals(150, AppList.MAX_APPS)
        assertEquals(AppList.MAX_APPS, apps.size)
        assertEquals("App 000", apps.first())
        assertEquals("App 149", apps.last())
    }

    @Test
    fun cleanAppliesTheSameRulesToAStoredList() {
        val stored = listOf("Ola", " ola ", "", "Maps\u0000", "A".repeat(50)) + (0 until 200).map { "Z" + it.toString().padStart(3, '0') }

        val apps = AppList.clean(stored)

        assertEquals(listOf("A".repeat(40), "Maps", "Ola"), apps.take(3))
        assertEquals(AppList.MAX_APPS, apps.size)
        assertTrue(apps.all { it.length <= AppList.MAX_NAME_LENGTH && it.isNotBlank() })
    }

    /** No app name may reach a log: the app-list sources call no logger at all. */
    @Test
    fun appListSourcesCallNoLogger() {
        val root = File(System.getProperty("repo.dir"), "android/app/src/main/kotlin/app/nativeguide")
        val logging = Regex("""\bLog\.[a-z]+\(|android\.util\.Log\b|\bprintln\(|\bprint\(|printStackTrace\(|System\.(out|err)\b|\bTimber\b""")
        val files = File(root, "apps").listFiles { f -> f.extension == "kt" }!!.toList() +
            listOf(File(root, "home/AppsCard.kt"), File(root, "settings/SettingsStore.kt"))
        assertTrue(files.size >= 4, files.toString())
        for (file in files) {
            assertEquals(emptyList<String>(), logging.findAll(file.readText()).map { it.value }.toList(), file.name)
        }
    }
}
