package app.nativeguide.audio

import app.nativeguide.core.audio.EndOfSpeech
import app.nativeguide.core.audio.EndOfSpeechDetector
import app.nativeguide.core.audio.WavEncoder

/** Push-to-talk recording, as the controller sees it. Every method is called on the main thread. */
interface RecorderPort {
    fun isSupported(): Boolean
    fun hasPermission(): Boolean

    /**
     * Starts a recording. `onBlocked` fires on system silencing mid-recording, `onFailed` on a read
     * error mid-recording; the audio is cleared before either. `BUSY`: the previous recording's
     * reader hasn't finished yet. Feature A: `onEndOfSpeech` fires at most once, when the audio says
     * listening should end by itself; the recording goes on until [stop] or [discard].
     */
    fun start(
        onCapReached: () -> Unit,
        onBlocked: () -> Unit,
        onFailed: () -> Unit,
        onEndOfSpeech: (EndOfSpeech) -> Unit = {},
    ): StartResult

    /**
     * Returns at once. [onStopped] runs later on the main thread, at most once, with the WAV, or null
     * when nothing was captured or the reader hadn't delivered within [PcmRecorder.STOP_TIMEOUT_MS].
     * A second stop does nothing.
     */
    fun stop(onStopped: (ByteArray?) -> Unit)

    /** Returns at once and never delivers audio. A pending stop callback is dropped. */
    fun discard()
}

/** Runs a recording's reader. The Android implementation is a daemon thread; nothing joins it. */
interface ReaderThread {
    fun start(body: () -> Unit)
}

/** Posts to the main thread. The function [postDelayed] returns cancels the delayed task. */
interface MainPoster {
    fun post(task: () -> Unit)
    fun postDelayed(delayMs: Long, task: () -> Unit): () -> Unit
}

/** The one capture diagnostic line (plan, Task 3.5). Carries no audio content. */
data class CaptureDiagnostics(val pathB: Boolean, val silenced: Boolean?, val nonZero: Boolean, val callback: Boolean) {
    fun logLine(): String =
        "capture path=${if (pathB) "B" else "A"} silenced=${silenced?.toString() ?: "na"} " +
            "nonZero=$nonZero callback=$callback"
}

/**
 * The whole recorder lifecycle, in pure Kotlin. All of its own state is read and written only on the
 * main thread; the reader thread reaches it only through [MainPoster.post], each post carrying its
 * recording number. Delivery is decided only here, so `onStopped` runs at most once per recording.
 * The main thread never waits for a reader and never stops or releases a recorder a reader owns.
 *
 * [pathB] says whether a start comes from the listening sheet; [diagnostics] receives one
 * [CaptureDiagnostics] per recording that reached the device, on the main thread. Both exist only
 * for the diagnostic log line.
 *
 * Feature A: [endOfSpeech] makes each recording's [EndOfSpeechDetector] at the device's own sample
 * rate; it runs on the reader thread. Null: listening never ends by itself.
 */
class PcmRecorder(
    private val supported: () -> Boolean,
    private val permission: () -> Boolean,
    private val openDevice: () -> CaptureDevice?,
    private val newReader: () -> ReaderThread,
    private val main: MainPoster,
    private val chunkBytes: Int = 4_096,
    private val pathB: () -> Boolean = { false },
    private val diagnostics: (CaptureDiagnostics) -> Unit = {},
    private val endOfSpeech: ((Int) -> EndOfSpeechDetector)? = null,
) : RecorderPort {
    private class Recording(
        val number: Long,
        val session: CaptureSession,
        val onCapReached: () -> Unit,
        val onBlocked: () -> Unit,
        val onFailed: () -> Unit,
        val onEndOfSpeech: (EndOfSpeech) -> Unit,
    )

    private class PendingStop(val number: Long, val onStopped: (ByteArray?) -> Unit, val cancelTimer: () -> Unit)

    private class Ended(val number: Long, val wav: ByteArray?)

    private var nextRecording = 0L

    /** The recording whose events still reach the controller (the generation check). */
    private var current: Recording? = null

    /** The recording whose reader hasn't posted its exit yet. */
    private var readerAlive: Recording? = null
    private var pendingStop: PendingStop? = null
    private var endedResult: Ended? = null

    override fun isSupported(): Boolean = supported()

    override fun hasPermission(): Boolean = permission()

    override fun start(
        onCapReached: () -> Unit,
        onBlocked: () -> Unit,
        onFailed: () -> Unit,
        onEndOfSpeech: (EndOfSpeech) -> Unit,
    ): StartResult {
        endedResult = null
        if (!supported()) return StartResult.BLOCKED
        if (!permission()) return StartResult.NO_PERMISSION
        if (readerAlive != null) return StartResult.BUSY

        val device = try {
            openDevice()
        } catch (e: RuntimeException) {
            null
        } ?: return StartResult.BLOCKED
        val detector = try {
            endOfSpeech?.invoke(device.sampleRate)
        } catch (e: RuntimeException) {
            null // no rate to time by: listening ends only by Done, Cancel or the cap, as before
        }
        val loop = CaptureLoop(device, PcmBuffer(), chunkBytes, detector = detector)
        val session = CaptureSession(device, loop)
        val isPathB = pathB()
        // Main thread, before any reader exists: a failed start is cleaned up inside start().
        if (session.start() != StartResult.RECORDING) {
            diagnostics(session.diagnostics(isPathB))
            return StartResult.BLOCKED
        }

        val recording = Recording(++nextRecording, session, onCapReached, onBlocked, onFailed, onEndOfSpeech)
        current = recording
        readerAlive = recording
        try {
            // Thread.start hands the device to the reader; from here on only the reader touches it.
            newReader().start { readerBody(recording.number, session, isPathB) }
        } catch (e: RuntimeException) {
            // The reader never ran, so this thread still owns the device.
            current = null
            readerAlive = null
            session.cleanUpOnce()
            return StartResult.BLOCKED
        }
        return StartResult.RECORDING
    }

    override fun stop(onStopped: (ByteArray?) -> Unit) {
        val recording = current ?: return
        if (pendingStop != null) return
        recording.session.requestStop()
        current = null
        val ended = endedResult
        if (ended != null && ended.number == recording.number) {
            endedResult = null
            main.post { onStopped(ended.wav) }
            return
        }
        val number = recording.number
        val cancel = main.postDelayed(STOP_TIMEOUT_MS) { onStopTimeout(number) }
        pendingStop = PendingStop(number, onStopped, cancel)
    }

    override fun discard() {
        readerAlive?.session?.requestStop()
        current = null
        pendingStop?.cancelTimer?.invoke()
        pendingStop = null
        endedResult = null
    }

    // ---- Reader thread ----------------------------------------------------------------------

    /** Touches only the session and [main]; never this recorder's own fields. */
    private fun readerBody(number: Long, session: CaptureSession, isPathB: Boolean) {
        var wav: ByteArray? = null
        try {
            session.runReader(
                onEvent = { event -> main.post { onReaderEvent(number, event) } },
                sleep = { Thread.sleep(it) },
            )
            val pcm = session.pcm()
            if (pcm.isNotEmpty()) wav = WavEncoder.wrap(pcm)
        } catch (e: Exception) {
            // runReader's finally has already cleaned up. The audio is treated as empty.
            wav = null
            main.post { onReaderEvent(number, LoopEvent.SOURCE_ERROR) }
        } finally {
            val report = session.diagnostics(isPathB)
            val result = wav
            main.post { onReaderExit(number, result, report) }
        }
    }

    // ---- Main thread, from reader posts -----------------------------------------------------

    private fun onReaderEvent(number: Long, event: LoopEvent) {
        val recording = current ?: return
        if (recording.number != number) return
        when (event) {
            LoopEvent.CAP_REACHED -> recording.onCapReached()
            LoopEvent.SILENCED -> recording.onBlocked()
            LoopEvent.SOURCE_ERROR -> recording.onFailed()
            LoopEvent.SPEECH_ENDED -> recording.onEndOfSpeech(EndOfSpeech.SPEECH_ENDED)
            LoopEvent.NO_SPEECH -> recording.onEndOfSpeech(EndOfSpeech.NO_SPEECH)
            LoopEvent.LISTEN_LIMIT -> recording.onEndOfSpeech(EndOfSpeech.LISTEN_LIMIT)
            else -> Unit
        }
    }

    private fun onReaderExit(number: Long, wav: ByteArray?, report: CaptureDiagnostics) {
        if (readerAlive?.number == number) readerAlive = null
        diagnostics(report)
        val stop = pendingStop
        if (stop != null && stop.number == number) {
            pendingStop = null
            stop.cancelTimer()
            stop.onStopped(wav)
            return
        }
        if (current?.number == number) {
            // The reader ended by itself (cap, silencing, read error) before any stop.
            endedResult = Ended(number, wav)
        }
        // Otherwise the recording was discarded or its timer already answered: the WAV is dropped.
    }

    private fun onStopTimeout(number: Long) {
        val stop = pendingStop
        if (stop == null || stop.number != number) return
        pendingStop = null
        stop.onStopped(null)
    }

    companion object {
        const val STOP_TIMEOUT_MS = 500L
    }
}
