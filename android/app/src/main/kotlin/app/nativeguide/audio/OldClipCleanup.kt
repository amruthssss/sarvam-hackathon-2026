package app.nativeguide.audio

import android.content.Context
import java.io.File

/**
 * Builds before the A5 fix wrote speech to a `tts` folder in the app's cache while it played. That
 * folder, and anything left in it, is deleted; nothing is written, and nothing is logged.
 */
internal object OldClipCleanup {
    private const val OLD_FOLDER = "tts"

    /** Deletes the old folder on a background thread, off the caller's (main) thread. */
    fun start(context: Context) {
        val cache = context.applicationContext.cacheDir
        Thread({ run(cache) }, "NativeGuide-clip-cleanup").apply { isDaemon = true }.start()
    }

    fun run(cacheDir: File) {
        File(cacheDir, OLD_FOLDER).deleteRecursively()
    }
}
