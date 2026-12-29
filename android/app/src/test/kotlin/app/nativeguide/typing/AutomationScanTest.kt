package app.nativeguide.typing

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Rule 6 as changed by the owner (A4): the only action NativeGuide ever performs on another app is
 * `ACTION_SET_TEXT`, from `typing/TypeForMe.kt` only. Nothing dispatches a gesture or a global
 * action, and the service cannot perform gestures. `scripts/no-automation-check.ps1` enforces the
 * same rule in the gate. This scans source text: it is not device verification.
 */
class AutomationScanTest {
    private fun file(path: String) = File(System.getProperty("repo.dir"), path)

    /** The one file allowed to act, and the one call it may make. */
    private val typingFile = "android/app/src/main/kotlin/app/nativeguide/typing/TypeForMe.kt"
    private val allowedCall = Regex("""\bperformAction\(\s*AccessibilityNodeInfo\.ACTION_SET_TEXT\s*,""")
    private val anyAction = Regex("""\bperformAction\b""")
    /**
     * Gestures, global actions, the API 33 input-method routes that can type, press keys or send, and
     * the API 33 touch route (`TouchInteractionController`: `performClick`, `performLongClickAndStartDrag`).
     */
    private val forbidden = Regex(
        """\b(dispatchGesture|performGlobalAction|getInputMethod|inputMethod|InputMethod|performEditorAction|""" +
            """sendKeyEvent|commitText|flagInputMethodEditor|TouchInteractionController|getTouchInteractionController|""" +
            """touchInteractionController|performLongClickAndStartDrag)\b""",
    )

    /** Every source the app ships, keyed by its path from the repository root. */
    private fun shippedSources(): Map<String, String> {
        val root = file(".").canonicalFile
        return listOf("android/app/src/main", "android/core/src/main")
            .flatMap { dir -> file(dir).walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java", "xml") }.toList() }
            .associate { it.canonicalFile.relativeTo(root).invariantSeparatorsPath to it.readText() }
    }

    /** The rule's violations in [sources], one line each; empty when the rule holds. */
    private fun violations(sources: Map<String, String>): List<String> = buildList {
        for ((path, text) in sources) {
            forbidden.findAll(text).forEach { add("$path: ${it.value}") }
            val actions = anyAction.findAll(text).count()
            if (actions == 0) continue
            if (path != typingFile) {
                add("$path: performAction outside $typingFile")
            } else if (allowedCall.findAll(text).count() != actions) {
                add("$path: performAction with an action other than ACTION_SET_TEXT")
            }
        }
    }

    @Test
    fun onlyTypeForMeCallsPerformAction() {
        val sources = shippedSources()
        assertTrue(sources.size > 50, "the scan found the app's sources (${sources.size})")
        assertEquals(emptyList<String>(), violations(sources))
        // The typing help exists, and its one action is ACTION_SET_TEXT.
        assertEquals(1, allowedCall.findAll(sources.getValue(typingFile)).count())

        val config = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(file("android/app/src/main/res/xml/accessibility_service_config.xml")).documentElement
        assertEquals("false", config.getAttribute("android:canPerformGestures"))
    }

    /** The scan itself catches each kind of break, so a passing scan means something. */
    @Test
    fun scanCatchesEveryOtherAction() {
        val elsewhere = "android/app/src/main/kotlin/app/nativeguide/overlay/X.kt"
        val setText = "node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)"
        assertEquals(emptyList<String>(), violations(mapOf(typingFile to setText)))
        assertEquals(1, violations(mapOf(elsewhere to setText)).size)
        assertEquals(1, violations(mapOf(typingFile to "node.performAction(AccessibilityNodeInfo.ACTION_CLICK)")).size)
        assertEquals(1, violations(mapOf(typingFile to "$setText\nnode.performAction(AccessibilityNodeInfo.ACTION_IME_ENTER)")).size)
        assertEquals(1, violations(mapOf(typingFile to "val f = node::performAction")).size)
        assertEquals(1, violations(mapOf(elsewhere to "service.dispatchGesture(g, null, null)")).size)
        assertEquals(1, violations(mapOf(typingFile to "service.performGlobalAction(GLOBAL_ACTION_BACK)")).size)
        // Fix round 1: the API 33 input-method routes.
        for (route in listOf(
            "service.getInputMethod()", "service.inputMethod?.currentInputConnection", "import android.accessibilityservice.InputMethod",
            "connection.performEditorAction(EditorInfo.IME_ACTION_SEARCH)", "connection.sendKeyEvent(enter)",
            "connection.commitText(words, 1, null)", "android:accessibilityFlags=\"flagInputMethodEditor\"",
        )) {
            assertEquals(1, violations(mapOf(typingFile to "$setText\n$route")).size, route)
        }
        // Fix round 2 (Minor 6): the API 33 touch route, in any file.
        for (route in listOf(
            "service.getTouchInteractionController(displayId).performClick()",
            "import android.accessibilityservice.TouchInteractionController",
            "val touchInteractionController = controllerFor(display)",
            "controller.performLongClickAndStartDrag()",
        )) {
            assertEquals(1, violations(mapOf(typingFile to "$setText\n$route")).size, route)
            assertEquals(1, violations(mapOf(elsewhere to route)).size, route)
        }
        // NativeGuide's own bubble may still click itself: performClick alone is not the touch route.
        assertEquals(emptyList<String>(), violations(mapOf(elsewhere to "bubble.performClick()")))
    }
}
