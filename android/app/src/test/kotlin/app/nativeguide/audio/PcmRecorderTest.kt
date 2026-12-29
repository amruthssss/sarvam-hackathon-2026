package app.nativeguide.audio

import app.nativeguide.core.audio.EndOfSpeech
import app.nativeguide.core.audio.EndOfSpeechDetector
import app.nativeguide.core.audio.WavEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * The test thread plays the main thread: it calls the recorder and drains [FakeMainPoster] by hand.
 * The reader is a real thread. These JVM tests check the coordination logic only; they don't
 * replace device tests DT1 and DT10.
 */
@Timeout(value = 5, unit = TimeUnit.SECONDS)
class PcmRecorderTest {
    private val main = FakeMainPoster()
    private val readers = FakeReaders()
    private val devices = ArrayDeque<FakeCaptureDevice>()
    private val hungReads = mutableListOf<HungRead>()
    private var opened = 0
    private var permission = true

    private var capReached = 0
    private var blocked = 0
    private var failed = 0
    private val stopped = mutableListOf<ByteArray?>()

    private fun recorder(chunkBytes: Int = 4_096, endOfSpeech: ((Int) -> EndOfSpeechDetector)? = null) = PcmRecorder(
        supported = { true },
        permission = { permission },
        openDevice = { opened++; devices.removeFirstOrNull() },
        newReader = readers,
        main = main,
        chunkBytes = chunkBytes,
        endOfSpeech = endOfSpeech,
    )

    private fun PcmRecorder.begin(): StartResult =
        start(onCapReached = { capReached++ }, onBlocked = { blocked++ }, onFailed = { failed++ })

    private fun device(onRead: FakeCaptureDevice.(ByteArray) -> Int = { 0 }) =
        FakeCaptureDevice(onRead).also { devices.addLast(it) }

    /** Delivers [chunks] full reads of audio, then empty reads; [drained] opens at the first empty read. */
    private fun streamingDevice(chunks: Int, drained: CountDownLatch = CountDownLatch(1)): FakeCaptureDevice {
        var reads = 0
        return device { into ->
            if (++reads <= chunks) deliver(into) else { drained.countDown(); 0 }
        }
    }

    /** The first read hangs until the test opens [hung]; after it, [then] decides each read. */
    private fun hungDevice(hung: HungRead, then: FakeCaptureDevice.(ByteArray) -> Int = { 0 }): FakeCaptureDevice {
        hungReads += hung
        var first = true
        return device { into ->
            if (first) {
                first = false
                hung.hang()
            }
            then(into)
        }
    }

    private fun await(latch: CountDownLatch) = assertTrue(latch.await(2, TimeUnit.SECONDS))

    /** Waits for every reader to finish, then runs everything it posted. Returns how many posts ran. */
    private fun finishReaders(): Int {
        readers.joinAll()
        return main.runPending()
    }

    private fun assertCleanedUpOnceOnTheReader(device: FakeCaptureDevice) {
        assertTrue(device.cleanedUpOnceInOrder(), device.lifecycle().toString())
        for (name in listOf("stop", "unregister", "release")) {
            assertTrue(device.threadsOf(name).single().name.startsWith("reader-"), name)
        }
    }

    @AfterEach
    fun tearDown() {
        hungReads.forEach { it.release.countDown() }
        assertNull(readers.uncaught.get())
    }

    @Test
    fun stopDuringRecordingDeliversTheWav() {
        val drained = CountDownLatch(1)
        val device = streamingDevice(chunks = 3, drained = drained)
        val recorder = recorder()
        assertEquals(StartResult.RECORDING, recorder.begin())
        await(drained)
        recorder.stop { stopped += it }
        assertTrue(stopped.isEmpty(), "onStopped never runs inside stop")
        finishReaders()
        assertEquals(1, stopped.size)
        val pcm = device.deliveredBytes()
        assertEquals(3 * 4_096, pcm.size)
        assertArrayEquals(WavEncoder.wrap(pcm), stopped.single())
        assertCleanedUpOnceOnTheReader(device)
        assertEquals(0, main.delayedCount, "the timer was cancelled")
    }

    @Test
    fun stopNeverBlocksTheCaller() {
        val hung = HungRead()
        hungDevice(hung)
        val recorder = recorder()
        recorder.begin()
        await(hung.entered)
        recorder.stop { stopped += it }
        assertEquals(1L, hung.release.count, "stop returned while the read was still hung")
        hung.release.countDown()
        finishReaders()
    }

    @Test
    fun discardDuringRecordingDeliversNothing() {
        val drained = CountDownLatch(1)
        val device = streamingDevice(chunks = 2, drained = drained)
        val recorder = recorder()
        recorder.begin()
        await(drained)
        recorder.discard()
        finishReaders()
        main.advance(1_000)
        assertTrue(stopped.isEmpty())
        assertEquals(listOf(0, 0, 0), listOf(capReached, blocked, failed))
        assertCleanedUpOnceOnTheReader(device)
    }

    @Test
    fun repeatedStopIsIdempotent() {
        val drained = CountDownLatch(1)
        val device = streamingDevice(chunks = 1, drained = drained)
        val recorder = recorder()
        recorder.begin()
        await(drained)
        val second = mutableListOf<ByteArray?>()
        recorder.stop { stopped += it }
        recorder.stop { second += it }
        finishReaders()
        main.advance(1_000)
        assertEquals(1, stopped.size)
        assertNotNull(stopped.single())
        assertTrue(second.isEmpty())
        assertCleanedUpOnceOnTheReader(device)
    }

    @Test
    fun stopThenDiscardCleansUpOnceAndDeliversNothing() {
        val drained = CountDownLatch(1)
        val device = streamingDevice(chunks = 2, drained = drained)
        val recorder = recorder()
        recorder.begin()
        await(drained)
        recorder.stop { stopped += it }
        recorder.discard()
        assertEquals(0, main.delayedCount, "discard cancelled the stop timer")
        finishReaders()
        main.advance(1_000)
        assertTrue(stopped.isEmpty())
        assertCleanedUpOnceOnTheReader(device)
    }

    @Test
    fun stopThenImmediateRestartIsBusyUntilTheReaderExits() {
        streamingDevice(chunks = 1)
        val recorder = recorder()
        recorder.begin()
        recorder.stop { stopped += it }
        assertEquals(StartResult.BUSY, recorder.begin())
        assertEquals(1, opened, "BUSY opens no device")
        finishReaders()
        assertEquals(1, stopped.size)
        val next = device()
        assertEquals(StartResult.RECORDING, recorder.begin())
        recorder.discard()
        finishReaders()
        assertCleanedUpOnceOnTheReader(next)
    }

    @Test
    fun hungReadTimesOutWithoutAudioAndNeverReleasesConcurrently() {
        val hung = HungRead()
        val device = hungDevice(hung) { into -> deliver(into) }
        val recorder = recorder()
        recorder.begin()
        await(hung.entered)
        recorder.stop { stopped += it }
        main.advance(499)
        assertTrue(stopped.isEmpty())
        main.advance(1)
        assertEquals(listOf<ByteArray?>(null), stopped)
        assertEquals(0, device.count("release"), "never released while the read is in progress")
        assertEquals(StartResult.BUSY, recorder.begin())

        hung.release.countDown()
        finishReaders()
        assertFalse(device.releasedDuringRead.get())
        assertCleanedUpOnceOnTheReader(device)
        assertEquals(listOf<ByteArray?>(null), stopped, "onStopped is not called again")

        val next = device()
        assertEquals(StartResult.RECORDING, recorder.begin())
        recorder.discard()
        finishReaders()
        assertCleanedUpOnceOnTheReader(next)
    }

    @Test
    fun readerFailureDuringShutdownPostsNothing() {
        val hung = HungRead()
        val device = hungDevice(hung) { -6 }
        val recorder = recorder()
        recorder.begin()
        await(hung.entered)
        recorder.discard()
        hung.release.countDown()
        finishReaders()
        assertEquals(0, failed)
        assertTrue(stopped.isEmpty())
        assertCleanedUpOnceOnTheReader(device)
    }

    @Test
    fun unexpectedReaderExceptionStillCleansUpAndEndsBusy() {
        val device = device { throw RuntimeException("boom") }
        val recorder = recorder()
        recorder.begin()
        finishReaders()
        assertEquals(1, failed)
        assertCleanedUpOnceOnTheReader(device)
        val next = device()
        assertEquals(StartResult.RECORDING, recorder.begin())
        recorder.discard()
        finishReaders()
        assertCleanedUpOnceOnTheReader(next)
    }

    @Test
    fun callbackAfterStopIsIgnored() {
        val drained = CountDownLatch(1)
        val device = streamingDevice(chunks = 1, drained = drained)
        val recorder = recorder()
        recorder.begin()
        await(drained)
        recorder.stop { stopped += it }
        device.silencedValue = true
        device.callback!!.invoke()
        assertEquals(1, finishReaders(), "only the exit message was posted")
        assertEquals(0, blocked)
        assertEquals(1, stopped.size)
        assertNotNull(stopped.single())
        assertCleanedUpOnceOnTheReader(device)
    }

    @Test
    fun serviceShutdownDuringRecordingReturnsAtOnce() {
        val hung = HungRead()
        val device = hungDevice(hung)
        val recorder = recorder()
        recorder.begin()
        await(hung.entered)
        recorder.discard()
        assertEquals(1L, hung.release.count, "discard returned while the read was still hung")
        assertEquals(0, main.runPending())
        assertEquals(StartResult.BUSY, recorder.begin())
        hung.release.countDown()
        finishReaders()
        assertTrue(stopped.isEmpty())
        assertEquals(listOf(0, 0, 0), listOf(capReached, blocked, failed))
        assertCleanedUpOnceOnTheReader(device)
        val next = device()
        assertEquals(StartResult.RECORDING, recorder.begin())
        recorder.discard()
        finishReaders()
    }

    @Test
    fun eventsFromAnOldGenerationAreDropped() {
        // Every full read is due a poll (chunk = 16,000 bytes), so the hung read's turn checks the signal.
        val hung = HungRead()
        val device = hungDevice(hung) { into -> deliver(into) }
        val recorder = recorder(chunkBytes = 16_000)
        recorder.begin()
        await(hung.entered)
        recorder.stop { stopped += it }
        device.silencedValue = true
        hung.release.countDown()
        assertEquals(2, finishReaders(), "the reader posted onBlocked and its exit message")
        assertEquals(0, blocked, "the stopped recording's onBlocked never ran")
        assertEquals(listOf<ByteArray?>(null), stopped, "silenced audio is never delivered")
        assertCleanedUpOnceOnTheReader(device)
    }

    @Test
    fun lateExitAfterTheTimeoutDeliversNothingTwice() {
        val hung = HungRead()
        hungDevice(hung) { into -> deliver(into) }
        val recorder = recorder()
        recorder.begin()
        await(hung.entered)
        recorder.stop { stopped += it }
        main.advance(PcmRecorder.STOP_TIMEOUT_MS)
        main.advance(1)
        hung.release.countDown()
        finishReaders()
        assertEquals(listOf<ByteArray?>(null), stopped)
    }

    @Test
    fun exitBeforeTheTimerDeliversOnceAndCancelsTheTimer() {
        val drained = CountDownLatch(1)
        streamingDevice(chunks = 2, drained = drained)
        val recorder = recorder()
        recorder.begin()
        await(drained)
        recorder.stop { stopped += it }
        assertEquals(1, main.delayedCount)
        finishReaders()
        assertEquals(1, stopped.size)
        assertNotNull(stopped.single())
        assertEquals(0, main.delayedCount)
        main.advance(PcmRecorder.STOP_TIMEOUT_MS)
        assertEquals(1, stopped.size)
    }

    @Test
    fun readerEndedByTheCapThenStopDeliversTheWavOnce() {
        val device = device { into -> deliver(into) }
        val recorder = recorder(chunkBytes = 96_000)
        recorder.begin()
        finishReaders()
        assertEquals(1, capReached)
        recorder.stop { stopped += it }
        assertEquals(0, main.delayedCount, "no timer is armed")
        assertTrue(stopped.isEmpty(), "posted, not called inside stop")
        assertEquals(1, main.runPending())
        val pcm = device.deliveredBytes().copyOf(WavEncoder.MAX_PCM_BYTES)
        assertArrayEquals(WavEncoder.wrap(pcm), stopped.single())
        main.advance(1_000)
        assertEquals(0, main.runPending())
        assertEquals(1, stopped.size)
        assertCleanedUpOnceOnTheReader(device)
    }

    @Test
    fun discardAfterTheReaderEndedByItselfDeliversNothing() {
        device { into -> deliver(into) }
        val recorder = recorder(chunkBytes = 96_000)
        recorder.begin()
        finishReaders()
        assertEquals(1, capReached)
        recorder.discard()
        recorder.stop { stopped += it }
        main.advance(1_000)
        main.runPending()
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun noPermissionIsReportedWithoutOpeningADevice() {
        permission = false
        device()
        assertEquals(StartResult.NO_PERMISSION, recorder().begin())
        assertEquals(0, opened)
        assertTrue(readers.threads.isEmpty())
    }

    // ---- Feature A: listening ends by itself -------------------------------------------------------

    /** Zero-filled reads for [chunks] turns, then empty ones; [drained] opens at the first empty read. */
    private fun silentDevice(chunks: Int, drained: CountDownLatch): FakeCaptureDevice {
        var reads = 0
        return device { into ->
            if (++reads <= chunks) {
                into.fill(0)
                into.size
            } else {
                drained.countDown()
                0
            }
        }
    }

    /** The detector is made at the device's own rate, and its verdict reaches the main thread once. */
    @Test
    fun theEndOfSpeechReachesTheMainThreadOnce() {
        val drained = CountDownLatch(1)
        silentDevice(chunks = 80, drained = drained) // 10 s of silence
        val rates = mutableListOf<Int>()
        val heard = mutableListOf<Pair<EndOfSpeech, Thread>>()
        val recorder = recorder(endOfSpeech = { rate -> rates += rate; EndOfSpeechDetector(rate) })
        val result = recorder.start(
            onCapReached = { capReached++ },
            onBlocked = { blocked++ },
            onFailed = { failed++ },
            onEndOfSpeech = { heard += it to Thread.currentThread() },
        )
        assertEquals(StartResult.RECORDING, result)
        await(drained)
        main.runPending()
        assertEquals(listOf(WavEncoder.SAMPLE_RATE), rates)
        assertEquals(listOf(EndOfSpeech.NO_SPEECH to Thread.currentThread()), heard)
        recorder.discard()
        finishReaders()
        assertEquals(0, capReached + blocked + failed)
    }

    /** An event from a recording that was discarded before it was posted is dropped. */
    @Test
    fun anEndOfSpeechFromADiscardedRecordingIsDropped() {
        val drained = CountDownLatch(1)
        silentDevice(chunks = 80, drained = drained)
        val heard = mutableListOf<EndOfSpeech>()
        val recorder = recorder(endOfSpeech = { EndOfSpeechDetector(it) })
        recorder.start(onCapReached = {}, onBlocked = {}, onFailed = {}, onEndOfSpeech = { heard += it })
        await(drained)
        recorder.discard()
        finishReaders()
        assertTrue(heard.isEmpty())
    }
}
