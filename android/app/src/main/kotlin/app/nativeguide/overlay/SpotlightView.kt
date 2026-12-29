package app.nativeguide.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.provider.Settings
import android.view.View
import androidx.compose.ui.graphics.toArgb
import app.nativeguide.core.contract.Bounds
import app.nativeguide.ui.theme.Amber500
import app.nativeguide.ui.theme.Slate900

private const val DIM_ALPHA = 102 // 40%
internal const val SPOTLIGHT_MARGIN_DP = 8
internal const val SPOTLIGHT_RING_DP = 4
private const val HALO_DP = 12
private const val HALO_ALPHA = 80
private const val CORNER_DP = 12
private const val PULSE_MS = 1_200L
private const val PULSE_LOW_ALPHA = 100
private const val ARROW_DP = 56
private const val ARROW_STROKE_DP = 6
private const val ARROW_HALO_DP = 12
private const val ARROW_HALO_ALPHA = 140

/**
 * Dims the screen except the target, which gets an amber ring and soft halo. A scroll step adds a
 * downward arrow inside the ring. It never takes touches.
 */
@SuppressLint("ViewConstructor")
internal class SpotlightView(context: Context) : View(context) {
    private val location = IntArray(2)
    private val hole = RectF()
    private val dim = (Slate900.toArgb() and 0x00FFFFFF) or (DIM_ALPHA shl 24)
    private val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(SPOTLIGHT_RING_DP).toFloat()
        color = Amber500.toArgb()
    }
    // A wider faint stroke under the ring, so the edge reads softly on light and dark screens.
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(HALO_DP).toFloat()
        color = Amber500.toArgb()
        alpha = HALO_ALPHA
    }
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(ARROW_STROKE_DP).toFloat()
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Amber500.toArgb()
    }
    // A dark, wider stroke under the arrow, so it reads on light list rows too.
    private val arrowHalo = Paint(arrow).apply {
        strokeWidth = context.dp(ARROW_HALO_DP).toFloat()
        color = Slate900.toArgb()
        alpha = ARROW_HALO_ALPHA
    }
    private val arrowPath = Path()
    private var pulse: ValueAnimator? = null

    var target: Bounds? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Draws a downward arrow inside the ring: the step asks the user to scroll this list. */
    var scrollCue: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    init {
        // PorterDuff.Mode.CLEAR needs a software layer to cut through the dim.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        if (!SpotlightGeometry.pulseEnabled(scale)) return
        pulse = ValueAnimator.ofInt(255, PULSE_LOW_ALPHA, 255).apply {
            duration = PULSE_MS
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                ring.alpha = it.animatedValue as Int
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        pulse?.cancel()
        pulse = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val bounds = target ?: return
        // The window may start below the status bar or beside a cutout: convert by its real origin.
        getLocationOnScreen(location)
        val cutout = SpotlightGeometry.cutout(
            bounds, location[0], location[1], context.dp(SPOTLIGHT_MARGIN_DP), width, height,
        ) ?: return
        hole.set(cutout.left.toFloat(), cutout.top.toFloat(), cutout.right.toFloat(), cutout.bottom.toFloat())
        val corner = context.dp(CORNER_DP).toFloat()
        canvas.drawColor(dim)
        canvas.drawRoundRect(hole, corner, corner, clear)
        canvas.drawRoundRect(hole, corner, corner, halo)
        canvas.drawRoundRect(hole, corner, corner, ring)
        if (scrollCue) SpotlightGeometry.scrollArrow(cutout, context.dp(ARROW_DP))?.let { drawArrow(canvas, it) }
    }

    private fun drawArrow(canvas: Canvas, shape: ScrollArrow) {
        val x = shape.x.toFloat()
        val tip = shape.tip.toFloat()
        val half = shape.halfWidth.toFloat()
        arrowPath.reset()
        arrowPath.moveTo(x, shape.top.toFloat())
        arrowPath.lineTo(x, tip)
        arrowPath.moveTo(x - half, tip - half)
        arrowPath.lineTo(x, tip)
        arrowPath.lineTo(x + half, tip - half)
        canvas.drawPath(arrowPath, arrowHalo)
        canvas.drawPath(arrowPath, arrow)
    }
}
