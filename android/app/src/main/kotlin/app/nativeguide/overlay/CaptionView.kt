package app.nativeguide.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import app.nativeguide.ui.theme.Card
import app.nativeguide.ui.theme.Outline
import app.nativeguide.ui.theme.Slate900

private const val BODY_SP = 18f
private const val PROMINENT_SP = 22f

/** A white card holding one instruction or message. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
internal class CaptionView(context: Context) : TextView(context) {
    init {
        background = context.cardBackground()
        setTextColor(Slate900.toArgb())
        val padding = context.dp(16)
        setPadding(padding, padding, padding, padding)
        elevation = context.dp(3).toFloat()
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    fun show(message: String, prominent: Boolean) {
        text = message
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (prominent) PROMINENT_SP else BODY_SP)
        typeface = if (prominent) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
}

/** The shared solid white card with a thin outline. */
internal fun Context.cardBackground(): GradientDrawable = GradientDrawable().apply {
    setColor(Card.toArgb())
    cornerRadius = dp(12).toFloat()
    setStroke(dp(1), Outline.toArgb())
}
