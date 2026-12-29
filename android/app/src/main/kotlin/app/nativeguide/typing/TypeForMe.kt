package app.nativeguide.typing

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.screen.UiNode
import app.nativeguide.core.screen.WindowFacts
import app.nativeguide.core.screen.WindowKind
import app.nativeguide.screen.A11yUiNode
import app.nativeguide.screen.DenyList
import app.nativeguide.screen.WindowKinds

/**
 * "Type it for me" (A4, rule 6 as changed by the owner). This is the only place NativeGuide acts on
 * another app, and its one action is `ACTION_SET_TEXT`, run only after the person tapped "Type it for
 * me" for this step ([TypingHelp]). It never taps, scrolls, presses Enter or Search, or sends a key.
 *
 * At the tap it checks the words (no line break, control or invisible formatting character), then
 * reads the active window again and re-checks everything, because the screen may have changed since
 * the step was planned: the phone must be unlocked; the window must pass the fail-closed window policy
 * (another app's ordinary window: no keyboard, system, lock-screen or NativeGuide window) and still be
 * the step's app; the app must not be deny-listed, and a refused window's tree is not read at all; the
 * field at the step's bounds must pass [TypeCheck] (editable, not a password field, empty, no secret in
 * its hint or in any of its label nodes). The field's text is never read, before or after. Success is
 * the platform's answer; nothing is logged.
 * Call on the main thread only, as every screen read is.
 */
class TypeForMe internal constructor(
    private val service: AccessibilityService,
    private val denyList: DenyList,
    /** Asks whether the phone is locked; null when there is no KeyguardManager to ask. A JVM test seam. */
    private val keyguardLocked: (() -> Boolean)?,
    /** The phone's API level. A JVM test seam: the JVM's android.jar reports 0. */
    private val apiLevel: Int = Build.VERSION.SDK_INT,
    /**
     * The kind of the window with this id. A JVM test seam: `AccessibilityWindowInfo` is final at
     * compile time, so a test cannot fake one.
     */
    private val windowKindOf: (windowId: Int) -> WindowKind = { windowId ->
        service.windows.firstOrNull { it.id == windowId }?.let { WindowKinds.of(it.type) } ?: WindowKind.UNKNOWN
    },
    /**
     * The one action, given only a field every check has just passed. A JVM test seam (the JVM has no
     * working `Bundle`); the app always uses [setTextOn].
     */
    private val setText: (AccessibilityNodeInfo, String) -> Boolean = { info, words -> setTextOn(info, words) },
) : Typer {
    constructor(service: AccessibilityService, denyList: DenyList) : this(service, denyList, lockStateOf(service))

    /**
     * Never throws: a failed platform call refuses, and the person types the words themselves. The
     * words are checked first, before any platform call: a line break or control character could
     * press Send or Search in some apps, and an invisible character would type something the card
     * did not show ([TypeCheck.wordsAllowed]).
     */
    override fun fill(stepPackage: String, stepBounds: Bounds, words: String): Boolean {
        if (!TypeCheck.wordsAllowed(words)) return false
        return try {
            fillActiveWindow(stepPackage, stepBounds, words)
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun fillActiveWindow(stepPackage: String, stepBounds: Bounds, words: String): Boolean {
        // The lock state comes first, so a lock screen's root is never fetched. Unknown refuses.
        val locked = keyguardLocked ?: return false
        if (locked()) return false
        val root = service.rootInActiveWindow ?: return false
        val packageName = root.packageName?.toString()
        val facts = WindowFacts(
            packageName = packageName,
            windowKind = windowKindOf(root.windowId),
            keyguardLocked = locked(), // asked again: the phone may have locked since
            ownPackage = service.packageName,
        )
        val windowAllowed = TypeCheck.windowAllowed(facts, stepPackage)
        val packageDenied = denyList.blocks(packageName)
        val found = if (windowAllowed && !packageDenied) TypeCheck.fieldAt(Field(root), stepBounds) as Field? else null
        if (TypeCheck.refusal(found, windowAllowed, packageDenied) != null) return false
        val info = found?.info ?: return false
        // The node is fetched again just before acting: one that has gone is refused, and the checks
        // run once more on its fresh flags and bounds (it must still be the field at the step's bounds).
        if (!info.refresh()) return false
        val fresh = Field(info)
        if (TypeCheck.fieldAt(fresh, stepBounds) !== fresh) return false
        // Two facts only the tap reads: whether the field shows its hint (a flag; a draft in it is
        // never wiped), and every static label node the app ties to the field.
        val labels = labelNodes(info) ?: return false
        if (TypeCheck.refusalAtTap(fresh, windowAllowed, packageDenied, info.isShowingHintText, labels) != null) return false
        return setText(info, words)
    }

    /**
     * The label nodes the app ties to the field. From Android 16 (API 36) a field can have several,
     * given by `getLabeledByList`; the app compiles against API 35, which lacks that method, so it is
     * looked up by name, and only on API 36 or later. Null, so typing is refused, when a phone that
     * should have the list does not give it. Before API 36 a field has at most one label node.
     */
    private fun labelNodes(info: AccessibilityNodeInfo): List<UiNode>? {
        val first = listOfNotNull(info.labeledBy)
        if (apiLevel < MULTIPLE_LABELS_API) return first.map(::Field)
        val all = try {
            info.javaClass.getMethod("getLabeledByList").invoke(info) as List<*>
        } catch (_: ReflectiveOperationException) {
            return null
        }
        return (first + all.map { it as AccessibilityNodeInfo }).map(::Field)
    }

    private companion object {
        /** Android 16, the first API level with several label nodes per field. */
        const val MULTIPLE_LABELS_API = 36

        /** The one action NativeGuide performs on another app. */
        fun setTextOn(info: AccessibilityNodeInfo, words: String): Boolean {
            val arguments = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, words)
            }
            return info.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        }

        fun lockStateOf(service: AccessibilityService): (() -> Boolean)? {
            val keyguard: KeyguardManager? =
                try {
                    service.getSystemService(KeyguardManager::class.java)
                } catch (_: RuntimeException) {
                    null
                }
            return keyguard?.let { manager -> { manager.isKeyguardLocked } }
        }
    }

    /** A node as [TypeCheck] sees it, keeping the platform node to fill. Its text is never read. */
    private class Field(val info: AccessibilityNodeInfo) : UiNode by A11yUiNode(info) {
        override fun children(): List<UiNode> =
            (0 until info.childCount).mapNotNull { index -> info.getChild(index)?.let(::Field) }
    }
}
