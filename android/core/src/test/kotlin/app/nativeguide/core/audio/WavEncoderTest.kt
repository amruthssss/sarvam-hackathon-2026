package app.nativeguide.core.audio

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavEncoderTest {

    private fun pcm(size: Int) = ByteArray(size) { (it % 251).toByte() }

    private fun ByteArray.ascii(offset: Int) = String(this, offset, 4, Charsets.US_ASCII)

    private fun ByteArray.le() = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)

    @Test
    fun headerFields() {
        val input = pcm(3_200)
        val wav = WavEncoder.wrap(input)

        assertEquals(3_244, wav.size)
        assertEquals("RIFF", wav.ascii(0))
        assertEquals(3_236, wav.le().getInt(4))
        assertEquals("WAVE", wav.ascii(8))
        assertEquals("fmt ", wav.ascii(12))
        assertEquals(16, wav.le().getInt(16))
        assertEquals(1, wav.le().getShort(20).toInt())
        assertEquals(1, wav.le().getShort(22).toInt())
        assertEquals(16_000, wav.le().getInt(24))
        assertEquals(32_000, wav.le().getInt(28))
        assertEquals(2, wav.le().getShort(32).toInt())
        assertEquals(16, wav.le().getShort(34).toInt())
        assertEquals("data", wav.ascii(36))
        assertEquals(3_200, wav.le().getInt(40))
        assertArrayEquals(input, wav.copyOfRange(44, wav.size))
    }

    @Test
    fun capsAt30Seconds() {
        val input = pcm(2_000_000)
        val wav = WavEncoder.wrap(input)

        assertEquals(960_044, wav.size)
        assertEquals(960_036, wav.le().getInt(4))
        assertEquals(960_000, wav.le().getInt(40))
        assertArrayEquals(input.copyOf(960_000), wav.copyOfRange(44, wav.size))
    }

    @Test
    fun oddLengthTrimmed() {
        val input = pcm(3_201)
        val wav = WavEncoder.wrap(input)

        assertEquals(3_244, wav.size)
        assertEquals(3_200, wav.le().getInt(40))
        assertArrayEquals(input.copyOf(3_200), wav.copyOfRange(44, wav.size))
    }

    @Test
    fun emptyPcm() {
        val wav = WavEncoder.wrap(ByteArray(0))

        assertEquals(44, wav.size)
        assertEquals("RIFF", wav.ascii(0))
        assertEquals(36, wav.le().getInt(4))
        assertEquals("WAVE", wav.ascii(8))
        assertEquals("data", wav.ascii(36))
        assertEquals(0, wav.le().getInt(40))
    }
}
