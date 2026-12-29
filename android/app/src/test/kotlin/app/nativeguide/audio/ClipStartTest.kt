package app.nativeguide.audio

import java.io.File
import java.io.IOException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A5 audio fix round 1 (I1): a clip that cannot start fails gracefully. MediaPlayer cannot run in a
 * JVM test, so the try/catch is a seam; [fail] here does what AndroidPlayer's failLater does through
 * stop(): it closes the data source (and, on a device, releases the player).
 */
class ClipStartTest {
    private val clip = byteArrayOf(1, 2, 3)

    /** One attempt whose start throws [failure] after handing over its data source. */
    private fun attempt(failure: Throwable): Pair<Int?, ByteArrayMediaDataSource?> {
        var source: ByteArrayMediaDataSource? = null
        var fails = 0
        val result = startOrFail(
            fail = {
                fails += 1
                source?.close()
                null
            },
            start = {
                source = ByteArrayMediaDataSource(clip)
                throw failure
            },
        )
        assertEquals(1, fails)
        return result to source
    }

    @Test
    fun setDataSourceRuntimeExceptionFailsGracefully() {
        // What the framework throws when setDataSource(MediaDataSource) fails: a plain RuntimeException.
        val (result, source) = attempt(RuntimeException("setDataSourceCallback failed.: status=0x80000000"))
        assertNull(result)
        assertTrue(source!!.isReleased)
    }

    @Test
    fun prepareIOExceptionFailsGracefully() {
        val (result, source) = attempt(IOException("Prepare failed.: status=0x1"))
        assertNull(result)
        assertTrue(source!!.isReleased)
    }

    @Test
    fun everyRuntimeFailureIsCaught() {
        for (failure in listOf(IllegalStateException(), IllegalArgumentException(), SecurityException(), NullPointerException())) {
            val (result, source) = attempt(failure)
            assertNull(result, "$failure")
            assertTrue(source!!.isReleased, "$failure")
        }
    }

    @Test
    fun aStartedClipReturnsItsDuration() {
        var failed = false
        assertEquals(1_234, startOrFail(fail = { failed = true; null }, start = { 1_234 }))
        assertFalse(failed)
    }

    @Test
    fun errorsAreNotSwallowed() {
        assertThrows(StackOverflowError::class.java) {
            startOrFail<Int?>(fail = { null }, start = { throw StackOverflowError() })
        }
    }

    /** AndroidPlayer starts every clip through the seam, and catches nothing narrower itself. */
    @Test
    fun androidPlayerStartsClipsThroughTheSeam() {
        val source = File(System.getProperty("repo.dir"), "android/app/src/main/kotlin/app/nativeguide/audio/AndroidPlayer.kt").readText()
        val play = source.substringAfter("override fun play(").substringBefore("override fun stop(")
        assertTrue(play.contains("startOrFail("), "play() uses startOrFail")
        assertTrue(Regex("""fail\s*=\s*\{\s*failLater\(onEnded\)\s*}""").containsMatchIn(play), "a failure goes to failLater")
        assertFalse(play.contains("catch ("), "play() has no catch of its own")
        val failLater = source.substringAfter("private fun failLater(").substringBefore("\n    }")
        assertTrue(failLater.contains("stop()"), "failLater releases the player and closes the data source through stop()")
        val stop = source.substringAfter("override fun stop(").substringBefore("override fun thinkingTone(")
        assertTrue(stop.contains("release()") && stop.contains("source?.close()"), "stop() releases the player and closes the source")
    }
}
