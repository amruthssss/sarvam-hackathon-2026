package app.nativeguide.audio

import app.nativeguide.core.audio.EndOfSpeech
import app.nativeguide.core.audio.EndOfSpeechDetector

/** Where a recording's PCM comes from. Implemented over `AudioRecord` by [AudioRecordDevice]. */
interface PcmSource {
    /**
     * Never blocks. Returns the number of bytes read into [into] (0 when nothing is ready yet), or a
     * negative `AudioRecord` error code.
     */
    fun read(into: ByteArray): Int

    /** `getActiveRecordingConfiguration()?.isClientSilenced`: null when there is no active configuration. */
    fun silenced(): Boolean?

    /** Samples per second of the PCM [read] returns (Feature A times listening by it). */
    val sampleRate: Int get() = app.nativeguide.core.audio.WavEncoder.SAMPLE_RATE
}

/** A [PcmSource] with the recorder lifecycle the session drives. */
interface CaptureDevice : PcmSource {
    fun registerConfigCallback(onChanged: () -> Unit)
    fun unregisterConfigCallback()

    /** False when the recorder isn't initialised, throws, or isn't recording afterwards. */
    fun startRecording(): Boolean

    /** Catches `IllegalStateException`. */
    fun stop()
    fun release()
}

enum class LoopEvent { CONTINUE, NO_DATA, CAP_REACHED, SILENCED, SOURCE_ERROR, ENDED, SPEECH_ENDED, NO_SPEECH, LISTEN_LIMIT }

/**
 * One recording's read loop, driven one turn at a time by its single reader thread. Not thread-safe.
 *
 * `SILENCED` comes **only** from `source.silenced() == true`: quiet, all-zero or delayed audio never
 * produces it, and neither does a null configuration. The signal is consulted at start, whenever
 * [configChanged] is called, and as a backstop at least once per [pollEveryBytes] of audio (0.5 s of
 * 16 kHz PCM16). After a terminal event (`CAP_REACHED`, `SILENCED`, `SOURCE_ERROR`) every call
 * returns `ENDED` without touching the source.
 *
 * Feature A: with a [detector], every chunk read is also given to it, on this reader thread, and its
 * one verdict comes back once as `SPEECH_ENDED`, `NO_SPEECH` or `LISTEN_LIMIT`. Those end nothing here:
 * the recording goes on, audio kept, until the controller stops or discards it.
 */
class CaptureLoop(
    private val source: PcmSource,
    private val buffer: PcmBuffer,
    private val chunkBytes: Int = 4_096,
    private val pollEveryBytes: Int = 16_000,
    private val detector: EndOfSpeechDetector? = null,
) {
    private val chunk = ByteArray(chunkBytes)
    private var bytesSincePoll = 0
    private var ended = false

    /** Whether any non-zero byte was read. Diagnostic only; never drives behaviour. */
    var nonZeroSeen: Boolean = false
        private set

    /** The last value `silenced()` returned, or null if never consulted. Diagnostic only. */
    var lastSilenced: Boolean? = null
        private set

    fun checkAtStart(): LoopEvent {
        if (ended) return LoopEvent.ENDED
        return if (poll()) end(LoopEvent.SILENCED) else LoopEvent.CONTINUE
    }

    fun step(): LoopEvent {
        if (ended) return LoopEvent.ENDED
        if (buffer.isFull) return end(LoopEvent.CAP_REACHED)
        val read = source.read(chunk)
        if (read < 0) return end(LoopEvent.SOURCE_ERROR)
        if (read == 0) return LoopEvent.NO_DATA
        val count = minOf(read, chunkBytes)
        if (!nonZeroSeen) nonZeroSeen = anyNonZero(count)
        buffer.append(chunk, count)
        val heard = detector?.feed(chunk, 0, count)
        bytesSincePoll += count
        // Poll now if the next full chunk could take the gap past pollEveryBytes, so no more than
        // pollEveryBytes of audio ever pass between two checks of the signal.
        if (bytesSincePoll + chunkBytes > pollEveryBytes && poll()) return end(LoopEvent.SILENCED)
        if (buffer.isFull) return end(LoopEvent.CAP_REACHED)
        return when (heard) {
            null -> LoopEvent.CONTINUE
            EndOfSpeech.SPEECH_ENDED -> LoopEvent.SPEECH_ENDED
            EndOfSpeech.NO_SPEECH -> LoopEvent.NO_SPEECH
            EndOfSpeech.LISTEN_LIMIT -> LoopEvent.LISTEN_LIMIT
        }
    }

    /** A configuration callback arrived: consult the signal at once. */
    fun configChanged(): LoopEvent {
        if (ended) return LoopEvent.ENDED
        return if (poll()) end(LoopEvent.SILENCED) else LoopEvent.CONTINUE
    }

    internal fun pcm(): ByteArray = buffer.toByteArray()

    internal fun clearAudio() = buffer.clear()

    private fun poll(): Boolean {
        bytesSincePoll = 0
        val silenced = source.silenced()
        lastSilenced = silenced
        return silenced == true
    }

    private fun end(event: LoopEvent): LoopEvent {
        ended = true
        return event
    }

    private fun anyNonZero(count: Int): Boolean {
        for (i in 0 until count) if (chunk[i] != 0.toByte()) return true
        return false
    }
}
