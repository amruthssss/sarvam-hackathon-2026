package app.nativeguide.audio

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Audio content never decides blocking; only the system's silencing signal does. */
class CaptureLoopTest {
    private val chunk = 4_096
    private val poll = 16_000

    private fun loop(source: FakePcmSource, buffer: PcmBuffer = PcmBuffer()) =
        CaptureLoop(source, buffer, chunkBytes = chunk, pollEveryBytes = poll)

    /** Steps until the script is used up (or a terminal event), returning every event. */
    private fun runScript(loop: CaptureLoop, source: FakePcmSource): List<LoopEvent> {
        val events = mutableListOf(loop.checkAtStart())
        while (source.queue.isNotEmpty()) {
            val event = loop.step()
            events += event
            if (event != LoopEvent.CONTINUE && event != LoopEvent.NO_DATA) break
        }
        return events
    }

    @Test
    fun delayedSpeechIsNotTreatedAsBlocked() {
        val input = zeros(BYTES_PER_SECOND) + samples(BYTES_PER_SECOND, amplitude = 8_000)
        val source = FakePcmSource(input.chunked(chunk))
        val buffer = PcmBuffer()
        val events = runScript(loop(source, buffer), source)
        assertFalse(LoopEvent.SILENCED in events)
        assertArrayEquals(input, buffer.toByteArray())
    }

    @Test
    fun quietInputIsNotTreatedAsBlocked() {
        val input = samples(3 * BYTES_PER_SECOND, amplitude = 3)
        val source = FakePcmSource(input.chunked(chunk))
        val events = runScript(loop(source), source)
        assertFalse(LoopEvent.SILENCED in events)
        assertTrue(events.drop(1).all { it == LoopEvent.CONTINUE })
    }

    @Test
    fun initialZerosThenSpeechKeepsEverything() {
        val input = zeros(10_000) + samples(20_000, amplitude = 12_000)
        // Uneven chunks, as non-blocking reads return whatever is ready.
        val chunks = listOf(1_000, 4_096, 3, 2_901, 4_096, 4_096, 4_096, 4_096, 4_096, 1_520)
        var offset = 0
        val items = chunks.map { size -> input.copyOfRange(offset, offset + size).also { offset += size } }
        assertEquals(input.size, offset)
        val source = FakePcmSource(items)
        val buffer = PcmBuffer()
        runScript(loop(source, buffer), source)
        assertArrayEquals(input, buffer.toByteArray())
    }

    @Test
    fun allZeroAudioWithNoSilencingSignalNeverBlocks() {
        val source = FakePcmSource(zeros(3 * BYTES_PER_SECOND).chunked(chunk), silencedAt = { null })
        val events = runScript(loop(source), source)
        assertEquals(LoopEvent.CONTINUE, events.first())
        assertFalse(LoopEvent.SILENCED in events)
        assertTrue(source.polls.size > 1, "the signal was consulted, and null was not treated as silenced")
    }

    @Test
    fun systemSilencedAtStartIsBlocked() {
        val source = FakePcmSource(samples(8_192, amplitude = 8_000).chunked(chunk), silencedAt = { true })
        assertEquals(LoopEvent.SILENCED, loop(source).checkAtStart())
        assertEquals(0L, source.bytesDelivered, "decided before the first chunk")
    }

    @Test
    fun systemSilencedMidRecordingIsBlocked() {
        val change = BYTES_PER_SECOND.toLong()
        val source = FakePcmSource(
            samples(3 * BYTES_PER_SECOND, amplitude = 8_000).chunked(chunk),
            silencedAt = { delivered -> delivered >= change },
        )
        val events = runScript(loop(source), source)
        assertEquals(LoopEvent.SILENCED, events.last())
        assertEquals(1, events.count { it == LoopEvent.SILENCED })
        // The first poll after the change reported it, within 16,000 bytes.
        val firstTrue = source.pollResults.indexOf(true)
        assertEquals(source.polls.size - 1, firstTrue)
        assertTrue(source.polls[firstTrue] - change in 0..poll.toLong())
    }

    @Test
    fun silencingIsPolledEveryHalfSecond() {
        val total = 3 * BYTES_PER_SECOND
        val source = FakePcmSource(samples(total, amplitude = 8_000).chunked(chunk))
        runScript(loop(source), source)
        assertEquals(0L, source.polls.first(), "consulted at start")
        val points = source.polls + total.toLong()
        for (i in 1 until points.size) {
            assertTrue(points[i] - points[i - 1] <= poll, "gap ${points[i] - points[i - 1]} at poll $i")
        }
    }

    @Test
    fun negativeReadIsSourceError() {
        val source = FakePcmSource(listOf(-3))
        val buffer = PcmBuffer()
        val loop = loop(source, buffer)
        loop.checkAtStart()
        assertEquals(LoopEvent.SOURCE_ERROR, loop.step())
    }

    @Test
    fun zeroByteReadIsNoData() {
        val source = FakePcmSource(listOf(0))
        val buffer = PcmBuffer()
        val loop = loop(source, buffer)
        loop.checkAtStart()
        assertEquals(LoopEvent.NO_DATA, loop.step())
        assertEquals(0, buffer.toByteArray().size)
    }

    @Test
    fun capIsReported() {
        val chunkData = ByteArray(chunk) { 5 }
        val source = FakePcmSource(List(300) { chunkData })
        val buffer = PcmBuffer()
        val loop = loop(source, buffer)
        loop.checkAtStart()
        val events = mutableListOf<LoopEvent>()
        do {
            events += loop.step()
        } while (events.last() == LoopEvent.CONTINUE)
        assertEquals(LoopEvent.CAP_REACHED, events.last())
        assertEquals(960_000, buffer.toByteArray().size)
        assertTrue(buffer.isFull)
        // 234 full chunks hold 958,464 bytes; the 235th fills the buffer.
        assertEquals(235, events.size)
    }

    @Test
    fun nonZeroSeenIsDiagnosticOnly() {
        val silencedScript: (Long) -> Boolean? = { delivered -> if (delivered >= 40_000) true else false }
        val zeroSource = FakePcmSource(zeros(2 * BYTES_PER_SECOND).chunked(chunk), silencedScript)
        val loudSource = FakePcmSource(samples(2 * BYTES_PER_SECOND, amplitude = 8_000).chunked(chunk), silencedScript)
        val zeroLoop = loop(zeroSource)
        val loudLoop = loop(loudSource)
        val zeroEvents = runScript(zeroLoop, zeroSource)
        val loudEvents = runScript(loudLoop, loudSource)
        assertEquals(loudEvents, zeroEvents)
        assertFalse(zeroLoop.nonZeroSeen)
        assertTrue(loudLoop.nonZeroSeen)
    }

    @Test
    fun configChangedChecksTheSignalImmediately() {
        val source = FakePcmSource(samples(BYTES_PER_SECOND, amplitude = 8_000).chunked(chunk))
        val loop = loop(source)
        loop.checkAtStart()
        while (source.polls.size < 2) assertEquals(LoopEvent.CONTINUE, loop.step())
        val lastPoll = source.polls.last()
        source.queue.clear()
        source.queue.add(ByteArray(100) { 9 })
        source.silencedAt = { delivered -> delivered >= lastPoll + 100 }
        assertEquals(LoopEvent.CONTINUE, loop.step(), "no poll is due 100 bytes after a poll")
        assertEquals(2, source.polls.size)
        assertEquals(LoopEvent.SILENCED, loop.configChanged())
    }
}
