package app.nativeguide.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import androidx.annotation.RequiresApi
import app.nativeguide.core.audio.WavEncoder
import java.util.concurrent.Executor

/**
 * Thin [CaptureDevice] over `AudioRecord` (API 29+; voice is offered on API 29+ only, P3-K). No logic
 * of its own; its device behaviour is covered by DT1-DT10, not by unit tests.
 *
 * Threads: the main thread creates it, registers the callback and starts it; from the reader's
 * `Thread.start` on, only the reader calls into it (`read`, `silenced`, then the clean-up).
 */
@RequiresApi(29)
class AudioRecordDevice(private val audioRecord: AudioRecord) : CaptureDevice {
    private var callback: AudioManager.AudioRecordingCallback? = null

    /** Non-blocking only (D16): returns at once, so the reader re-checks Stop every turn. */
    override fun read(into: ByteArray): Int =
        audioRecord.read(into, 0, into.size, AudioRecord.READ_NON_BLOCKING)

    override fun silenced(): Boolean? = audioRecord.activeRecordingConfiguration?.isClientSilenced

    /** The rate the recorder really runs at (Feature A times listening by it). */
    override val sampleRate: Int get() = audioRecord.sampleRate

    override fun registerConfigCallback(onChanged: () -> Unit) {
        val cb = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
                // Runs in place on the framework's thread; only sets the session's flags.
                onChanged()
            }
        }
        audioRecord.registerAudioRecordingCallback(DirectExecutor, cb)
        callback = cb
    }

    override fun unregisterConfigCallback() {
        val cb = callback ?: return
        callback = null
        try {
            audioRecord.unregisterAudioRecordingCallback(cb)
        } catch (e: IllegalArgumentException) {
            // Not registered: nothing to remove.
        }
    }

    override fun startRecording(): Boolean {
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) return false
        try {
            audioRecord.startRecording()
        } catch (e: IllegalStateException) {
            return false
        } catch (e: SecurityException) {
            return false
        }
        return audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING
    }

    override fun stop() {
        try {
            audioRecord.stop()
        } catch (e: IllegalStateException) {
            // Not recording: nothing to stop.
        }
    }

    override fun release() {
        audioRecord.release()
    }

    private object DirectExecutor : Executor {
        override fun execute(command: Runnable) = command.run()
    }

    companion object {
        private const val MIN_BUFFER_BYTES = 3_200 // 100 ms of 16 kHz PCM16

        /**
         * Creates the recorder, or returns null (the caller answers `BLOCKED`, D1) on a non-positive
         * minimum buffer size, a constructor exception, or a state other than `STATE_INITIALIZED`.
         * `RECORD_AUDIO` is checked by [PcmRecorder.start] at every tap, just before this runs.
         */
        @SuppressLint("MissingPermission")
        fun open(): CaptureDevice? {
            val minBuffer = AudioRecord.getMinBufferSize(
                WavEncoder.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) return null
            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    WavEncoder.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuffer * 2, MIN_BUFFER_BYTES),
                )
            } catch (e: SecurityException) {
                return null
            } catch (e: IllegalArgumentException) {
                return null
            } catch (e: IllegalStateException) {
                return null
            }
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                return null
            }
            return AudioRecordDevice(record)
        }
    }
}
