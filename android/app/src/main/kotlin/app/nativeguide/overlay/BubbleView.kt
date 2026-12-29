package app.nativeguide.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import androidx.compose.ui.graphics.toArgb
import app.nativeguide.R
import app.nativeguide.ui.theme.Amber500
import app.nativeguide.ui.theme.OnPrimary
import app.nativeguide.ui.theme.Teal700
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private const val MIN_SIZE_DP = 64
private const val LABEL_SP = 14f
private const val LABEL_PADDING_DP = 12
private const val MARK_DP = 48
private const val LABELLED_MARK_DP = 36
private const val RING_DP = 3
private const val CYCLE_MS = 1_200L

/**
 * The floating teal circle: the brand mark, and the state's label unless idle. Listening pulses an
 * amber ring, thinking turns a progress arc, speaking sends out sound waves and waiting holds a
 * steady ring; with system animations off these are still. A tap clicks, a long press long-clicks,
 * and a drag moves the window through [onDrag] and [onRelease], which gets the bubble's centre on
 * screen where the finger let go, and whether the system cancelled the touch instead (Feature G).
 */
@SuppressLint("ViewConstructor")
internal class BubbleView(
    context: Context,
    private val onDragStart: () -> Unit,
    private val onDrag: (dx: Int, dy: Int) -> Unit,
    private val onRelease: (centreX: Int, centreY: Int, cancelled: Boolean) -> Unit,
) : View(context) {
    private val circle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Teal700.toArgb() }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = context.dp(RING_DP).toFloat()
    }
    // The mark's teal square matches the circle, so only its speech bubble and ring show.
    private val mark = context.getDrawable(R.drawable.ic_brand_mark)!!
    private var cycle: ValueAnimator? = null
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = OnPrimary.toArgb()
        textAlign = Paint.Align.CENTER
        textSize = context.sp(LABEL_SP)
    }
    private val shape = RectF()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f

    /** Where the finger went down inside the bubble, to find the bubble's centre from the finger. */
    private var touchX = 0f
    private var touchY = 0f
    private var dragging = false
    private var longPressed = false
    private val longPress = Runnable {
        longPressed = true
        performLongClick()
    }

    private var label: String? = null

    var state: BubbleState = BubbleState.IDLE
        set(value) {
            field = value
            label = when (value) {
                BubbleState.IDLE -> null
                BubbleState.LISTENING -> context.getString(R.string.bubble_listening)
                BubbleState.THINKING -> context.getString(R.string.bubble_thinking)
                BubbleState.SPEAKING -> context.getString(R.string.bubble_speaking)
                BubbleState.WAITING -> context.getString(R.string.bubble_waiting)
            }
            contentDescription = listOfNotNull(context.getString(R.string.app_name), label).joinToString(", ")
            requestLayout()
            updateAnimation()
            invalidate()
        }

    init {
        state = BubbleState.IDLE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val labelWidth = label?.let { ceil(text.measureText(it)).toInt() + 2 * context.dp(LABEL_PADDING_DP) } ?: 0
        val size = max(context.dp(MIN_SIZE_DP), labelWidth)
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        val centre = width / 2f
        canvas.drawCircle(centre, height / 2f, width / 2f, circle)
        val current = label
        val markY = if (current == null) height / 2f else height * 0.38f
        drawState(canvas, markY)
        val half = context.dp(if (current == null) MARK_DP else LABELLED_MARK_DP) / 2
        mark.setBounds(centre.toInt() - half, markY.toInt() - half, centre.toInt() + half, markY.toInt() + half)
        mark.draw(canvas)
        if (current != null) canvas.drawText(current, centre, height * 0.76f, text)
    }

    private fun drawState(canvas: Canvas, markY: Float) {
        // Null when animations are off: each state then draws one still frame.
        val phase = cycle?.animatedValue as Float?
        val centre = width / 2f
        val edge = min(width, height) / 2f - stroke.strokeWidth
        when (state) {
            BubbleState.IDLE -> Unit
            BubbleState.LISTENING -> {
                val swell = phase?.let { sin(it * Math.PI).toFloat() } ?: 1f
                stroke.color = Amber500.toArgb()
                stroke.alpha = (90 + 165 * swell).toInt()
                canvas.drawCircle(centre, height / 2f, edge - context.dp(3) * (1 - swell), stroke)
            }
            BubbleState.THINKING -> {
                shape.set(centre - edge, height / 2f - edge, centre + edge, height / 2f + edge)
                stroke.color = OnPrimary.toArgb()
                stroke.alpha = 60
                canvas.drawOval(shape, stroke)
                stroke.color = Amber500.toArgb()
                canvas.drawArc(shape, (phase ?: 0f) * 360f - 90f, 100f, false, stroke)
            }
            BubbleState.SPEAKING -> {
                stroke.color = OnPrimary.toArgb()
                // Two arcs on each side of the mark, brightening from the inner one outwards.
                for (wave in 0..1) {
                    val radius = context.dp(20 + 6 * wave).toFloat()
                    val swell = phase?.let { sin((it - wave * 0.25f) * 2 * Math.PI).toFloat() } ?: 1f
                    stroke.alpha = (150 + 105 * swell).toInt()
                    shape.set(centre - radius, markY - radius, centre + radius, markY + radius)
                    canvas.drawArc(shape, -28f, 56f, false, stroke)
                    canvas.drawArc(shape, 152f, 56f, false, stroke)
                }
            }
            BubbleState.WAITING -> {
                stroke.color = Amber500.toArgb()
                canvas.drawCircle(centre, height / 2f, edge, stroke)
            }
        }
    }

    /** Runs only while attached, in a moving state, with system animations on; redraws only. */
    private fun updateAnimation() {
        val moving = state == BubbleState.LISTENING || state == BubbleState.THINKING || state == BubbleState.SPEAKING
        val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        if (!moving || !isAttachedToWindow || !SpotlightGeometry.pulseEnabled(scale)) {
            cycle?.cancel()
            cycle = null
        } else if (cycle == null) {
            cycle = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = CYCLE_MS
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { invalidate() }
                start()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimation()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                touchX = event.x
                touchY = event.y
                dragging = false
                longPressed = false
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!dragging && !longPressed && (abs(dx) > slop || abs(dy) > slop)) {
                    dragging = true
                    removeCallbacks(longPress)
                    onDragStart()
                }
                if (dragging) onDrag(dx.toInt(), dy.toInt())
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (dragging) release(event, cancelled = false) else if (!longPressed) performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (dragging) release(event, cancelled = true)
            }
        }
        return true
    }

    private fun release(event: MotionEvent, cancelled: Boolean) {
        dragging = false
        onRelease(
            (event.rawX + width / 2f - touchX).toInt(),
            (event.rawY + height / 2f - touchY).toInt(),
            cancelled,
        )
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDetachedFromWindow() {
        removeCallbacks(longPress)
        cycle?.cancel()
        cycle = null
        super.onDetachedFromWindow()
    }
}
