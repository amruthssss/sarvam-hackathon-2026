package app.nativeguide.screen

import android.accessibilityservice.AccessibilityService
import android.content.Context
import app.nativeguide.core.screen.ScreenRead
import app.nativeguide.core.screen.SnapshotBuilder

/** Reads the active window. Call on the main thread only (P3-I). */
class ScreenReader(private val service: AccessibilityService, private val denyList: DenyList) {
    fun read(): ScreenRead {
        val root = service.rootInActiveWindow
        val packageName = root?.packageName?.toString() ?: ""
        // A listed app is not read at all, not even its window title (P3-B). A window whose
        // package cannot be named is treated the same way: the check fails closed.
        if (denyList.blocks(packageName)) {
            return SnapshotBuilder.build(null, packageName, null, secureWindow = true)
        }
        // Matched by the root's window id, so the title and the tree come from the same window.
        val title = root?.let { node -> service.windows.firstOrNull { it.id == node.windowId }?.title?.toString() }
        val read = SnapshotBuilder.build(root?.let(::A11yUiNode), packageName, title)
        return read.copy(snapshot = OtpFilter.apply(read.snapshot))
    }

    companion object {
        /** Load once, when the service starts. It throws rather than run without the list. */
        fun loadDenyList(context: Context): DenyList =
            context.assets.open("denylist.txt").bufferedReader().use { DenyList.parse(it.readText()) }
    }
}
