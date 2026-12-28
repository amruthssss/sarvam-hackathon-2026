package app.nativeguide.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import app.nativeguide.ui.theme.OnPrimary
import app.nativeguide.ui.theme.Slate900
import app.nativeguide.ui.theme.Teal700

private const val TEXT_SP = 18f
private const val TARGET_DP = 56
private const val SYSTEM_BARS_DP = 48

/**
 * Shows what was heard and asks the user to confirm it (P3-L). [onConfirm] and [onReject] run only
 * from a tap on their own button, at most one of them, once. The transcript is shown, never logged.
 */
@SuppressLint("ViewConstructor")
internal class ConfirmationCard(
    context: Context,
    transcript: String,
    labels: ConfirmationLabels,
    onConfirm: () -> Unit,
    onReject: () -> Unit,
) : LinearLayout(context) {
    private val buttons = mutableListOf<Button>()
    private val words = line(transcript)

    // The whole transcript, scrolling when long: the user must be able to read all they confirm.
    private val transcriptArea = CappedScrollView(context).apply {
        // A scrollbar that stays visible shows there is more to read.
        isScrollbarFadingEnabled = false
        addView(words)
    }

    init {
        orientation = VERTICAL
        background = context.cardBackground()
        elevation = context.dp(3).toFloat()
        val padding = context.dp(16)
        setPadding(padding, padding, padding, padding)
        addView(line(labels.heard))
        addView(transcriptArea, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addButton(labels.confirm, filled = true, onConfirm)
        addButton(labels.reject, filled = false, onReject)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // First at natural heights, to learn what everything but the transcript needs.
        transcriptArea.maxHeight = Int.MAX_VALUE
        transcriptArea.forceLayout()
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        transcriptArea.maxHeight = TranscriptArea.maxHeight(
            screenHeightPx = resources.displayMetrics.heightPixels,
            restOfCardPx = measuredHeight - transcriptArea.measuredHeight,
            reservePx = context.dp(SYSTEM_BARS_DP),
            lineHeightPx = words.lineHeight,
        )
        transcriptArea.forceLayout()
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun line(value: String) = TextView(context).apply {
        text = value
        setTextColor(Slate900.toArgb())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SP)
    }

    private fun addButton(label: String, filled: Boolean, action: () -> Unit) {
        val button = Button(context).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SP)
            setTextColor(if (filled) OnPrimary.toArgb() else Teal700.toArgb())
            background = GradientDrawable().apply {
                cornerRadius = context.dp(12).toFloat()
                if (filled) setColor(Teal700.toArgb()) else setStroke(context.dp(2), Teal700.toArgb())
            }
            stateListAnimator = null
            minHeight = context.dp(TARGET_DP)
            minimumHeight = context.dp(TARGET_DP)
            setOnClickListener {
                // A second tap already queued on either button is ignored.
                if (!it.isEnabled) return@setOnClickListener
                buttons.forEach { other ->
                    other.isEnabled = false
                    other.alpha = 0.5f
                }
                action()
            }
        }
        buttons += button
        addView(button, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
    }
}

/** A [ScrollView] no taller than [maxHeight]. */
private class CappedScrollView(context: Context) : ScrollView(context) {
    var maxHeight = Int.MAX_VALUE

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val capped = if (maxHeight == Int.MAX_VALUE) {
            heightMeasureSpec
        } else {
            val given = MeasureSpec.getSize(heightMeasureSpec)
            val unbounded = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED
            MeasureSpec.makeMeasureSpec(if (unbounded) maxHeight else minOf(given, maxHeight), MeasureSpec.AT_MOST)
        }
        super.onMeasure(widthMeasureSpec, capped)
    }
}
