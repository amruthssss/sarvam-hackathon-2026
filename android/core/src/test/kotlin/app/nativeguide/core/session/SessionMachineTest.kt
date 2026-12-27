package app.nativeguide.core.session

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.Delivery
import app.nativeguide.core.contract.DoneWhen
import app.nativeguide.core.contract.DoneWhenKind
import app.nativeguide.core.contract.LastStep
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.StepResult
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.contract.UiElement
import app.nativeguide.core.session.Effect.ClearHighlight
import app.nativeguide.core.session.Effect.EndSession
import app.nativeguide.core.session.Effect.Highlight
import app.nativeguide.core.session.Effect.PlayAudio
import app.nativeguide.core.session.Effect.SendStep
import app.nativeguide.core.session.Effect.ShowConnectionProblem
import app.nativeguide.core.session.Effect.ShowInstruction
import app.nativeguide.core.session.Effect.StartNewSession
import app.nativeguide.core.session.Effect.StartRecording
import app.nativeguide.core.session.Effect.StopAudio
import app.nativeguide.core.session.SessionEvent.BubbleTapped
import app.nativeguide.core.session.SessionEvent.PlaybackEnded
import app.nativeguide.core.session.SessionEvent.RequestFailed
import app.nativeguide.core.session.SessionEvent.ScreenSettled
import app.nativeguide.core.session.SessionEvent.StepReceived
import app.nativeguide.core.session.SessionEvent.StopRequested
import app.nativeguide.core.session.SessionEvent.Tick
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class SessionMachineTest {
    private var counter = 0
    private val machine = SessionMachine { "s${++counter}" }

    private val target = Bounds(0, 100, 1080, 200)
    private val audio = "SUQzBAAAAAAA"
    private val fontSize = DoneWhen(DoneWhenKind.TEXT_VISIBLE, "Font size")

    private fun screen(label: String, packageName: String = "com.android.settings") = ScreenSnapshot(
        packageName,
        "Settings",
        elements = listOf(UiElement("e1", "button", label, null, Bounds(0, 100, 1080, 200), clickable = true)),
    )

    private val settings = screen("Display")
    private val display = screen("Font size")

    private fun response(
        status: StepStatus = StepStatus.NEXT_STEP,
        stepId: String = "s1",
        instruction: String = "Tap Display",
        bounds: Bounds? = target,
        doneWhen: DoneWhen? = fontSize,
        spoken: Boolean = true,
    ) = StepResponse(
        status = status,
        stepId = stepId,
        elementId = if (bounds != null) "e1" else null,
        bounds = bounds,
        instruction = instruction,
        doneWhen = doneWhen,
        audioMp3B64 = if (spoken) audio else null,
        delivery = if (spoken) Delivery.SPOKEN else Delivery.TEXT_ONLY,
    )

    private fun thinking(
        pending: String = "s1",
        retries: Int = 0,
        active: ActiveStep? = null,
        lastStep: LastStep? = null,
        withRecording: Boolean = false,
    ) = SessionState(
        Phase.THINKING,
        pendingStepId = pending,
        active = active,
        cannotSeeRetries = retries,
        lastSentLastStep = lastStep,
        lastSentWithRecording = withRecording,
    )

    private fun speaking(step: StepResponse = response()) =
        SessionState(Phase.SPEAKING, active = ActiveStep(step, settings, waitingSinceMs = null))

    private fun waiting(step: StepResponse = response(), since: Long = 10_000) =
        SessionState(Phase.WAITING, active = ActiveStep(step, settings, waitingSinceMs = since))

    private fun received(step: StepResponse, nowMs: Long = 5_000) = StepReceived(step, settings, nowMs)

    private fun assertNoOp(state: SessionState, event: SessionEvent) {
        val t = machine.reduce(state, event)
        assertSame(state, t.state, "state must be the identical object")
        assertEquals(emptyList<Effect>(), t.effects)
    }

    // --- Bubble taps ---

    @Test
    fun idleTapStartsANewSession() {
        val t = machine.reduce(SessionState(), BubbleTapped)
        assertEquals(SessionState(Phase.LISTENING), t.state)
        assertEquals(listOf(StartNewSession, StartRecording), t.effects)
    }

    @Test
    fun tapAfterStopStartsANewSession() {
        val sent = machine.reduce(SessionState(Phase.LISTENING), BubbleTapped).state
        val guiding = machine.reduce(sent, received(response(spoken = false))).state
        assertEquals(Phase.WAITING, guiding.phase)
        val stopped = machine.reduce(guiding, StopRequested).state

        val t = machine.reduce(stopped, BubbleTapped)
        assertEquals(SessionState(Phase.LISTENING), t.state)
        assertEquals(listOf(StartNewSession, StartRecording), t.effects)
    }

    @Test
    fun needUserTapKeepsTheSession() {
        val t = machine.reduce(SessionState(Phase.NEED_USER, cannotSeeRetries = 3), BubbleTapped)
        assertEquals(SessionState(Phase.LISTENING), t.state)
        assertEquals(listOf(StartRecording), t.effects)
    }

    @Test
    fun tapWhenDoneStartsANewSession() {
        val t = machine.reduce(SessionState(Phase.DONE), BubbleTapped)
        assertEquals(SessionState(Phase.LISTENING), t.state)
        assertEquals(listOf(StartNewSession, StartRecording), t.effects)
    }

    @Test
    fun secondTapSendsTheRecording() {
        val t = machine.reduce(SessionState(Phase.LISTENING), BubbleTapped)
        assertEquals(thinking("s1", withRecording = true), t.state)
        assertEquals(listOf(SendStep("s1", null, withRecording = true)), t.effects)
    }

    // --- Accepted responses ---

    @ParameterizedTest
    @EnumSource(StepStatus::class, names = ["NEXT_STEP", "USER_INPUT"])
    fun playableStepIsSpokenAndHighlighted(status: StepStatus) {
        val step = response(status)
        val t = machine.reduce(thinking(retries = 2), received(step))
        assertEquals(SessionState(Phase.SPEAKING, active = ActiveStep(step, settings, null)), t.state)
        assertEquals(listOf(ShowInstruction("Tap Display", false), Highlight(target), PlayAudio(audio)), t.effects)
    }

    @Test
    fun playableStepWithoutBoundsHasNoHighlight() {
        val step = response(bounds = null)
        val t = machine.reduce(thinking(), received(step))
        assertEquals(Phase.SPEAKING, t.state.phase)
        assertEquals(listOf(ShowInstruction("Tap Display", false), PlayAudio(audio)), t.effects)
    }

    @ParameterizedTest
    @EnumSource(StepStatus::class, names = ["NEXT_STEP", "USER_INPUT"])
    fun unplayableStepWaitsWithAProminentInstruction(status: StepStatus) {
        val step = response(status, spoken = false)
        val t = machine.reduce(thinking(retries = 1), received(step, nowMs = 7_000))
        assertEquals(SessionState(Phase.WAITING, active = ActiveStep(step, settings, 7_000)), t.state)
        assertEquals(listOf(ShowInstruction("Tap Display", true), Highlight(target)), t.effects)
    }

    @Test
    fun spokenDeliveryWithoutAudioIsNotPlayable() {
        val step = response().copy(audioMp3B64 = null)
        val t = machine.reduce(thinking(), received(step, nowMs = 7_000))
        assertEquals(Phase.WAITING, t.state.phase)
        assertEquals(listOf(ShowInstruction("Tap Display", true), Highlight(target)), t.effects)
    }

    @Test
    fun unplayableStepWithoutBoundsHasNoHighlight() {
        val t = machine.reduce(thinking(), received(response(bounds = null, spoken = false)))
        assertEquals(Phase.WAITING, t.state.phase)
        assertEquals(listOf(ShowInstruction("Tap Display", true)), t.effects)
    }

    @ParameterizedTest
    @EnumSource(StepStatus::class, names = ["TASK_DONE", "REFUSED"])
    fun finishedOrRefusedEndsTheSession(status: StepStatus) {
        val spoken = machine.reduce(thinking(retries = 2), received(response(status, instruction = "All set")))
        assertEquals(SessionState(Phase.DONE), spoken.state)
        assertEquals(
            listOf(ClearHighlight, ShowInstruction("All set", false), PlayAudio(audio), EndSession),
            spoken.effects,
        )

        val silent = machine.reduce(thinking(), received(response(status, instruction = "All set", spoken = false)))
        assertEquals(SessionState(Phase.DONE), silent.state)
        assertEquals(listOf(ClearHighlight, ShowInstruction("All set", true), EndSession), silent.effects)
    }

    @Test
    fun needUserHandsOverToTheUser() {
        val previous = ActiveStep(response(stepId = "s0"), settings, 1_000)
        val spoken = machine.reduce(
            thinking(retries = 2, active = previous),
            received(response(StepStatus.NEED_USER, instruction = "Please enter your PIN")),
        )
        assertEquals(SessionState(Phase.NEED_USER), spoken.state)
        assertEquals(
            listOf(ClearHighlight, ShowInstruction("Please enter your PIN", false), PlayAudio(audio)),
            spoken.effects,
        )

        val silent = machine.reduce(
            thinking(),
            received(response(StepStatus.NEED_USER, instruction = "Please enter your PIN", spoken = false)),
        )
        assertEquals(SessionState(Phase.NEED_USER), silent.state)
        assertEquals(listOf(ClearHighlight, ShowInstruction("Please enter your PIN", true)), silent.effects)
    }

    @Test
    fun cannotSeeRetriesWithAFreshIdAfterADelay() {
        val done = LastStep("s6", StepResult.DONE)
        val t = machine.reduce(
            thinking(pending = "s7", retries = 1, lastStep = done),
            received(response(StepStatus.CANNOT_SEE, stepId = "s7", instruction = "One moment", bounds = null)),
        )
        assertEquals(thinking(pending = "s1", retries = 2, lastStep = done), t.state)
        assertEquals(
            listOf(
                ShowInstruction("One moment", false),
                PlayAudio(audio),
                SendStep("s1", done, withRecording = false, delayMs = 1_500),
            ),
            t.effects,
        )
    }

    @Test
    fun cannotSeeRetryResendsTheRecording() {
        var state = machine.reduce(SessionState(), BubbleTapped).state
        val first = machine.reduce(state, BubbleTapped)
        assertEquals(listOf(SendStep("s1", null, withRecording = true)), first.effects)
        state = first.state

        val retry = machine.reduce(state, received(response(StepStatus.CANNOT_SEE, stepId = "s1", bounds = null)))
        assertEquals(SendStep("s2", null, withRecording = true, delayMs = 1_500), retry.effects.last())
        assertEquals(thinking(pending = "s2", retries = 1, withRecording = true), retry.state)
    }

    @Test
    fun cannotSeeRetryResendsTheLastStepResult() {
        val sent = machine.reduce(waiting(response(stepId = "s0")), ScreenSettled(display, 20_000))
        val done = LastStep("s0", StepResult.DONE)
        assertEquals(SendStep("s1", done, withRecording = false), sent.effects.last())

        val retry = machine.reduce(sent.state, received(response(StepStatus.CANNOT_SEE, stepId = "s1", bounds = null)))
        assertEquals(SendStep("s2", done, withRecording = false, delayMs = 1_500), retry.effects.last())
        assertEquals("s2", retry.state.pendingStepId)
    }

    @Test
    fun chainedCannotSeeRetriesKeepCarryingTheSameRequest() {
        val timedOut = machine.reduce(waiting(response(stepId = "s0"), since = 0), Tick(45_000))
        val notDone = LastStep("s0", StepResult.NOT_DONE)
        assertEquals(SendStep("s1", notDone, withRecording = false), timedOut.effects.last())

        var state = timedOut.state
        val retries = mutableListOf<Effect>()
        repeat(3) {
            val t = machine.reduce(
                state,
                received(response(StepStatus.CANNOT_SEE, stepId = state.pendingStepId!!, bounds = null)),
            )
            state = t.state
            retries += t.effects.last()
        }
        assertEquals(
            listOf("s2", "s3", "s4").map { SendStep(it, notDone, withRecording = false, delayMs = 1_500) },
            retries,
        )

        // The same holds for a chain that started with the user's recording.
        var spoken = machine.reduce(SessionState(Phase.LISTENING), BubbleTapped).state // s5
        val spokenRetries = mutableListOf<Effect>()
        repeat(3) {
            val t = machine.reduce(
                spoken,
                received(response(StepStatus.CANNOT_SEE, stepId = spoken.pendingStepId!!, bounds = null)),
            )
            spoken = t.state
            spokenRetries += t.effects.last()
        }
        assertEquals(
            listOf("s6", "s7", "s8").map { SendStep(it, null, withRecording = true, delayMs = 1_500) },
            spokenRetries,
        )
    }

    @Test
    fun anAcceptedStepLeavesNothingForTheNextRequest() {
        var state = machine.reduce(SessionState(Phase.LISTENING), BubbleTapped).state // s1, with recording
        state = machine.reduce(state, received(response(StepStatus.CANNOT_SEE, stepId = "s1", bounds = null))).state // s2
        // A real step for s2 is accepted: the remembered request is gone.
        state = machine.reduce(state, received(response(stepId = "s2"))).state
        assertEquals(SessionState(Phase.SPEAKING, active = ActiveStep(response(stepId = "s2"), settings, null)), state)

        val next = machine.reduce(state, ScreenSettled(display, 6_000))
        val done = LastStep("s2", StepResult.DONE)
        assertEquals(SendStep("s3", done, withRecording = false), next.effects.last())

        val retry = machine.reduce(next.state, received(response(StepStatus.CANNOT_SEE, stepId = "s3", bounds = null)))
        assertEquals(SendStep("s4", done, withRecording = false, delayMs = 1_500), retry.effects.last())

        // A new turn after need_user starts clean as well.
        val handedOver = machine.reduce(
            retry.state,
            received(response(StepStatus.NEED_USER, stepId = "s4", bounds = null)),
        ).state
        assertEquals(SessionState(Phase.NEED_USER), handedOver)
        val listening = machine.reduce(handedOver, BubbleTapped).state
        val fresh = machine.reduce(listening, BubbleTapped)
        assertEquals(listOf(SendStep("s5", null, withRecording = true)), fresh.effects)
    }

    @Test
    fun cannotSeeWithoutAudioShowsTheInstruction() {
        val t = machine.reduce(
            thinking(),
            received(response(StepStatus.CANNOT_SEE, instruction = "One moment", bounds = null, spoken = false)),
        )
        assertEquals(thinking(pending = "s1", retries = 1), t.state)
        assertEquals(
            listOf(ShowInstruction("One moment", true), SendStep("s1", null, false, delayMs = 1_500)),
            t.effects,
        )
    }

    @Test
    fun cannotSeeAtTheRetryLimitHandsOverToTheUser() {
        val t = machine.reduce(
            thinking(retries = 3),
            received(response(StepStatus.CANNOT_SEE, instruction = "I can't see the screen", bounds = null)),
        )
        assertEquals(SessionState(Phase.NEED_USER, cannotSeeRetries = 3), t.state)
        assertEquals(listOf(ShowInstruction("I can't see the screen", false), PlayAudio(audio)), t.effects)

        val silent = machine.reduce(
            thinking(retries = 3),
            received(response(StepStatus.CANNOT_SEE, instruction = "I can't see", bounds = null, spoken = false)),
        )
        assertEquals(Phase.NEED_USER, silent.state.phase)
        assertEquals(listOf(ShowInstruction("I can't see", true)), silent.effects)
    }

    @Test
    fun anyOtherResponseResetsTheRetries() {
        val t = machine.reduce(thinking(retries = 3), received(response()))
        assertEquals(0, t.state.cannotSeeRetries)
    }

    // --- Request failures ---

    @Test
    fun failedPendingRequestShowsAConnectionProblem() {
        val t = machine.reduce(thinking(pending = "s4"), RequestFailed("s4"))
        assertEquals(Phase.NEED_USER, t.state.phase)
        assertNull(t.state.pendingStepId)
        assertNull(t.state.active)
        assertEquals(listOf(ClearHighlight, ShowConnectionProblem), t.effects)
    }

    @Test
    fun failureForAnotherIdIsIgnored() {
        assertNoOp(thinking(pending = "s4"), RequestFailed("s3"))
    }

    @ParameterizedTest
    @EnumSource(Phase::class, mode = EnumSource.Mode.EXCLUDE, names = ["THINKING"])
    fun failureOutsideThinkingIsIgnored(phase: Phase) {
        assertNoOp(stateIn(phase, pending = "s4"), RequestFailed("s4"))
    }

    // --- Speaking ---

    @Test
    fun playbackEndStartsTheWait() {
        val step = response()
        val t = machine.reduce(speaking(step), PlaybackEnded(12_000))
        assertEquals(SessionState(Phase.WAITING, active = ActiveStep(step, settings, 12_000)), t.state)
        assertEquals(emptyList<Effect>(), t.effects)
    }

    @Test
    fun stepDoneWhileSpeakingStopsTheAudioAndMovesOn() {
        val t = machine.reduce(speaking(response(stepId = "s9")), ScreenSettled(display, 6_000))
        assertEquals(Phase.THINKING, t.state.phase)
        assertEquals("s1", t.state.pendingStepId)
        assertEquals(
            listOf(StopAudio, ClearHighlight, SendStep("s1", LastStep("s9", StepResult.DONE), withRecording = false)),
            t.effects,
        )
    }

    @Test
    fun onlyDoneActsWhileSpeaking() {
        // Unchanged screen: KEEP_WAITING.
        assertNoOp(speaking(), ScreenSettled(settings, 6_000))
        // App switch on a text_visible step: NOT_DONE, still ignored while speaking.
        assertNoOp(speaking(), ScreenSettled(screen("Inbox", "com.example.mail"), 6_000))
    }

    @Test
    fun speakingVerdictUsesZeroElapsed() {
        // Even long after the step began, speaking never times out the step.
        assertNoOp(speaking(), ScreenSettled(settings, 1_000_000))
    }

    // --- Waiting ---

    @Test
    fun stepDoneWhileWaitingMovesOn() {
        val t = machine.reduce(waiting(response(stepId = "s9")), ScreenSettled(display, 20_000))
        assertEquals(Phase.THINKING, t.state.phase)
        assertEquals("s1", t.state.pendingStepId)
        assertEquals(
            listOf(ClearHighlight, SendStep("s1", LastStep("s9", StepResult.DONE), withRecording = false)),
            t.effects,
        )
    }

    @Test
    fun appSwitchWhileWaitingIsNotDone() {
        val t = machine.reduce(waiting(response(stepId = "s9")), ScreenSettled(screen("Inbox", "com.x"), 20_000))
        assertEquals(Phase.THINKING, t.state.phase)
        assertEquals(
            listOf(ClearHighlight, SendStep("s1", LastStep("s9", StepResult.NOT_DONE), withRecording = false)),
            t.effects,
        )
    }

    @Test
    fun waitingVerdictUsesTimeSinceTheWaitBegan() {
        assertNoOp(waiting(since = 10_000), ScreenSettled(settings, 54_999))
        val t = machine.reduce(waiting(response(stepId = "s9"), since = 10_000), ScreenSettled(settings, 55_000))
        assertEquals(
            listOf(ClearHighlight, SendStep("s1", LastStep("s9", StepResult.NOT_DONE), withRecording = false)),
            t.effects,
        )
    }

    @Test
    fun keepWaitingChangesNothing() {
        assertNoOp(waiting(), ScreenSettled(settings, 20_000))
    }

    @Test
    fun waitTimeoutSendsNotDone() {
        val state = waiting(response(stepId = "s9"), since = 10_000)
        assertNoOp(state, Tick(54_999))

        val t = machine.reduce(state, Tick(55_000))
        assertEquals(Phase.THINKING, t.state.phase)
        assertEquals("s1", t.state.pendingStepId)
        assertEquals(
            listOf(ClearHighlight, SendStep("s1", LastStep("s9", StepResult.NOT_DONE), withRecording = false)),
            t.effects,
        )
    }

    // --- Stop ---

    @ParameterizedTest
    @EnumSource(Phase::class, mode = EnumSource.Mode.EXCLUDE, names = ["IDLE"])
    fun stopFromAnyActivePhaseClearsEverything(phase: Phase) {
        val t = machine.reduce(stateIn(phase, pending = "s4", retries = 2), StopRequested)
        assertEquals(SessionState(), t.state)
        assertEquals(listOf(StopAudio, ClearHighlight, EndSession), t.effects)
    }

    @Test
    fun stopWhenIdleIsANoOp() {
        assertNoOp(SessionState(), StopRequested)
    }

    // --- Stale and duplicate responses (Review Focus 4) ---

    /** Sends "s1", gets cannot_see for it, and returns the state now waiting on the retry "s2". */
    private fun retriedAfterCannotSee(): SessionState {
        val sent = machine.reduce(SessionState(Phase.LISTENING), BubbleTapped).state
        assertEquals("s1", sent.pendingStepId)
        val retried = machine.reduce(sent, received(response(StepStatus.CANNOT_SEE, stepId = "s1", bounds = null))).state
        assertEquals("s2", retried.pendingStepId)
        return retried
    }

    @Test
    fun staleResponseAfterCannotSeeRetryIsIgnored() {
        val retried = retriedAfterCannotSee()
        assertNoOp(retried, received(response(stepId = "s1", instruction = "Tap Old")))
        assertNoOp(retried, received(response(StepStatus.TASK_DONE, stepId = "s1")))
        assertNoOp(retried, received(response(StepStatus.CANNOT_SEE, stepId = "s1")))
    }

    @Test
    fun responseAfterStopIsIgnored() {
        val stopped = machine.reduce(thinking(pending = "s1"), StopRequested).state
        assertEquals(Phase.IDLE, stopped.phase)
        assertNoOp(stopped, received(response(stepId = "s1")))
    }

    @Test
    fun duplicateDeliveryIsANoOp() {
        val step = response(stepId = "s1")
        val first = machine.reduce(thinking(pending = "s1"), received(step))
        assertEquals(Phase.SPEAKING, first.state.phase)
        assertNoOp(first.state, received(step))
    }

    @Test
    fun duplicateDeliveryOfAnUnplayableStepIsANoOp() {
        val step = response(stepId = "s1", spoken = false)
        val first = machine.reduce(thinking(pending = "s1"), received(step))
        assertEquals(Phase.WAITING, first.state.phase)
        assertNoOp(first.state, received(step))
    }

    @ParameterizedTest
    @EnumSource(Phase::class, names = ["LISTENING", "SPEAKING", "WAITING", "NEED_USER", "DONE"])
    fun matchingIdOutsideThinkingIsIgnored(phase: Phase) {
        assertNoOp(stateIn(phase, pending = "s1"), received(response(stepId = "s1")))
    }

    @Test
    fun responseWithAnotherIdWhileThinkingIsIgnored() {
        assertNoOp(thinking(pending = "s2"), received(response(stepId = "s1")))
        assertNoOp(thinking(pending = "s2"), received(response(StepStatus.TASK_DONE, stepId = "s1")))
        assertNoOp(thinking(pending = "s2"), received(response(StepStatus.CANNOT_SEE, stepId = "s1")))
    }

    @Test
    fun failureForAnOldIdWhileANewerStepIsPendingIsIgnored() {
        assertNoOp(retriedAfterCannotSee(), RequestFailed("s1"))
    }

    // --- Scenarios ---

    @Test
    fun fullHappyPath() {
        val effects = mutableListOf<Effect>()
        var state = SessionState()
        fun on(event: SessionEvent) {
            val t = machine.reduce(state, event)
            state = t.state
            effects += t.effects
        }

        on(BubbleTapped)
        on(BubbleTapped)
        on(StepReceived(response(stepId = "s1"), settings, 1_000))
        on(PlaybackEnded(3_000))
        on(ScreenSettled(display, 5_000))
        on(StepReceived(response(StepStatus.TASK_DONE, stepId = "s2", instruction = "Done", bounds = null), display, 6_000))

        assertEquals(SessionState(Phase.DONE), state)
        assertEquals(
            listOf(
                StartNewSession,
                StartRecording,
                SendStep("s1", null, withRecording = true),
                ShowInstruction("Tap Display", false),
                Highlight(target),
                PlayAudio(audio),
                ClearHighlight,
                SendStep("s2", LastStep("s1", StepResult.DONE), withRecording = false),
                ClearHighlight,
                ShowInstruction("Done", false),
                PlayAudio(audio),
                EndSession,
            ),
            effects,
        )
    }

    @Test
    fun textOnlyGoesStraightToWaiting() {
        var state = machine.reduce(SessionState(Phase.LISTENING), BubbleTapped).state
        val t = machine.reduce(state, StepReceived(response(stepId = "s1", spoken = false), settings, 2_000))
        state = t.state
        assertEquals(Phase.WAITING, state.phase)
        assertEquals(2_000L, state.active?.waitingSinceMs)
        assertEquals(listOf(ShowInstruction("Tap Display", true), Highlight(target)), t.effects)
        assertTrue(t.effects.none { it is PlayAudio })
    }

    @Test
    fun cannotSeeRetriesThenNeedUser() {
        var state = machine.reduce(SessionState(Phase.LISTENING), BubbleTapped).state
        val sends = mutableListOf<SendStep>()
        repeat(3) {
            val pending = state.pendingStepId!!
            val t = machine.reduce(
                state,
                received(response(StepStatus.CANNOT_SEE, stepId = pending, bounds = null, spoken = false)),
            )
            state = t.state
            assertEquals(Phase.THINKING, state.phase)
            assertEquals(it + 1, state.cannotSeeRetries)
            sends += t.effects.filterIsInstance<SendStep>()
        }
        assertEquals(
            listOf("s2", "s3", "s4").map { SendStep(it, null, withRecording = true, delayMs = 1_500) },
            sends,
        )

        val fourth = machine.reduce(
            state,
            received(response(StepStatus.CANNOT_SEE, stepId = "s4", instruction = "I can't see", bounds = null, spoken = false)),
        )
        assertEquals(Phase.NEED_USER, fourth.state.phase)
        assertNull(fourth.state.pendingStepId)
        assertEquals(listOf(ShowInstruction("I can't see", true)), fourth.effects)
    }

    @Test
    fun unlistedPairsAreNoOps() {
        assertNoOp(SessionState(), PlaybackEnded(1_000))
        assertNoOp(thinking(), Tick(1_000_000))
        assertNoOp(speaking(), BubbleTapped)
        assertNoOp(waiting(), BubbleTapped)
        assertNoOp(thinking(), BubbleTapped)
        assertNoOp(waiting(), PlaybackEnded(20_000))
        assertNoOp(speaking(), Tick(1_000_000))
        assertNoOp(SessionState(Phase.LISTENING), ScreenSettled(display, 1_000))
        assertNoOp(SessionState(Phase.DONE), Tick(1_000_000))
    }

    @Test
    fun newStepIdsAreFresh() {
        var state = machine.reduce(SessionState(Phase.LISTENING), BubbleTapped).state
        val ids = mutableListOf(state.pendingStepId!!)
        // cannot_see retry
        state = machine.reduce(state, received(response(StepStatus.CANNOT_SEE, stepId = ids.last(), bounds = null))).state
        ids += state.pendingStepId!!
        // spoken step, done while speaking
        state = machine.reduce(state, received(response(stepId = ids.last()))).state
        state = machine.reduce(state, ScreenSettled(display, 6_000)).state
        ids += state.pendingStepId!!
        // text-only step, done while waiting
        state = machine.reduce(state, StepReceived(response(stepId = ids.last(), spoken = false), settings, 7_000)).state
        state = machine.reduce(state, ScreenSettled(display, 8_000)).state
        ids += state.pendingStepId!!
        // text-only step, timed out
        state = machine.reduce(state, StepReceived(response(stepId = ids.last(), spoken = false), settings, 9_000)).state
        state = machine.reduce(state, Tick(54_000)).state
        ids += state.pendingStepId!!

        assertEquals(5, ids.size)
        assertEquals(ids.size, ids.toSet().size, "ids must be distinct: $ids")
    }

    /** A state in [phase] that is internally consistent for that phase. */
    private fun stateIn(phase: Phase, pending: String? = null, retries: Int = 0): SessionState = when (phase) {
        Phase.SPEAKING -> speaking().copy(pendingStepId = pending, cannotSeeRetries = retries)
        Phase.WAITING -> waiting().copy(pendingStepId = pending, cannotSeeRetries = retries)
        else -> SessionState(phase, pendingStepId = pending, cannotSeeRetries = retries)
    }
}
