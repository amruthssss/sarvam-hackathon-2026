package app.nativeguide.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.ui.graphics.toArgb
import app.nativeguide.R
import app.nativeguide.ui.theme.OnPrimary
import app.nativeguide.ui.theme.Teal700
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

private const val MIN_SIZE_DP = 56
private const val LABEL_SP = 14f
private const val LABEL_PADDING_DP = 10

/**
 * The floating teal circle: a white microphone, and the state's label unless idle. A tap clicks, a
 * long press long-clicks, and a drag moves the window through [onDrag] and [onRelease].
 */
@SuppressLint("ViewConstructor")
internal class BubbleView(
    context: Context,
    private val onDragStart: () -> Unit,
    private val onDrag: (dx: Int, dy: Int) -> Unit,
    private val onRelease: () -> Unit,
) : View(context) {
    private val circle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Teal700.toArgb() }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = OnPrimary.toArgb()
        strokeCap = Paint.Cap.ROUND
        strokeWidth = context.dp(2).toFloat()
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = OnPrimary.toArgb()
        textAlign = Paint.Align.CENTER
        textSize = context.sp(LABEL_SP)
    }
    private val shape = RectF()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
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
        drawMicrophone(canvas, centre, if (current == null) height / 2f else height * 0.38f)
        if (current != null) canvas.drawText(current, centre, height * 0.76f, text)
    }

    private fun drawMicrophone(canvas: Canvas, x: Float, y: Float) {
        val unit = context.dp(1).toFloat()
        icon.style = Paint.Style.FILL
        shape.set(x - 4 * unit, y - 11 * unit, x + 4 * unit, y + 3 * unit)
        canvas.drawRoundRect(shape, 4 * unit, 4 * unit, icon)
        icon.style = Paint.Style.STROKE
        shape.set(x - 8 * unit, y - 8 * unit, x + 8 * unit, y + 7 * unit)
        canvas.drawArc(shape, 0f, 180f, false, icon)
        canvas.drawLine(x, y + 7 * unit, x, y + 11 * unit, icon)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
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
                if (dragging) onRelease() else if (!longPressed) performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (dragging) onRelease()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDetachedFromWindow() {
        removeCallbacks(longPress)
        super.onDetachedFromWindow()
    }
}
