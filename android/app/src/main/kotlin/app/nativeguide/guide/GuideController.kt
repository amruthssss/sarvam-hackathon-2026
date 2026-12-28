package app.nativeguide.guide

import app.nativeguide.audio.ClipTracker
import app.nativeguide.audio.ListenSheetPort
import app.nativeguide.audio.PlaybackWatchdog
import app.nativeguide.audio.PlayerPort
import app.nativeguide.audio.RecorderPort
import app.nativeguide.audio.StartResult
import app.nativeguide.core.contract.CancelTranscriptionRequest
import app.nativeguide.core.contract.ConfirmedGoal
import app.nativeguide.core.contract.DoneWhenKind
import app.nativeguide.core.contract.Language
import app.nativeguide.core.contract.LastStep
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.StepRequest
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.contract.TranscribeRequest
import app.nativeguide.core.contract.TranscribeResponse
import app.nativeguide.core.contract.TranscribeStatus
import app.nativeguide.core.screen.BlockKind
import app.nativeguide.core.screen.Blocked
import app.nativeguide.core.screen.ScreenObservation
import app.nativeguide.core.screen.ScreenRead
import app.nativeguide.core.session.Effect
import app.nativeguide.core.session.Phase
import app.nativeguide.core.session.SessionEvent
import app.nativeguide.core.session.SessionMachine
import app.nativeguide.core.session.SessionState
import app.nativeguide.net.ApiResult
import app.nativeguide.net.GuideApi
import app.nativeguide.overlay.BubbleState
import app.nativeguide.overlay.ConfirmationLabels
import app.nativeguide.overlay.ConfirmationText
import app.nativeguide.overlay.OverlayPort
import app.nativeguide.overlay.bubbleStateFor
import app.nativeguide.screen.OtpFilter
import java.util.Base64

/**
 * Runs the [SessionMachine] on the controller thread and carries out its effects through the ports,
 * in list order. Events raised while an effect list runs are queued and reduced after it, never
 * reentrantly. Plain Kotlin: every platform call goes through a port.
 *
 * A spoken goal takes two stages (P3-L). The machine's `SendStep` after a recording is held back:
 * the recording goes only to `/v1/transcribe`, with no screen, and the transcript is shown for the
 * user to confirm. Only "Yes" reads the screen and sends that held step, with the confirmed goal.
 * The screen is never read before the session's first confirmation, and audio never goes to a step.
 * A protected window (P0-1a) is never verified or sent: only the reason it was not read reaches here,
 * and a step request waits, for a limited time, until the screen is readable (P0-1a+).
 * When a step arrives the screen is read once more, as its verification baseline (P0-2b); that read
 * is never sent. Nothing here is logged.
 */
class GuideController(
    private val machine: SessionMachine,
    private val api: () -> GuideApi?,
    private val language: () -> Language,
    private val screen: ScreenPort,
    private val recorder: RecorderPort,
    private val sheet: ListenSheetPort,
    private val player: PlayerPort,
    private val overlay: OverlayPort,
    private val scheduler: Scheduler,
    private val background: Background,
    private val clock: () -> Long,
    private val newTranscriptionId: () -> String,
    private val ownPackage: String,
    private val onActiveChanged: (Boolean) -> Unit,
) {
    /** What the caption currently shows: a step's spoken instruction, or a message that stays. */
    private enum class Caption { NONE, STEP, MESSAGE }

    /** A step request held back while a protected window covers the screen, and the caption it showed. */
    private class HeldSend(val stepId: String, val sinceMs: Long) {
        var caption: String? = null
    }

    private var state = SessionState()
    val phase: Phase get() = state.phase

    /** Exposed read-only for tests. */
    val heldGoal = HeldGoal()

    /** Exposed read-only for tests. */
    val gate = GoalGate()

    private val queue = ArrayDeque<() -> Unit>()
    private var draining = false

    private var sessionId: String? = null

    /** Advanced at every session end; a background result issued in an older epoch is dropped. */
    private var epoch = 0L
    private var confirmedThisSession = false

    /** Ids of goals dropped by a failed request, cancelled on the backend when the session ends. */
    private val failedGoalIds = LinkedHashSet<String>()
    private val recreations = HashMap<String, Int>()

    /** The current recording's number; a recorder callback carrying another one is ignored. */
    private var recording = 0L

    /** A recording or its stop is in progress, so a session end must discard it. */
    private var recorderBusy = false
    private var sheetNumber = 0L
    private var sheetOpen = false
    private var sheetShown = false

    private val tracker = ClipTracker()
    private var currentClip = 0L
    private var currentClipTimeoutMs = 0L

    /** The clip a finished session lets play out; the player is stopped when it ends. */
    private var finalClip: Long? = null
    private var caption = Caption.NONE
    private var heldSend: HeldSend? = null

    private inner class Timer : Cancellable {
        lateinit var posted: Cancellable

        override fun cancel() {
            timers.remove(this)
            posted.cancel()
        }
    }

    private val timers = LinkedHashSet<Timer>()
    private var settleTimer: Cancellable? = null
    private var recheckTimer: Cancellable? = null
    private var tickTimer: Cancellable? = null
    private var watchdog: Cancellable? = null
    private var sheetTimeout: Cancellable? = null
    private var confirmTimeout: Cancellable? = null

    // ---- Inputs, all on the controller thread -----------------------------------------------

    fun onBubbleTapped() {
        val confirming = gate.state == GateState.TRANSCRIBING || gate.state == GateState.AWAITING_CONFIRMATION
        if (confirming || sheetOpen) return
        dispatch(SessionEvent.BubbleTapped)
    }

    /**
     * The user's Stop. It also clears a caption that would otherwise stay, a lasting message among
     * them. A Stop the controller raises itself before showing a message does not come through here.
     */
    fun onStopRequested() {
        dispatch(SessionEvent.StopRequested)
        enqueue(::clearCaption)
    }

    fun onScreenEvent(packageName: String?) {
        if (!guiding(state.phase) || packageName == ownPackage) return
        settleTimer?.cancel()
        settleTimer = schedule(SETTLE_QUIET_MS) {
            settleTimer = null
            if (guiding(state.phase)) onSettledRead(screen.read())
        }
    }

    /** Only a readable screen reaches the machine's verdict; a protected one only pauses the step. */
    private fun onSettledRead(observation: ScreenObservation) {
        when (observation) {
            is ScreenRead -> {
                recheckTimer?.cancel()
                recheckTimer = null
                dispatch(SessionEvent.ScreenSettled(observation.snapshot, clock()))
            }
            is Blocked -> onBlocked(observation.kind)
        }
    }

    private fun onBlocked(kind: BlockKind) {
        if (state.active?.blockedSinceMs == null) showBlockedCaption(kind)
        dispatch(SessionEvent.ScreenBlocked(clock()))
        recheckWhileBlocked()
    }

    private fun showBlockedCaption(kind: BlockKind) {
        blockedCaption(kind)?.let { text ->
            overlay.showInstruction(text, prominent = false)
            caption = Caption.STEP
        }
    }

    /** Closing the panel may raise no event, so the window is read again until it is readable. */
    private fun recheckWhileBlocked() {
        recheckTimer?.cancel()
        recheckTimer = schedule(BLOCKED_RECHECK_MS) {
            recheckTimer = null
            if (guiding(state.phase) && state.active?.blockedSinceMs != null) onSettledRead(screen.read())
        }
    }

    /** A transient or keyboard window gets no caption: the user has nothing to close. */
    private fun blockedCaption(kind: BlockKind): String? = when (kind) {
        BlockKind.SYSTEM_UI, BlockKind.SYSTEM_WINDOW -> labels().closePanel
        BlockKind.KEYGUARD -> labels().unlockPhone
        BlockKind.UNKNOWN, BlockKind.OWN_APP, BlockKind.INPUT_METHOD, BlockKind.ACCESSIBILITY_OVERLAY -> null
    }

    /** Stops everything and returns without waiting for any thread (Review Focus 3). */
    fun onServiceStopping() {
        dispatch(SessionEvent.StopRequested)
        epoch += 1
        cancelAllTimers()
        overlay.removeAll()
        sheetOpen = false
        sheet.close()
        recording += 1
        recorderBusy = false
        recorder.discard()
        tracker.invalidate()
        finalClip = null
        player.stop()
    }

    // ---- The reducer loop ---------------------------------------------------------------------

    private fun dispatch(event: SessionEvent) = enqueue { reduce(event) }

    private fun enqueue(work: () -> Unit) {
        queue.addLast(work)
        if (draining) return
        draining = true
        try {
            while (queue.isNotEmpty()) queue.removeFirst().invoke()
        } finally {
            draining = false
        }
    }

    /** Reduces [SessionEvent.StopRequested], then runs [then]. */
    private fun stopThen(then: () -> Unit) {
        enqueue { reduce(SessionEvent.StopRequested) }
        enqueue(then)
    }

    private fun reduce(event: SessionEvent) {
        val before = state
        val transition = machine.reduce(before, event)
        if (transition.state == before && transition.effects.isEmpty()) return
        state = transition.state
        val from = before.phase
        val to = state.phase
        // A step's spoken caption goes when the step ends. When the session ends with the step (Stop,
        // or a block that lasts MAX_BLOCKED_MS), every caption goes, a lasting one too.
        if (guiding(from) && (to == Phase.IDLE || !guiding(to) && caption == Caption.STEP)) clearCaption()
        if (to != Phase.WAITING) {
            tickTimer?.cancel()
            tickTimer = null
        } else if (tickTimer == null) {
            scheduleTick()
        }
        if (from != Phase.THINKING && to == Phase.THINKING) player.thinkingTone()
        for (effect in transition.effects) run(effect, from)
        refreshBubble()
    }

    private fun run(effect: Effect, from: Phase) {
        when (effect) {
            Effect.StartRecording -> startRecording()
            is Effect.SendStep ->
                when {
                    effect.withRecording && from == Phase.LISTENING -> beginTranscription(effect.stepId)
                    effect.delayMs > 0 -> schedule(effect.delayMs) { sendStep(effect.stepId, effect.lastStep) }
                    else -> sendStep(effect.stepId, effect.lastStep)
                }
            is Effect.ShowInstruction -> {
                overlay.showInstruction(effect.text, effect.prominent)
                caption = if (effect.prominent) Caption.MESSAGE else Caption.STEP
            }
            is Effect.PlayAudio -> play(effect.mp3B64)
            Effect.StopAudio -> stopAudio()
            is Effect.Highlight -> overlay.highlight(effect.bounds)
            Effect.ClearHighlight -> overlay.clearHighlight()
            Effect.ShowConnectionProblem -> {
                overlay.showConnectionProblem()
                caption = Caption.MESSAGE
            }
            Effect.StartNewSession -> {
                sessionId = null
                clearCaption()
            }
            Effect.EndSession -> endSession()
        }
    }

    private fun endSession() {
        val takenSessionId = sessionId
        sessionId = null
        epoch += 1
        cancelAllTimers()
        heldSend = null
        recording += 1
        if (recorderBusy) {
            recorderBusy = false
            recorder.discard()
        }
        closeSheet()
        overlay.clearGoalConfirmation()

        val toCancel = LinkedHashSet<String>()
        gate.reject()?.let { toCancel += it }
        heldGoal.onSessionEnded()?.let { toCancel += it.transcriptionId }
        toCancel += failedGoalIds
        failedGoalIds.clear()
        gate.reset()
        recreations.clear()
        confirmedThisSession = false

        val client = api()
        if (takenSessionId != null && client != null) {
            for (id in toCancel) {
                val request = CancelTranscriptionRequest(takenSessionId, id)
                background.run({ client.cancelTranscription(request) }) { }
            }
        }
        endPlayback()
        onActiveChanged(false)
    }

    /** A final `task_done` or `refused` clip plays out; any other session end stops the player now. */
    private fun endPlayback() {
        if (state.phase == Phase.DONE && tracker.isCurrent(currentClip)) {
            val clip = currentClip
            finalClip = clip
            watchdog = schedule(currentClipTimeoutMs) { onClipEnded(clip, byWatchdog = true) }
        } else {
            player.stop()
        }
    }

    // ---- Capture (P3-K) -----------------------------------------------------------------------

    private fun startRecording() {
        // A final clip or a spoken question may still be playing: the microphone must not record it.
        if (tracker.isCurrent(currentClip)) stopAudio()
        when {
            !recorder.isSupported() -> stopThen {
                overlay.showVoiceUnsupported()
                caption = Caption.MESSAGE
            }
            !recorder.hasPermission() -> stopThen(::showMicrophoneProblem)
            else -> when (startRecorder()) {
                StartResult.RECORDING -> Unit
                StartResult.BLOCKED -> openSheet()
                StartResult.BUSY, StartResult.NO_PERMISSION -> stopThen(::showMicrophoneProblem)
            }
        }
    }

    private fun startRecorder(): StartResult {
        val number = ++recording
        val result = recorder.start(
            onCapReached = { if (isCurrentRecording(number)) dispatch(SessionEvent.BubbleTapped) },
            onBlocked = { if (isCurrentRecording(number)) onSilenced() },
            onFailed = { if (isCurrentRecording(number)) onCaptureFailed() },
        )
        recorderBusy = result == StartResult.RECORDING
        return result
    }

    private fun isCurrentRecording(number: Long) =
        number == recording && recorderBusy && state.phase == Phase.LISTENING

    private fun onSilenced() {
        recorderBusy = false
        recorder.discard()
        if (sheetOpen) failCapture() else openSheet()
    }

    private fun onCaptureFailed() {
        recorderBusy = false
        recorder.discard()
        failCapture()
    }

    private fun failCapture() {
        closeSheet()
        stopThen(::showMicrophoneProblem)
    }

    private fun openSheet() {
        val number = ++sheetNumber
        sheetOpen = true
        sheetShown = false
        sheetTimeout = schedule(SHEET_SHOW_TIMEOUT_MS) {
            if (isOpenSheet(number) && !sheetShown) failCapture()
        }
        sheet.open(
            onShown = {
                if (isOpenSheet(number)) {
                    sheetShown = true
                    sheetTimeout?.cancel()
                }
            },
            onTapToSpeak = { if (isOpenSheet(number)) onTapToSpeak() },
            onDone = { if (isOpenSheet(number)) dispatch(SessionEvent.BubbleTapped) },
            onCancel = {
                if (isOpenSheet(number)) {
                    sheetOpen = false
                    dispatch(SessionEvent.StopRequested)
                }
            },
        )
    }

    private fun isOpenSheet(number: Long) = sheetOpen && number == sheetNumber

    /** Only the user's tap in the sheet starts a path-B recording. */
    private fun onTapToSpeak() {
        if (recorderBusy || state.phase != Phase.LISTENING) return
        if (startRecorder() != StartResult.RECORDING) failCapture()
    }

    private fun closeSheet() {
        sheetTimeout?.cancel()
        sheetTimeout = null
        if (!sheetOpen) return
        sheetOpen = false
        sheet.close()
    }

    // ---- Stage 1: transcription only, no screen -------------------------------------------------

    private fun beginTranscription(stepId: String) {
        val transcriptionId = newTranscriptionId()
        if (!gate.begin(transcriptionId, stepId)) {
            endTurn { it.tryAgain }
            return
        }
        closeSheet()
        val number = recording
        val issuedIn = epoch
        if (!recorderBusy) {
            // "Done" in the sheet before any recording started: nothing was captured.
            onStopped(number, transcriptionId, issuedIn, null)
            return
        }
        recorder.stop { wav -> onStopped(number, transcriptionId, issuedIn, wav) }
    }

    private fun onStopped(number: Long, transcriptionId: String, issuedIn: Long, wav: ByteArray?) {
        if (issuedIn != epoch || number != recording || !transcribing(transcriptionId)) return
        recorderBusy = false
        if (wav == null) {
            stopThen(::showMicrophoneProblem)
            return
        }
        transcribe(transcriptionId, wav, recreated = false)
    }

    /** [wav] is referenced only by this call chain and dropped when its result is final (P3-J). */
    private fun transcribe(transcriptionId: String, wav: ByteArray, recreated: Boolean) {
        val client = api() ?: return endTurn { it.connectionProblem }
        val issuedIn = epoch
        withSession(client, onFailed = { endTurn { it.connectionProblem } }) { sid ->
            val request = TranscribeRequest(sid, transcriptionId, language())
            background.run({ client.transcribe(request, wav) }) { result ->
                if (issuedIn == epoch && transcribing(transcriptionId)) {
                    onTranscribed(transcriptionId, wav, recreated, result)
                }
            }
        }
    }

    private fun onTranscribed(
        transcriptionId: String,
        wav: ByteArray,
        recreated: Boolean,
        result: ApiResult<TranscribeResponse>,
    ) {
        when (result) {
            is ApiResult.Ok -> {
                val response = result.value
                when (response.status) {
                    TranscribeStatus.HEARD -> {
                        val text = response.transcript
                        when {
                            // The result already belongs to this request, so another id in the body is malformed.
                            response.transcriptionId != transcriptionId -> endTurn { it.connectionProblem }
                            text.isNullOrBlank() -> endTurn { it.tryAgain }
                            else -> showConfirmation(transcriptionId, text)
                        }
                    }
                    TranscribeStatus.NOT_HEARD, TranscribeStatus.FAILED -> endTurn { it.tryAgain }
                    TranscribeStatus.WITHHELD -> endTurn { it.sayOnlyTheTask }
                }
            }
            ApiResult.SessionGone ->
                if (recreated) {
                    endTurn { it.connectionProblem }
                } else {
                    sessionId = null
                    transcribe(transcriptionId, wav, recreated = true)
                }
            is ApiResult.Failed -> endTurn { if (result.httpStatus == 409) it.tryAgain else it.connectionProblem }
        }
    }

    private fun showConfirmation(transcriptionId: String, transcript: String) {
        if (!gate.heard(transcriptionId, transcript)) return
        val issuedIn = epoch
        overlay.showGoalConfirmation(
            transcript,
            labels(),
            onConfirm = { onConfirm(issuedIn, transcriptionId) },
            onReject = { onReject(issuedIn, transcriptionId) },
        )
        caption = Caption.NONE // the card replaces any caption
        confirmTimeout = schedule(CONFIRM_TIMEOUT_MS) { onReject(issuedIn, transcriptionId) }
        refreshBubble()
    }

    // ---- Stage 2: the confirmed goal --------------------------------------------------------------

    private fun onConfirm(issuedIn: Long, transcriptionId: String) {
        if (issuedIn != epoch || gate.transcriptionId != transcriptionId) return
        val goal = gate.confirm() ?: return
        val stepId = gate.deferredStepId
        overlay.clearGoalConfirmation()
        confirmTimeout?.cancel()
        confirmTimeout = null
        heldGoal.hold(goal)
        if (!confirmedThisSession) {
            confirmedThisSession = true
            onActiveChanged(true)
        }
        refreshBubble()
        if (stepId == null || stepId != state.pendingStepId) {
            endTurn { it.tryAgain }
            return
        }
        sendStep(stepId, lastStep = null)
    }

    /** "No" or the confirmation timeout. The session end sends the cancel. */
    private fun onReject(issuedIn: Long, transcriptionId: String) {
        if (issuedIn != epoch || gate.state != GateState.AWAITING_CONFIRMATION) return
        if (gate.transcriptionId != transcriptionId) return
        endTurn { it.tryAgain }
    }

    // ---- Step requests ----------------------------------------------------------------------------

    private fun sendStep(stepId: String, lastStep: LastStep?) {
        if (state.pendingStepId != stepId) return
        if (!confirmedThisSession) {
            // Never reached: every step request follows the session's first "Yes". The screen stays unread.
            dispatch(SessionEvent.RequestFailed(stepId))
            return
        }
        // Ruling X1: a protected window is never sent, not even as an empty read. The request is held.
        when (val observation = readForStep()) {
            is Blocked -> holdSend(stepId, lastStep, observation.kind)
            is ScreenRead -> {
                endHold()
                issueStep(stepId, lastStep, heldGoal.goal, observation.snapshot)
            }
        }
    }

    /**
     * The screen for a step request, or why it may not be sent. NativeGuide never sends its own
     * window, so an own-package read counts as blocked (ruling X1).
     */
    private fun readForStep(): ScreenObservation {
        val observation = screen.read()
        val own = observation is ScreenRead && observation.snapshot.packageName == ownPackage
        return if (own) Blocked(BlockKind.OWN_APP) else observation
    }

    /**
     * Holds [stepId]'s request while a protected window covers the screen (P0-1a+): the screen is
     * read again every [BLOCKED_RECHECK_MS], and the request gives up through the existing failure
     * path once it has been held for [BLOCKED_SEND_LIMIT_MS]. A Stop or a new step ends the hold,
     * because [sendStep] then returns at once.
     */
    private fun holdSend(stepId: String, lastStep: LastStep?, kind: BlockKind) {
        val hold = heldSend?.takeIf { it.stepId == stepId } ?: HeldSend(stepId, clock()).also { heldSend = it }
        if (clock() - hold.sinceMs >= BLOCKED_SEND_LIMIT_MS) {
            heldSend = null
            onStepFailed(stepId, heldGoal.goal, conflictOrGone = false)
            return
        }
        val text = heldCaption(kind)
        if (text != null && text != hold.caption) {
            overlay.showInstruction(text, prominent = false)
            caption = Caption.STEP
            hold.caption = text
        }
        schedule(BLOCKED_RECHECK_MS) { sendStep(stepId, lastStep) }
    }

    /**
     * A held request on NativeGuide's own screen (its home screen, say) asks the user to open the app
     * they need help with (final review F4). A step paused on that screen stays silent, as do
     * NativeGuide's own overlays, which are classified [BlockKind.ACCESSIBILITY_OVERLAY].
     */
    private fun heldCaption(kind: BlockKind): String? =
        if (kind == BlockKind.OWN_APP) labels().openTheApp else blockedCaption(kind)

    /** The held request goes: the window it waited on has closed, so its caption goes too. */
    private fun endHold() {
        val hold = heldSend ?: return
        heldSend = null
        if (hold.caption != null) clearCaption()
    }

    /** [snapshot] belongs to [stepId]: a re-send after a new session carries the same one. */
    private fun issueStep(stepId: String, lastStep: LastStep?, goal: ConfirmedGoal?, snapshot: ScreenSnapshot) {
        val client = api() ?: return onStepFailed(stepId, goal, conflictOrGone = false)
        val issuedIn = epoch
        val onFailed = { if (state.pendingStepId == stepId) onStepFailed(stepId, goal, conflictOrGone = false) }
        withSession(client, onFailed) { sid ->
            val request = StepRequest(sid, stepId, language(), snapshot, lastStep, goal)
            background.run({ client.step(request) }) { result ->
                if (issuedIn == epoch && state.pendingStepId == stepId) onStepResult(request, result)
            }
        }
    }

    private fun onStepResult(request: StepRequest, result: ApiResult<StepResponse>) {
        val stepId = request.stepId
        val goal = request.confirmedGoal
        when (result) {
            is ApiResult.Ok -> accept(request, result.value)
            ApiResult.SessionGone -> {
                val used = recreations[stepId] ?: 0
                when {
                    goal != null -> onStepFailed(stepId, goal, conflictOrGone = true)
                    used < MAX_SESSION_RECREATIONS_PER_STEP -> {
                        recreations[stepId] = used + 1
                        sessionId = null
                        issueStep(stepId, request.lastStep, null, request.screen)
                    }
                    else -> dispatch(SessionEvent.RequestFailed(stepId))
                }
            }
            is ApiResult.Failed -> onStepFailed(stepId, goal, conflictOrGone = result.httpStatus == 409)
        }
    }

    private fun accept(request: StepRequest, received: StepResponse) {
        val stepId = request.stepId
        // The machine's stale filter decides too; the goal and gate change only for a response it takes.
        if (state.phase != Phase.THINKING || received.stepId != stepId) return
        recreations.remove(stepId)
        heldGoal.onResponse(received.status)
        if (gate.state == GateState.CONFIRMED && gate.deferredStepId == stepId) gate.reset()
        val response = withCheckableDoneWhen(received)
        if (response.status != StepStatus.NEXT_STEP && response.status != StepStatus.USER_INPUT) {
            dispatch(SessionEvent.StepReceived(response, request.screen, clock()))
            return
        }
        // P0-2b: a step is checked against the screen as it is now, not as it was sent. This read
        // is only a baseline: it is never sent. A protected or own window gives no baseline (X1).
        val fresh = readForStep()
        val baseline = (fresh as? ScreenRead)?.snapshot
        dispatch(SessionEvent.StepReceived(response, request.screen, clock(), baseline))
        enqueue {
            // The window opened while the request was in flight, so the step started blocked
            // (P0-1a+): it gets the caption of a block, and the window is read until it closes.
            if (fresh is Blocked && guiding(state.phase) && state.active?.blockedSinceMs != null) {
                showBlockedCaption(fresh.kind)
                recheckWhileBlocked()
            }
        }
    }

    /**
     * The code filter drops every label that holds a code from every read, so a `text_visible` or
     * `element_gone` value holding one names a label that is never seen and cannot be checked
     * honestly: absent from every read, it would make `element_gone` pass at once if the baseline
     * rule (P0-2b) were not there, and neither could ever pass with it. Such a step gets the
     * condition of a step without `done_when` (`screen_changed`, VerificationPolicy).
     */
    private fun withCheckableDoneWhen(response: StepResponse): StepResponse {
        val doneWhen = response.doneWhen ?: return response
        val label = doneWhen.kind == DoneWhenKind.TEXT_VISIBLE || doneWhen.kind == DoneWhenKind.ELEMENT_GONE
        return if (label && OtpFilter.hasCode(doneWhen.value)) response.copy(doneWhen = null) else response
    }

    /**
     * A request carrying a goal that failed for good ends the session; the goal is cancelled once and
     * never re-sent under a new step id. Without a goal, the Phase 2 rule applies.
     */
    private fun onStepFailed(stepId: String, goal: ConfirmedGoal?, conflictOrGone: Boolean) {
        if (goal == null) {
            dispatch(SessionEvent.RequestFailed(stepId))
            return
        }
        heldGoal.onFailed()?.let { failedGoalIds += it.transcriptionId }
        endTurn { if (conflictOrGone) it.tryAgain else it.connectionProblem }
    }

    /** Runs [onReady] with this session's id, creating the session first when there is none. */
    private fun withSession(client: GuideApi, onFailed: () -> Unit, onReady: (String) -> Unit) {
        val existing = sessionId
        if (existing != null) {
            onReady(existing)
            return
        }
        val issuedIn = epoch
        val lang = language()
        background.run({ client.createSession(lang) }) { result ->
            // An id created for a session that has since ended is discarded, never reused.
            if (issuedIn != epoch) return@run
            if (result is ApiResult.Ok) {
                sessionId = result.value
                onReady(result.value)
            } else {
                onFailed()
            }
        }
    }

    // ---- Playback ---------------------------------------------------------------------------------

    private fun play(mp3B64: String) {
        val mp3 = try {
            Base64.getDecoder().decode(mp3B64)
        } catch (e: IllegalArgumentException) {
            null
        }
        if (mp3 == null) {
            dispatch(SessionEvent.PlaybackEnded(clock()))
            return
        }
        watchdog?.cancel()
        val clip = tracker.start()
        currentClip = clip
        finalClip = null
        val duration = player.play(mp3) { onClipEnded(clip, byWatchdog = false) }
        currentClipTimeoutMs = PlaybackWatchdog.timeoutMs(duration)
        if (tracker.isCurrent(clip)) {
            watchdog = schedule(currentClipTimeoutMs) { onClipEnded(clip, byWatchdog = true) }
        }
    }

    private fun onClipEnded(clip: Long, byWatchdog: Boolean) {
        if (!tracker.isCurrent(clip)) return
        tracker.invalidate()
        if (!byWatchdog) watchdog?.cancel()
        watchdog = null
        if (byWatchdog || clip == finalClip) player.stop()
        finalClip = null
        dispatch(SessionEvent.PlaybackEnded(clock()))
    }

    private fun stopAudio() {
        tracker.invalidate()
        watchdog?.cancel()
        watchdog = null
        finalClip = null
        player.stop()
    }

    // ---- Small helpers ----------------------------------------------------------------------------

    private fun scheduleTick() {
        tickTimer = schedule(TICK_MS) {
            tickTimer = null
            dispatch(SessionEvent.Tick(clock()))
            if (state.phase == Phase.WAITING && tickTimer == null) scheduleTick()
        }
    }

    private fun schedule(delayMs: Long, task: () -> Unit): Cancellable {
        val timer = Timer()
        timers += timer
        timer.posted = scheduler.post(delayMs) { if (timers.remove(timer)) task() }
        return timer
    }

    private fun cancelAllTimers() {
        val all = timers.toList()
        timers.clear()
        all.forEach { it.posted.cancel() }
        settleTimer = null
        recheckTimer = null
        tickTimer = null
        watchdog = null
        sheetTimeout = null
        confirmTimeout = null
    }

    private fun transcribing(transcriptionId: String) =
        gate.state == GateState.TRANSCRIBING && gate.transcriptionId == transcriptionId

    private fun labels(): ConfirmationLabels = ConfirmationText.forLanguage(language())

    /** Ends the session, then shows a goal-confirmation outcome in the session language (P3-L). */
    private fun endTurn(message: (ConfirmationLabels) -> String) {
        val text = message(labels())
        stopThen {
            overlay.showVoiceMessage(text)
            caption = Caption.MESSAGE
        }
    }

    private fun showMicrophoneProblem() {
        overlay.showMicrophoneProblem()
        caption = Caption.MESSAGE
    }

    private fun clearCaption() {
        if (caption == Caption.NONE) return
        overlay.clearInstruction()
        caption = Caption.NONE
    }

    private fun refreshBubble() {
        val shown = if (gate.state == GateState.AWAITING_CONFIRMATION) BubbleState.WAITING else bubbleStateFor(state.phase)
        overlay.showBubble(shown)
    }

    private fun guiding(phase: Phase) = phase == Phase.SPEAKING || phase == Phase.WAITING

    companion object {
        const val SETTLE_QUIET_MS = 500L
        const val TICK_MS = 1_000L

        /** How often a protected window is read again to see whether it has closed. */
        const val BLOCKED_RECHECK_MS = 1_000L

        /** How long a step request is held while a protected window covers the screen, before it gives up. */
        const val BLOCKED_SEND_LIMIT_MS = 30_000L
        const val MAX_SESSION_RECREATIONS_PER_STEP = 1
        const val SHEET_SHOW_TIMEOUT_MS = 1_000L

        /** Below the backend's `PENDING_TTL_S` (90 s), so the record is still open when the phone gives up. */
        const val CONFIRM_TIMEOUT_MS = 60_000L
    }
}
