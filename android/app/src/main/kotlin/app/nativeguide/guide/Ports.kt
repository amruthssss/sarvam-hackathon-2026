package app.nativeguide.guide

import app.nativeguide.core.screen.BlockKind
import app.nativeguide.core.screen.ScreenObservation

// The controller's view of the platform. Plain Kotlin: the service (Task 3.7) supplies the Android side.

/** Reads the active window, or says it is protected. Called on the controller thread only (P3-I). */
interface ScreenPort {
    fun read(): ScreenObservation

    /**
     * I-1: which app the active window belongs to, or why it is protected, without any of its
     * content: from the lock state, the root's package, the window type and the window policy only.
     * No title, no labels, no tree.
     */
    fun activeWindow(): WindowProbe
}

/** What [ScreenPort.activeWindow] says: an app by its package, or a protected window. Never content. */
sealed interface WindowProbe {
    data class App(val packageName: String) : WindowProbe

    data class Protected(val kind: BlockKind) : WindowProbe
}

interface Cancellable {
    fun cancel()
}

/** Runs [task] on the controller thread after [delayMs]. */
interface Scheduler {
    fun post(delayMs: Long, task: () -> Unit): Cancellable
}

/** [work] runs off the controller thread; [onResult] then runs on the controller thread. */
interface Background {
    fun <T> run(work: () -> T, onResult: (T) -> Unit)
}
