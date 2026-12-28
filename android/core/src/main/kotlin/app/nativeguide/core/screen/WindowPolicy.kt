package app.nativeguide.core.screen

/** The platform's window types, as `:app` maps them from `AccessibilityWindowInfo`. */
enum class WindowKind { APPLICATION, INPUT_METHOD, SYSTEM, ACCESSIBILITY_OVERLAY, SPLIT_SCREEN_DIVIDER, MAGNIFICATION_OVERLAY, UNKNOWN }

/** Why a window was not read. */
enum class BlockKind { UNKNOWN, KEYGUARD, SYSTEM_UI, OWN_APP, INPUT_METHOD, ACCESSIBILITY_OVERLAY, SYSTEM_WINDOW }

/** What the phone knows about the active window before reading any of its content. */
data class WindowFacts(val packageName: String?, val windowKind: WindowKind, val keyguardLocked: Boolean, val ownPackage: String)

/** One read of the active window: its content ([ScreenRead]) or only the reason it was not read ([Blocked]). */
sealed interface ScreenObservation

/** A protected window. It carries no content at all, so there is nothing to verify, send or log. */
data class Blocked(val kind: BlockKind) : ScreenObservation

/**
 * Decides, from [WindowFacts] alone, whether the active window may be read (P0-1a). Only another
 * app's ordinary application window is readable; everything else, and anything unknown, is blocked.
 */
object WindowPolicy {
    const val SYSTEM_UI_PACKAGE = "com.android.systemui"

    /** Null means readable. Missing information blocks. The checks run in this order. */
    fun classify(facts: WindowFacts): BlockKind? {
        val packageName = facts.packageName
        return when {
            packageName.isNullOrBlank() -> BlockKind.UNKNOWN
            facts.keyguardLocked -> BlockKind.KEYGUARD
            packageName == SYSTEM_UI_PACKAGE -> BlockKind.SYSTEM_UI
            // NativeGuide's own overlays (bubble, caption, card) are not its own screen in front.
            packageName == facts.ownPackage ->
                if (facts.windowKind == WindowKind.ACCESSIBILITY_OVERLAY) BlockKind.ACCESSIBILITY_OVERLAY else BlockKind.OWN_APP
            else -> when (facts.windowKind) {
                WindowKind.APPLICATION -> null
                WindowKind.INPUT_METHOD -> BlockKind.INPUT_METHOD
                WindowKind.ACCESSIBILITY_OVERLAY -> BlockKind.ACCESSIBILITY_OVERLAY
                WindowKind.SYSTEM, WindowKind.SPLIT_SCREEN_DIVIDER, WindowKind.MAGNIFICATION_OVERLAY -> BlockKind.SYSTEM_WINDOW
                WindowKind.UNKNOWN -> BlockKind.UNKNOWN
            }
        }
    }
}
