package app.nativeguide.guide

import app.nativeguide.core.screen.ScreenObservation

// The controller's view of the platform. Plain Kotlin: the service (Task 3.7) supplies the Android side.

/** Reads the active window, or says it is protected. Called on the controller thread only (P3-I). */
interface ScreenPort {
    fun read(): ScreenObservation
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
