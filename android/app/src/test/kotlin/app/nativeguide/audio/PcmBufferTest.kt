package app.nativeguide.audio

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PcmBufferTest {
    @Test
    fun capsAtTheContractLimit() {
        val buffer = PcmBuffer()
        val chunk = ByteArray(4_096) { 7 }
        var remaining = 1_000_000
        while (remaining > 0) {
            val length = minOf(chunk.size, remaining)
            buffer.append(chunk, length)
            remaining -= length
        }
        assertEquals(960_000, buffer.toByteArray().size)
        assertTrue(buffer.isFull)
        assertFalse(buffer.append(chunk, chunk.size), "append returns false once full")
    }

    @Test
    fun partialChunkIsTruncated() {
        val buffer = PcmBuffer(maxBytes = 10)
        assertTrue(buffer.append(byteArrayOf(1, 2, 3, 4, 5, 6), 6))
        assertFalse(buffer.append(byteArrayOf(7, 8, 9, 10, 11, 12), 6), "bytes past the limit were dropped")
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), buffer.toByteArray())
        assertTrue(buffer.isFull)
        // Only `length` bytes of the chunk count.
        val other = PcmBuffer(maxBytes = 10)
        other.append(byteArrayOf(1, 2, 3, 4), 2)
        assertArrayEquals(byteArrayOf(1, 2), other.toByteArray())
    }

    @Test
    fun clearEmpties() {
        val buffer = PcmBuffer(maxBytes = 4)
        buffer.append(byteArrayOf(1, 2, 3, 4), 4)
        assertTrue(buffer.isFull)
        buffer.clear()
        assertEquals(0, buffer.toByteArray().size)
        assertFalse(buffer.isFull)
        assertTrue(buffer.append(byteArrayOf(9), 1))
        assertArrayEquals(byteArrayOf(9), buffer.toByteArray())
    }
}
