package app.nativeguide.core.session

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.LastStep
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.StepResult
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.verify.VerificationPolicy
import app.nativeguide.core.verify.Verdict

/** What the bubble shows. There is no resting VERIFYING phase (D3): verification is a decision on a screen event. */
enum class Phase { IDLE, LISTENING, THINKING, SPEAKING, WAITING, DONE, NEED_USER }

/**
 * The step the user is carrying out. [snapshot] is the screen the step was planned from, which
 * verification compares against. [waitingSinceMs] is null while the instruction is still being spoken.
 */
data class ActiveStep(val response: StepResponse, val snapshot: ScreenSnapshot, val waitingSinceMs: Long?)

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
)

sealed interface SessionEvent {
    data object BubbleTapped : SessionEvent

    /** [sentSnapshot] is the screen that was sent with the request for this response. */
    data class StepReceived(val response: StepResponse, val sentSnapshot: ScreenSnapshot, val nowMs: Long) : SessionEvent

    /** Playback finished or failed. */
    data class PlaybackEnded(val nowMs: Long) : SessionEvent

    data class ScreenSettled(val current: ScreenSnapshot, val nowMs: Long) : SessionEvent

    data class Tick(val nowMs: Long) : SessionEvent

    /** The client gave up on [stepId] after its own retries. */
    data class RequestFailed(val stepId: String) : SessionEvent

    data object StopRequested : SessionEvent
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

    data class Highlight(val bounds: Bounds) : Effect

    data object ClearHighlight : Effect

    data object ShowConnectionProblem : Effect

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
            is SessionEvent.Tick -> onTick(state, event) ?: unchanged
            SessionEvent.StopRequested ->
                if (state.phase == Phase.IDLE) {
                    unchanged
                } else {
                    Transition(SessionState(), listOf(Effect.StopAudio, Effect.ClearHighlight, Effect.EndSession))
                }
        }
    }

    private fun onBubbleTapped(state: SessionState): Transition? = when (state.phase) {
        Phase.NEED_USER ->
            Transition(SessionState(Phase.LISTENING), listOf(Effect.StartRecording))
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
                val waitingSince = if (playable) null else event.nowMs
                val effects = buildList {
                    add(Effect.ShowInstruction(response.instruction, prominent = !playable))
                    response.bounds?.let { add(Effect.Highlight(it)) }
                    if (playable && audio != null) add(Effect.PlayAudio(audio))
                }
                Transition(
                    SessionState(
                        phase = if (playable) Phase.SPEAKING else Phase.WAITING,
                        active = ActiveStep(response, event.sentSnapshot, waitingSince),
                    ),
                    effects,
                )
            }
            StepStatus.TASK_DONE, StepStatus.REFUSED ->
                Transition(SessionState(Phase.DONE), listOf(Effect.ClearHighlight) + spokenOrShown + Effect.EndSession)
            StepStatus.NEED_USER ->
                Transition(SessionState(Phase.NEED_USER), listOf(Effect.ClearHighlight) + spokenOrShown)
            StepStatus.CANNOT_SEE ->
                if (state.cannotSeeRetries < MAX_CANNOT_SEE_RETRIES) {
                    // The backend answers cannot_see before it applies `last_step` or transcribes the
                    // audio, so neither was consumed: the retry sends both again, under a fresh id.
                    val id = newStepId()
                    Transition(
                        state.copy(pendingStepId = id, cannotSeeRetries = state.cannotSeeRetries + 1),
                        spokenOrShown +
                            Effect.SendStep(
                                id,
                                lastStep = state.lastSentLastStep,
                                withRecording = state.lastSentWithRecording,
                                delayMs = CANNOT_SEE_RETRY_DELAY_MS,
                            ),
                    )
                } else {
                    Transition(
                        SessionState(Phase.NEED_USER, cannotSeeRetries = state.cannotSeeRetries),
                        spokenOrShown,
                    )
                }
        }
    }

    private fun onRequestFailed(state: SessionState, event: SessionEvent.RequestFailed): Transition? {
        if (state.phase != Phase.THINKING || state.pendingStepId == null || event.stepId != state.pendingStepId) {
            return null
        }
        return Transition(
            SessionState(Phase.NEED_USER, cannotSeeRetries = state.cannotSeeRetries),
            listOf(Effect.ClearHighlight, Effect.ShowConnectionProblem),
        )
    }

    private fun onPlaybackEnded(state: SessionState, event: SessionEvent.PlaybackEnded): Transition? {
        if (state.phase != Phase.SPEAKING) return null
        val active = state.active ?: return null
        return Transition(
            state.copy(phase = Phase.WAITING, active = active.copy(waitingSinceMs = event.nowMs)),
            emptyList(),
        )
    }

    private fun onScreenSettled(state: SessionState, event: SessionEvent.ScreenSettled): Transition? {
        val active = state.active ?: return null
        return when (state.phase) {
            Phase.SPEAKING ->
                // The instruction is still playing, so the wait has not started: only a finished step acts.
                if (verdict(active, event.current, elapsedMs = 0) == Verdict.DONE) {
                    nextStep(state, active, StepResult.DONE, stopAudio = true)
                } else {
                    null
                }
            Phase.WAITING -> {
                val since = active.waitingSinceMs ?: return null
                when (verdict(active, event.current, event.nowMs - since)) {
                    Verdict.DONE -> nextStep(state, active, StepResult.DONE, stopAudio = false)
                    Verdict.NOT_DONE -> nextStep(state, active, StepResult.NOT_DONE, stopAudio = false)
                    Verdict.KEEP_WAITING -> null
                }
            }
            else -> null
        }
    }

    private fun onTick(state: SessionState, event: SessionEvent.Tick): Transition? {
        if (state.phase != Phase.WAITING) return null
        val active = state.active ?: return null
        val since = active.waitingSinceMs ?: return null
        if (event.nowMs - since < VerificationPolicy.WAIT_LIMIT_MS) return null
        return nextStep(state, active, StepResult.NOT_DONE, stopAudio = false)
    }

    private fun verdict(active: ActiveStep, current: ScreenSnapshot, elapsedMs: Long): Verdict =
        VerificationPolicy.verdict(
            active.response.doneWhen,
            active.snapshot,
            active.response.elementId,
            current,
            elapsedMs,
        )

    /** Reports the active step's result and asks for the next step under a fresh id. */
    private fun nextStep(state: SessionState, active: ActiveStep, result: StepResult, stopAudio: Boolean): Transition {
        val id = newStepId()
        val lastStep = LastStep(active.response.stepId, result)
        val effects = buildList {
            if (stopAudio) add(Effect.StopAudio)
            add(Effect.ClearHighlight)
            add(Effect.SendStep(id, lastStep, withRecording = false))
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
         * A cannot_see reply is retried this many times. Each retry re-sends the previous request's
         * `lastStep` and recording, because the backend does not consume `last_step` or audio on a
         * cannot_see reply.
         */
        const val MAX_CANNOT_SEE_RETRIES = 3
        const val CANNOT_SEE_RETRY_DELAY_MS = 1_500L
    }
}
