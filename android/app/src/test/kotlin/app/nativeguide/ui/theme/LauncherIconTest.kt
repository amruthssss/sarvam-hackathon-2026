package app.nativeguide.ui.theme

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

/** The approved logo: a white speech bubble with an amber tap-target ring on deep teal. */
class LauncherIconTest {
    private val res = "android/app/src/main/res"
    private val foreground = "$res/drawable/ic_launcher_foreground.xml"
    private val monochrome = "$res/drawable/ic_launcher_monochrome.xml"
    private val brandMark = "$res/drawable/ic_brand_mark.xml"
    private val colors = "$res/values/ic_launcher_colors.xml"
    private val adaptiveIcons = listOf("ic_launcher", "ic_launcher_round").map { "$res/mipmap-anydpi-v26/$it.xml" }

    private fun file(path: String) = File(System.getProperty("repo.dir"), path)

    private fun parse(path: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file(path)).documentElement

    private fun Element.elements(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return List(nodes.length) { nodes.item(it) as Element }
    }

    /** Every `fillColor` and `strokeColor` in a vector drawable. */
    private fun paintedColors(path: String): Set<String> = parse(path).elements("path")
        .flatMap { listOf(it.getAttribute("android:fillColor"), it.getAttribute("android:strokeColor")) }
        .filter { it.isNotEmpty() }
        .map { it.uppercase() }
        .toSet()

    @Test
    fun manifestUsesTheLauncherIcons() {
        val application = parse("android/app/src/main/AndroidManifest.xml").elements("application").single()
        assertEquals("@mipmap/ic_launcher", application.getAttribute("android:icon"))
        assertEquals("@mipmap/ic_launcher_round", application.getAttribute("android:roundIcon"))
    }

    @Test
    fun bothAdaptiveIconsDeclareAllThreeLayers() {
        val layers = mapOf(
            "background" to "@color/ic_launcher_background",
            "foreground" to "@drawable/ic_launcher_foreground",
            "monochrome" to "@drawable/ic_launcher_monochrome",
        )
        for (path in adaptiveIcons) {
            val icon = parse(path)
            assertEquals("adaptive-icon", icon.tagName, path)
            for ((layer, reference) in layers) {
                assertEquals(reference, icon.elements(layer).single().getAttribute("android:drawable"), "$path $layer")
            }
        }
    }

    @Test
    fun backgroundIsDeepTeal() {
        val background = parse(colors).elements("color").single { it.getAttribute("name") == "ic_launcher_background" }
        assertEquals("#0F766E", background.textContent.trim().uppercase())
    }

    @Test
    fun foregroundUsesOnlyWhiteAndAmberOnThe108Grid() {
        val vector = parse(foreground)
        assertEquals("108", vector.getAttribute("android:viewportWidth"))
        assertEquals("108", vector.getAttribute("android:viewportHeight"))
        assertEquals(setOf("#FFFFFF", "#F59E0B"), paintedColors(foreground))
    }

    @Test
    fun monochromeIsOneSolidColour() {
        assertEquals(1, paintedColors(monochrome).size)
    }

    @Test
    fun noLogoFileUsesAGradient() {
        for (path in adaptiveIcons + listOf(foreground, monochrome, brandMark, colors)) {
            assertTrue(!file(path).readText().contains("<gradient"), path)
        }
    }
}
