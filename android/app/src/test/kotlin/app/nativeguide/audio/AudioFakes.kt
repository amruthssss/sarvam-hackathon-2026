package app.nativeguide.audio

import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlin.math.sin

// Test doubles shared by the audio tests. They are JVM fakes: they check the coordination logic,
// not how a real AudioRecord behaves on a device (DT1-DT10).

/** 16 kHz mono PCM16: bytes per second. */
internal const val BYTES_PER_SECOND = 32_000

internal fun zeros(bytes: Int) = ByteArray(bytes)

/** PCM16 little-endian samples, each within +/-[amplitude]. */
internal fun samples(bytes: Int, amplitude: Int, period: Int = 37): ByteArray {
    val out = ByteArray(bytes)
    for (i in 0 until bytes / 2) {
        val s = (amplitude * sin(2 * Math.PI * i / period)).roundToInt()
        out[2 * i] = (s and 0xFF).toByte()
        out[2 * i + 1] = ((s shr 8) and 0xFF).toByte()
    }
    return out
}

internal fun ByteArray.chunked(size: Int): List<ByteArray> =
    (indices step size).map { copyOfRange(it, minOf(it + size, this.size)) }

/**
 * A scripted [PcmSource] for [CaptureLoop]: each queued item is a chunk (returned in full) or an
 * `Int` return code. An empty queue reads 0. [silencedAt] gets the bytes delivered so far.
 */
internal class FakePcmSource(
    items: List<Any> = emptyList(),
    var silencedAt: (Long) -> Boolean? = { false },
) : PcmSource {
    val queue = ArrayDeque(items)
    var bytesDelivered = 0L
        private set

    /** Bytes delivered when each `silenced()` call was made. */
    val polls = mutableListOf<Long>()
    val pollResults = mutableListOf<Boolean?>()

    override fun read(into: ByteArray): Int {
        val next = queue.removeFirstOrNull() ?: return 0
        return when (next) {
            is ByteArray -> {
                require(next.size <= into.size) { "chunk larger than the read buffer" }
                next.copyInto(into)
                bytesDelivered += next.size
                next.size
            }
            is Int -> next
            else -> error("unknown script item $next")
        }
    }

    override fun silenced(): Boolean? {
        polls += bytesDelivered
        return silencedAt(bytesDelivered).also { pollResults += it }
    }
}

/** Two latches that make one read hang until the test opens it, like a native read that doesn't return. */
internal class HungRead {
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)

    fun hang() {
        entered.countDown()
        release.await()
    }
}

/**
 * A [CaptureDevice] that records every lifecycle call with its thread. [onRead] scripts `read`;
 * [deliver] fills the buffer with recognisable bytes and logs them, so a test can compare the WAV.
 */
internal class FakeCaptureDevice(
    private val onRead: FakeCaptureDevice.(ByteArray) -> Int = { 0 },
) : CaptureDevice {
    data class Call(val name: String, val thread: Thread)

    val calls = CopyOnWriteArrayList<Call>()
    val silencedThreads = CopyOnWriteArrayList<Thread>()

    @Volatile var silencedValue: Boolean? = false

    /** When set, `silenced()` returns its result instead of [silencedValue]. */
    @Volatile var silencedHook: (() -> Boolean?)? = null

    @Volatile var startResult = true

    /** The callback passed to [registerConfigCallback]: the session's `onConfigChanged`. */
    @Volatile var callback: (() -> Unit)? = null

    val readCount = AtomicInteger()
    private val inRead = AtomicBoolean()
    val releasedDuringRead = AtomicBoolean()
    private val delivered = ByteArrayOutputStream()
    private var nextByte = 0

    override fun read(into: ByteArray): Int {
        readCount.incrementAndGet()
        inRead.set(true)
        try {
            return onRead(into)
        } finally {
            inRead.set(false)
        }
    }

    fun deliver(into: ByteArray, count: Int = into.size): Int {
        synchronized(delivered) {
            for (i in 0 until count) {
                into[i] = (nextByte % 251 + 1).toByte()
                nextByte++
            }
            delivered.write(into, 0, count)
        }
        return count
    }

    fun deliveredBytes(): ByteArray = synchronized(delivered) { delivered.toByteArray() }

    val deliveredCount: Int get() = synchronized(delivered) { delivered.size() }

    override fun silenced(): Boolean? {
        silencedThreads += Thread.currentThread()
        silencedHook?.let { return it() }
        return silencedValue
    }

    override fun registerConfigCallback(onChanged: () -> Unit) {
        calls += Call("register", Thread.currentThread())
        callback = onChanged
    }

    override fun unregisterConfigCallback() {
        calls += Call("unregister", Thread.currentThread())
    }

    override fun startRecording(): Boolean {
        calls += Call("startRecording", Thread.currentThread())
        return startResult
    }

    override fun stop() {
        calls += Call("stop", Thread.currentThread())
    }

    override fun release() {
        if (inRead.get()) releasedDuringRead.set(true)
        calls += Call("release", Thread.currentThread())
    }

    fun lifecycle(): List<String> = calls.map { it.name }

    fun count(name: String): Int = calls.count { it.name == name }

    fun threadsOf(name: String): List<Thread> = calls.filter { it.name == name }.map { it.thread }

    /** stop, unregister and release each ran exactly once, in that order, at the end of the call log. */
    fun cleanedUpOnceInOrder(): Boolean =
        count("stop") == 1 && count("unregister") == 1 && count("release") == 1 &&
            lifecycle().takeLast(3) == listOf("stop", "unregister", "release")
}

/** A [MainPoster] whose queue the test drains by hand, with virtual time for [postDelayed]. */
internal class FakeMainPoster : MainPoster {
    private class Delayed(val at: Long, val task: () -> Unit)

    private val queue = LinkedBlockingQueue<() -> Unit>()
    private val delayed = mutableListOf<Delayed>()

    var now = 0L
        private set

    override fun post(task: () -> Unit) {
        queue.add(task)
    }

    override fun postDelayed(delayMs: Long, task: () -> Unit): () -> Unit {
        val entry = Delayed(now + delayMs, task)
        synchronized(this) { delayed += entry }
        return { synchronized(this) { delayed.remove(entry) } }
    }

    val delayedCount: Int get() = synchronized(this) { delayed.size }

    /** Runs every task queued so far (and any they queue), in order. Returns how many ran. */
    fun runPending(): Int {
        var ran = 0
        while (true) {
            val task = queue.poll() ?: return ran
            task()
            ran++
        }
    }

    fun advance(ms: Long) {
        now += ms
        while (true) {
            val due = synchronized(this) {
                delayed.filter { it.at <= now }.minByOrNull { it.at }?.also { delayed.remove(it) }
            } ?: return
            due.task()
        }
    }
}

/** Creates daemon reader threads named `reader-N` and keeps them so a test can join them. */
internal class FakeReaders : () -> ReaderThread {
    val threads = CopyOnWriteArrayList<Thread>()
    val uncaught = AtomicReference<Throwable?>()

    override fun invoke(): ReaderThread = object : ReaderThread {
        override fun start(body: () -> Unit) {
            val thread = Thread(body, "reader-${threads.size + 1}")
            thread.isDaemon = true
            thread.setUncaughtExceptionHandler { _, e -> uncaught.set(e) }
            threads += thread
            thread.start()
        }
    }

    fun joinAll(timeoutMs: Long = 2_000) {
        for (thread in threads) {
            thread.join(timeoutMs)
            check(!thread.isAlive) { "${thread.name} did not finish" }
        }
    }
}
