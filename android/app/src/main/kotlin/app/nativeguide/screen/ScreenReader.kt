package app.nativeguide.screen

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import app.nativeguide.core.screen.BlockKind
import app.nativeguide.core.screen.Blocked
import app.nativeguide.core.screen.ScreenObservation
import app.nativeguide.core.screen.SnapshotBuilder
import app.nativeguide.core.screen.WindowFacts
import app.nativeguide.core.screen.WindowKind
import app.nativeguide.core.screen.WindowPolicy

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

    private fun readActiveWindow(): ScreenObservation {
        // Without a KeyguardManager the lock state is unknown, so nothing is read.
        val locked = keyguardLocked ?: return Blocked(BlockKind.UNKNOWN)
        // The lock state comes first, so the lock screen's root is never fetched.
        if (locked()) return Blocked(BlockKind.KEYGUARD)
        val root = activeRoot() ?: return Blocked(BlockKind.UNKNOWN)
        val packageName = root.packageName?.toString()
        // Matched by the root's window id, so the type, the title and the tree come from the same window.
        val window = service.windows.firstOrNull { it.id == root.windowId }
        val facts = WindowFacts(
            packageName = packageName,
            windowKind = window?.let { WindowKinds.of(it.type) } ?: WindowKind.UNKNOWN,
            keyguardLocked = locked(), // asked again: the phone may have locked since
            ownPackage = service.packageName,
        )
        WindowPolicy.classify(facts)?.let { return Blocked(it) }
        val pkg = packageName ?: return Blocked(BlockKind.UNKNOWN)
        // A listed app is not read at all, not even its window title (P3-B). It stays an empty read
        // under its package, so the backend refuses it.
        if (denyList.blocks(pkg)) return SnapshotBuilder.build(null, pkg, null, secureWindow = true)
        val read = SnapshotBuilder.build(A11yUiNode(root), pkg, window?.title?.toString())
        return read.copy(snapshot = OtpFilter.apply(read.snapshot))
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
