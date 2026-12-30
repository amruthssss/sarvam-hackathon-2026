package app.nativeguide.core.session

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.LastStep
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.StepAction
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.StepResult
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.verify.StepTarget
import app.nativeguide.core.verify.VerificationPolicy
import app.nativeguide.core.verify.Verdict

/** What the bubble shows. There is no resting VERIFYING phase (D3): verification is a decision on a screen event. */
enum class Phase { IDLE, LISTENING, THINKING, SPEAKING, WAITING, DONE, NEED_USER }

/**
 * The step the user is carrying out. [snapshot] is the screen read when the step arrived (P0-2b),
 * which verification compares against; it is the screen the step was planned from only when that
 * read was not possible. [targetId] is the step's element in [snapshot]: ids are renumbered on
 * every read. [waitingSinceMs] is null while the instruction is still being spoken.
 * [blockedSinceMs] is set while a protected window covers the screen (P0-1a), null otherwise.
 * [baselinePending] is set while the step has no usable baseline (its read at arrival was blocked,
 * empty or another app's); [snapshot] is then the sent screen, and the first non-empty read of the
 * step's app replaces it.
 * [ringPending] is set while a step came back from a block without the ring its bounds call for,
 * because nothing of that read lay at them (a frame still loading, say); a later read draws it.
 */
data class ActiveStep(
    val response: StepResponse,
    val snapshot: ScreenSnapshot,
    val waitingSinceMs: Long?,
    val blockedSinceMs: Long? = null,
    val targetId: String? = response.elementId,
    val baselinePending: Boolean = false,
    val ringPending: Boolean = false,
)

data class SessionState(
    val phase: Phase = Phase.IDLE,
    /** The only step id whose response or failure is accepted; null when nothing is awaited. */
    val pendingStepId: String? = null,
    val active: ActiveStep? = null,
    val cannotSeeRetries: Int = 0,
    /** The `lastStep` of the most recent [Effect.SendStep], which a cannot_see retry sends again. */
    val lastSentLastStep: LastStep? = null,
    /** Whether the most recent [Effect.SendStep] carried the recording, which a cannot_see retry sends again. */
    val lastSentWithRecording: Boolean = false,
    /** Silent re-plans since the last accepted step, for targets that moved while planning (P0-2b). */
    val staleReplans: Int = 0,
    /**
     * Item 5: set in NEED_USER when the cannot_see retries ran out. The person was told to wait and
     * tap again, so a tap sends the same request again ([lastSentLastStep]) instead of an answer turn.
     */
    val resendOnTap: Boolean = false,
)

sealed interface SessionEvent {
    data object BubbleTapped : SessionEvent

    /**
     * [sentSnapshot] is the screen that was sent with the request for this response. [baseline] is
     * the screen read when it arrived; null when that read was blocked or NativeGuide's own.
     */
    data class StepReceived(
        val response: StepResponse,
        val sentSnapshot: ScreenSnapshot,
        val nowMs: Long,
        val baseline: ScreenSnapshot? = sentSnapshot,
    ) : SessionEvent

    /** Playback finished or failed. */
    data class PlaybackEnded(val nowMs: Long) : SessionEvent

    /**
     * [currentAppNames] are the app and launcher names of [current]'s app when it is not the step's,
     * looked up on the phone (never sent): a step whose target names that app is done (30 Dec).
     */
    data class ScreenSettled(
        val current: ScreenSnapshot,
        val nowMs: Long,
        val currentAppNames: List<String> = emptyList(),
    ) : SessionEvent

    /** The settled screen is a protected window (P0-1a). It carries no content, so it never gets a verdict. */
    data class ScreenBlocked(val nowMs: Long) : SessionEvent

    data class Tick(val nowMs: Long) : SessionEvent

    /** The client gave up on [stepId] after its own retries. */
    data class RequestFailed(val stepId: String) : SessionEvent

    data object StopRequested : SessionEvent

    /**
     * A4: the person says step [stepId] is done: "Done" on the typing card, or "Type it for me"
     * filled the field. The field is never read back, so no screen read can tell.
     */
    data class StepDoneByUser(val stepId: String) : SessionEvent
}

/** Work for the app to carry out, in list order. */
sealed interface Effect {
    data object StartRecording : Effect

    data class SendStep(
        val stepId: String,
        val lastStep: LastStep?,
        val withRecording: Boolean,
        val delayMs: Long = 0,
    ) : Effect

    data class ShowInstruction(val text: String, val prominent: Boolean) : Effect

    data class PlayAudio(val mp3B64: String) : Effect

    data object StopAudio : Effect

    /** [scrollCue]: the step asks the user to scroll the list at [bounds], so a downward arrow is shown. */
    data class Highlight(val bounds: Bounds, val scrollCue: Boolean = false) : Effect

    data object ClearHighlight : Effect

    data object ShowConnectionProblem : Effect

    /** A3 follow-up: the step could not be matched to the screen twice in a row; said honestly, never as a connection problem. */
    data object ShowCannotSee : Effect

    /**
     * Feature E: the screen could not be read yet (an app still opening), so the request is retried
     * by itself. A quiet caption, never spoken, shown once at the first retry of the wait.
     */
    data object ShowWaitingForApp : Effect

    /**
     * ANS: the element a `task_done` names as showing the answer, found again on the read taken when
     * it arrived ([snapshot]; [elementId] names it there). It is highlighted, never touchable, and
     * stays after the session ends while the person reads it, until the app sees the screen move on.
     */
    data class HighlightAnswer(val bounds: Bounds, val snapshot: ScreenSnapshot, val elementId: String) : Effect

    /** Creates a session id before the next [SendStep]. */
    data object StartNewSession : Effect

    /** Drops the session id. The app also cancels any delayed [SendStep] that has not gone yet. */
    data object EndSession : Effect
}

data class Transition(val state: SessionState, val effects: List<Effect>)

/**
 * The phone-side guidance flow as a pure reducer. It never acts on the screen itself: it only says
 * what to show, say and send. Step ids come only from [newStepId], and each new request gets a fresh one.
 */
class SessionMachine(private val newStepId: () -> String) {

    fun reduce(state: SessionState, event: SessionEvent): Transition {
        val unchanged = Transition(state, emptyList())
        return when (event) {
            SessionEvent.BubbleTapped -> onBubbleTapped(state) ?: unchanged
            is SessionEvent.StepReceived -> onStepReceived(state, event) ?: unchanged
            is SessionEvent.RequestFailed -> onRequestFailed(state, event) ?: unchanged
            is SessionEvent.PlaybackEnded -> onPlaybackEnded(state, event) ?: unchanged
            is SessionEvent.ScreenSettled -> onScreenSettled(state, event) ?: unchanged
            is SessionEvent.ScreenBlocked -> onScreenBlocked(state, event) ?: unchanged
            is SessionEvent.Tick -> onTick(state, event) ?: unchanged
            SessionEvent.StopRequested -> if (state.phase == Phase.IDLE) unchanged else stopped()
            is SessionEvent.StepDoneByUser -> onStepDoneByUser(state, event) ?: unchanged
        }
    }

    /** Ends the session: what Stop does. */
    private fun stopped() = Transition(SessionState(), listOf(Effect.StopAudio, Effect.ClearHighlight, Effect.EndSession))

    private fun onBubbleTapped(state: SessionState): Transition? = when (state.phase) {
        Phase.NEED_USER ->
            if (state.resendOnTap) {
                resendAfterCannotSee(state)
            } else {
                Transition(SessionState(Phase.LISTENING), listOf(Effect.StartRecording))
            }
        Phase.IDLE, Phase.DONE ->
            Transition(SessionState(Phase.LISTENING), listOf(Effect.StartNewSession, Effect.StartRecording))
        Phase.LISTENING -> {
            val id = newStepId()
            Transition(
                state.copy(
                    phase = Phase.THINKING,
                    pendingStepId = id,
                    lastSentLastStep = null,
                    lastSentWithRecording = true,
                ),
                listOf(Effect.SendStep(id, lastStep = null, withRecording = true)),
            )
        }
        else -> null
    }

    private fun onStepReceived(state: SessionState, event: SessionEvent.StepReceived): Transition? {
        val response = event.response
        // Review Focus 4: a late, stale or duplicate response must never speak or highlight anything.
        if (state.phase != Phase.THINKING || state.pendingStepId == null || response.stepId != state.pendingStepId) {
            return null
        }
        val playable = response.playable
        val audio = response.audioMp3B64
        val spokenOrShown = buildList {
            add(Effect.ShowInstruction(response.instruction, prominent = !playable))
            if (playable && audio != null) add(Effect.PlayAudio(audio))
        }
        return when (response.status) {
            StepStatus.NEXT_STEP, StepStatus.USER_INPUT -> {
                // P0-2b: the target must still be where it was planned. A next_step whose target
                // moved, vanished or could not be read is never shown, spoken or highlighted.
                val elementId = response.elementId
                val baseline = event.baseline
                val target = if (elementId != null && baseline != null) {
                    StepTarget.locate(event.sentSnapshot, elementId, baseline)
                } else {
                    null
                }
                if (response.status == StepStatus.NEXT_STEP && elementId != null && target == null) {
                    return staleReplan(state)
                }
                // Only a step that is never re-planned gets here without a fresh read (a user_input,
                // or a next_step with no target). Its read was blocked, so it starts blocked (P0-1a+):
                // no spotlight, and the wait is paused until the screen is readable.
                val blockedSince = if (baseline == null) event.nowMs else null
                // A blocked or empty read is no baseline, and neither is another app's (a user_input
                // has no target to re-plan on, and the user may have switched apps meanwhile). Until
                // the first non-empty read of the step's app becomes one, the step keeps the sent
                // screen only to find its target there again. The ring is drawn only over that app.
                val sameApp = baseline?.packageName == event.sentSnapshot.packageName
                // A3 stale evidence: a next_step whose bounds hold no element of the fresh read is
                // never shown, spoken or highlighted; it is re-planned unshown, like a moved target.
                val ring = if (sameApp && baseline != null) ringFor(response, baseline) else null
                if (response.status == StepStatus.NEXT_STEP && sameApp && response.bounds != null && ring == null) {
                    return staleReplan(state)
                }
                val usable = baseline?.takeIf { sameApp && it.elements.isNotEmpty() }
                val waitingSince = if (playable) null else event.nowMs
                val effects = buildList {
                    add(Effect.ShowInstruction(response.instruction, prominent = !playable))
                    ring?.let { add(it) }
                    if (playable && audio != null) add(Effect.PlayAudio(audio))
                }
                Transition(
                    SessionState(
                        phase = if (playable) Phase.SPEAKING else Phase.WAITING,
                        active = ActiveStep(
                            response,
                            snapshot = usable ?: event.sentSnapshot,
                            waitingSinceMs = waitingSince,
                            blockedSinceMs = blockedSince,
                            // The id names the target in the step's snapshot. A user_input target
                            // that moved names nothing in the baseline, so it gets no id.
                            targetId = if (usable == null) elementId else target?.id,
                            baselinePending = usable == null,
                        ),
                    ),
                    effects,
                )
            }
            StepStatus.TASK_DONE, StepStatus.REFUSED -> {
                val answer = if (response.status == StepStatus.TASK_DONE) answerFor(response, event) else null
                val effects = if (answer == null) {
                    listOf(Effect.ClearHighlight) + spokenOrShown + Effect.EndSession
                } else {
                    // ANS: the answer's ring replaces any step's, drawn with the instruction as a step's is.
                    listOf(spokenOrShown.first(), answer) + spokenOrShown.drop(1) + Effect.EndSession
                }
                Transition(SessionState(Phase.DONE), effects)
            }
            StepStatus.NEED_USER ->
                Transition(SessionState(Phase.NEED_USER), listOf(Effect.ClearHighlight) + spokenOrShown)
            StepStatus.CANNOT_SEE ->
                if (state.cannotSeeRetries < MAX_CANNOT_SEE_RETRIES) {
                    // The backend answers cannot_see before it applies `last_step` or transcribes the
                    // audio, so neither was consumed: the retry sends both again, under a fresh id.
                    // Feature E: an app still opening reads as an empty screen, so the phone waits
                    // and asks again by itself, saying and showing nothing of the backend's "tap me
                    // again" line; only the first retry shows a quiet caption. The app reads the
                    // screen afresh for each retry.
                    val id = newStepId()
                    Transition(
                        state.copy(pendingStepId = id, cannotSeeRetries = state.cannotSeeRetries + 1),
                        listOfNotNull(
                            Effect.ShowWaitingForApp.takeIf { state.cannotSeeRetries == 0 },
                            Effect.SendStep(
                                id,
                                lastStep = state.lastSentLastStep,
                                withRecording = state.lastSentWithRecording,
                                delayMs = CANNOT_SEE_RETRY_DELAY_MS,
                            ),
                        ),
                    )
                } else {
                    // Item 5: "wait a moment and tap me again". The request is kept for that tap.
                    Transition(
                        SessionState(
                            Phase.NEED_USER,
                            cannotSeeRetries = state.cannotSeeRetries,
                            lastSentLastStep = state.lastSentLastStep,
                            resendOnTap = true,
                        ),
                        spokenOrShown,
                    )
                }
        }
    }

    /**
     * Item 5: the person's tap after the cannot_see retries ran out sends the same request again, under
     * a fresh id, at once: no recording, no answer turn. The "tap me again" line stops. The retry count
     * stays spent, so each tap is one try: a cannot_see answer hands back to the person at once.
     */
    private fun resendAfterCannotSee(state: SessionState): Transition {
        val id = newStepId()
        return Transition(
            SessionState(
                Phase.THINKING,
                pendingStepId = id,
                cannotSeeRetries = state.cannotSeeRetries,
                lastSentLastStep = state.lastSentLastStep,
            ),
            listOf(Effect.StopAudio, Effect.SendStep(id, lastStep = state.lastSentLastStep, withRecording = false)),
        )
    }

    /**
     * Asks again, silently, for a step whose target moved while it was planned, or whose bounds no
     * element of the fresh read overlaps (A3): nothing is shown, said or highlighted, and the phase
     * stays THINKING. The backend takes the unshown step back (its `_unshown_step`). Ruling X6: no
     * `last_step` goes with it. The backend reads "skipped" as done, and the previous request's
     * result was already consumed.
     * After [MAX_STALE_REPLANS] such re-plans the turn ends with [Effect.ShowCannotSee]: the step does
     * not match this screen, which is no connection problem (A3 follow-up).
     */
    private fun staleReplan(state: SessionState): Transition {
        if (state.staleReplans >= MAX_STALE_REPLANS) return cannotSee(state)
        val id = newStepId()
        return Transition(
            state.copy(
                pendingStepId = id,
                staleReplans = state.staleReplans + 1,
                lastSentLastStep = null,
                lastSentWithRecording = false,
            ),
            listOf(Effect.SendStep(id, lastStep = null, withRecording = false)),
        )
    }

    private fun onRequestFailed(state: SessionState, event: SessionEvent.RequestFailed): Transition? {
        if (state.phase != Phase.THINKING || state.pendingStepId == null || event.stepId != state.pendingStepId) {
            return null
        }
        return connectionProblem(state)
    }

    private fun connectionProblem(state: SessionState) = Transition(
        SessionState(Phase.NEED_USER, cannotSeeRetries = state.cannotSeeRetries),
        listOf(Effect.ClearHighlight, Effect.ShowConnectionProblem),
    )

    private fun cannotSee(state: SessionState) = Transition(
        SessionState(Phase.NEED_USER, cannotSeeRetries = state.cannotSeeRetries),
        listOf(Effect.ClearHighlight, Effect.ShowCannotSee),
    )

    private fun onPlaybackEnded(state: SessionState, event: SessionEvent.PlaybackEnded): Transition? {
        if (state.phase != Phase.SPEAKING) return null
        val active = state.active ?: return null
        return Transition(
            state.copy(phase = Phase.WAITING, active = active.copy(waitingSinceMs = event.nowMs)),
            emptyList(),
        )
    }

    /**
     * A protected window covers the screen. Only the spotlight goes, so it never points into that
     * window; the audio keeps playing and the step stays. There is no verdict: nothing was read.
     */
    private fun onScreenBlocked(state: SessionState, event: SessionEvent.ScreenBlocked): Transition? {
        if (state.phase != Phase.SPEAKING && state.phase != Phase.WAITING) return null
        val active = state.active ?: return null
        if (active.blockedSinceMs != null) return null
        return Transition(state.copy(active = active.copy(blockedSinceMs = event.nowMs)), listOf(Effect.ClearHighlight))
    }

    private fun onScreenSettled(state: SessionState, event: SessionEvent.ScreenSettled): Transition? {
        val active = state.active ?: return null
        val blockedSince = active.blockedSinceMs
        if (blockedSince == null && !active.baselinePending) {
            return verdictTransition(state, active, event) ?: owedRing(state, active, event.current)
        }
        if (state.phase != Phase.SPEAKING && state.phase != Phase.WAITING) return null
        // The Tick that ends a block of MAX_BLOCKED_MS can be late (the clock runs on through CPU
        // sleep, the timer does not): a screen that settles after the limit does not resume the step.
        if (blockedSince != null && event.nowMs - blockedSince >= MAX_BLOCKED_MS) return stopped()
        // Readable again: the block ends. The wait was paused while blocked (P0-1a+), so the part of
        // the block that fell inside it is added back.
        val waitingSince = if (blockedSince == null) {
            active.waitingSinceMs
        } else {
            active.waitingSinceMs?.let { it + event.nowMs - maxOf(blockedSince, it) }
        }
        val unblocked = active.copy(waitingSinceMs = waitingSince, blockedSinceMs = null)
        if (active.baselinePending) return adoptBaseline(state, unblocked, wasBlocked = blockedSince != null, event.current)
        // The verdict runs as usual. A step that is not acted on comes back, because the block
        // cleared its spotlight and replaced its caption.
        val resumed = state.copy(active = unblocked)
        verdictTransition(resumed, unblocked, event)?.let { return it }
        val ring = ringFor(unblocked.response, event.current)
        val restored = unblocked.copy(ringPending = unblocked.response.bounds != null && ring == null)
        return Transition(state.copy(active = restored), restoredStep(unblocked.response, ring))
    }

    /** A ring held back after a block ([ActiveStep.ringPending]) is drawn by the first later read with something at its bounds. */
    private fun owedRing(state: SessionState, active: ActiveStep, current: ScreenSnapshot): Transition? {
        if (!active.ringPending || (state.phase != Phase.SPEAKING && state.phase != Phase.WAITING)) return null
        val ring = ringFor(active.response, current) ?: return null
        return Transition(state.copy(active = active.copy(ringPending = false)), listOf(ring))
    }

    /**
     * A step that arrived without a usable baseline (P0-2b) takes the first non-empty read of the
     * app it was sent in as one, and that read gets no verdict: compared with the sent screen it
     * could pass without the user doing anything. A step done during the block then needs one more
     * screen change (fails closed).
     *
     * Another app is no baseline either: adopted, it would make the unchanged task screen look like
     * a change when the user comes back. An empty read of the step's app (a loading frame) or a
     * non-empty read of another app leaves the baseline pending.
     *
     * An empty read of another app is no loading frame: it is how a deny-listed app reads. The step
     * ends there as on any other app switch (NOT_DONE, as [VerificationPolicy] gives), so neither its
     * ring nor its caption stays over that app; the backend refuses a deny-listed app's screen.
     *
     * The ring is drawn only where the target is found on the adopted baseline, at that element's
     * bounds; until then a step that comes back from a block has none, and a step that showed one at
     * arrival loses it when its target is not found or another app is read. A step with no ring
     * still waits, and the wait gives NOT_DONE.
     *
     * A scroll step's ring is the list, at its bounds, whether or not a target was located: it is
     * usually sent with no element id (A3 follow-up). Held back while nothing of the adopted read
     * lies inside the list, it is drawn by a later read ([ActiveStep.ringPending]).
     */
    private fun adoptBaseline(
        state: SessionState,
        unblocked: ActiveStep,
        wasBlocked: Boolean,
        current: ScreenSnapshot,
    ): Transition? {
        // While pending, the step's snapshot is the sent screen, where the target id was given.
        val sent = unblocked.snapshot
        val instruction = Effect.ShowInstruction(unblocked.response.instruction, prominent = !unblocked.response.playable)
        val otherApp = current.packageName != sent.packageName
        if (otherApp && current.elements.isEmpty()) {
            return nextStep(state.copy(active = unblocked), unblocked, StepResult.NOT_DONE, stopAudio = state.phase == Phase.SPEAKING)
        }
        if (current.elements.isEmpty() || otherApp) {
            val resumed = state.copy(active = unblocked)
            return when {
                wasBlocked -> Transition(resumed, listOf(instruction))
                current.elements.isEmpty() -> null // a loading frame: nothing changes
                else -> Transition(resumed, listOf(Effect.ClearHighlight))
            }
        }
        val located = unblocked.targetId?.let { StepTarget.locate(sent, it, current) }
        // A scroll step's ring is the list (its bounds); any other step's is the located target.
        val response = unblocked.response
        val scroll = response.action == StepAction.SCROLL
        val ring = when {
            scroll -> ringFor(response, current, response.bounds ?: located?.bounds)
            else -> located?.let { ringFor(response, current, it.bounds) }
        }
        val owed = scroll && response.bounds != null && ring == null
        val adopted = unblocked.copy(snapshot = current, targetId = located?.id, baselinePending = false, ringPending = owed)
        val effects = when {
            wasBlocked -> listOfNotNull(instruction, ring) // the block already cleared the ring
            else -> listOf(ring ?: Effect.ClearHighlight)
        }
        return Transition(state.copy(active = adopted), effects)
    }

    /** The step shown again after the block, with [ring] from [ringFor] on the read that ended it. */
    private fun restoredStep(response: StepResponse, ring: Effect.Highlight?): List<Effect> = buildList {
        add(Effect.ShowInstruction(response.instruction, prominent = !response.playable))
        ring?.let { add(it) }
    }

    /**
     * ANS: the answer a `task_done` points at, only when its bounds lie on that element as planned and
     * the read taken at its arrival still shows the element with the same words. A page still loading
     * may have moved it meanwhile (Feature I): the ring goes where that read shows it now. Null
     * otherwise, and then the `task_done` is exactly as before: nothing is highlighted that the screen
     * does not show.
     */
    private fun answerFor(response: StepResponse, event: SessionEvent.StepReceived): Effect.HighlightAnswer? {
        val bounds = response.bounds ?: return null
        val elementId = response.elementId ?: return null
        val baseline = event.baseline ?: return null
        val planned = event.sentSnapshot.elements.firstOrNull { it.id == elementId } ?: return null
        if (!planned.bounds.overlaps(bounds)) return null
        val target = StepTarget.follow(event.sentSnapshot, elementId, baseline) ?: return null
        // m-3: the ring frames the element itself, never wider bounds that merely overlap it.
        return Effect.HighlightAnswer(target.bounds, baseline, target.id)
    }

    /**
     * The spotlight for [response] at [bounds] on [screen], or null. A next_step's ring needs an
     * element of [screen] overlapping [bounds] (A3 stale evidence: never a ring on a stale target).
     * A user_input points at a password field, which is never among the elements, so its ring is
     * drawn as before. A scroll step's ring carries the scroll cue.
     */
    private fun ringFor(response: StepResponse, screen: ScreenSnapshot, bounds: Bounds? = response.bounds): Effect.Highlight? {
        val at = bounds ?: return null
        val evidenced = response.status != StepStatus.NEXT_STEP || screen.elements.any { it.bounds.overlaps(at) }
        return if (evidenced) Effect.Highlight(at, scrollCue = response.action == StepAction.SCROLL) else null
    }

    private fun Bounds.overlaps(other: Bounds): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    /** The transition a verdict on [event]'s screen calls for, or null when the step goes on. */
    private fun verdictTransition(state: SessionState, active: ActiveStep, event: SessionEvent.ScreenSettled): Transition? {
        return when (state.phase) {
            Phase.SPEAKING ->
                // The instruction is still playing, so the wait has not started and cannot time out.
                // A finished step or a wrong screen (CD-18) acts at once, and the audio stops.
                when (verdict(active, event, elapsedMs = 0)) {
                    Verdict.DONE -> nextStep(state, active, StepResult.DONE, stopAudio = true)
                    Verdict.NOT_DONE -> nextStep(state, active, StepResult.NOT_DONE, stopAudio = true)
                    Verdict.KEEP_WAITING -> null
                }
            Phase.WAITING -> {
                val since = active.waitingSinceMs ?: return null
                when (verdict(active, event, event.nowMs - since)) {
                    Verdict.DONE -> nextStep(state, active, StepResult.DONE, stopAudio = false)
                    Verdict.NOT_DONE -> nextStep(state, active, StepResult.NOT_DONE, stopAudio = false)
                    Verdict.KEEP_WAITING -> null
                }
            }
            else -> null
        }
    }

    /**
     * A4: the person's own word that the step on screen is done ends it as a met condition would.
     * Only for the step being carried out; a late tap for an earlier step does nothing.
     */
    private fun onStepDoneByUser(state: SessionState, event: SessionEvent.StepDoneByUser): Transition? {
        if (state.phase != Phase.SPEAKING && state.phase != Phase.WAITING) return null
        val active = state.active ?: return null
        if (active.response.stepId != event.stepId) return null
        // Feature H: words just typed bring the app's suggestions a moment later; read them, not before.
        val delayMs = if (active.response.action == StepAction.TYPE) AFTER_TYPING_READ_DELAY_MS else 0L
        return nextStep(state, active, StepResult.DONE, stopAudio = state.phase == Phase.SPEAKING, delayMs = delayMs)
    }

    private fun onTick(state: SessionState, event: SessionEvent.Tick): Transition? {
        if (state.phase != Phase.WAITING) return null
        val active = state.active ?: return null
        // The wait is paused while a protected window covers the screen (P0-1a+), but not without
        // end (L11): a block that lasts MAX_BLOCKED_MS ends the session as Stop does.
        val blockedSince = active.blockedSinceMs
        if (blockedSince != null) return if (event.nowMs - blockedSince >= MAX_BLOCKED_MS) stopped() else null
        val since = active.waitingSinceMs ?: return null
        if (event.nowMs - since < VerificationPolicy.WAIT_LIMIT_MS) return null
        return nextStep(state, active, StepResult.NOT_DONE, stopAudio = false)
    }

    /** [ActiveStep.targetId], not the response's id: ids are renumbered on every read. */
    private fun verdict(active: ActiveStep, event: SessionEvent.ScreenSettled, elapsedMs: Long): Verdict =
        VerificationPolicy.verdict(
            active.response.doneWhen,
            active.snapshot,
            active.targetId,
            event.current,
            elapsedMs,
            event.currentAppNames,
        )

    /** Reports the active step's result and asks for the next step under a fresh id, [delayMs] later. */
    private fun nextStep(state: SessionState, active: ActiveStep, result: StepResult, stopAudio: Boolean, delayMs: Long = 0L): Transition {
        val id = newStepId()
        val lastStep = LastStep(active.response.stepId, result)
        val effects = buildList {
            if (stopAudio) add(Effect.StopAudio)
            add(Effect.ClearHighlight)
            add(Effect.SendStep(id, lastStep, withRecording = false, delayMs = delayMs))
        }
        return Transition(
            state.copy(
                phase = Phase.THINKING,
                pendingStepId = id,
                lastSentLastStep = lastStep,
                lastSentWithRecording = false,
            ),
            effects,
        )
    }

    companion object {
        /**
         * A cannot_see reply is retried this many times, silently, every [CANNOT_SEE_RETRY_DELAY_MS]:
         * about [CANNOT_SEE_WAIT_MS] in all, long enough for a slow app to open (Feature E). Each retry
         * re-sends the previous request's `lastStep` and recording, because the backend does not
         * consume `last_step` or audio on a cannot_see reply.
         */
        const val CANNOT_SEE_RETRY_DELAY_MS = 1_500L
        const val CANNOT_SEE_WAIT_MS = 12_000L
        const val MAX_CANNOT_SEE_RETRIES = (CANNOT_SEE_WAIT_MS / CANNOT_SEE_RETRY_DELAY_MS).toInt()

        /**
         * A step whose screen stays blocked this long without a break ends the session, as Stop
         * does, with nothing said, shown or sent (L11). A shorter block only pauses the wait.
         */
        const val MAX_BLOCKED_MS = 120_000L

        /** A step whose target moved while it was planned is asked for again this many times (P0-2b). */
        const val MAX_STALE_REPLANS = 1

        /**
         * Feature H: after the words of a type step go in, the next step is asked this much later, so
         * its fresh read shows the suggestions the app lists for them (a search box's dropdown).
         */
        const val AFTER_TYPING_READ_DELAY_MS = 2_000L
    }
}
