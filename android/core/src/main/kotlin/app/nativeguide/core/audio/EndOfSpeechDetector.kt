package app.nativeguide.core.audio

import kotlin.math.sqrt

/** Why listening ends by itself (Feature A). */
enum class EndOfSpeech {
    /** Speech was heard, then [EndOfSpeechDetector.END_SILENCE_MS] of silence: as if Done was tapped. */
    SPEECH_ENDED,

    /** Nothing that sounds like speech within [EndOfSpeechDetector.NO_SPEECH_MS]. */
    NO_SPEECH,

    /** [EndOfSpeechDetector.MAX_LISTEN_MS] of listening: as if Done was tapped. */
    LISTEN_LIMIT,
}

/**
 * Feature A: decides when listening ends by itself, from the PCM16 little-endian mono audio as it is
 * recorded. Pure Kotlin with no clock: time is the number of samples fed at [sampleRate], the
 * recorder's own rate. Not thread-safe: the recording's reader thread alone feeds it. It keeps no
 * audio; each frame is reduced to one loudness number at once, and nothing is logged.
 *
 * - The audio is cut into frames of [FRAME_MS]. A frame's loudness is its RMS about its own mean, so a
 *   DC offset is not loudness.
 * - A frame is voiced when it is at least [MIN_SPEECH_RMS] and [SPEECH_OVER_FLOOR] times the noise
 *   floor, or at least [ALWAYS_SPEECH_RMS] whatever the floor (someone already talking when the
 *   microphone opens sets the first floor with their own voice).
 * - The floor is the quietest frame of the first [CALIBRATION_MS], frames of pure digital silence left
 *   out while any other exists. After that it follows any quieter frame at once and drifts up slowly
 *   on unvoiced frames, so a steady noise is learnt.
 * - Speech starts after [SPEECH_START_MS] of voiced frames; gaps of up to [GAP_TOLERANCE_MS] do not
 *   break the run, and a click never makes one.
 * - Once speech has started, [END_SILENCE_MS] of silence gives [EndOfSpeech.SPEECH_ENDED]. A voiced
 *   burst shorter than [RESUME_MS] (a click) counts as silence; a longer one starts the silence again.
 * - No speech within [NO_SPEECH_MS] gives [EndOfSpeech.NO_SPEECH]; [MAX_LISTEN_MS] of listening gives
 *   [EndOfSpeech.LISTEN_LIMIT].
 *
 * [feed] returns one verdict, once; null before it and always after it.
 */
class EndOfSpeechDetector(private val sampleRate: Int) {
    init {
        require(sampleRate > 0) { "sample rate must be positive" }
    }

    private val frameSamples = (sampleRate.toLong() * FRAME_MS / 1_000).toInt().coerceAtLeast(1)
    private val frameMs = frameSamples * 1_000.0 / sampleRate

    // The frame being filled, and a low byte carried over from a chunk of odd length.
    private var carriedLow = -1
    private var filled = 0
    private var sum = 0.0
    private var sumOfSquares = 0.0

    private var elapsedMs = 0.0
    private var floor = 0.0
    private var calibrationMin = Double.MAX_VALUE
    private var voicedRunMs = 0.0
    private var gapMs = 0.0
    private var speechHeard = false
    private var silentMs = 0.0
    private var burstMs = 0.0
    private var verdict: EndOfSpeech? = null

    /** How much audio, in whole frames, has been heard so far. */
    val listenedMs: Long get() = elapsedMs.toLong()

    /** Feeds [length] bytes of [pcm] from [offset]. The verdict, the first time listening should end; else null. */
    fun feed(pcm: ByteArray, offset: Int = 0, length: Int = pcm.size - offset): EndOfSpeech? {
        if (verdict != null) return null
        for (i in offset until offset + length) {
            val byte = pcm[i].toInt()
            if (carriedLow < 0) {
                carriedLow = byte and 0xFF
                continue
            }
            val sample = ((byte shl 8) or carriedLow).toShort().toDouble()
            carriedLow = -1
            sum += sample
            sumOfSquares += sample * sample
            if (++filled == frameSamples) {
                val mean = sum / filled
                val rms = sqrt((sumOfSquares / filled - mean * mean).coerceAtLeast(0.0))
                filled = 0
                sum = 0.0
                sumOfSquares = 0.0
                onFrame(rms)?.let { found ->
                    verdict = found
                    return found
                }
            }
        }
        return null
    }

    private fun onFrame(rms: Double): EndOfSpeech? {
        elapsedMs += frameMs
        val calibrating = elapsedMs <= CALIBRATION_MS
        if (calibrating) {
            if (rms > 0.0 && rms < calibrationMin) calibrationMin = rms
            floor = if (calibrationMin == Double.MAX_VALUE) 0.0 else calibrationMin
        }
        val voiced = rms >= threshold(floor)
        if (!calibrating) {
            if (rms < floor) {
                floor = rms
            } else if (!voiced) {
                floor += (rms - floor) * FLOOR_RISE
            }
        }
        if (!speechHeard) {
            if (voiced) {
                voicedRunMs += frameMs
                gapMs = 0.0
            } else {
                gapMs += frameMs
                if (gapMs > GAP_TOLERANCE_MS) voicedRunMs = 0.0
            }
            if (voicedRunMs >= SPEECH_START_MS) {
                speechHeard = true
                silentMs = 0.0
                burstMs = 0.0
            }
        } else if (voiced) {
            burstMs += frameMs
            if (burstMs >= RESUME_MS) silentMs = 0.0 else silentMs += frameMs
        } else {
            burstMs = 0.0
            silentMs += frameMs
        }
        return when {
            speechHeard && silentMs >= END_SILENCE_MS -> EndOfSpeech.SPEECH_ENDED
            !speechHeard && elapsedMs >= NO_SPEECH_MS -> EndOfSpeech.NO_SPEECH
            elapsedMs >= MAX_LISTEN_MS -> EndOfSpeech.LISTEN_LIMIT
            else -> null
        }
    }

    private fun threshold(floor: Double): Double =
        minOf(maxOf(MIN_SPEECH_RMS, floor * SPEECH_OVER_FLOOR), ALWAYS_SPEECH_RMS)

    companion object {
        /** After speech, this much continuous silence ends listening as Done does. */
        const val END_SILENCE_MS = 1_500L

        /** No speech by this time ends listening as an empty recording. */
        const val NO_SPEECH_MS = 8_000L

        /** Listening never lasts longer than this; it ends as Done does. */
        const val MAX_LISTEN_MS = 20_000L

        const val FRAME_MS = 20
        const val CALIBRATION_MS = 300
        const val SPEECH_START_MS = 200
        const val GAP_TOLERANCE_MS = 60
        const val RESUME_MS = 60

        /** About -40 dBFS: quieter than this is never speech. */
        const val MIN_SPEECH_RMS = 300.0

        /** About -27 dBFS: louder than this is speech whatever the floor. */
        const val ALWAYS_SPEECH_RMS = 1_500.0

        /** Speech is this many times the floor's RMS (about 9.5 dB). */
        const val SPEECH_OVER_FLOOR = 3.0

        /** How fast the floor drifts up per unvoiced frame. */
        const val FLOOR_RISE = 0.05
    }
}
