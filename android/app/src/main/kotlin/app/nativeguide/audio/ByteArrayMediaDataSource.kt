package app.nativeguide.audio

import android.media.MediaDataSource

/**
 * A clip `MediaPlayer` reads straight from memory, so speech never touches the disk (the binding
 * "never store audio on disk" rule; the spoken-back goal is among these clips). MediaPlayer calls
 * [readAt] on its own thread, hence the volatile reference. Device playback is not unit-tested.
 */
class ByteArrayMediaDataSource(bytes: ByteArray) : MediaDataSource() {
    @Volatile
    private var bytes: ByteArray? = bytes
    private val length = bytes.size.toLong()

    /** True once [close] has dropped the clip. */
    val isReleased: Boolean get() = bytes == null

    /**
     * Copies up to [size] bytes from [position] into [buffer] at [offset], and never past the
     * buffer's end. -1 at or past the end, or once closed; 0 when [size] is 0.
     */
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        val data = bytes ?: return -1
        if (position < 0 || position >= data.size) return -1
        if (size <= 0) return 0
        val room = buffer.size - offset
        if (offset < 0 || room <= 0) return 0
        val count = minOf(size.toLong(), data.size - position, room.toLong()).toInt()
        System.arraycopy(data, position.toInt(), buffer, offset, count)
        return count
    }

    override fun getSize(): Long = length

    override fun close() {
        bytes = null
    }
}
