package app.nativeguide.audio

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.contentcapture.ContentCaptureManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.nativeguide.ui.theme.NativeGuideTheme
import app.nativeguide.ui.theme.OnPrimary
import app.nativeguide.ui.theme.Teal700
import kotlin.math.roundToInt

/**
 * The path-B listening sheet: a white bottom sheet over the theme's flat 55% slate scrim. It records
 * nothing itself; "Tap to speak" only tells the controller, which starts the recorder. "Done" stops,
 * and "Cancel", Back, or leaving the sheet (`onStop`) cancels.
 *
 * Spec 14.1: when the person turned on typed requests, "Type" sits beside "Tap to speak" and opens a
 * one-line field in this window, with Send. The person types; the app types nothing. The words stay in
 * memory until Send hands them over: never logged, never in saved state, never offered to autofill.
 *
 * Feature B: a sheet opened by a tap during a task asks "Start a new task?" and its Cancel reads "Keep
 * going" (the task goes on). "Tap to speak" or "Type" ends that task; the sheet then goes on as usual.
 */
class ListenActivity : ComponentActivity() {
    private var generation = NO_GENERATION
    private var listening by mutableStateOf(false)
    private var typingAllowed = false
    private var typing by mutableStateOf(false)
    private var newTask = false

    /** Item 6: the sheet's top edge on screen as last reported, so only a move is reported again. */
    private var reportedTop: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        generation = intent.getLongExtra(ListenSheetBridge.EXTRA_GENERATION, NO_GENERATION)
        if (!ListenSheetBridge.attach(generation, this)) {
            finish()
            return
        }
        typingAllowed = ListenSheetBridge.typingAllowed(generation)
        newTask = ListenSheetBridge.newTask(generation)
        val labels = SheetText.forLanguage(ListenSheetBridge.language(generation))
        // Review T1 M7: content capture off on API 29 too (API 30+ also excludes the field itself).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            getSystemService(ContentCaptureManager::class.java)?.isContentCaptureEnabled = false
        }
        listening = savedInstanceState?.getBoolean(KEY_LISTENING) ?: false
        // Only whether the field was open is kept across a rotation, never what was in it.
        typing = typingAllowed && savedInstanceState?.getBoolean(KEY_TYPING) == true
        // The keyboard pushes the sheet up instead of covering the field (edge to edge, imePadding does).
        resizeForKeyboard()
        setContent {
            NativeGuideTheme {
                val controls = ListenSheetLayout.controls(typingAllowed, listening, typing)
                ListenSheetContent(
                    labels = labels,
                    controls = controls,
                    title = ListenSheetLayout.title(labels, controls, newTask),
                    cancelLabel = ListenSheetLayout.cancelLabel(labels, newTask, listening, typing),
                    onTapToSpeak = {
                        listening = true
                        ListenSheetBridge.tapToSpeak(generation)
                    },
                    onType = {
                        if (!typing) {
                            typing = true
                            // Feature B: in the new-task sheet, choosing Type ends the running task.
                            if (newTask) ListenSheetBridge.chooseType(generation)
                        }
                    },
                    onSend = { text ->
                        if (TypedRequest.toSend(text) != null) {
                            ListenSheetBridge.typed(generation, text)
                            finish()
                        }
                    },
                    onDone = {
                        ListenSheetBridge.done(generation)
                        finish()
                    },
                    onCancel = {
                        ListenSheetBridge.cancel(generation)
                        finish()
                    },
                    onSheetTop = { top ->
                        if (top != reportedTop) {
                            reportedTop = top
                            ListenSheetBridge.sheetTop(generation, top)
                        }
                    },
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resizeForKeyboard() {
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    override fun onResume() {
        super.onResume()
        ListenSheetBridge.shown(generation)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_LISTENING, listening)
        outState.putBoolean(KEY_TYPING, typing)
    }

    override fun onStop() {
        super.onStop()
        // A rotation recreates the sheet; anything else that hides it cancels.
        if (isChangingConfigurations) return
        ListenSheetBridge.cancel(generation)
        if (!isFinishing) finish()
    }

    private companion object {
        const val NO_GENERATION = -1L
        const val KEY_LISTENING = "listening"
        const val KEY_TYPING = "typing"
    }
}

@Composable
private fun ListenSheetContent(
    labels: SheetLabels,
    controls: List<SheetControl>,
    title: String,
    cancelLabel: String,
    onTapToSpeak: () -> Unit,
    onType: () -> Unit,
    onSend: (String) -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
    onSheetTop: (Int) -> Unit,
) {
    val primary = ButtonDefaults.buttonColors(containerColor = Teal700, contentColor = OnPrimary)
    val view = LocalView.current
    val tall = Modifier.heightIn(min = 56.dp)
    // Memory only: deliberately not saveable, so the words never reach saved instance state.
    var text by remember { mutableStateOf("") }
    val canSend = TypedRequest.toSend(text) != null
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Surface(
            color = Color.White,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            // Item 6: where the sheet's top edge is on screen, as the keyboard moves it, so the bubble
            // (an overlay above this window) keeps off the sheet.
            modifier = Modifier.fillMaxWidth().onGloballyPositioned { coordinates ->
                val root = IntArray(2)
                view.getLocationOnScreen(root)
                onSheetTop(root[1] + coordinates.positionInRoot().y.roundToInt())
            },
        ) {
            Column(
                modifier = Modifier.navigationBarsPadding().imePadding().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                if (SheetControl.SPEAK in controls) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = onTapToSpeak, colors = primary, modifier = tall.weight(1f)) {
                            Text(labels.tapToSpeak, style = MaterialTheme.typography.labelLarge)
                        }
                        if (SheetControl.TYPE in controls) {
                            OutlinedButton(onClick = onType, modifier = tall.weight(1f)) {
                                Text(labels.type, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                if (SheetControl.TEXT_FIELD in controls) {
                    // The field's own text: a keyboard can commit a correction and Send together.
                    TypedRequestField(hint = labels.hint, onChange = { text = it }, onSend = onSend)
                }
                if (SheetControl.SEND in controls) {
                    Button(
                        onClick = { onSend(text) },
                        enabled = canSend,
                        colors = primary,
                        modifier = tall.fillMaxWidth(),
                    ) {
                        Text(labels.send, style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (SheetControl.LISTENING_NOTE in controls) {
                    Text(labels.listening, style = MaterialTheme.typography.bodyLarge)
                }
                if (SheetControl.DONE in controls) {
                    Button(onClick = onDone, colors = primary, modifier = tall.fillMaxWidth()) {
                        Text(labels.done, style = MaterialTheme.typography.labelLarge)
                    }
                }
                TextButton(onClick = onCancel, modifier = tall.fillMaxWidth()) {
                    Text(cancelLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * The one-line field, a platform EditText so the keyboard can be asked not to learn the words
 * (IME_FLAG_NO_PERSONALIZED_LEARNING). It has no id and saves nothing, and autofill and content
 * capture are told to leave it out. It takes focus and opens the keyboard when it appears ([TypingField]).
 */
@Composable
private fun TypedRequestField(hint: String, onChange: (String) -> Unit, onSend: (String) -> Unit) {
    val currentChange by rememberUpdatedState(onChange)
    val currentSend by rememberUpdatedState(onSend)
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { context ->
            TypingField(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setSingleLine(true)
                imeOptions = EditorInfo.IME_ACTION_SEND or
                    EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
                    EditorInfo.IME_FLAG_NO_FULLSCREEN
                filters = arrayOf<InputFilter>(InputFilter.LengthFilter(TypedRequest.MAX_CHARS))
                this.hint = hint
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                isSaveEnabled = false
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
                }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

                    override fun afterTextChanged(s: Editable?) {
                        currentChange(s?.toString().orEmpty())
                    }
                })
                setOnEditorActionListener { field, actionId, event ->
                    val enter = actionId == EditorInfo.IME_NULL &&
                        event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                    if (actionId == EditorInfo.IME_ACTION_SEND || enter) {
                        currentSend(field.text.toString())
                        true
                    } else {
                        false
                    }
                }
            }
        },
    )
}

/**
 * Follow-up 1: the sheet's own field, which opens the keyboard for itself once its window has focus
 * ([KeyboardRequest]). Asking earlier, as right after a rotation, is ignored on some phones. It shows
 * the keyboard only for this field, in NativeGuide's own window, and only once: a keyboard the person
 * closed stays closed.
 */
private class TypingField(context: Context, attrs: AttributeSet? = null) : EditText(context, attrs) {
    private val keyboard = KeyboardRequest { post(::showKeyboard) }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        keyboard.onAttached(hasWindowFocus())
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        keyboard.onWindowFocusChanged(hasWindowFocus)
    }

    override fun onDetachedFromWindow() {
        keyboard.onDetached()
        super.onDetachedFromWindow()
    }

    private fun showKeyboard() {
        if (!isAttachedToWindow) return
        requestFocus()
        // API 30+: the window's own insets controller, which waits for the keyboard to connect.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) windowInsetsController?.show(WindowInsets.Type.ime())
        val keyboardService = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        keyboardService?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }
}
