package app.nativeguide.core.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Wraps 16 kHz mono 16-bit little-endian PCM in a WAV file the backend accepts. */
object WavEncoder {
    const val SAMPLE_RATE = 16_000

    /** 30 s of audio; with the header this is the contract's 960,044-byte limit. */
    const val MAX_PCM_BYTES = 960_000
    const val HEADER_BYTES = 44

    private const val CHANNELS = 1
    private const val BITS_PER_SAMPLE = 16
    private const val BLOCK_ALIGN = CHANNELS * BITS_PER_SAMPLE / 8
    private const val PCM_FORMAT = 1
    private const val FMT_CHUNK_BYTES = 16

    /** Audio past [MAX_PCM_BYTES] is cut off, as is a trailing half sample. */
    fun wrap(pcm16Mono: ByteArray): ByteArray {
        val length = minOf(pcm16Mono.size, MAX_PCM_BYTES)
        val dataBytes = length - length % BLOCK_ALIGN

        return ByteBuffer.allocate(HEADER_BYTES + dataBytes)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray(Charsets.US_ASCII))
            // The RIFF size counts everything after itself and the "RIFF" tag.
            .putInt(HEADER_BYTES - 8 + dataBytes)
            .put("WAVE".toByteArray(Charsets.US_ASCII))
            .put("fmt ".toByteArray(Charsets.US_ASCII))
            .putInt(FMT_CHUNK_BYTES)
            .putShort(PCM_FORMAT.toShort())
            .putShort(CHANNELS.toShort())
            .putInt(SAMPLE_RATE)
            .putInt(SAMPLE_RATE * BLOCK_ALIGN)
            .putShort(BLOCK_ALIGN.toShort())
            .putShort(BITS_PER_SAMPLE.toShort())
            .put("data".toByteArray(Charsets.US_ASCII))
            .putInt(dataBytes)
            .put(pcm16Mono, 0, dataBytes)
            .array()
    }
}
