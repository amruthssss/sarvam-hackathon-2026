package app.nativeguide.audio

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import app.nativeguide.core.contract.Language
import java.lang.ref.WeakReference

/**
 * The path-B listening sheet (P3-K). Main thread only. It never records by itself: only the user's
 * tap on "Tap to speak" reaches [open]'s `onTapToSpeak`, and the controller then starts recording.
 *
 * With [open]'s `typingAllowed` (spec 14.1, the person's own setting) the sheet also offers "Type":
 * the person types into NativeGuide's own field, and Send hands the trimmed words to `onTyped`. The
 * app types nothing. Without it, nothing about typing is shown. The sheet's words follow `language`,
 * the session language (follow-up 2). `onSheetTop` gets the sheet's top edge in screen pixels as it
 * moves (the keyboard pushes it up), so the bubble can keep off the sheet (item 6).
 *
 * Feature B: with `newTask` the sheet was opened by a tap during a task. It asks "Start a new task?" and
 * its Cancel reads "Keep going" until the person picks "Tap to speak" (`onTapToSpeak`) or "Type"
 * (`onChooseType`); from that choice on it is an ordinary sheet.
 */
interface ListenSheetPort {
    fun open(
        onShown: () -> Unit,
        onTapToSpeak: () -> Unit,
        onDone: () -> Unit,
        onCancel: () -> Unit,
        typingAllowed: Boolean = false,
        onTyped: (String) -> Unit = {},
        language: Language = Language.EN,
        onSheetTop: (Int) -> Unit = {},
        newTask: Boolean = false,
        onChooseType: () -> Unit = {},
    )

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
        val typingAllowed: Boolean = false,
        val onTyped: (String) -> Unit = {},
        val language: Language = Language.EN,
        val onSheetTop: (Int) -> Unit = {},
        val newTask: Boolean = false,
        val onChooseType: () -> Unit = {},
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

    /** The language the sheet of [gen] speaks in; English for a sheet that is no longer open. */
    fun language(gen: Long): Language = callbacksFor(gen)?.language ?: Language.EN

    /** Whether the sheet of [gen] may offer "Type" (spec 14.1). */
    fun typingAllowed(gen: Long): Boolean = callbacksFor(gen)?.typingAllowed == true

    /**
     * Send in the sheet of [gen]: ends the generation and hands over the words, trimmed. Blank words,
     * or a sheet that may not offer typing, change nothing. The words are not kept here.
     */
    fun typed(gen: Long, text: String) {
        val cb = callbacksFor(gen)?.takeIf { it.typingAllowed } ?: return
        val words = TypedRequest.toSend(text) ?: return
        callbacks = null
        cb.onTyped(words)
    }

    /** Item 6: the sheet of [gen] has its top edge at screen y [topPx], so the bubble keeps above it. */
    fun sheetTop(gen: Long, topPx: Int) {
        callbacksFor(gen)?.onSheetTop?.invoke(topPx)
    }

    /** Feature B: whether the sheet of [gen] was opened during a task, to ask "Start a new task?". */
    fun newTask(gen: Long): Boolean = callbacksFor(gen)?.newTask == true

    /**
     * Feature B: "Type" in the new-task sheet of [gen]. The old task ends at this choice; the sheet stays
     * open, its field ready, and the generation goes on.
     */
    fun chooseType(gen: Long) {
        callbacksFor(gen)?.onChooseType?.invoke()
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

    override fun open(
        onShown: () -> Unit,
        onTapToSpeak: () -> Unit,
        onDone: () -> Unit,
        onCancel: () -> Unit,
        typingAllowed: Boolean,
        onTyped: (String) -> Unit,
        language: Language,
        onSheetTop: (Int) -> Unit,
        newTask: Boolean,
        onChooseType: () -> Unit,
    ) {
        val callbacks = ListenSheetBridge.Callbacks(
            onShown, onTapToSpeak, onDone, onCancel, typingAllowed, onTyped, language, onSheetTop, newTask, onChooseType,
        )
        val gen = ListenSheetBridge.open(callbacks)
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
