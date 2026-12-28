package app.nativeguide.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.IOException
import java.util.UUID

/** Speech playback and the thinking tone. Main thread only. */
interface PlayerPort {
    /** Plays [mp3]; returns its duration in ms when known. [onEnded] also fires on error. */
    fun play(mp3: ByteArray, onEnded: () -> Unit): Int?
    fun stop()
    fun thinkingTone()
}

/**
 * [PlayerPort] over `MediaPlayer`. Downloaded speech is written only to `cacheDir/tts/` and deleted
 * when the clip completes, fails or is stopped (the controller stops playback when a session ends).
 * Device behaviour is not unit-tested.
 */
class AndroidPlayer(context: Context) : PlayerPort {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val ttsDir = File(appContext.cacheDir, "tts")
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private var player: MediaPlayer? = null
    private var file: File? = null
    private var focus: AudioFocusRequest? = null

    init {
        // Clips left behind by a process that died mid-playback.
        ttsDir.listFiles()?.forEach { it.delete() }
    }

    override fun play(mp3: ByteArray, onEnded: () -> Unit): Int? {
        stop()
        val clip = File(ttsDir, "${UUID.randomUUID()}.mp3")
        file = clip
        val mediaPlayer = MediaPlayer()
        player = mediaPlayer
        return try {
            ttsDir.mkdirs()
            clip.writeBytes(mp3)
            requestFocus()
            mediaPlayer.setAudioAttributes(attributes)
            mediaPlayer.setDataSource(clip.absolutePath)
            mediaPlayer.setOnCompletionListener { if (player === it) finish(onEnded) }
            mediaPlayer.setOnErrorListener { mp, _, _ ->
                if (player === mp) finish(onEnded)
                true
            }
            mediaPlayer.prepare()
            mediaPlayer.start()
            mediaPlayer.duration.takeIf { it > 0 }
        } catch (e: IOException) {
            failLater(onEnded)
        } catch (e: IllegalStateException) {
            failLater(onEnded)
        } catch (e: IllegalArgumentException) {
            failLater(onEnded)
        } catch (e: SecurityException) {
            failLater(onEnded)
        }
    }

    override fun stop() {
        val mediaPlayer = player
        player = null
        if (mediaPlayer != null) {
            try {
                mediaPlayer.stop()
            } catch (e: IllegalStateException) {
                // Never started.
            }
            mediaPlayer.release()
        }
        file?.delete()
        file = null
        focus?.let { audioManager.abandonAudioFocusRequest(it) }
        focus = null
    }

    override fun thinkingTone() {
        val tone = try {
            ToneGenerator(AudioManager.STREAM_MUSIC, TONE_VOLUME)
        } catch (e: RuntimeException) {
            return
        }
        tone.startTone(ToneGenerator.TONE_PROP_BEEP, TONE_MS)
        handler.postDelayed({ tone.release() }, TONE_MS + 100L)
    }

    private fun requestFocus() {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .build()
        focus = request
        audioManager.requestAudioFocus(request)
    }

    private fun finish(onEnded: () -> Unit) {
        stop()
        onEnded()
    }

    /** A clip that failed to start: clean up, and report the end after this call returns. */
    private fun failLater(onEnded: () -> Unit): Int? {
        stop()
        handler.post(onEnded)
        return null
    }

    private companion object {
        const val TONE_VOLUME = 60
        const val TONE_MS = 150
    }
}
