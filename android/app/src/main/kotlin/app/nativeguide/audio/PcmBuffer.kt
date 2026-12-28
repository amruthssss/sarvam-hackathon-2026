package app.nativeguide.audio

import app.nativeguide.core.audio.WavEncoder

/**
 * In-memory PCM, capped at the contract's 30 s. Never written to disk. Not thread-safe: from the
 * reader thread's start, only the reader touches it.
 */
class PcmBuffer(private val maxBytes: Int = WavEncoder.MAX_PCM_BYTES) {
    private val data = ByteArray(maxBytes)
    private var size = 0

    val isFull: Boolean get() = size >= maxBytes

    /**
     * Appends the first [length] bytes of [chunk]. Returns false once full: when any of those bytes
     * had to be dropped because the cap was reached.
     */
    fun append(chunk: ByteArray, length: Int): Boolean {
        val wanted = length.coerceIn(0, chunk.size)
        val kept = minOf(wanted, maxBytes - size)
        chunk.copyInto(data, destinationOffset = size, startIndex = 0, endIndex = kept)
        size += kept
        return kept == wanted
    }

    fun toByteArray(): ByteArray = data.copyOf(size)

    /** Empties the buffer and overwrites what it held, so discarded audio doesn't linger in memory. */
    fun clear() {
        data.fill(0, 0, size)
        size = 0
    }
}
