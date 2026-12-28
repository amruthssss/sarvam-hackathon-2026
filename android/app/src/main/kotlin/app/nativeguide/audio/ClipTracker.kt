package app.nativeguide.audio

/** Only the latest clip's `onEnded` or watchdog counts. Main thread only. */
class ClipTracker {
    private var last = 0L
    private var current = NONE

    fun start(): Long {
        last += 1
        current = last
        return current
    }

    fun isCurrent(id: Long): Boolean = id != NONE && id == current

    fun invalidate() {
        current = NONE
    }

    private companion object {
        const val NONE = 0L
    }
}
