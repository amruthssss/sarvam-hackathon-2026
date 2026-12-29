package app.nativeguide.screen

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import app.nativeguide.core.screen.BlockKind
import app.nativeguide.core.screen.Blocked
import app.nativeguide.core.screen.ScreenObservation
import app.nativeguide.core.screen.SnapshotBuilder
import app.nativeguide.core.screen.WindowFacts
import app.nativeguide.core.screen.WindowKind
import app.nativeguide.core.screen.WindowPolicy
import app.nativeguide.guide.WindowProbe

/**
 * Reads the active window, or only says why it may not be read (P0-1a). A protected window is
 * classified from its package, its window type and the lock state before any of its content is
 * touched; its title and tree are never read. A locked phone is known before the active window's
 * root is fetched, so the lock screen's root is never fetched at all. Call on the main thread only (P3-I).
 */
class ScreenReader internal constructor(
    private val service: AccessibilityService,
    private val denyList: DenyList,
    /** Asks whether the phone is locked; null when there is no KeyguardManager to ask. */
    private val keyguardLocked: (() -> Boolean)?,
    /** Fetches the active window's root. A JVM test seam, like [keyguardLocked]. */
    private val activeRoot: () -> AccessibilityNodeInfo?,
) {
    constructor(service: AccessibilityService, denyList: DenyList) :
        this(service, denyList, lockStateOf(service), { service.rootInActiveWindow })

    /** Never throws: a failed platform call fails closed as [BlockKind.UNKNOWN]. */
    fun read(): ScreenObservation =
        try {
            readActiveWindow()
        } catch (_: RuntimeException) {
            Blocked(BlockKind.UNKNOWN)
        }

    /**
     * I-1: the active window's app, or why it is protected, from the same checks [read] makes first.
     * Its title and tree are never touched. Never throws: a failed platform call fails closed.
     */
    fun activeWindow(): WindowProbe =
        try {
            when (val active = classifyActive()) {
                is Active.Refused -> WindowProbe.Protected(active.kind)
                is Active.Allowed -> WindowProbe.App(active.packageName)
            }
        } catch (_: RuntimeException) {
            WindowProbe.Protected(BlockKind.UNKNOWN)
        }

    private fun readActiveWindow(): ScreenObservation {
        val active = when (val classified = classifyActive()) {
            is Active.Refused -> return Blocked(classified.kind)
            is Active.Allowed -> classified
        }
        val pkg = active.packageName
        // A listed app is not read at all, not even its window title (P3-B). It stays an empty read
        // under its package, so the backend refuses it.
        if (denyList.blocks(pkg)) return SnapshotBuilder.build(null, pkg, null, secureWindow = true)
        val read = SnapshotBuilder.build(A11yUiNode(active.root), pkg, active.window?.title?.toString())
        return read.copy(snapshot = OtpFilter.apply(read.snapshot))
    }

    /** The active window classified from the lock state, its package and its type; no content is touched. */
    private fun classifyActive(): Active {
        // Without a KeyguardManager the lock state is unknown, so nothing is read.
        val locked = keyguardLocked ?: return Active.Refused(BlockKind.UNKNOWN)
        // The lock state comes first, so the lock screen's root is never fetched.
        if (locked()) return Active.Refused(BlockKind.KEYGUARD)
        val root = activeRoot() ?: return Active.Refused(BlockKind.UNKNOWN)
        val packageName = root.packageName?.toString()
        // Matched by the root's window id, so the type, the title and the tree come from the same window.
        val window = service.windows.firstOrNull { it.id == root.windowId }
        val facts = WindowFacts(
            packageName = packageName,
            windowKind = window?.let { WindowKinds.of(it.type) } ?: WindowKind.UNKNOWN,
            keyguardLocked = locked(), // asked again: the phone may have locked since
            ownPackage = service.packageName,
        )
        WindowPolicy.classify(facts)?.let { return Active.Refused(it) }
        val pkg = packageName ?: return Active.Refused(BlockKind.UNKNOWN)
        return Active.Allowed(root, window, pkg)
    }

    private sealed interface Active {
        data class Refused(val kind: BlockKind) : Active

        class Allowed(val root: AccessibilityNodeInfo, val window: AccessibilityWindowInfo?, val packageName: String) : Active
    }

    companion object {
        private fun lockStateOf(service: AccessibilityService): (() -> Boolean)? {
            val keyguard: KeyguardManager? =
                try {
                    service.getSystemService(KeyguardManager::class.java)
                } catch (_: RuntimeException) {
                    null
                }
            return keyguard?.let { manager -> { manager.isKeyguardLocked } }
        }

        /** Load once, when the service starts. It throws rather than run without the list. */
        fun loadDenyList(context: Context): DenyList =
            context.assets.open("denylist.txt").bufferedReader().use { DenyList.parse(it.readText()) }
    }
}
