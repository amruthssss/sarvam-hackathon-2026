package app.nativeguide.service

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

/** The accessibility service reads windows and never acts on them (P3-E, no automation). */
class AccessibilityConfigTest {
    private fun file(path: String) = File(System.getProperty("repo.dir"), path)

    private fun parse(path: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file(path)).documentElement

    private fun Element.children(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private val config by lazy { parse("android/app/src/main/res/xml/accessibility_service_config.xml") }

    private val service: Element by lazy {
        val found = parse("android/app/src/main/AndroidManifest.xml").children("service")
            .firstOrNull { it.getAttribute("android:name") == ".service.GuideAccessibilityService" }
        assertNotNull(found, "the manifest declares GuideAccessibilityService")
        found!!
    }

    @Test
    fun configRetrievesWindowContentAndCannotPerformGestures() {
        assertEquals("accessibility-service", config.tagName)
        assertEquals("true", config.getAttribute("android:canRetrieveWindowContent"))
        assertEquals("false", config.getAttribute("android:canPerformGestures"))
    }

    @Test
    fun configHasNoScreenshotCapability() {
        assertFalse(config.hasAttribute("android:canTakeScreenshot"))
        assertFalse(file("android/app/src/main/res/xml/accessibility_service_config.xml").readText().contains("canTakeScreenshot"))
    }

    @Test
    fun configRequestsTheButtonInteractiveWindowsAndViewIds() {
        val flags = config.getAttribute("android:accessibilityFlags").split('|').map { it.trim() }
        assertTrue("flagRequestAccessibilityButton" in flags, "flagRequestAccessibilityButton")
        // Without it, window titles come back null.
        assertTrue("flagRetrieveInteractiveWindows" in flags, "flagRetrieveInteractiveWindows")
        assertTrue("flagReportViewIds" in flags, "flagReportViewIds")
    }

    @Test
    fun configNamesWindowStateAndContentChangesOnly() {
        assertEquals(
            "typeWindowStateChanged|typeWindowContentChanged",
            config.getAttribute("android:accessibilityEventTypes"),
        )
    }

    @Test
    fun configDescribesTheServiceInPlainLanguage() {
        assertEquals("@string/accessibility_description", config.getAttribute("android:description"))
        val strings = parse("android/app/src/main/res/values/strings.xml").children("string")
        val description = strings.firstOrNull { it.getAttribute("name") == "accessibility_description" }
        // A4: the one thing it may do for the user is fill a text box, after "Type it for me".
        assertEquals(
            "Reads the screen only while you ask NativeGuide for help. Never taps for you. " +
                "Types into a text box only when you tap “Type it for me”.",
            description?.textContent,
        )
    }

    @Test
    fun manifestServiceIsBoundOnlyByTheSystem() {
        assertEquals("android.permission.BIND_ACCESSIBILITY_SERVICE", service.getAttribute("android:permission"))
        assertEquals("true", service.getAttribute("android:exported"))
    }

    @Test
    fun manifestServiceDeclaresTheIntentFilterAndConfig() {
        val actions = service.children("action").map { it.getAttribute("android:name") }
        assertEquals(listOf("android.accessibilityservice.AccessibilityService"), actions)
        val meta = service.children("meta-data").single()
        assertEquals("android.accessibilityservice", meta.getAttribute("android:name"))
        assertEquals("@xml/accessibility_service_config", meta.getAttribute("android:resource"))
    }
}
