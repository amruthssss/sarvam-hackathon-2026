package app.nativeguide.audio

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The in-memory clip MediaPlayer reads from (A5 fix): its readAt contract, checked on the JVM only. */
class ByteArrayMediaDataSourceTest {
    private val clip = byteArrayOf(10, 11, 12, 13, 14)

    @Test
    fun readAtReturnsMinusOneAtEnd() {
        val source = ByteArrayMediaDataSource(clip)
        val buffer = ByteArray(4)
        assertEquals(-1, source.readAt(5, buffer, 0, 4))
        assertEquals(-1, source.readAt(9, buffer, 0, 4))
        assertEquals(-1, source.readAt(-1, buffer, 0, 4)) // no such position
        assertArrayEquals(ByteArray(4), buffer)
    }

    @Test
    fun readAtWithSizeZeroReturnsZero() {
        assertEquals(0, ByteArrayMediaDataSource(clip).readAt(2, ByteArray(4), 0, 0))
    }

    @Test
    fun readAtCopiesPartialTail() {
        val source = ByteArrayMediaDataSource(clip)
        val buffer = ByteArray(8)
        assertEquals(2, source.readAt(3, buffer, 0, 8))
        assertArrayEquals(byteArrayOf(13, 14, 0, 0, 0, 0, 0, 0), buffer)
        val whole = ByteArray(5)
        assertEquals(5, source.readAt(0, whole, 0, 5))
        assertArrayEquals(clip, whole)
    }

    @Test
    fun readAtHonoursOffset() {
        val source = ByteArrayMediaDataSource(clip)
        val buffer = byteArrayOf(-1, -1, -1, -1, -1, -1)
        assertEquals(3, source.readAt(1, buffer, 2, 3))
        assertArrayEquals(byteArrayOf(-1, -1, 11, 12, 13, -1), buffer)
        // Never past the buffer's end, whatever size is asked for.
        val short = ByteArray(3)
        assertEquals(1, source.readAt(0, short, 2, 4))
        assertArrayEquals(byteArrayOf(0, 0, 10), short)
    }

    @Test
    fun sizeIsByteCount() {
        assertEquals(5L, ByteArrayMediaDataSource(clip).size)
        assertEquals(0L, ByteArrayMediaDataSource(ByteArray(0)).size)
        assertEquals(-1, ByteArrayMediaDataSource(ByteArray(0)).readAt(0, ByteArray(1), 0, 1))
    }

    @Test
    fun closeReleasesBytes() {
        val source = ByteArrayMediaDataSource(clip)
        source.close()
        assertTrue(source.isReleased)
        assertEquals(-1, source.readAt(0, ByteArray(5), 0, 5))
        source.close() // a second close is harmless
    }
}
