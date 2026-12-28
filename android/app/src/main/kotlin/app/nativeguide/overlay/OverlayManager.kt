package app.nativeguide.overlay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.WindowManager.LayoutParams.MATCH_PARENT
import android.view.WindowManager.LayoutParams.WRAP_CONTENT
import app.nativeguide.R
import app.nativeguide.core.contract.Bounds
import kotlin.math.roundToInt

/** Everything the controller draws over other apps. All calls are made on the main thread. */
interface OverlayPort {
    fun showBubble(state: BubbleState)
    fun showInstruction(text: String, prominent: Boolean)
    /** Removes the caption, prominent or not. The caller decides when an instruction's step has ended. */
    fun clearInstruction()
    fun highlight(bounds: Bounds)
    fun clearHighlight()
    fun showConnectionProblem()
    fun showMicrophoneProblem()
    fun showVoiceUnsupported()
    fun showGoalConfirmation(
        transcript: String,
        labels: ConfirmationLabels,
        onConfirm: () -> Unit,
        onReject: () -> Unit,
    )
    fun clearGoalConfirmation()
    fun showVoiceMessage(text: String)
    fun removeAll()
}

internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

internal fun Context.sp(value: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

/** [OverlayPort] on accessibility overlay windows. [onTap] and [onLongPress] come from the bubble. */
class OverlayManager(
    private val service: AccessibilityService,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit,
) : OverlayPort {
    private val windows: WindowManager = service.getSystemService(WindowManager::class.java)

    private var spotlight: SpotlightView? = null
    private var bubble: BubbleView? = null
    private var caption: CaptionView? = null
    private var card: ConfirmationCard? = null
    private var highlighted: Bounds? = null

    // Where the bubble is, kept while its window is removed. While dragging, x is measured from the left.
    private var bubbleOnRight = true
    private var bubbleX = 0
    private var bubbleY = service.resources.displayMetrics.heightPixels / 3
    private var dragStartX = 0
    private var dragStartY = 0

    private val bubbleParams = params(WRAP_CONTENT, WRAP_CONTENT, LayoutParams.FLAG_NOT_FOCUSABLE)
    // Never touchable, so a caption lying over the target does not block the user's tap.
    private val captionParams = params(
        MATCH_PARENT,
        WRAP_CONTENT,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
    )

    override fun showBubble(state: BubbleState) {
        val existing = bubble
        if (existing != null) {
            existing.state = state
            return
        }
        val view = BubbleView(service, ::startDrag, ::drag, ::release).apply {
            this.state = state
            setOnClickListener { onTap() }
            setOnLongClickListener {
                onLongPress()
                true
            }
        }
        placeBubble()
        windows.addView(view, bubbleParams)
        bubble = view
    }

    override fun showInstruction(text: String, prominent: Boolean) {
        val existing = caption
        val view = existing ?: CaptionView(service)
        view.show(text, prominent)
        // Placed on every message: a longer one may now reach the highlighted target.
        placeCaption(view)
        if (existing == null) {
            windows.addView(view, captionParams)
            caption = view
        } else {
            windows.updateViewLayout(view, captionParams)
        }
    }

    override fun clearInstruction() {
        remove(caption)
        caption = null
    }

    override fun highlight(bounds: Bounds) {
        highlighted = bounds
        repositionCaption()
        spotlight?.let {
            it.target = bounds
            return
        }
        val view = SpotlightView(service).apply { target = bounds }
        windows.addView(view, spotlightParams())
        spotlight = view
        // Windows of one type stack in the order added: keep the controls above the dim.
        raise(caption, captionParams)
        raise(card, cardParams())
        raise(bubble, bubbleParams)
    }

    override fun clearHighlight() {
        remove(spotlight)
        spotlight = null
        highlighted = null
        repositionCaption()
    }

    override fun showConnectionProblem() = showMessage(R.string.connection_problem)

    override fun showMicrophoneProblem() = showMessage(R.string.mic_unavailable)

    override fun showVoiceUnsupported() = showMessage(R.string.voice_unsupported)

    override fun showGoalConfirmation(
        transcript: String,
        labels: ConfirmationLabels,
        onConfirm: () -> Unit,
        onReject: () -> Unit,
    ) {
        clearGoalConfirmation()
        clearInstruction()
        val view = ConfirmationCard(service, transcript, labels, onConfirm, onReject)
        windows.addView(view, cardParams())
        card = view
    }

    override fun clearGoalConfirmation() {
        remove(card)
        card = null
    }

    override fun showVoiceMessage(text: String) = showInstruction(text, prominent = true)

    override fun removeAll() {
        clearHighlight()
        clearInstruction()
        clearGoalConfirmation()
        remove(bubble)
        bubble = null
    }

    private fun showMessage(id: Int) = showInstruction(service.getString(id), prominent = true)

    private fun remove(view: View?) {
        if (view != null) windows.removeView(view)
    }

    private fun raise(view: View?, params: LayoutParams) {
        if (view == null) return
        windows.removeView(view)
        windows.addView(view, params)
    }

    private fun startDrag() {
        val view = bubble ?: return
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        dragStartX = location[0]
        dragStartY = bubbleY
        bubbleOnRight = false
        bubbleX = dragStartX
    }

    private fun drag(dx: Int, dy: Int) {
        val view = bubble ?: return
        val metrics = service.resources.displayMetrics
        bubbleX = (dragStartX + dx).coerceIn(0, (metrics.widthPixels - view.width).coerceAtLeast(0))
        bubbleY = (dragStartY + dy).coerceIn(0, (metrics.heightPixels - view.height).coerceAtLeast(0))
        placeBubble()
        windows.updateViewLayout(view, bubbleParams)
    }

    private fun release() {
        val view = bubble ?: return
        val screenWidth = service.resources.displayMetrics.widthPixels
        bubbleOnRight = EdgeSnap.snapX(bubbleX + view.width / 2, screenWidth, view.width) != 0
        bubbleX = 0
        placeBubble()
        windows.updateViewLayout(view, bubbleParams)
        repositionCaption()
    }

    // Anchored to the snapped edge, so a bubble that grows for its label stays on screen.
    @SuppressLint("RtlHardcoded")
    private fun placeBubble() {
        bubbleParams.gravity = Gravity.TOP or if (bubbleOnRight) Gravity.RIGHT else Gravity.LEFT
        bubbleParams.x = bubbleX
        bubbleParams.y = bubbleY
    }

    private fun repositionCaption() {
        val view = caption ?: return
        placeCaption(view)
        windows.updateViewLayout(view, captionParams)
    }

    /**
     * Below a bubble in the top half of the screen, above one in the bottom half, unless that would
     * cover the highlighted target.
     */
    private fun placeCaption(view: CaptionView) {
        val metrics = service.resources.displayMetrics
        captionParams.width = metrics.widthPixels - 2 * service.dp(16)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(captionParams.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val window = CaptionPlacement.window(
            target = highlighted,
            originY = frameTop(),
            marginPx = service.dp(SPOTLIGHT_MARGIN_DP),
            bubbleY = bubbleY,
            bubbleHeight = bubble?.height?.takeIf { it > 0 } ?: service.dp(56),
            captionHeight = view.measuredHeight,
            gapPx = service.dp(8),
            screenHeight = metrics.heightPixels,
        )
        captionParams.gravity = (if (window.atTop) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
        captionParams.y = window.y
    }

    /** The screen y where the overlay windows' frame starts, read from the bubble; 0 before layout. */
    private fun frameTop(): Int {
        val view = bubble?.takeIf { it.isLaidOut } ?: return 0
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return (location[1] - bubbleY).coerceAtLeast(0)
    }

    private fun cardParams(): LayoutParams =
        params(MATCH_PARENT, WRAP_CONTENT, LayoutParams.FLAG_NOT_FOCUSABLE).apply { gravity = Gravity.BOTTOM }

    private fun spotlightParams(): LayoutParams = params(
        MATCH_PARENT,
        MATCH_PARENT,
        LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
    ).apply {
        // Cover the status bar and cutout too; the view corrects for whatever origin it ends up with.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
    }

    private fun params(width: Int, height: Int, flags: Int) = LayoutParams(
        width,
        height,
        LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }
}
