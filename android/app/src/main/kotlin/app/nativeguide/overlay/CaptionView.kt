package app.nativeguide.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import app.nativeguide.R
import app.nativeguide.ui.theme.Amber500
import app.nativeguide.ui.theme.Card
import app.nativeguide.ui.theme.Outline
import app.nativeguide.ui.theme.PrimaryContainer
import app.nativeguide.ui.theme.Slate900
import app.nativeguide.ui.theme.Teal700
import app.nativeguide.ui.theme.Teal900

private const val BODY_SP = 20f
private const val PROMINENT_SP = 22f
private const val PADDING_DP = 16
private const val ACCENT_INSET_DP = 12
private const val ACCENT_WIDTH_DP = 6
private const val CARD_CORNER_DP = 20
private const val REPLAY_GLYPH_SP = 22f

/** The replay button's size, and its gap from the caption's end edge. */
internal const val REPLAY_BUTTON_DP = 48
internal const val REPLAY_INSET_DP = 8

/** How far a bottom-anchored caption may really sit from where it is estimated: the system bars. */
internal const val REPLAY_FRAME_SLACK_DP = 48

/** A white card with an amber accent bar holding one instruction or message. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
internal class CaptionView(context: Context) : TextView(context) {
    private val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Amber500.toArgb() }

    init {
        background = context.cardBackground()
        setTextColor(Slate900.toArgb())
        val padding = context.dp(PADDING_DP)
        // Room on the left for the accent bar.
        val start = context.dp(ACCENT_INSET_DP + ACCENT_WIDTH_DP) + padding
        setPadding(start, padding, padding, padding)
        elevation = context.dp(3).toFloat()
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    /** Leaves room at the end for the replay button, which lies over the caption's end edge. */
    var replayRoom: Boolean = false
        set(value) {
            field = value
            val padding = context.dp(PADDING_DP)
            val end = if (value) padding + context.dp(REPLAY_BUTTON_DP + REPLAY_INSET_DP) else padding
            setPadding(paddingLeft, padding, end, padding)
        }

    fun show(message: String, prominent: Boolean) {
        text = styled(message)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (prominent) PROMINENT_SP else BODY_SP)
        typeface = if (prominent) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    override fun onDraw(canvas: Canvas) {
        val left = context.dp(ACCENT_INSET_DP).toFloat()
        val width = context.dp(ACCENT_WIDTH_DP).toFloat()
        val top = context.dp(PADDING_DP).toFloat()
        canvas.drawRoundRect(left, top, left + width, height - top, width / 2, width / 2, accent)
        super.onDraw(canvas)
    }

    /** Quoted labels as bold tinted chips, without their brackets. The spans wrap with the text. */
    private fun styled(message: String): CharSequence {
        val text = SpannableStringBuilder()
        for (segment in captionSegments(message)) {
            val start = text.length
            text.append(segment.text)
            if (!segment.isLabel) continue
            for (span in listOf(
                StyleSpan(Typeface.BOLD),
                BackgroundColorSpan(PrimaryContainer.toArgb()),
                ForegroundColorSpan(Teal900.toArgb()),
            )) {
                text.setSpan(span, start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return text
    }
}

/**
 * A round speaker button that plays speech again. Its glyph needs no translation; [label] is its
 * screen-reader name in the session language (review minor 4).
 */
internal fun Context.replayButton(onReplay: () -> Unit, label: String): TextView = TextView(this).apply {
    text = getString(R.string.replay_glyph)
    contentDescription = label
    gravity = Gravity.CENTER
    setTextSize(TypedValue.COMPLEX_UNIT_SP, REPLAY_GLYPH_SP)
    background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(PrimaryContainer.toArgb())
        setStroke(dp(2), Teal700.toArgb())
    }
    isClickable = true
    isFocusable = true
    setOnClickListener { onReplay() }
}

/** The shared solid white card with a thin outline. */
internal fun Context.cardBackground(): GradientDrawable = GradientDrawable().apply {
    setColor(Card.toArgb())
    cornerRadius = dp(CARD_CORNER_DP).toFloat()
    setStroke(dp(1), Outline.toArgb())
}
