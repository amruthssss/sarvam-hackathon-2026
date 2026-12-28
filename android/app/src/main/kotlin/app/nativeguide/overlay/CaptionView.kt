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
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import app.nativeguide.ui.theme.Amber500
import app.nativeguide.ui.theme.Card
import app.nativeguide.ui.theme.Outline
import app.nativeguide.ui.theme.PrimaryContainer
import app.nativeguide.ui.theme.Slate900
import app.nativeguide.ui.theme.Teal900

private const val BODY_SP = 20f
private const val PROMINENT_SP = 22f
private const val PADDING_DP = 16
private const val ACCENT_INSET_DP = 12
private const val ACCENT_WIDTH_DP = 6
private const val CARD_CORNER_DP = 20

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

/** The shared solid white card with a thin outline. */
internal fun Context.cardBackground(): GradientDrawable = GradientDrawable().apply {
    setColor(Card.toArgb())
    cornerRadius = dp(CARD_CORNER_DP).toFloat()
    setStroke(dp(1), Outline.toArgb())
}
