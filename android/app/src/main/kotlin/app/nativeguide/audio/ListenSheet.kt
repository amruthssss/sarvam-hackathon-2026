package app.nativeguide.audio

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import java.lang.ref.WeakReference

/**
 * The path-B listening sheet (P3-K). Main thread only. It never records by itself: only the user's
 * tap on "Tap to speak" reaches [open]'s `onTapToSpeak`, and the controller then starts recording.
 */
interface ListenSheetPort {
    fun open(onShown: () -> Unit, onTapToSpeak: () -> Unit, onDone: () -> Unit, onCancel: () -> Unit)
    fun close()
}

/**
 * Process-wide bridge between [AndroidListenSheet] and [ListenActivity]. Main thread only. Each
 * [open] gets a new generation; an activity from an earlier generation reaches nothing. `onDone` and
 * `onCancel` end the generation, so at most one of them fires, once.
 */
internal object ListenSheetBridge {
    class Callbacks(
        val onShown: () -> Unit,
        val onTapToSpeak: () -> Unit,
        val onDone: () -> Unit,
        val onCancel: () -> Unit,
    )

    const val EXTRA_GENERATION = "app.nativeguide.audio.LISTEN_GENERATION"

    private var generation = 0L
    private var callbacks: Callbacks? = null
    private var shown = false
    private var activity: WeakReference<ListenActivity>? = null

    /** True while a sheet is open; a recording started now is path B (diagnostics only). */
    val isOpen: Boolean get() = callbacks != null

    fun open(callbacks: Callbacks): Long {
        generation += 1
        this.callbacks = callbacks
        shown = false
        return generation
    }

    /** Ends the generation and finishes its activity. Fires no callback. */
    fun close() {
        callbacks = null
        activity?.get()?.finish()
        activity = null
    }

    fun attach(gen: Long, activity: ListenActivity): Boolean {
        if (gen != generation || callbacks == null) return false
        this.activity = WeakReference(activity)
        return true
    }

    fun shown(gen: Long) {
        val cb = callbacksFor(gen) ?: return
        if (shown) return
        shown = true
        cb.onShown()
    }

    fun tapToSpeak(gen: Long) {
        callbacksFor(gen)?.onTapToSpeak?.invoke()
    }

    fun done(gen: Long) {
        val cb = callbacksFor(gen) ?: return
        callbacks = null
        cb.onDone()
    }

    fun cancel(gen: Long) {
        val cb = callbacksFor(gen) ?: return
        callbacks = null
        cb.onCancel()
    }

    private fun callbacksFor(gen: Long): Callbacks? = if (gen == generation) callbacks else null
}

/**
 * [ListenSheetPort] over [ListenActivity], started with `FLAG_ACTIVITY_NEW_TASK` directly from the
 * user's tap. Whether an accessibility service may start it from the background is Unverified (U3,
 * DT4). If it never appears, the controller's sheet timeout ends the session.
 */
class AndroidListenSheet(context: Context) : ListenSheetPort {
    private val appContext = context.applicationContext

    override fun open(onShown: () -> Unit, onTapToSpeak: () -> Unit, onDone: () -> Unit, onCancel: () -> Unit) {
        val gen = ListenSheetBridge.open(ListenSheetBridge.Callbacks(onShown, onTapToSpeak, onDone, onCancel))
        val intent = Intent(appContext, ListenActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(ListenSheetBridge.EXTRA_GENERATION, gen)
        try {
            appContext.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            ListenSheetBridge.close()
        } catch (e: SecurityException) {
            ListenSheetBridge.close()
        }
    }

    override fun close() {
        ListenSheetBridge.close()
    }
}
