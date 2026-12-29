package app.nativeguide.overlay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.WindowManager.LayoutParams.MATCH_PARENT
import android.view.WindowManager.LayoutParams.WRAP_CONTENT
import android.widget.TextView
import android.widget.Toast
import androidx.compose.ui.graphics.toArgb
import app.nativeguide.R
import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.screen.WindowKind
import app.nativeguide.screen.WindowKinds
import app.nativeguide.ui.theme.OnPrimary
import app.nativeguide.ui.theme.Red700
import app.nativeguide.ui.theme.Slate700
import kotlin.math.roundToInt

/** Everything the controller draws over other apps. All calls are made on the main thread. */
interface OverlayPort {
    fun showBubble(state: BubbleState)
    /**
     * [onReplay], when given, adds a replay button to the caption: it plays the step's speech again.
     * [replayLabel] is the button's screen-reader label in the session language.
     */
    fun showInstruction(text: String, prominent: Boolean, onReplay: (() -> Unit)? = null, replayLabel: String? = null)
    /** Removes the caption, prominent or not. The caller decides when an instruction's step has ended. */
    fun clearInstruction()
    /** [scrollCue] adds a downward arrow inside the ring: the step asks the user to scroll there. */
    fun highlight(bounds: Bounds, scrollCue: Boolean)
    fun clearHighlight()
    fun showConnectionProblem()
    fun showMicrophoneProblem()
    fun showVoiceUnsupported()
    fun showGoalConfirmation(
        transcript: String,
        labels: ConfirmationLabels,
        onConfirm: () -> Unit,
        onReject: () -> Unit,
        /** When given, the card has a replay button: it plays the spoken-back transcript again. */
        onReplay: (() -> Unit)? = null,
    )
    fun clearGoalConfirmation()
    fun showVoiceMessage(text: String)
    /**
     * Item 6: the listen sheet shows with its top edge at screen y [sheetTopPx], so the bubble keeps
     * above it, or hides when there is no room; null when the sheet has gone.
     */
    fun keepBubbleOffSheet(sheetTopPx: Int?)
    /**
     * Feature B: while a task is in hand, every caption carries a Stop button with [label]; [onStop]
     * runs on a tap. Left out of a caption where it would lie near the highlighted target.
     */
    fun showStopButton(label: String, onStop: () -> Unit)
    fun clearStopButton()
    /** A short notice that goes by itself (Feature G: the bubble was hidden). */
    fun showNotice(text: String)
    fun removeAll()
}

internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

internal fun Context.sp(value: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

/**
 * [OverlayPort] on accessibility overlay windows. [onTap] and [onLongPress] come from the bubble;
 * [onDragClose] runs when the person drags the bubble onto the close target and lets go (Feature G).
 */
class OverlayManager(
    private val service: AccessibilityService,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit,
    private val onDragClose: () -> Unit = {},
) : OverlayPort, TypeCardPort {
    private val windows: WindowManager = service.getSystemService(WindowManager::class.java)

    private var spotlight: SpotlightView? = null
    private var bubble: BubbleView? = null
    private var caption: CaptionView? = null

    /** The caption's replay button (A5), in its own small window: the caption itself takes no touch. */
    private var replay: View? = null

    /** What the caption's replay button does, and its screen-reader label, while the caption offers one. */
    private var replayAction: (() -> Unit)? = null
    private var replayLabel: String? = null
    private var card: ConfirmationCard? = null
    private var highlighted: Bounds? = null

    /** A4: the typing card, placed by [TypeCardPlacement] so the field and the keyboard stay free. */
    private var typeCard: TypeCardView? = null
    private val typeCardParams = params(WRAP_CONTENT, WRAP_CONTENT, LayoutParams.FLAG_NOT_FOCUSABLE)

    // Where the bubble is, kept while its window is removed. While dragging, x is measured from the left.
    private var bubbleOnRight = true
    private var bubbleX = 0
    private var bubbleY = service.resources.displayMetrics.heightPixels / 3
    private var dragStartX = 0
    private var dragStartY = 0
    private var dragging = false

    // Item 6: what the bubble keeps off while it shows. [bubbleY] stays the person's own place, which the
    // bubble goes back to; bubbleParams.y is where it shows meanwhile.
    /** The typing card's area in the overlay frame, and its field's on screen. */
    private var typeCardArea: Bounds? = null
    private var typeFieldArea: Bounds? = null

    /** The listen sheet's top edge on screen. */
    private var sheetTop: Int? = null

    /** No spot is clear of them: the bubble is hidden and takes no touch until they go. */
    private var bubbleHidden = false

    private val bubbleParams = params(WRAP_CONTENT, WRAP_CONTENT, LayoutParams.FLAG_NOT_FOCUSABLE)
    // Never touchable, so a caption lying over the target does not block the user's tap.
    private val captionParams = params(
        MATCH_PARENT,
        WRAP_CONTENT,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
    )
    private val replayParams = service.dp(REPLAY_BUTTON_DP).let { params(it, it, LayoutParams.FLAG_NOT_FOCUSABLE) }

    /** Feature B: the caption's Stop button, in its own small window like the replay button. */
    private var stop: View? = null
    private var stopAction: (() -> Unit)? = null
    private var stopLabel: String? = null
    private val stopParams = params(WRAP_CONTENT, WRAP_CONTENT, LayoutParams.FLAG_NOT_FOCUSABLE)

    /** Feature G: the close target shown while the bubble is dragged, and whether the bubble is hidden. */
    private var closeTarget: View? = null
    private val closeParams = service.dp(CloseTarget.SIZE_DP).let {
        params(it, it, LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE)
    }
    private val visibility = BubbleVisibility()

    /** The bubble's latest state while it is hidden, shown when it comes back. */
    private var hiddenState = BubbleState.IDLE

    /** Where the bubble was before the drag that hid it: it comes back there. */
    private var preDragOnRight = true
    private var preDragY = 0

    /** The bubble's centre on screen at the drag's start, so the target can light up under it. */
    private var dragCentreX = 0
    private var dragCentreY = 0

    override fun showBubble(state: BubbleState) {
        if (visibility.hidden) {
            // Feature G: the person hid it; it comes back with this state when they open NativeGuide.
            hiddenState = state
            return
        }
        val existing = bubble
        if (existing != null) {
            existing.state = state
            // A label changes the bubble's size, which may now reach the card or the sheet (item 6).
            relayoutBubble()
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
        showOrHide(view)
        windows.addView(view, bubbleParams)
        bubble = view
    }

    override fun showInstruction(text: String, prominent: Boolean, onReplay: (() -> Unit)?, replayLabel: String?) {
        val existing = caption
        val view = existing ?: CaptionView(service)
        view.replayRoom = onReplay != null
        view.show(text, prominent)
        // Placed on every message: a longer one may now reach the highlighted target.
        placeCaptionAndStop(view)
        if (existing == null) {
            windows.addView(view, captionParams)
            caption = view
        } else {
            windows.updateViewLayout(view, captionParams)
        }
        showReplay(onReplay, replayLabel)
        layoutStop()
        stepAsideForSheet()
    }

    override fun clearInstruction() {
        showReplay(null, null)
        remove(stop)
        stop = null
        remove(caption)
        caption = null
    }

    override fun highlight(bounds: Bounds, scrollCue: Boolean) {
        highlighted = bounds
        repositionCaption()
        spotlight?.let {
            it.target = bounds
            it.scrollCue = scrollCue
            return
        }
        val view = SpotlightView(service).apply {
            target = bounds
            this.scrollCue = scrollCue
        }
        windows.addView(view, spotlightParams())
        spotlight = view
        // Windows of one type stack in the order added: keep the controls above the dim.
        raise(caption, captionParams)
        raise(replay, replayParams)
        raise(stop, stopParams)
        raise(card, cardParams())
        raise(typeCard, typeCardParams)
        raise(bubble, bubbleParams)
        stepAsideForSheet()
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
        onReplay: (() -> Unit)?,
    ) {
        clearGoalConfirmation()
        clearInstruction()
        val view = ConfirmationCard(service, transcript, labels, onConfirm, onReject, onReplay)
        windows.addView(view, cardParams())
        card = view
    }

    override fun clearGoalConfirmation() {
        remove(card)
        card = null
    }

    override fun showTypeOffer(content: TypeCardContent, onTypeMyself: () -> Unit, onTypeForMe: () -> Unit) =
        showTypeCard(
            content,
            notice = null,
            listOf(
                TypeCardAction(content.labels.typeItMyself, filled = false, onTypeMyself),
                TypeCardAction(content.labels.typeItForMe, filled = true, onTypeForMe),
            ),
        )

    override fun showTypeDone(content: TypeCardContent, notice: String?, onDone: () -> Unit) =
        showTypeCard(content, notice, listOf(TypeCardAction(content.labels.done, filled = true, onDone)))

    override fun clearTypeCard() {
        removeTypeCard()
        relayoutBubble()
    }

    /** Leaves the bubble where it is: a card that replaces this one places it again. */
    private fun removeTypeCard() {
        remove(typeCard)
        typeCard = null
        typeCardArea = null
        typeFieldArea = null
    }

    /** The card shows the step's instruction itself, so it replaces the caption, as the goal card does. */
    private fun showTypeCard(content: TypeCardContent, notice: String?, actions: List<TypeCardAction>) {
        removeTypeCard()
        clearInstruction()
        val metrics = service.resources.displayMetrics
        typeCardParams.width = metrics.widthPixels - 2 * service.dp(16)
        typeCardParams.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        typeCardParams.y = TypeCardPlacement.y(content.field, frameTop(), metrics.heightPixels, service.dp(8))
        val view = TypeCardView(service, content, notice, actions)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(typeCardParams.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val left = (metrics.widthPixels - typeCardParams.width) / 2
        typeCardArea = Bounds(left, typeCardParams.y, left + typeCardParams.width, typeCardParams.y + view.measuredHeight)
        typeFieldArea = content.field
        windows.addView(view, typeCardParams)
        typeCard = view
        // The bubble stays reachable above the card, off its buttons and its field (item 6).
        bubble?.let {
            placeBubble()
            showOrHide(it)
        }
        raise(bubble, bubbleParams)
        stepAsideForSheet()
    }

    override fun showVoiceMessage(text: String) = showInstruction(text, prominent = true)

    override fun keepBubbleOffSheet(sheetTopPx: Int?) {
        if (sheetTopPx == sheetTop) return
        sheetTop = sheetTopPx
        relayoutBubble()
        stepAsideForSheet()
    }

    /**
     * Feature B on a phone: the request sheet is an activity, so every overlay window lies above it.
     * While it shows ("Start a new task?" during a task, say), the dim, the step's caption with its
     * replay and Stop buttons, and the typing card step aside, hidden and taking no touch, so the
     * sheet's own buttons ("Keep going" among them) can be seen and reached. They come back as they
     * were when it goes. The bubble keeps off the sheet as before (item 6).
     */
    private fun stepAsideForSheet() {
        val aside = sheetTop != null
        val shown = if (aside) View.INVISIBLE else View.VISIBLE
        spotlight?.visibility = shown
        caption?.visibility = shown
        setAside(replay, replayParams, aside)
        setAside(stop, stopParams, aside)
        setAside(typeCard, typeCardParams, aside)
    }

    /** [params] stay untouchable while aside, so a button added meanwhile takes no touch either. */
    private fun setAside(view: View?, params: LayoutParams, aside: Boolean) {
        val untouchable = LayoutParams.FLAG_NOT_TOUCHABLE
        val flags = if (aside) params.flags or untouchable else params.flags and untouchable.inv()
        val changed = flags != params.flags
        params.flags = flags
        if (view == null) return
        view.visibility = if (aside) View.INVISIBLE else View.VISIBLE
        if (changed) windows.updateViewLayout(view, params)
    }

    override fun showStopButton(label: String, onStop: () -> Unit) {
        remove(stop)
        stop = null
        stopAction = onStop
        stopLabel = label
        if (caption != null) repositionCaption()
    }

    override fun clearStopButton() {
        val had = stopAction != null
        stopAction = null
        stopLabel = null
        remove(stop)
        stop = null
        if (had && caption != null) repositionCaption()
    }

    override fun showNotice(text: String) {
        Toast.makeText(service, text, Toast.LENGTH_LONG).show()
    }

    /**
     * Feature G: the person opened NativeGuide, so a bubble they hid comes back, in its latest state,
     * where it was before they dragged it away. Nothing happens when it was not hidden.
     */
    fun restoreBubble() {
        if (visibility.onOwnAppOpened()) showBubble(hiddenState)
    }

    override fun removeAll() {
        clearHighlight()
        clearStopButton()
        clearInstruction()
        clearGoalConfirmation()
        removeTypeCard()
        removeCloseTarget()
        sheetTop = null
        dragging = false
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
        preDragOnRight = bubbleOnRight
        preDragY = bubbleY
        dragCentreX = location[0] + view.width / 2
        dragCentreY = location[1] + view.height / 2
        dragStartX = location[0]
        // From where it shows, which is aside while a card or the sheet is up (item 6).
        dragStartY = bubbleParams.y
        bubbleY = dragStartY
        dragging = true
        bubbleOnRight = false
        bubbleX = dragStartX
        showCloseTarget()
    }

    private fun drag(dx: Int, dy: Int) {
        val view = bubble ?: return
        val metrics = service.resources.displayMetrics
        bubbleX = (dragStartX + dx).coerceIn(0, (metrics.widthPixels - view.width).coerceAtLeast(0))
        bubbleY = (dragStartY + dy).coerceIn(0, (metrics.heightPixels - view.height).coerceAtLeast(0))
        placeBubble()
        windows.updateViewLayout(view, bubbleParams)
        // The target lights up while letting go would hide the bubble.
        val target = closeTargetBounds()
        closeTarget?.isActivated = target != null &&
            CloseTarget.isOver(target, dragCentreX + dx, dragCentreY + dy, service.dp(CloseTarget.SLOP_DP))
    }

    /**
     * The drag ended with the bubble's centre at ([centreX], [centreY]) on screen. Let go over the
     * close target, the bubble hides and [onDragClose] runs (Feature G); anywhere else, or when the
     * system cancelled the touch, it snaps to an edge as before.
     */
    private fun release(centreX: Int, centreY: Int, cancelled: Boolean) {
        val view = bubble ?: return
        val target = closeTargetBounds()
        removeCloseTarget()
        if (!cancelled && target != null && visibility.release(target, centreX, centreY, service.dp(CloseTarget.SLOP_DP))) {
            hiddenState = view.state
            bubbleOnRight = preDragOnRight
            bubbleY = preDragY
            bubbleX = 0
            dragging = false
            remove(view)
            bubble = null
            onDragClose()
            return
        }
        val screenWidth = service.resources.displayMetrics.widthPixels
        bubbleOnRight = EdgeSnap.snapX(bubbleX + view.width / 2, screenWidth, view.width) != 0
        bubbleX = 0
        dragging = false
        placeBubble()
        showOrHide(view)
        windows.updateViewLayout(view, bubbleParams)
        repositionCaption()
    }

    /** Feature G: the round close target at the bottom centre, above the navigation bar; it takes no touch. */
    private fun showCloseTarget() {
        if (closeTarget != null) return
        closeParams.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        closeParams.y = service.dp(CloseTarget.MARGIN_DP)
        val view = service.closeTargetView()
        windows.addView(view, closeParams)
        closeTarget = view
    }

    private fun removeCloseTarget() {
        remove(closeTarget)
        closeTarget = null
    }

    /** The close target on screen: where it was laid out, else where it is placed; null when not shown. */
    private fun closeTargetBounds(): Bounds? {
        val view = closeTarget ?: return null
        if (view.isLaidOut && view.width > 0) {
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            return Bounds(location[0], location[1], location[0] + view.width, location[1] + view.height)
        }
        val metrics = service.resources.displayMetrics
        return CloseTarget.bounds(
            metrics.widthPixels,
            metrics.heightPixels,
            service.dp(CloseTarget.SIZE_DP),
            service.dp(CloseTarget.MARGIN_DP),
        )
    }

    // Anchored to the snapped edge, so a bubble that grows for its label stays on screen.
    @SuppressLint("RtlHardcoded")
    private fun placeBubble() {
        bubbleParams.gravity = Gravity.TOP or if (bubbleOnRight) Gravity.RIGHT else Gravity.LEFT
        bubbleParams.x = bubbleX
        // Item 6: off the typing card and the sheet; the person's own drag goes where they put it.
        val areas = if (dragging) emptyList() else keepClear()
        val top = if (areas.isEmpty()) bubbleY else clearTop(areas)
        bubbleHidden = top == null
        // A hidden bubble keeps its place, which frameTop() reads.
        if (top != null) bubbleParams.y = top
        bubbleParams.flags = if (bubbleHidden) {
            bubbleParams.flags or LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            bubbleParams.flags and LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
    }

    private fun showOrHide(view: View) {
        view.visibility = if (bubbleHidden) View.INVISIBLE else View.VISIBLE
    }

    /** Item 6: moves, hides or shows the bubble when what it keeps off, or its size, changes. */
    private fun relayoutBubble() {
        val view = bubble ?: return
        val y = bubbleParams.y
        val flags = bubbleParams.flags
        placeBubble()
        showOrHide(view)
        if (bubbleParams.y != y || bubbleParams.flags != flags) windows.updateViewLayout(view, bubbleParams)
    }

    /**
     * The typing card and its field, the listen sheet and, while one of those shows, the keyboard (M1),
     * in the overlay frame; empty when no card, field or sheet shows.
     */
    private fun keepClear(): List<Bounds> {
        if (typeCardArea == null && typeFieldArea == null && sheetTop == null) return emptyList()
        val metrics = service.resources.displayMetrics
        return BubblePlacement.areas(
            card = typeCardArea,
            fieldOnScreen = typeFieldArea,
            sheetTopOnScreen = sheetTop,
            keyboardOnScreen = keyboardOnScreen(),
            frameTop = frameTop(),
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
        )
    }

    /** The keyboard's window on screen, when one shows; only its bounds are read, never its content. */
    private fun keyboardOnScreen(): Bounds? = try {
        service.windows.firstOrNull { WindowKinds.of(it.type) == WindowKind.INPUT_METHOD }?.let {
            val rect = Rect()
            it.getBoundsInScreen(rect)
            if (rect.isEmpty) null else Bounds(rect.left, rect.top, rect.right, rect.bottom)
        }
    } catch (e: RuntimeException) {
        null // the window list can fail while the service connects or disconnects
    }

    /** Where [BubblePlacement] puts the bubble, on its edge, clear of [areas]; null when nowhere is. */
    private fun clearTop(areas: List<Bounds>): Int? {
        val metrics = service.resources.displayMetrics
        // The size it is about to have: a new label is measured before the next layout.
        val size = bubble?.let {
            val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            it.measure(any, any)
            it.measuredHeight
        } ?: service.dp(64)
        val right = if (bubbleOnRight) metrics.widthPixels - bubbleX else bubbleX + size
        return BubblePlacement.top(
            preferredTop = bubbleY,
            left = right - size,
            right = right,
            sizePx = size,
            keepClear = areas,
            gapPx = service.dp(8),
            minTop = 0,
            maxTop = metrics.heightPixels - size,
        )
    }

    private fun repositionCaption() {
        val view = caption ?: return
        placeCaptionAndStop(view)
        windows.updateViewLayout(view, captionParams)
        layoutReplay(view)
        layoutStop()
        stepAsideForSheet()
    }

    /**
     * Feature B: places the caption with room for the Stop button while a task is in hand, and the
     * button in [stopParams]. Where the button would lie near the highlighted target, the caption is
     * placed again without the room and shows no button.
     */
    private fun placeCaptionAndStop(view: CaptionView) {
        view.stopRoom = stopAction != null
        placeCaption(view)
        if (view.stopRoom && !placeStop(view)) {
            view.stopRoom = false
            placeCaption(view)
        }
    }

    /** Adds, moves or removes the Stop button as the caption and the target move. */
    private fun layoutStop() {
        val view = caption
        val action = stopAction
        if (view == null || action == null || !view.stopRoom) {
            remove(stop)
            stop = null
            return
        }
        val button = stop
        if (button == null) {
            stop = service.stopButton(stopLabel.orEmpty(), action).also { windows.addView(it, stopParams) }
        } else {
            windows.updateViewLayout(button, stopParams)
        }
    }

    /**
     * Sets [stopParams] in the caption's bottom band, lined up with its words, where [StopPlacement]
     * finds it clear of the highlighted target, its ring and its scroll arrow. False when it is not.
     */
    @SuppressLint("RtlHardcoded")
    private fun placeStop(view: CaptionView): Boolean {
        val metrics = service.resources.displayMetrics
        val label = stopLabel.orEmpty()
        val probe = service.stopButton(label) {}
        val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        probe.measure(any, any)
        val atTop = (captionParams.gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.TOP
        val origin = frameTop()
        val left = (metrics.widthPixels - captionParams.width) / 2
        val top = if (atTop) origin + captionParams.y else metrics.heightPixels - captionParams.y - view.measuredHeight
        val bottom = top + view.measuredHeight.coerceAtLeast(1)
        val spot = StopPlacement.spot(
            caption = Bounds(left, top, left + captionParams.width, bottom),
            target = highlighted,
            clearancePx = service.dp(SPOTLIGHT_MARGIN_DP + SPOTLIGHT_RING_DP),
            widthPx = probe.measuredWidth,
            heightPx = probe.measuredHeight.coerceAtLeast(service.dp(STOP_BUTTON_DP)),
            startInsetPx = service.dp(CAPTION_TEXT_START_DP),
            bottomInsetPx = service.dp(STOP_INSET_DP),
            slackPx = if (atTop) 0 else service.dp(REPLAY_FRAME_SLACK_DP),
        ) ?: return false
        stopParams.gravity = (if (atTop) Gravity.TOP else Gravity.BOTTOM) or Gravity.LEFT
        stopParams.x = spot.left
        stopParams.y = if (atTop) spot.top - origin else captionParams.y + (bottom - spot.bottom)
        return true
    }

    private fun showReplay(onReplay: (() -> Unit)?, label: String?) {
        remove(replay)
        replay = null
        replayAction = onReplay
        replayLabel = label
        caption?.let(::layoutReplay)
    }

    /** Adds, moves or removes the caption's replay button as the caption and the target move. */
    private fun layoutReplay(view: CaptionView) {
        val action = replayAction
        if (action == null || !placeReplay(view)) {
            remove(replay)
            replay = null
            return
        }
        val button = replay
        if (button == null) {
            val label = replayLabel ?: service.getString(R.string.replay)
            replay = service.replayButton(action, label).also { windows.addView(it, replayParams) }
        } else {
            windows.updateViewLayout(button, replayParams)
        }
    }

    /**
     * Sets [replayParams] on the caption's end edge, where [ReplayPlacement] finds a spot clear of the
     * highlighted target, its ring and its scroll arrow. The caption alone does not keep the button off
     * the target: a tall target such as a scroll list can lie under the caption wherever it goes, and
     * the button takes touches. False when no spot is clear: the caption then has no replay button
     * (the confirmation card keeps its own). A caption anchored to the bottom is placed from the
     * frame's bottom, which is only estimated here, so its clearance allows [REPLAY_FRAME_SLACK_DP].
     */
    @SuppressLint("RtlHardcoded")
    private fun placeReplay(view: CaptionView): Boolean {
        val metrics = service.resources.displayMetrics
        val atTop = (captionParams.gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.TOP
        val origin = frameTop()
        val left = (metrics.widthPixels - captionParams.width) / 2
        val top = if (atTop) origin + captionParams.y else metrics.heightPixels - captionParams.y - view.measuredHeight
        val bottom = top + view.measuredHeight.coerceAtLeast(1)
        val spot = ReplayPlacement.spot(
            caption = Bounds(left, top, left + captionParams.width, bottom),
            target = highlighted,
            clearancePx = service.dp(SPOTLIGHT_MARGIN_DP + SPOTLIGHT_RING_DP),
            sizePx = service.dp(REPLAY_BUTTON_DP),
            insetPx = service.dp(REPLAY_INSET_DP),
            slackPx = if (atTop) 0 else service.dp(REPLAY_FRAME_SLACK_DP),
        ) ?: return false
        replayParams.gravity = (if (atTop) Gravity.TOP else Gravity.BOTTOM) or Gravity.RIGHT
        replayParams.x = metrics.widthPixels - spot.right
        replayParams.y = if (atTop) spot.top - origin else captionParams.y + (bottom - spot.bottom)
        return true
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
            bubbleY = bubbleParams.y,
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
        // Where the bubble shows, which is aside from bubbleY while a card or the sheet is up (item 6).
        return (location[1] - bubbleParams.y).coerceAtLeast(0)
    }

    /** Feature G: a round target with a cross; it turns red while the bubble is over it ([View.isActivated]). */
    private fun Context.closeTargetView(): View = TextView(this).apply {
        text = "\u2715"
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(OnPrimary.toArgb())
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val idle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Slate700.toArgb())
            setStroke(dp(2), OnPrimary.toArgb())
        }
        val hot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Red700.toArgb())
            setStroke(dp(3), OnPrimary.toArgb())
        }
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_activated), hot)
            addState(intArrayOf(), idle)
        }
        elevation = dp(4).toFloat()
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
