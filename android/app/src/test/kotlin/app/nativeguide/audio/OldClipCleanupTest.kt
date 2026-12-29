package app.nativeguide.audio

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Older builds left speech in `cacheDir/tts`; it is deleted, and nothing else in the cache is touched. */
class OldClipCleanupTest {
    @TempDir
    lateinit var cache: File

    @Test
    fun deletesTheOldClipFolder() {
        val old = File(cache, "tts").apply { mkdirs() }
        File(old, "a.mp3").writeBytes(byteArrayOf(1, 2, 3))
        File(old, "nested").mkdirs()
        File(old, "nested/b.mp3").writeBytes(byteArrayOf(4))
        OldClipCleanup.run(cache)
        assertFalse(old.exists())
    }

    @Test
    fun leavesTheRestOfTheCacheAlone() {
        val other = File(cache, "http-cache").apply { mkdirs() }
        File(other, "entry").writeText("x")
        File(cache, "tts").mkdirs()
        OldClipCleanup.run(cache)
        assertTrue(File(other, "entry").exists())
        assertEquals(listOf("http-cache"), cache.list()!!.toList())
    }

    @Test
    fun noOldFolderIsFine() {
        OldClipCleanup.run(cache)
        OldClipCleanup.run(File(cache, "missing"))
        assertEquals(0, cache.list()!!.size)
    }
}
