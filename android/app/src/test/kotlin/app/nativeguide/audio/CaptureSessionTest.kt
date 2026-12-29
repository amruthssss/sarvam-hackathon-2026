package app.nativeguide.audio

import app.nativeguide.core.audio.EndOfSpeechDetector
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.RepeatedTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * The single-thread tests pin the order of the session's steps. The cross-thread tests use real
 * threads and latches to force each interleaving of the flag protocol on the JVM. They don't prove
 * how AudioRecord or its callback behave on a device (DT1-DT10).
 */
@Timeout(value = 5, unit = TimeUnit.SECONDS)
class CaptureSessionTest {
    private fun session(device: FakeCaptureDevice, chunkBytes: Int = 4_096) =
        CaptureSession(device, CaptureLoop(device, PcmBuffer(), chunkBytes))

    private fun dataDevice() = FakeCaptureDevice { into -> deliver(into) }

    private fun thread(name: String, body: () -> Unit): Thread =
        Thread(body, name).apply { isDaemon = true }

    // ---- Single-thread order --------------------------------------------------------------

    @Test
    fun registersTheCallbackBeforeStartingCapture() {
        val device = FakeCaptureDevice()
        assertEquals(StartResult.RECORDING, session(device).start())
        assertEquals(listOf("register", "startRecording"), device.lifecycle())
    }

    @Test
    fun silencedBeforeTheFirstChunkIsBlockedAndCleanedUp() {
        val device = FakeCaptureDevice().apply { silencedValue = true }
        val session = session(device)
        assertEquals(StartResult.BLOCKED, session.start())
        assertEquals(listOf("register", "startRecording", "stop", "unregister", "release"), device.lifecycle())
        assertEquals(0, device.readCount.get())
        assertTrue(session.ended)
    }

    @Test
    fun startFailureCleansUpOnce() {
        val device = FakeCaptureDevice().apply { startResult = false }
        val session = session(device)
        assertEquals(StartResult.BLOCKED, session.start())
        assertEquals(1, device.count("unregister"))
        assertEquals(1, device.count("release"))
        assertTrue(device.cleanedUpOnceInOrder())
        session.cleanUpOnce()
        assertEquals(1, device.count("release"))
    }

    @Test
    fun callbackSilencingAfterRecordingBeginsEndsTheRecording() {
        val device = dataDevice()
        val session = session(device)
        assertEquals(StartResult.RECORDING, session.start())
        assertEquals(LoopEvent.CONTINUE, session.pump())
        assertEquals(LoopEvent.CONTINUE, session.pump())
        device.silencedValue = true
        session.onConfigChanged()
        val events = mutableListOf<LoopEvent>()
        session.runReader(onEvent = { events += it }, sleep = {})
        assertEquals(listOf(LoopEvent.SILENCED), events)
        assertEquals(0, session.pcm().size, "silenced audio is discarded")
        assertTrue(device.cleanedUpOnceInOrder())
        assertTrue(session.callbackSeen)
    }

    @Test
    fun callbackWithoutSilencingContinues() {
        val device = dataDevice()
        val session = session(device)
        session.start()
        assertEquals(LoopEvent.CONTINUE, session.pump())
        session.onConfigChanged()
        val readsBefore = device.readCount.get()
        assertEquals(LoopEvent.CONTINUE, session.pump())
        assertEquals(readsBefore, device.readCount.get(), "that turn re-checked the signal instead of reading")
        assertEquals(4_096, session.pcm().size, "the audio is kept")
        assertEquals(0, device.count("release"))
    }

    @Test
    fun unsilencingAfterSilencingHasNoEffect() {
        val device = dataDevice()
        val session = session(device)
        session.start()
        device.silencedValue = true
        session.onConfigChanged()
        val events = mutableListOf<LoopEvent>()
        session.runReader(onEvent = { events += it }, sleep = {})
        assertEquals(listOf(LoopEvent.SILENCED), events)

        device.silencedValue = false
        session.onConfigChanged()
        assertEquals(listOf(LoopEvent.SILENCED), events, "no second event")
        assertTrue(device.cleanedUpOnceInOrder(), "no second clean-up")
        assertTrue(session.ended)
    }

    @Test
    fun nullActiveConfigurationIsNotSilenced() {
        val device = dataDevice().apply { silencedValue = null }
        val session = session(device)
        assertEquals(StartResult.RECORDING, session.start())
        session.onConfigChanged()
        assertEquals(LoopEvent.CONTINUE, session.pump())
    }

    @Test
    fun pollCatchesSilencingWithoutACallback() {
        val change = 32_000
        var detectedAt = -1
        lateinit var device: FakeCaptureDevice
        device = FakeCaptureDevice { into -> deliver(into) }
        device.silencedHook = {
            val now = device.deliveredCount
            (now >= change).also { if (it && detectedAt < 0) detectedAt = now }
        }
        val session = session(device)
        session.start()
        val events = mutableListOf<LoopEvent>()
        session.runReader(onEvent = { events += it }, sleep = {})
        assertEquals(listOf(LoopEvent.SILENCED), events)
        assertFalse(session.callbackSeen)
        assertTrue(detectedAt - change in 0..16_000, "detected $detectedAt")
    }

    @Test
    fun callbackAfterStopIsIgnored() {
        val device = dataDevice()
        val session = session(device)
        session.start()
        session.requestStop()
        device.silencedValue = true
        session.onConfigChanged()
        assertFalse(session.callbackSeen)
        val events = mutableListOf<LoopEvent>()
        session.runReader(onEvent = { events += it }, sleep = {})
        assertTrue(events.isEmpty())
        assertEquals(0, device.readCount.get())
        assertTrue(device.cleanedUpOnceInOrder())
    }

    @Test
    fun cleanupRunsOnTheReaderThreadInOrder() {
        val device = dataDevice()
        val session = session(device)
        session.start()
        val reader = thread("reader") { session.runReader(onEvent = {}, sleep = {}) }
        // Stop arrives after a few chunks.
        val stopper = thread("main-like") {
            while (device.readCount.get() < 3) Thread.yield()
            session.requestStop()
        }
        reader.start()
        stopper.start()
        reader.join(1_000)
        stopper.join(1_000)
        assertFalse(reader.isAlive)
        assertTrue(device.cleanedUpOnceInOrder())
        for (name in listOf("stop", "unregister", "release")) {
            assertEquals(listOf(reader), device.threadsOf(name), name)
        }
    }

    @Test
    fun emptyReadsSleepInsteadOfSpinning() {
        var reads = 0
        val device = FakeCaptureDevice { if (++reads <= 3) 0 else -3 }
        val session = session(device)
        session.start()
        val sleeps = mutableListOf<Long>()
        val events = mutableListOf<LoopEvent>()
        session.runReader(onEvent = { events += it }, sleep = { sleeps += it })
        assertEquals(listOf(10L, 10L, 10L), sleeps)
        assertEquals(CaptureSession.IDLE_SLEEP_MS, 10L)
        assertEquals(listOf(LoopEvent.SOURCE_ERROR), events)
    }

    @Test
    fun negativeReadEndsTheSessionAsSourceError() {
        var reads = 0
        val device = FakeCaptureDevice { into -> if (++reads <= 2) deliver(into) else -6 }
        val session = session(device)
        session.start()
        val events = mutableListOf<LoopEvent>()
        session.runReader(onEvent = { events += it }, sleep = {})
        assertEquals(listOf(LoopEvent.SOURCE_ERROR), events)
        assertEquals(0, session.pcm().size, "the partial audio is cleared")
        assertTrue(device.cleanedUpOnceInOrder())
    }

    // ---- Cross-thread (JVM flag protocol only) --------------------------------------------

    @Test
    fun stopFromTheMainThreadIsSeenByARunningReader() {
        val reading = CountDownLatch(1)
        val device = FakeCaptureDevice { reading.countDown(); 0 }
        val session = session(device)
        session.start()
        val events = CopyOnWriteArrayList<LoopEvent>()
        val reader = thread("reader") { session.runReader(onEvent = { events += it }, sleep = { Thread.sleep(it) }) }
        reader.start()
        assertTrue(reading.await(1, TimeUnit.SECONDS))
        val main = thread("main") { session.requestStop() }
        main.start()
        main.join(1_000)
        reader.join(1_000)
        assertFalse(reader.isAlive, "the reader left within 1 s")
        assertTrue(events.isEmpty())
        assertTrue(device.cleanedUpOnceInOrder())
        assertEquals(listOf(reader), device.threadsOf("release"))
        assertEquals(listOf(reader), device.threadsOf("stop"))
    }

    @Test
    fun aCallbackFromAnotherThreadIsSeenByTheReader() {
        val reading = CountDownLatch(1)
        val device = FakeCaptureDevice { reading.countDown(); 0 }
        val session = session(device)
        session.start()
        val pollsAtStart = device.silencedThreads.size
        val events = CopyOnWriteArrayList<LoopEvent>()
        val reader = thread("reader") { session.runReader(onEvent = { events += it }, sleep = { Thread.sleep(it) }) }
        reader.start()
        assertTrue(reading.await(1, TimeUnit.SECONDS))
        val framework = thread("framework-callback") {
            device.silencedValue = true
            session.onConfigChanged()
        }
        framework.start()
        framework.join(1_000)
        reader.join(1_000)
        assertFalse(reader.isAlive)
        assertEquals(listOf(LoopEvent.SILENCED), events)
        val after = device.silencedThreads.drop(pollsAtStart)
        assertTrue(after.isNotEmpty())
        assertTrue(after.all { it === reader }, "silenced() is only ever called on the reader")
    }

    @Test
    fun aCallbackDuringTheReadersRecheckIsNotLost() {
        val device = FakeCaptureDevice { 0 }
        val session = session(device)
        session.start()
        val inside = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        var calls = 0
        device.silencedHook = {
            calls++
            if (calls == 1) {
                inside.countDown()
                proceed.await()
                false
            } else {
                device.silencedValue
            }
        }
        session.onConfigChanged()
        val events = CopyOnWriteArrayList<LoopEvent>()
        val reader = thread("reader") { session.runReader(onEvent = { events += it }, sleep = { Thread.sleep(it) }) }
        reader.start()
        assertTrue(inside.await(1, TimeUnit.SECONDS))
        // The reader has cleared the flag and is inside silenced(): a second callback arrives now.
        device.silencedValue = true
        session.onConfigChanged()
        proceed.countDown()
        reader.join(1_000)
        if (reader.isAlive) {
            session.requestStop()
            reader.join(1_000)
        }
        assertEquals(listOf(LoopEvent.SILENCED), events, "the second callback was re-checked")
    }

    @Test
    fun stopIsCheckedBeforeAPendingCallback() {
        val device = FakeCaptureDevice { into -> deliver(into) }
        val session = session(device)
        session.start()
        device.silencedValue = true
        val framework = thread("framework-callback") { session.onConfigChanged() }
        framework.start()
        framework.join(1_000)
        val main = thread("main") { session.requestStop() }
        main.start()
        main.join(1_000)
        val polls = device.silencedThreads.size
        assertNull(session.pump())
        assertEquals(polls, device.silencedThreads.size, "silenced() not called again")
        val events = mutableListOf<LoopEvent>()
        session.runReader(onEvent = { events += it }, sleep = {})
        assertTrue(events.isEmpty())
        assertEquals(0, device.readCount.get())
    }

    @RepeatedTest(200)
    fun stopAndCallbackRacingLeaveOneCleanUpAndAtMostOneEvent() {
        val reading = CountDownLatch(1)
        val device = FakeCaptureDevice { reading.countDown(); 0 }
        val session = session(device)
        session.start()
        val events = CopyOnWriteArrayList<LoopEvent>()
        val failure = AtomicReference<Throwable?>()
        val go = CountDownLatch(1)
        val reader = thread("reader") { session.runReader(onEvent = { events += it }, sleep = { Thread.yield() }) }
        val stopper = thread("main") { go.await(); session.requestStop() }
        val framework = thread("framework-callback") {
            go.await()
            device.silencedValue = true
            session.onConfigChanged()
        }
        for (t in listOf(reader, stopper, framework)) t.setUncaughtExceptionHandler { _, e -> failure.set(e) }
        reader.start()
        stopper.start()
        framework.start()
        assertTrue(reading.await(1, TimeUnit.SECONDS))
        go.countDown()
        stopper.join(1_000)
        framework.join(1_000)
        reader.join(1_000)
        assertFalse(reader.isAlive, "runReader returned")
        assertNull(failure.get())
        assertTrue(events.size <= 1, "events: $events")
        assertTrue(events.all { it == LoopEvent.SILENCED })
        assertTrue(device.cleanedUpOnceInOrder())
    }

    @RepeatedTest(200)
    fun cleanUpOnceFromTwoThreadsRunsEachStepOnce() {
        val device = FakeCaptureDevice()
        val session = session(device)
        session.start()
        val go = CountDownLatch(1)
        val a = thread("a") { go.await(); session.cleanUpOnce() }
        val b = thread("b") { go.await(); session.cleanUpOnce() }
        a.start()
        b.start()
        go.countDown()
        a.join(1_000)
        b.join(1_000)
        assertEquals(1, device.count("stop"))
        assertEquals(1, device.count("unregister"))
        assertEquals(1, device.count("release"))
        assertTrue(session.ended)
    }

    /** Feature A: an end-of-speech event is posted and the reader goes on until the main thread stops it. */
    @Test
    fun anEndOfSpeechEventDoesNotEndTheReader() {
        var session: CaptureSession? = null
        var reads = 0
        val device = FakeCaptureDevice { into ->
            if (++reads > 80) {
                session!!.requestStop()
                0
            } else {
                into.fill(0)
                into.size
            }
        }
        val running = CaptureSession(device, CaptureLoop(device, PcmBuffer(), 4_096, detector = EndOfSpeechDetector(16_000)))
        session = running
        assertEquals(StartResult.RECORDING, running.start())
        val events = mutableListOf<LoopEvent>()
        running.runReader(onEvent = { events += it }, sleep = {})
        assertEquals(listOf(LoopEvent.NO_SPEECH), events)
        assertEquals(80 * 4_096, running.pcm().size)
        assertTrue(device.cleanedUpOnceInOrder(), device.lifecycle().toString())
    }
}
