package app.nativeguide.guide

import app.nativeguide.audio.ClipTracker
import app.nativeguide.audio.ListenSheetPort
import app.nativeguide.audio.PlaybackWatchdog
import app.nativeguide.audio.PlayerPort
import app.nativeguide.audio.RecorderPort
import app.nativeguide.audio.StartResult
import app.nativeguide.audio.TypedRequest
import app.nativeguide.core.audio.EndOfSpeech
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
import app.nativeguide.core.verify.DoneWhenEvaluator
import app.nativeguide.net.ApiError
import app.nativeguide.net.ApiResult
import app.nativeguide.net.GuideApi
import app.nativeguide.overlay.ApiErrorText
import app.nativeguide.overlay.BubbleState
import app.nativeguide.overlay.ConfirmationLabels
import app.nativeguide.overlay.ConfirmationText
import app.nativeguide.overlay.OverlayPort
import app.nativeguide.overlay.TaskControlLabels
import app.nativeguide.overlay.TaskControlText
import app.nativeguide.overlay.TypeCardPort
import app.nativeguide.overlay.TypeCardText
import app.nativeguide.overlay.bubbleStateFor
import app.nativeguide.screen.OtpFilter
import app.nativeguide.typing.Typer
import app.nativeguide.typing.TypingHelp
import app.nativeguide.privacy.ConsentText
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
 *
 * Feature A: a recording ends by itself after speech and a pause, or at its cap, exactly as Done
 * ends it; with no speech at all it is dropped on the phone and the turn ends as a not-heard one does.
 * Feature B: from the confirmed goal until the task ends the caption carries a Stop button, and a
 * bubble tap opens the request sheet as "Start a new task?": Keep going changes nothing, while Speak or
 * Type ends the task, as Stop does, and starts the new request from that same sheet, as from idle.
 * Feature G: the bubble dragged onto the close target ends any task as Stop does.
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
    /** A4: the typing card, and the fill "Type it for me" runs. Without them no typing help is offered. */
    private val typeCard: TypeCardPort = TypeCardPort.NONE,
    private val typer: Typer = Typer.NONE,
    /** Spec 14.1: whether the person chose "Type my request instead of speaking". Read at each turn. */
    private val typedRequests: () -> Boolean = { false },
    /** P-AN: whether the person has agreed to the privacy notice. Without it nothing is read, heard or sent. */
    private val consented: () -> Boolean = { true },
    /**
     * 30 Dec: the names a person sees for an app (its label and its launcher entries'), by package.
     * Asked only for another app than the step's, held in memory for the verdict, never sent or logged.
     */
    private val appNames: (String) -> List<String> = { emptyList() },
) {
    /** What the caption currently shows: a step's spoken instruction, or a message that stays. */
    private enum class Caption { NONE, STEP, MESSAGE }

    /** A step request held back while a protected window covers the screen, and the caption it showed. */
    private class HeldSend(val stepId: String, val sinceMs: Long) {
        var caption: String? = null
    }

    /**
     * 30 Dec: a web page waited on after a step, from its first read at [sinceMs]. [signature] is the
     * latest read's (screen text, in memory only, never logged), unchanged since [sameSinceMs].
     */
    private class WebSettle(val stepId: String, val sinceMs: Long, var signature: String, var sameSinceMs: Long)

    private var state = SessionState()
    val phase: Phase get() = state.phase

    /** Exposed read-only for tests. */
    val heldGoal = HeldGoal()

    /** Exposed read-only for tests. */
    val gate = GoalGate()

    /** A4: a type step's card, and the one fill the person consents to, for that step only. */
    private val typing = TypingHelp(typeCard, typer, { TypeCardText.forLanguage(language()) }) { stepId ->
        dispatch(SessionEvent.StepDoneByUser(stepId))
    }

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

    /** Feature B: the open sheet was opened by a tap during a task, and no choice has been made in it yet. */
    private var sheetForNewTask = false

    /** Feature B: the choice made in the new-task sheet, carried from the old task's end to the new request. */
    private enum class Carried { SPEAK, TYPE }

    private var carried: Carried? = null

    /** Feature B: while the old task ends at the person's choice, its session end leaves the sheet open. */
    private var carrySheet = false

    /**
     * I-1: a step result that came while the new-task sheet was open. Every read then sees NativeGuide's
     * own sheet, so it waits here, unshown, for "Keep going" (or a sheet that never showed), and goes
     * with the session otherwise. Memory only.
     */
    private var parked: Pair<StepRequest, ApiResult<StepResponse>>? = null

    /** Item 6: when the sheet goes, by any path, the bubble goes back to its place. */
    private var sheetOpen = false
        set(value) {
            val closing = field && !value
            field = value
            if (closing) overlay.keepBubbleOffSheet(null)
        }
    private var sheetShown = false

    /** Spec 14.1: the person's typed words, from Send until their turn's request; memory only. */
    private var typedText: String? = null

    /** Follow-up 3: the session's latest turn was typed, so a retry line says "type", never "say". */
    private var typedTurn = false

    private val tracker = ClipTracker()
    private var currentClip = 0L
    private var currentClipTimeoutMs = 0L

    /** The clip a finished session lets play out; the player is stopped when it ends. */
    private var finalClip: Long? = null
    private var caption = Caption.NONE
    private var heldSend: HeldSend? = null
    private var webSettle: WebSettle? = null

    /**
     * The owner's rule and ANS: a finished task (task_done or refused) leaves its caption, and the
     * answer's ring when the task_done named one, while the person reads them: [FINAL_READ_MS] or
     * [ANSWER_READ_MS] from the end of the final line, or at once when the screen moves on or the
     * bubble is tapped. [reference] is the screen read when the final arrived; [packageName] is its
     * app, or the sent screen's when that read was protected (I-1). With no app to compare with, the
     * screen is not [watching] at all. [answer] goes alone when its element moves (m-1). Memory only.
     */
    private class Finished(
        val reference: ScreenSnapshot?,
        val packageName: String?,
        var answer: Effect.HighlightAnswer?,
        val watching: Boolean,
    )

    private var finished: Finished? = null
    private var readTimer: Cancellable? = null
    private var readEndsAt = 0L

    /** m-2: when the final's watch first heard an event it has not yet looked at; null when none waits. */
    private var finalWatchSince: Long? = null

    /** The answer's ring, from its effect until it is cleared. */
    private var answerShown: Effect.HighlightAnswer? = null

    /** The screen read when a task_done or refused arrived, until its session end takes it. */
    private var finalReference: ScreenSnapshot? = null

    /** I-1: that screen's app, or the sent screen's when the read was protected; null when neither is known. */
    private var finalPackage: String? = null

    // A5 speech, decoded and held in memory only, never logged: the spoken-back transcript while its
    // card is open, the "I'm on it" line until "Yes", and "One moment" for the rest of the session.
    private var confirmationClip: ByteArray? = null
    private var ackClip: ByteArray? = null
    private var waitClip: ByteArray? = null

    /** A clip the controller started itself (spoken back, ack or wait): its end is not a step's. */
    private var cueClip: Long? = null

    /** A step's speech replayed from its caption; it stops when that step ends. */
    private var replayClip: Long? = null

    /** For tests: whether any A5 speech is still held in memory (none once the session ends). */
    internal val holdsSpeech: Boolean get() = confirmationClip != null || ackClip != null || waitClip != null

    /** A6 follow-up: the backend's reason for the step failure being reduced now, if it named one. */
    private var failureError: ApiError? = null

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
    private var waitCueTimer: Cancellable? = null

    // ---- Inputs, all on the controller thread -----------------------------------------------

    fun onBubbleTapped() {
        if (!consented()) return askForConsent()
        val confirming = gate.state == GateState.TRANSCRIBING || gate.state == GateState.AWAITING_CONFIRMATION
        if (confirming || sheetOpen) return
        if (taskActive()) return offerNewTask()
        dispatch(SessionEvent.BubbleTapped)
    }

    /** Feature B: a confirmed task is being planned or carried out (the machine ignores a tap then). */
    private fun taskActive() = confirmedThisSession && (state.phase == Phase.THINKING || guiding(state.phase))

    /**
     * Feature B: a tap during a task asks whether to start a new one, in the request sheet. The guide's
     * speech stops; nothing else changes until the person chooses.
     */
    private fun offerNewTask() {
        cutSpeech()
        openSheet(newTask = true)
    }

    /**
     * Stops the clip playing. A step's own speech counts as said, so its wait starts as it would at the
     * clip's end (the step is not left speaking with no time limit); a cue's end means nothing.
     */
    private fun cutSpeech() {
        val clip = currentClip
        if (!tracker.isCurrent(clip)) return
        val stepSpeech = clip != cueClip
        stopAudio()
        if (stepSpeech) dispatch(SessionEvent.PlaybackEnded(clock()))
    }

    /**
     * Feature B: Speak or Type in the new-task sheet. The old task ends now, exactly as Stop ends it,
     * and the new request starts exactly as from idle, its sheet the one the person is using.
     */
    private fun startOver(choice: Carried) {
        sheetForNewTask = false
        carried = choice
        carrySheet = true
        stopThen {
            carrySheet = false
            reduce(SessionEvent.BubbleTapped)
        }
    }

    /** Feature B: the caption's Stop. It does what Stop does, then says how to ask something new. */
    private fun onStopButton() {
        if (!confirmedThisSession) return
        onStopRequested()
        enqueue {
            overlay.showVoiceMessage(taskText().stopped)
            caption = Caption.MESSAGE
        }
    }

    /**
     * Feature G: the person dragged the bubble onto the close target, and it is hidden. A running task
     * ends as Stop ends it, and a short notice says how to bring the bubble back. Nothing is sent.
     */
    fun onBubbleClosed() {
        onStopRequested()
        enqueue { overlay.showNotice(taskText().hidden) }
    }

    /**
     * P-AN: before the person has agreed to the privacy notice, a tap only says so. A session the
     * agreement was withdrawn during ends first. Nothing is recorded, read or sent.
     */
    private fun askForConsent() {
        if (state.phase != Phase.IDLE) onStopRequested()
        enqueue {
            overlay.showVoiceMessage(ConsentText.forLanguage(language()).bubbleLine)
            caption = Caption.MESSAGE
        }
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
        if (!consented()) return // P-AN: no read without the person's agreement
        if (finished?.watching == true && !guiding(state.phase) && packageName != ownPackage) return watchFinished()
        if (!guiding(state.phase) || packageName == ownPackage) return
        // m-4: lays the bubble out again, clear of the card and of a keyboard that opened under it.
        if (typing.cardShown) refreshBubble()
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
                val snapshot = observation.snapshot
                dispatch(SessionEvent.ScreenSettled(snapshot, clock(), namesIfAnotherApp(snapshot.packageName)))
            }
            is Blocked -> onBlocked(observation.kind)
        }
    }

    /** 30 Dec: the names of the app in front when it is not the step's, for a tap that opens an app. */
    private fun namesIfAnotherApp(packageName: String): List<String> {
        val stepApp = state.active?.snapshot?.packageName ?: return emptyList()
        return if (packageName == stepApp || packageName == ownPackage) emptyList() else appNames(packageName)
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
        // A5: whatever ends the wait (a step shown, a message, Stop) pre-empts the ack and "One moment".
        if (from == Phase.THINKING && to != Phase.THINKING) endWaitCues()
        if (from == Phase.WAITING && to == Phase.THINKING) stopReplay()
        if (guiding(from) && to == Phase.THINKING) armWaitCue()
        if (from != Phase.THINKING && to == Phase.THINKING) player.thinkingTone()
        for (effect in transition.effects) run(effect, from)
        typing.onState(state)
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
                overlay.showInstruction(effect.text, effect.prominent, stepReplay(effect), labels().replay)
                caption = if (effect.prominent) Caption.MESSAGE else Caption.STEP
            }
            is Effect.PlayAudio -> play(effect.mp3B64)
            Effect.StopAudio -> stopAudio()
            is Effect.Highlight -> overlay.highlight(effect.bounds, effect.scrollCue)
            Effect.ClearHighlight -> {
                answerShown = null
                overlay.clearHighlight()
            }
            Effect.ShowConnectionProblem -> {
                val error = failureError
                if (error != null) overlay.showVoiceMessage(ApiErrorText.forLanguage(language(), error)) else overlay.showConnectionProblem()
                caption = Caption.MESSAGE
            }
            Effect.ShowWaitingForApp -> {
                // Feature E: quiet, never spoken; the next step or the final line replaces it.
                overlay.showInstruction(taskText().waitingForApp, prominent = false)
                caption = Caption.STEP
            }
            Effect.ShowCannotSee -> {
                overlay.showVoiceMessage(labels().cannotSee)
                caption = Caption.MESSAGE
            }
            Effect.StartNewSession -> {
                sessionId = null
                dropSpeech()
                clearFinished() // a tap after a finished task: what it left goes at once
                clearCaption()
            }
            Effect.EndSession -> endSession()
            is Effect.HighlightAnswer -> {
                // ANS: not touchable, like a step's ring; it stays after the session ends (see Finished).
                overlay.highlight(effect.bounds, scrollCue = false)
                answerShown = effect
            }
        }
    }

    private fun endSession() {
        val takenSessionId = sessionId
        sessionId = null
        epoch += 1
        cancelAllTimers()
        heldSend = null
        webSettle = null
        parked = null // I-1: a step held for the sheet goes with its task (Speak, Type, Stop)
        typedText = null
        typedTurn = false
        recording += 1
        if (recorderBusy) {
            recorderBusy = false
            recorder.discard()
        }
        // Feature B: the new-task sheet the person chose in stays open for the new request.
        if (!carrySheet) closeSheet()
        overlay.clearGoalConfirmation()
        dropSpeech()

        val toCancel = LinkedHashSet<String>()
        gate.reject()?.let { toCancel += it }
        heldGoal.onSessionEnded()?.let { toCancel += it.transcriptionId }
        toCancel += failedGoalIds
        failedGoalIds.clear()
        gate.reset()
        recreations.clear()
        if (confirmedThisSession) overlay.clearStopButton()
        confirmedThisSession = false

        val client = api()
        if (takenSessionId != null && client != null) {
            for (id in toCancel) {
                val request = CancelTranscriptionRequest(takenSessionId, id)
                background.run({ client.cancelTranscription(request) }) { }
            }
        }
        endPlayback()
        val reference = finalReference
        val referencePackage = finalPackage
        finalReference = null
        finalPackage = null
        finished = null
        finalWatchSince = null
        if (state.phase == Phase.DONE) {
            // Owner rule: at rest at once, nothing more is sent; the screen is watched, and read
            // locally, only to clear what the task left once the screen moves on, in the same app.
            finished = Finished(reference, referencePackage, answerShown, watching = referencePackage != null)
            // I-1: with no app to compare with, nothing is watched: the read time and the next tap end it.
            if (referencePackage == null) onActiveChanged(false)
            if (finalClip == null) startReadTime() // a text-only final is read from now
        } else {
            onActiveChanged(false)
        }
    }

    /** The read time of what a finished task left, from now: the final line has been said, or there was none. */
    private fun startReadTime() {
        val done = finished ?: return
        scheduleReadTime(if (done.answer != null) ANSWER_READ_MS else FINAL_READ_MS)
    }

    private fun scheduleReadTime(ms: Long) {
        readTimer?.cancel()
        readEndsAt = clock() + ms
        readTimer = schedule(ms) {
            readTimer = null
            clearFinished()
        }
    }

    /**
     * A screen event after a finished task: looked at once the screen settles, or at the latest
     * [FINAL_WATCH_MAX_WAIT_MS] after the first event while events keep coming (m-2). Never sent.
     */
    private fun watchFinished() {
        val now = clock()
        val since = finalWatchSince ?: now.also { finalWatchSince = it }
        settleTimer?.cancel()
        val wait = minOf(SETTLE_QUIET_MS, (since + FINAL_WATCH_MAX_WAIT_MS - now).coerceAtLeast(0L))
        settleTimer = schedule(wait) {
            settleTimer = null
            finalWatchSince = null
            lookAtFinishedScreen()
        }
    }

    /**
     * I-1: another app, or a protected window, is told apart by the content-free probe and clears at
     * once, with nothing of it read. Only the same app is read: for an in-page change, or the answer.
     */
    private fun lookAtFinishedScreen() {
        val done = finished ?: return
        val probe = screen.activeWindow()
        if (probe !is WindowProbe.App || probe.packageName != done.packageName) return clearFinished()
        val read = readForStep()
        val answer = done.answer
        if (answer != null) {
            // Feature I: the ring follows its element on the same page, and goes once it is gone.
            val now = FinalScreen.answerNow(answer, read)
            when {
                now == null -> dropAnswerRing(done)
                now.bounds != answer.bounds -> {
                    done.answer = now
                    answerShown = now
                    overlay.highlight(now.bounds, scrollCue = false)
                }
                else -> done.answer = now
            }
        }
        if (FinalScreen.movedOn(done.reference, read)) clearFinished()
    }

    /** m-1: the ring goes, as it would point elsewhere; the caption quoting the answer stays, on the short read time. */
    private fun dropAnswerRing(done: Finished) {
        done.answer = null
        answerShown = null
        overlay.clearHighlight()
        // Still being said: the short read time starts at the line's end. Already running: no longer than it.
        if (readTimer != null && readEndsAt - clock() > FINAL_READ_MS) scheduleReadTime(FINAL_READ_MS)
    }

    /** What a finished task left goes: its caption and the answer's ring. Screen events stop. */
    private fun clearFinished() {
        val done = finished ?: return
        finished = null
        readTimer?.cancel()
        readTimer = null
        settleTimer?.cancel()
        settleTimer = null
        finalWatchSince = null
        clearCaption()
        if (answerShown != null) {
            answerShown = null
            overlay.clearHighlight()
        }
        if (done.watching && !confirmedThisSession) onActiveChanged(false)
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
        // Feature B: the new-task sheet is still open and the person has chosen in it.
        val choice = carried
        carried = null
        if (choice != null && sheetOpen) {
            if (choice == Carried.SPEAK) onTapToSpeak() else refreshBubble()
            return
        }
        // Spec 14.1: with typing allowed, the sheet comes first and offers "Tap to speak" and "Type".
        if (typedRequests()) {
            openSheet()
            return
        }
        when {
            !recorder.isSupported() -> stopThen(::showVoiceUnsupported)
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
            onEndOfSpeech = { if (isCurrentRecording(number)) onEndOfSpeech(it) },
        )
        recorderBusy = result == StartResult.RECORDING
        return result
    }

    private fun isCurrentRecording(number: Long) =
        number == recording && recorderBusy && state.phase == Phase.LISTENING

    /**
     * Feature A: the end of speech, or the cap, is exactly Done (the sheet closes and the recording goes
     * to transcription). No speech at all is the not-heard turn the backend would give for it, kept on
     * the phone: the recording is dropped, nothing is sent, and the person is asked to say it again.
     */
    private fun onEndOfSpeech(verdict: EndOfSpeech) {
        when (verdict) {
            EndOfSpeech.SPEECH_ENDED, EndOfSpeech.LISTEN_LIMIT -> dispatch(SessionEvent.BubbleTapped)
            EndOfSpeech.NO_SPEECH -> endTurn { it.tryAgain }
        }
    }

    private fun onSilenced() {
        recorderBusy = false
        recorder.discard()
        if (sheetOpen) failCapture() else openSheet()
        refreshBubble() // item 7: the sheet waits for "Tap to speak"; nothing records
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

    private fun openSheet(newTask: Boolean = false) {
        val number = ++sheetNumber
        val typing = typedRequests()
        sheetOpen = true
        sheetShown = false
        sheetForNewTask = newTask
        sheetTimeout = schedule(SHEET_SHOW_TIMEOUT_MS) {
            if (isOpenSheet(number) && !sheetShown) {
                if (sheetForNewTask) {
                    // Feature B: the new-task sheet never appeared, so nothing was chosen: the task goes on.
                    sheetForNewTask = false
                    closeSheet()
                    deliverParked()
                } else if (typing) {
                    // A sheet that also offers "Type" never appeared: not the microphone's fault (follow-up 3).
                    closeSheet()
                    endTurn { it.boxDidNotOpen }
                } else {
                    failCapture()
                }
            }
        }
        sheet.open(
            onShown = {
                if (isOpenSheet(number)) {
                    sheetShown = true
                    sheetTimeout?.cancel()
                }
            },
            onTapToSpeak = {
                if (isOpenSheet(number)) {
                    if (sheetForNewTask) startOver(Carried.SPEAK) else onTapToSpeak()
                }
            },
            onDone = { if (isOpenSheet(number) && !sheetForNewTask) dispatch(SessionEvent.BubbleTapped) },
            onCancel = {
                if (isOpenSheet(number)) {
                    sheetOpen = false
                    sheetTimeout?.cancel()
                    if (sheetForNewTask) {
                        sheetForNewTask = false // Feature B: "Keep going": the task goes on unchanged
                        deliverParked() // I-1: a step that came meanwhile shows now
                    } else {
                        dispatch(SessionEvent.StopRequested)
                        enqueue(::clearCaption) // owner rule: Cancel is a final end, as Stop is
                    }
                }
            },
            typingAllowed = typing,
            onTyped = {
                if (isOpenSheet(number)) {
                    if (sheetForNewTask) startOver(Carried.TYPE)
                    onTyped(it)
                }
            },
            language = language(),
            onSheetTop = { top -> if (isOpenSheet(number)) overlay.keepBubbleOffSheet(top) },
            newTask = newTask,
            onChooseType = { if (isOpenSheet(number) && sheetForNewTask) startOver(Carried.TYPE) },
        )
    }

    private fun isOpenSheet(number: Long) = sheetOpen && number == sheetNumber

    /** Only the user's tap in the sheet starts a path-B recording. */
    private fun onTapToSpeak() {
        if (recorderBusy || state.phase != Phase.LISTENING) return
        if (!recorder.isSupported()) {
            // Android 8 and 9 with typing on: the sheet opened without the usual check (review T1 M3).
            closeSheet()
            stopThen(::showVoiceUnsupported)
            return
        }
        if (startRecorder() == StartResult.RECORDING) {
            refreshBubble() // item 7: only now does the bubble say "Listening"
        } else {
            failCapture()
        }
    }

    /** Spec 14.1: the sheet's Send. The typed words take the turn a recording would. */
    private fun onTyped(text: String) {
        if (state.phase != Phase.LISTENING) return
        val words = TypedRequest.toSend(text) ?: return
        if (recorderBusy) {
            recorderBusy = false
            recording += 1
            recorder.discard()
        }
        typedText = words
        dispatch(SessionEvent.BubbleTapped)
    }

    private fun closeSheet() {
        sheetTimeout?.cancel()
        sheetTimeout = null
        sheetForNewTask = false
        if (!sheetOpen) return
        sheetOpen = false
        sheet.close()
    }

    // ---- Stage 1: transcription only, no screen -------------------------------------------------

    private fun beginTranscription(stepId: String) {
        val typed = typedText
        typedText = null
        typedTurn = typed != null
        val transcriptionId = newTranscriptionId()
        if (!gate.begin(transcriptionId, stepId)) {
            endTurn(::againLine)
            return
        }
        closeSheet()
        if (typed != null) {
            textTurn(transcriptionId, typed, recreated = false)
            return
        }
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
        val client = api() ?: return endTurn { it.noServer }
        val issuedIn = epoch
        withSession(client, onFailed = { error -> endTurn { failureLine(it, error) } }) { sid ->
            val request = TranscribeRequest(sid, transcriptionId, language())
            background.run({ client.transcribe(request, wav) }) { result ->
                if (issuedIn == epoch && transcribing(transcriptionId)) {
                    onTranscribed(transcriptionId, recreated, result, typed = false) {
                        transcribe(transcriptionId, wav, recreated = true)
                    }
                }
            }
        }
    }

    /**
     * Spec 14.1: a typed turn, goal or answer as the backend's session decides. [text] is referenced
     * only by this call chain and dropped when its result is final.
     */
    private fun textTurn(transcriptionId: String, text: String, recreated: Boolean) {
        val client = api() ?: return endTurn { it.noServer }
        val issuedIn = epoch
        withSession(client, onFailed = { error -> endTurn { failureLine(it, error) } }) { sid ->
            val lang = language()
            background.run({ client.textTurn(sid, transcriptionId, lang, text) }) { result ->
                if (issuedIn == epoch && transcribing(transcriptionId)) {
                    onTranscribed(transcriptionId, recreated, result, typed = true) {
                        textTurn(transcriptionId, text, recreated = true)
                    }
                }
            }
        }
    }

    /** A spoken or [typed] turn's result; [resend] sends it again once, after a new session. */
    private fun onTranscribed(
        transcriptionId: String,
        recreated: Boolean,
        result: ApiResult<TranscribeResponse>,
        typed: Boolean,
        resend: () -> Unit,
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
                            text.isNullOrBlank() -> endTurn(::againLine)
                            typed -> confirmTyped(transcriptionId, text, response)
                            else -> showConfirmation(transcriptionId, text, response)
                        }
                    }
                    // A typed turn returns only heard or withheld; anything else is handled as for speech.
                    TranscribeStatus.NOT_HEARD, TranscribeStatus.FAILED -> endTurn(::againLine)
                    TranscribeStatus.WITHHELD -> endTurn { if (typed) it.typeOnlyTheTask else it.sayOnlyTheTask }
                }
            }
            ApiResult.SessionGone ->
                if (recreated) {
                    endTurn { it.connectionProblem }
                } else {
                    sessionId = null
                    resend()
                }
            is ApiResult.Failed -> endTurn { if (result.httpStatus == 409) againLine(it) else failureLine(it, result.error) }
        }
    }

    /** [speech] brings the A5 clips: the card says back what was heard, and replays it on request. */
    private fun showConfirmation(transcriptionId: String, transcript: String, speech: TranscribeResponse) {
        if (!gate.heard(transcriptionId, transcript)) return
        val issuedIn = epoch
        val spokenBack = speech.confirmationAudioMp3B64?.let(::decode)
        confirmationClip = spokenBack
        ackClip = speech.ackAudioMp3B64?.let(::decode)
        waitClip = speech.waitAudioMp3B64?.let(::decode)
        overlay.showGoalConfirmation(
            transcript,
            labels(),
            onConfirm = { onConfirm(issuedIn, transcriptionId) },
            onReject = { onReject(issuedIn, transcriptionId) },
            onReplay = spokenBack?.let { { replayConfirmation(issuedIn, transcriptionId) } },
        )
        caption = Caption.NONE // the card replaces any caption
        confirmTimeout = schedule(CONFIRM_TIMEOUT_MS) { onReject(issuedIn, transcriptionId) }
        refreshBubble()
        spokenBack?.let(::playCue)
    }

    /**
     * Spec 14.1: the person wrote these words themself, so the returned record is confirmed at once,
     * with no read-back card. The ack and wait clips come as they do for speech.
     */
    private fun confirmTyped(transcriptionId: String, transcript: String, speech: TranscribeResponse) {
        if (!gate.heard(transcriptionId, transcript)) return
        ackClip = speech.ackAudioMp3B64?.let(::decode)
        waitClip = speech.waitAudioMp3B64?.let(::decode)
        onConfirm(epoch, transcriptionId)
    }

    /** The card's replay button: only while that card is still open. */
    private fun replayConfirmation(issuedIn: Long, transcriptionId: String) {
        if (issuedIn != epoch || gate.state != GateState.AWAITING_CONFIRMATION) return
        if (gate.transcriptionId != transcriptionId) return
        confirmationClip?.let(::playCue)
    }

    // ---- Stage 2: the confirmed goal --------------------------------------------------------------

    private fun onConfirm(issuedIn: Long, transcriptionId: String) {
        if (issuedIn != epoch || gate.transcriptionId != transcriptionId) return
        val goal = gate.confirm() ?: return
        val stepId = gate.deferredStepId
        overlay.clearGoalConfirmation()
        dropConfirmationClip()
        confirmTimeout?.cancel()
        confirmTimeout = null
        heldGoal.hold(goal)
        if (!confirmedThisSession) {
            confirmedThisSession = true
            onActiveChanged(true)
            // Feature B: from the confirmed goal until the task ends, the caption offers Stop.
            overlay.showStopButton(taskText().stop, ::onStopButton)
        }
        refreshBubble()
        if (stepId == null || stepId != state.pendingStepId) {
            endTurn(::againLine)
            return
        }
        coverFirstStep()
        sendStep(stepId, lastStep = null)
    }

    /** "No" or the confirmation timeout. The session end sends the cancel. */
    private fun onReject(issuedIn: Long, transcriptionId: String) {
        if (issuedIn != epoch || gate.state != GateState.AWAITING_CONFIRMATION) return
        if (gate.transcriptionId != transcriptionId) return
        endTurn(::againLine)
    }

    // ---- Step requests ----------------------------------------------------------------------------

    private fun sendStep(stepId: String, lastStep: LastStep?) {
        if (state.pendingStepId != stepId) return
        if (!confirmedThisSession) {
            // Never reached: every step request follows the session's first "Yes". The screen stays unread.
            dispatch(SessionEvent.RequestFailed(stepId))
            return
        }
        if (sheetForNewTask) {
            // I-1: the new-task sheet is in front. It is not read, gets no caption, and its time does not
            // count towards giving up; the request goes once the person keeps going.
            schedule(BLOCKED_RECHECK_MS) { sendStep(stepId, lastStep) }
            return
        }
        // Ruling X1: a protected window is never sent, not even as an empty read. The request is held.
        when (val observation = readForStep()) {
            is Blocked -> holdSend(stepId, lastStep, observation.kind)
            is ScreenRead -> {
                endHold()
                if (lastStep != null && observation.web && !webPageSettled(stepId, observation.snapshot)) {
                    schedule(WEB_SETTLE_POLL_MS) { sendStep(stepId, lastStep) }
                    return
                }
                webSettle = null
                issueStep(stepId, lastStep, heldGoal.goal, observation.snapshot)
            }
        }
    }

    /**
     * 30 Dec: Chrome draws a page in parts with quiet gaps between them, so the screen can go quiet
     * before the answer is drawn, and the planner was sent a page without it. After a step, a web
     * page is read again every [WEB_SETTLE_POLL_MS] and goes once its reads have stayed the same for
     * [WEB_SETTLED_MS], or [WEB_SETTLE_LIMIT_MS] after its first read with the latest one. The goal's
     * first request and native screens go at once, as before.
     */
    private fun webPageSettled(stepId: String, snapshot: ScreenSnapshot): Boolean {
        val now = clock()
        val signature = DoneWhenEvaluator.signature(snapshot)
        val wait = webSettle?.takeIf { it.stepId == stepId }
        if (wait == null) {
            webSettle = WebSettle(stepId, now, signature, now)
            return false
        }
        if (signature != wait.signature) {
            wait.signature = signature
            wait.sameSinceMs = now
        }
        return now - wait.sameSinceMs >= WEB_SETTLED_MS || now - wait.sinceMs >= WEB_SETTLE_LIMIT_MS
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
        val onFailed = { error: ApiError? ->
            if (state.pendingStepId == stepId) onStepFailed(stepId, goal, conflictOrGone = false, error)
        }
        withSession(client, onFailed) { sid ->
            val request = StepRequest(sid, stepId, language(), snapshot, lastStep, goal)
            background.run({ client.step(request) }) { result ->
                if (issuedIn == epoch && state.pendingStepId == stepId) onStepResult(request, result)
            }
        }
    }

    /**
     * I-1: "Keep going", or a new-task sheet that never showed. A step result held while the sheet was
     * open is taken now, once NativeGuide's own sheet has left the screen, so the step's baseline read
     * sees the app and not the sheet. The sheet takes a moment to close; after [PARKED_WAIT_MS] the
     * result is taken anyway, and the usual rules for a blocked read apply.
     */
    private fun deliverParked(since: Long = clock()) {
        val (request, result) = parked ?: return
        if (ownWindowInFront() && clock() - since < PARKED_WAIT_MS) {
            schedule(SETTLE_QUIET_MS) { deliverParked(since) }
            return
        }
        parked = null
        if (state.pendingStepId == request.stepId) onStepResult(request, result)
    }

    /** The content-free probe: NativeGuide's own window (its sheet, say) is the active one. */
    private fun ownWindowInFront(): Boolean = when (val probe = screen.activeWindow()) {
        is WindowProbe.App -> probe.packageName == ownPackage
        is WindowProbe.Protected -> probe.kind == BlockKind.OWN_APP
    }

    private fun onStepResult(request: StepRequest, result: ApiResult<StepResponse>) {
        if (sheetForNewTask) {
            // I-1: the person is choosing in the new-task sheet, which every read would see.
            parked = request to result
            return
        }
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
            is ApiResult.Failed -> onStepFailed(stepId, goal, conflictOrGone = result.httpStatus == 409, result.error)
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
        if (response.status == StepStatus.TASK_DONE || response.status == StepStatus.REFUSED) {
            // ANS: an answer is ringed only where this read still shows it. The read is never sent;
            // it is also the screen a finished task's caption belongs to (owner rule).
            val baseline = (readForStep() as? ScreenRead)?.snapshot
            finalReference = baseline
            finalPackage = baseline?.packageName ?: request.screen.packageName.takeIf { it.isNotBlank() }
            dispatch(SessionEvent.StepReceived(response, request.screen, clock(), baseline))
            return
        }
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
     * never re-sent under a new step id. Without a goal, the Phase 2 rule applies. A key, credit or
     * rate [error] from the backend replaces the connection line in both cases (A6 follow-up).
     */
    private fun onStepFailed(stepId: String, goal: ConfirmedGoal?, conflictOrGone: Boolean, error: ApiError? = null) {
        if (goal == null) {
            // Read by the machine's ShowConnectionProblem for this failure only, then cleared.
            failureError = error
            dispatch(SessionEvent.RequestFailed(stepId))
            enqueue { failureError = null }
            return
        }
        heldGoal.onFailed()?.let { failedGoalIds += it.transcriptionId }
        endTurn { if (conflictOrGone) againLine(it) else failureLine(it, error) }
    }

    /** The connection line, or the backend's key, credit or rate reason when it named one. */
    private fun failureLine(labels: ConfirmationLabels, error: ApiError?): String =
        error?.let { ApiErrorText.forLanguage(language(), it) } ?: labels.connectionProblem

    /** Runs [onReady] with this session's id, creating the session first when there is none. */
    private fun withSession(client: GuideApi, onFailed: (ApiError?) -> Unit, onReady: (String) -> Unit) {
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
                onFailed((result as? ApiResult.Failed)?.error)
            }
        }
    }

    // ---- Playback ---------------------------------------------------------------------------------

    private fun play(mp3B64: String) {
        val mp3 = decode(mp3B64)
        if (mp3 == null) {
            dispatch(SessionEvent.PlaybackEnded(clock()))
            return
        }
        startClip(mp3, cue = false)
    }

    private fun decode(mp3B64: String): ByteArray? = try {
        Base64.getDecoder().decode(mp3B64)
    } catch (e: IllegalArgumentException) {
        null
    }

    /** Starts [mp3] as the only clip playing. A [cue] is the controller's own: its end is not reported. */
    private fun startClip(mp3: ByteArray, cue: Boolean): Long {
        watchdog?.cancel()
        val clip = tracker.start()
        currentClip = clip
        finalClip = null
        cueClip = if (cue) clip else null
        replayClip = null
        val duration = player.play(mp3) { onClipEnded(clip, byWatchdog = false) }
        currentClipTimeoutMs = PlaybackWatchdog.timeoutMs(duration)
        if (tracker.isCurrent(clip)) {
            watchdog = schedule(currentClipTimeoutMs) { onClipEnded(clip, byWatchdog = true) }
        }
        return clip
    }

    private fun onClipEnded(clip: Long, byWatchdog: Boolean) {
        if (!tracker.isCurrent(clip)) return
        tracker.invalidate()
        if (!byWatchdog) watchdog?.cancel()
        watchdog = null
        if (byWatchdog || clip == finalClip) player.stop()
        finalClip = null
        if (finished != null && readTimer == null) startReadTime() // the final line has been said
        // The machine never asked for a cue, so its end says nothing about a step.
        if (clip == cueClip) {
            cueClip = null
            return
        }
        dispatch(SessionEvent.PlaybackEnded(clock()))
    }

    private fun stopAudio() {
        tracker.invalidate()
        watchdog?.cancel()
        watchdog = null
        finalClip = null
        cueClip = null
        replayClip = null
        player.stop()
    }

    // ---- A5: speech that is not a step's ------------------------------------------------------------

    private fun playCue(mp3: ByteArray) {
        startClip(mp3, cue = true)
    }

    /** Stops a cue still playing; a step's own speech is left alone. */
    private fun stopCue() {
        val cue = cueClip ?: return
        if (tracker.isCurrent(cue)) stopAudio() else cueClip = null
    }

    private fun stopReplay() {
        val replay = replayClip ?: return
        if (tracker.isCurrent(replay)) stopAudio() else replayClip = null
    }

    /** The card closed: its spoken-back clip stops and is dropped. */
    private fun dropConfirmationClip() {
        confirmationClip = null
        stopCue()
    }

    /** The session's speech goes with it. */
    private fun dropSpeech() {
        confirmationClip = null
        ackClip = null
        waitClip = null
    }

    /** After "Yes", the "I'm on it" line covers the first step's planning, or "One moment" does without one. */
    private fun coverFirstStep() {
        val ack = ackClip
        ackClip = null
        if (ack != null) playCue(ack) else armWaitCue()
    }

    /**
     * "One moment", once, when the step now being planned takes over [WAIT_CUE_MS]: not while another
     * clip plays, and not while a protected window holds the request back (the user has a task then).
     */
    private fun armWaitCue() {
        waitCueTimer?.cancel()
        waitCueTimer = null
        if (waitClip == null) return
        waitCueTimer = schedule(WAIT_CUE_MS) {
            waitCueTimer = null
            val wait = waitClip
            if (wait != null && state.phase == Phase.THINKING && heldSend == null && !tracker.isCurrent(currentClip)) {
                playCue(wait)
            }
        }
    }

    private fun endWaitCues() {
        waitCueTimer?.cancel()
        waitCueTimer = null
        stopCue()
    }

    /** A spoken step's caption replays that step's speech, only while that step is the current one. */
    private fun stepReplay(effect: Effect.ShowInstruction): (() -> Unit)? {
        val step = state.active?.response ?: return null
        if (effect.prominent || !step.playable || !guiding(state.phase) || step.instruction != effect.text) return null
        val issuedIn = epoch
        val stepId = step.stepId
        return { replayStep(issuedIn, stepId) }
    }

    private fun replayStep(issuedIn: Long, stepId: String) {
        if (issuedIn != epoch || !guiding(state.phase)) return
        val step = state.active?.response?.takeIf { it.stepId == stepId && it.playable } ?: return
        val mp3 = step.audioMp3B64?.let(::decode) ?: return
        replayClip = startClip(mp3, cue = false)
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
        waitCueTimer = null
        readTimer = null
    }

    private fun transcribing(transcriptionId: String) =
        gate.state == GateState.TRANSCRIBING && gate.transcriptionId == transcriptionId

    private fun labels(): ConfirmationLabels = ConfirmationText.forLanguage(language())

    private fun taskText(): TaskControlLabels = TaskControlText.forLanguage(language())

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

    private fun showVoiceUnsupported() {
        overlay.showVoiceUnsupported()
        caption = Caption.MESSAGE
    }

    /** "Tap the bubble and say it again", or its typed variant after a typed turn (follow-up 3). */
    private fun againLine(labels: ConfirmationLabels): String = if (typedTurn) labels.typeAgain else labels.tryAgain

    private fun clearCaption() {
        if (caption == Caption.NONE) return
        overlay.clearInstruction()
        caption = Caption.NONE
    }

    /** Item 7: "Listening" only while something records, not while the sheet waits for "Tap to speak". */
    private fun refreshBubble() {
        val shown = if (gate.state == GateState.AWAITING_CONFIRMATION) {
            BubbleState.WAITING
        } else {
            bubbleStateFor(state.phase, recording = recorderBusy)
        }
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

        /** I-1: the longest a held step waits, after "Keep going", for NativeGuide's own sheet to leave the screen. */
        const val PARKED_WAIT_MS = 2_000L

        /** 30 Dec: how often a web page is read again, after a step, while it may still be loading. */
        const val WEB_SETTLE_POLL_MS = 500L

        /** How long a web page's reads must stay the same before it is sent. */
        const val WEB_SETTLED_MS = 1_500L

        /** The longest a web page is waited on, from its first read: then the latest read is sent. */
        const val WEB_SETTLE_LIMIT_MS = 6_000L
        const val MAX_SESSION_RECREATIONS_PER_STEP = 1
        const val SHEET_SHOW_TIMEOUT_MS = 1_000L

        /** Below the backend's `PENDING_TTL_S` (90 s), so the record is still open when the phone gives up. */
        const val CONFIRM_TIMEOUT_MS = 60_000L

        /** A step planned longer than this gets "One moment" (spec 6.3). */
        const val WAIT_CUE_MS = 2_000L

        /** Owner rule: how long a finished task's caption stays after its final line, unless the screen moves on. */
        const val FINAL_READ_MS = 6_000L

        /** ANS: the same for a task_done that rings its answer, which takes longer to read. */
        const val ANSWER_READ_MS = 15_000L

        /** m-2: the longest a finished task's watch waits to look while screen events keep coming. */
        const val FINAL_WATCH_MAX_WAIT_MS = 1_000L
    }
}
