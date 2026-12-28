package app.nativeguide.screen

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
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
 * touched; its title and tree are never read. Call on the main thread only (P3-I).
 */
class ScreenReader(private val service: AccessibilityService, private val denyList: DenyList) {
    private val keyguard: KeyguardManager? =
        try {
            service.getSystemService(KeyguardManager::class.java)
        } catch (_: RuntimeException) {
            null
        }

    /** Never throws: a failed platform call fails closed as [BlockKind.UNKNOWN]. */
    fun read(): ScreenObservation =
        try {
            readActiveWindow()
        } catch (_: RuntimeException) {
            Blocked(BlockKind.UNKNOWN)
        }

    private fun readActiveWindow(): ScreenObservation {
        val root = service.rootInActiveWindow ?: return Blocked(BlockKind.UNKNOWN)
        // Without a KeyguardManager the lock state is unknown, so nothing is read.
        val lock = keyguard ?: return Blocked(BlockKind.UNKNOWN)
        val packageName = root.packageName?.toString()
        // Matched by the root's window id, so the type, the title and the tree come from the same window.
        val window = service.windows.firstOrNull { it.id == root.windowId }
        val facts = WindowFacts(
            packageName = packageName,
            windowKind = window?.let { WindowKinds.of(it.type) } ?: WindowKind.UNKNOWN,
            keyguardLocked = lock.isKeyguardLocked,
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
        /** Load once, when the service starts. It throws rather than run without the list. */
        fun loadDenyList(context: Context): DenyList =
            context.assets.open("denylist.txt").bufferedReader().use { DenyList.parse(it.readText()) }
    }
}
