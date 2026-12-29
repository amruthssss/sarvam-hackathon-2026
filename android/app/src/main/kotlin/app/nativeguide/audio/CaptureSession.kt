package app.nativeguide.audio

import java.util.concurrent.atomic.AtomicBoolean

enum class StartResult { RECORDING, BLOCKED, NO_PERMISSION, BUSY }

/**
 * One recording: its device, its loop, and the flags the three threads share.
 *
 * Thread-safety contract (plan, Task 3.5). Three threads touch a session: the main thread, the
 * reader thread, and the thread the audio framework delivers the configuration callback from.
 * Every shared field is an [AtomicBoolean] (volatile semantics):
 * - `stopRequested`: written only by the main thread ([requestStop], false to true once); read by
 *   the reader at the start of every turn and by the callback thread.
 * - `configurationChanged`: set only by the callback thread; read and cleared in one `getAndSet`
 *   only by the reader, so a callback arriving during a re-check is never lost.
 * - `callbackSeen`: set by the callback thread; read once for the diagnostic line. Never drives
 *   behaviour.
 * - `cleanedUp`: `compareAndSet` by the recorder's current owner (the main thread before a reader
 *   exists, the reader afterwards); only the winner runs stop, unregister and release.
 *
 * The device, the loop and its buffer are not shared: from `Thread.start` on, only the reader
 * touches them.
 */
class CaptureSession(private val device: CaptureDevice, private val loop: CaptureLoop) {
    private val stopRequested = AtomicBoolean(false)
    private val configurationChanged = AtomicBoolean(false)
    private val callbackSeenFlag = AtomicBoolean(false)
    private val cleanedUp = AtomicBoolean(false)

    val ended: Boolean get() = stopRequested.get() || cleanedUp.get()

    val callbackSeen: Boolean get() = callbackSeenFlag.get()

    /**
     * Main thread, before any reader exists. Registers the callback, then starts capture, then checks
     * the silencing signal. A failure or silencing cleans up here and returns `BLOCKED`.
     */
    fun start(): StartResult {
        val started = try {
            device.registerConfigCallback(::onConfigChanged)
            device.startRecording() && loop.checkAtStart() != LoopEvent.SILENCED
        } catch (e: RuntimeException) {
            false
        }
        if (started) return StartResult.RECORDING
        cleanUpOnce()
        return StartResult.BLOCKED
    }

    /** The framework's callback thread. Only sets flags: never reads audio or calls `silenced()`. */
    fun onConfigChanged() {
        if (stopRequested.get() || cleanedUp.get()) return
        callbackSeenFlag.set(true)
        configurationChanged.set(true)
    }

    /** Main thread only. Returns at once; the reader sees it at the start of its next turn. */
    fun requestStop() {
        stopRequested.set(true)
    }

    /**
     * The reader thread's whole body. Repeats [pump] until stopped (no event, buffer kept), the cap
     * (event, buffer kept), or silencing or a read error (buffer cleared, then event). Always ends
     * with [cleanUpOnce] on this thread.
     */
    fun runReader(onEvent: (LoopEvent) -> Unit, sleep: (Long) -> Unit) {
        try {
            while (true) {
                when (val event = pump()) {
                    null, LoopEvent.ENDED -> return
                    LoopEvent.NO_DATA -> sleep(IDLE_SLEEP_MS)
                    LoopEvent.CONTINUE -> Unit
                    // Feature A: reported, and the reader goes on until the main thread stops it.
                    LoopEvent.SPEECH_ENDED, LoopEvent.NO_SPEECH, LoopEvent.LISTEN_LIMIT -> onEvent(event)
                    LoopEvent.CAP_REACHED -> {
                        onEvent(event)
                        return
                    }
                    LoopEvent.SILENCED, LoopEvent.SOURCE_ERROR -> {
                        loop.clearAudio()
                        onEvent(event)
                        return
                    }
                }
            }
        } finally {
            cleanUpOnce()
        }
    }

    /** One reader turn: Stop first, then a pending callback (one read-and-clear), then a read. */
    internal fun pump(): LoopEvent? {
        if (stopRequested.get()) return null
        if (configurationChanged.getAndSet(false)) return loop.configChanged()
        return loop.step()
    }

    /** stop, unregister, release: exactly once, by whichever caller wins the `compareAndSet`. */
    internal fun cleanUpOnce() {
        if (!cleanedUp.compareAndSet(false, true)) return
        try {
            device.stop()
        } finally {
            try {
                device.unregisterConfigCallback()
            } finally {
                device.release()
            }
        }
    }

    /** Reader thread only, after [runReader] returned (or the main thread before a reader exists). */
    fun pcm(): ByteArray = loop.pcm()

    /** Diagnostics only, read by the recorder's owner. */
    internal fun diagnostics(pathB: Boolean) = CaptureDiagnostics(
        pathB = pathB,
        silenced = loop.lastSilenced,
        nonZero = loop.nonZeroSeen,
        callback = callbackSeen,
    )

    companion object {
        const val IDLE_SLEEP_MS = 10L
    }
}
