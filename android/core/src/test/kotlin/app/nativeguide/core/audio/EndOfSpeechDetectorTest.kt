package app.nativeguide.core.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Feature A: listening ends by itself. Synthetic PCM16 mono only: these pin the detector's logic,
 * not how a real microphone sounds on a phone.
 */
class EndOfSpeechDetectorTest {
    private val rate = 16_000

    private fun samplesFor(ms: Int, sampleRate: Int = rate) = sampleRate * ms / 1_000

    private fun ShortArray.bytes(): ByteArray {
        val out = ByteArray(size * 2)
        for (i in indices) {
            out[2 * i] = (this[i].toInt() and 0xFF).toByte()
            out[2 * i + 1] = ((this[i].toInt() shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun silence(ms: Int, sampleRate: Int = rate) = ShortArray(samplesFor(ms, sampleRate)).bytes()

    /** Uniform noise within +/-[amplitude]. */
    private fun noise(ms: Int, amplitude: Int, seed: Int = 7, sampleRate: Int = rate): ByteArray {
        val random = Random(seed)
        return ShortArray(samplesFor(ms, sampleRate)) { random.nextInt(-amplitude, amplitude + 1).toShort() }.bytes()
    }

    /** A voiced sound: a 220 Hz tone of [amplitude] over a little noise. */
    private fun speech(ms: Int, amplitude: Int = 4_000, sampleRate: Int = rate): ByteArray {
        val random = Random(ms)
        return ShortArray(samplesFor(ms, sampleRate)) { i ->
            val tone = amplitude * sin(2 * PI * 220 * i / sampleRate)
            (tone + random.nextInt(-80, 81)).roundToInt().coerceIn(-32_768, 32_767).toShort()
        }.bytes()
    }

    /** Word-like speech: [words] bursts of [wordMs], [gapMs] of quiet between them. */
    private fun words(words: Int, wordMs: Int = 300, gapMs: Int = 150): ByteArray {
        var out = ByteArray(0)
        repeat(words) { i ->
            out += speech(wordMs)
            if (i < words - 1) out += noise(gapMs, amplitude = 60, seed = i)
        }
        return out
    }

    private class Heard(val verdict: EndOfSpeech, val atMs: Double)

    /** Feeds [pcm] in [chunk]-byte pieces; every verdict with the audio time it came at. */
    private fun run(pcm: ByteArray, chunk: Int = 320, sampleRate: Int = rate, detector: EndOfSpeechDetector = EndOfSpeechDetector(sampleRate)): List<Heard> {
        val heard = mutableListOf<Heard>()
        var offset = 0
        while (offset < pcm.size) {
            val length = minOf(chunk, pcm.size - offset)
            val verdict = detector.feed(pcm, offset, length)
            offset += length
            if (verdict != null) {
                // The verdict comes inside the chunk, at the end of a frame; no more audio was taken in.
                assertTrue(detector.listenedMs <= offset / 2 * 1_000L / sampleRate + 1)
                heard += Heard(verdict, detector.listenedMs.toDouble())
            }
        }
        return heard
    }

    private fun assertNear(expectedMs: Double, actualMs: Double, toleranceMs: Double = 45.0) =
        assertTrue(abs(expectedMs - actualMs) <= toleranceMs, "expected about $expectedMs ms, got $actualMs ms")

    @Test
    fun theTimesAreTheOnesTheOwnerSet() {
        assertEquals(1_500L, EndOfSpeechDetector.END_SILENCE_MS)
        assertEquals(8_000L, EndOfSpeechDetector.NO_SPEECH_MS)
        assertEquals(20_000L, EndOfSpeechDetector.MAX_LISTEN_MS)
    }

    @Test
    fun pureSilenceEndsAsNoSpeechAfterEightSeconds() {
        val heard = run(silence(12_000))
        assertEquals(1, heard.size)
        assertEquals(EndOfSpeech.NO_SPEECH, heard.single().verdict)
        assertNear(8_000.0, heard.single().atMs)
    }

    @Test
    fun lowNoiseIsNotSpeech() {
        val heard = run(noise(12_000, amplitude = 200))
        assertEquals(EndOfSpeech.NO_SPEECH, heard.single().verdict)
        assertNear(8_000.0, heard.single().atMs)
    }

    @Test
    fun speechThenSilenceEndsOneAndAHalfSecondsAfterTheLastWord() {
        val before = noise(600, amplitude = 60)
        val said = words(5) // 5 x 300 ms words with 150 ms gaps: 2,100 ms
        val pcm = before + said + noise(4_000, amplitude = 60, seed = 3)
        val heard = run(pcm)
        assertEquals(1, heard.size)
        assertEquals(EndOfSpeech.SPEECH_ENDED, heard.single().verdict)
        assertNear(600.0 + 2_100 + 1_500, heard.single().atMs)
    }

    @Test
    fun pausesShorterThanTheEndSilenceDoNotEndListening() {
        val pcm = silence(500) + speech(600) + silence(1_200) + speech(600) + silence(3_000)
        val heard = run(pcm)
        assertEquals(EndOfSpeech.SPEECH_ENDED, heard.single().verdict)
        assertNear(500.0 + 600 + 1_200 + 600 + 1_500, heard.single().atMs)
    }

    @Test
    fun speechThatNeverStopsEndsAtTheTwentySecondCap() {
        val heard = run(speech(25_000))
        assertEquals(EndOfSpeech.LISTEN_LIMIT, heard.single().verdict)
        assertNear(20_000.0, heard.single().atMs)
    }

    @Test
    fun aClickIsNotSpeech() {
        val click = speech(20, amplitude = 25_000)
        val blip = speech(100, amplitude = 8_000) // shorter than the 200 ms speech needs
        val pcm = silence(1_000) + click + silence(1_000) + blip + silence(9_000)
        val heard = run(pcm)
        assertEquals(EndOfSpeech.NO_SPEECH, heard.single().verdict)
        assertNear(8_000.0, heard.single().atMs)
    }

    @Test
    fun aClickInTheEndSilenceDoesNotRestartIt() {
        val pcm = silence(400) + speech(800) + silence(700) + speech(20, amplitude = 25_000) + silence(3_000)
        val heard = run(pcm)
        assertEquals(EndOfSpeech.SPEECH_ENDED, heard.single().verdict)
        assertNear(400.0 + 800 + 1_500, heard.single().atMs)
    }

    /** Someone already talking when the microphone opens is still heard, though the floor is set from their voice. */
    @Test
    fun speechFromTheFirstSampleIsHeard() {
        val heard = run(speech(1_500) + silence(3_000))
        assertEquals(EndOfSpeech.SPEECH_ENDED, heard.single().verdict)
        assertNear(1_500.0 + 1_500, heard.single().atMs)
    }

    @Test
    fun speechOverSteadyNoiseIsHeard() {
        val pcm = noise(800, amplitude = 400) + words(4, gapMs = 100) + noise(3_000, amplitude = 400, seed = 9)
        val heard = run(pcm)
        assertEquals(EndOfSpeech.SPEECH_ENDED, heard.single().verdict)
        assertNear(800.0 + 4 * 300 + 3 * 100 + 1_500, heard.single().atMs)
    }

    @Test
    fun aVerdictComesOnceAndNeverAgain() {
        val detector = EndOfSpeechDetector(rate)
        val first = run(silence(9_000), detector = detector)
        assertEquals(1, first.size)
        assertTrue(run(silence(30_000) + speech(2_000), detector = detector).isEmpty())
        assertNull(detector.feed(speech(1_000), 0, 32_000))
    }

    @Test
    fun chunkSizesDoNotChangeTheVerdict() {
        val pcm = silence(300) + words(3) + silence(2_000)
        val expected = run(pcm, chunk = 320).single()
        for (chunk in listOf(1, 3, 333, 1_001, 4_096)) {
            val heard = run(pcm, chunk = chunk).single()
            assertEquals(expected.verdict, heard.verdict, "chunk $chunk")
            assertNear(expected.atMs, heard.atMs, toleranceMs = 25.0)
        }
    }

    @Test
    fun timingFollowsTheRecordersSampleRate() {
        val fast = 48_000
        val heard = run(silence(10_000, sampleRate = fast), chunk = 960, sampleRate = fast)
        assertEquals(EndOfSpeech.NO_SPEECH, heard.single().verdict)
        assertNear(8_000.0, heard.single().atMs)
    }
}
