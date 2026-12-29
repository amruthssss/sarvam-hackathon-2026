package app.nativeguide.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.nativeguide.core.audio.EndOfSpeechDetector

/**
 * [RecorderPort] for the phone: a [PcmRecorder] wired to Android. No logic of its own; device
 * behaviour is covered by DT1-DT10. No foreground service is used (P3-K); recording starts only when
 * the controller calls [start] from the user's tap.
 */
class AndroidRecorder private constructor(delegate: PcmRecorder) : RecorderPort by delegate {
    constructor(context: Context) : this(build(context.applicationContext))

    private companion object {
        const val TAG = "NativeGuide"

        fun build(context: Context): PcmRecorder {
            val handler = Handler(Looper.getMainLooper())
            return PcmRecorder(
                supported = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q },
                // Checked at every tap, not only at setup.
                permission = {
                    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                },
                openDevice = { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) AudioRecordDevice.open() else null },
                newReader = { DaemonReaderThread },
                main = HandlerPoster(handler),
                pathB = { ListenSheetBridge.isOpen },
                // The only log line about a recording: four flags, no audio content.
                diagnostics = { Log.i(TAG, it.logLine()) },
                // Feature A: listening ends by itself after speech and a pause. Nothing about it is logged.
                endOfSpeech = { sampleRate -> EndOfSpeechDetector(sampleRate) },
            )
        }
    }

    private object DaemonReaderThread : ReaderThread {
        override fun start(body: () -> Unit) {
            Thread(body, "NativeGuide-capture").apply { isDaemon = true }.start()
        }
    }

    private class HandlerPoster(private val handler: Handler) : MainPoster {
        override fun post(task: () -> Unit) {
            handler.post(task)
        }

        override fun postDelayed(delayMs: Long, task: () -> Unit): () -> Unit {
            val runnable = Runnable(task)
            handler.postDelayed(runnable, delayMs)
            return { handler.removeCallbacks(runnable) }
        }
    }
}
