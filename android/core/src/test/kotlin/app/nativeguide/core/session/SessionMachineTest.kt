package app.nativeguide.core.session

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.Delivery
import app.nativeguide.core.contract.DoneWhen
import app.nativeguide.core.contract.DoneWhenKind
import app.nativeguide.core.contract.LastStep
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.StepAction
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.StepResult
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.contract.UiElement
import app.nativeguide.core.session.Effect.ClearHighlight
import app.nativeguide.core.session.Effect.EndSession
import app.nativeguide.core.session.Effect.Highlight
import app.nativeguide.core.session.Effect.PlayAudio
import app.nativeguide.core.session.Effect.SendStep
import app.nativeguide.core.session.Effect.ShowCannotSee
import app.nativeguide.core.session.Effect.ShowConnectionProblem
import app.nativeguide.core.session.Effect.ShowInstruction
import app.nativeguide.core.session.Effect.StartNewSession
import app.nativeguide.core.session.Effect.StartRecording
import app.nativeguide.core.session.Effect.StopAudio
import app.nativeguide.core.session.SessionEvent.BubbleTapped
import app.nativeguide.core.session.SessionEvent.PlaybackEnded
import app.nativeguide.core.session.SessionEvent.RequestFailed
import app.nativeguide.core.session.SessionEvent.ScreenBlocked
import app.nativeguide.core.session.SessionEvent.ScreenSettled
import app.nativeguide.core.session.SessionEvent.StepReceived
import app.nativeguide.core.session.SessionEvent.StopRequested
import app.nativeguide.core.session.SessionEvent.Tick
import app.nativeguide.core.verify.VerificationPolicy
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
        val spoken = machine.reduce(
            thinking(retries = 2),
            received(response(status, instruction = "All set", bounds = null)),
        )
        assertEquals(SessionState(Phase.DONE), spoken.state)
        assertEquals(
            listOf(ClearHighlight, ShowInstruction("All set", false), PlayAudio(audio), EndSession),
            spoken.effects,
        )

        val silent = machine.reduce(
            thinking(),
            received(response(status, instruction = "All set", bounds = null, spoken = false)),
        )
        assertEquals(SessionState(Phase.DONE), silent.state)
        assertEquals(listOf(ClearHighlight, ShowInstruction("All set", true), EndSession), silent.effects)
    }

    // --- ANS: a task_done that points at its answer ---

    /** The answer's element, still on the fresh read: highlighted instead of cleared, and the session ends. */
    @Test
    fun taskDoneWithBoundsHighlightsTheAnswer() {
        val answer = Effect.HighlightAnswer(target, settings, "e1")
        val spoken = machine.reduce(
            thinking(retries = 2),
            received(response(StepStatus.TASK_DONE, instruction = "It is 24 degrees")),
        )
        assertEquals(SessionState(Phase.DONE), spoken.state)
        assertEquals(
            listOf(ShowInstruction("It is 24 degrees", false), answer, PlayAudio(audio), EndSession),
            spoken.effects,
        )

        val silent = machine.reduce(
            thinking(),
            received(response(StepStatus.TASK_DONE, instruction = "It is 24 degrees", spoken = false)),
        )
        assertEquals(SessionState(Phase.DONE), silent.state)
        assertEquals(listOf(ShowInstruction("It is 24 degrees", true), answer, EndSession), silent.effects)

        // The element is named by its id in the fresh read, which is renumbered on every read.
        val renumbered = settings.copy(elements = settings.elements.map { it.copy(id = "e9") })
        val fresh = machine.reduce(
            thinking(),
            StepReceived(response(StepStatus.TASK_DONE, spoken = false), settings, 5_000, baseline = renumbered),
        )
        assertEquals(Effect.HighlightAnswer(target, renumbered, "e9"), fresh.effects[1])

        // m-3: the ring frames the element itself, never wider bounds that merely overlap it.
        val wide = machine.reduce(
            thinking(),
            received(response(StepStatus.TASK_DONE, spoken = false).copy(bounds = Bounds(0, 0, 1_080, 2_400))),
        )
        assertEquals(answer, wide.effects[1])
    }

    /**
     * Feature I: a page still loading (an ad, a toolbar sliding in) pushed the answer down while the
     * answer was planned. Its words did not change, so the ring goes where the fresh read shows it now.
     */
    @Test
    fun anAnswerThePageMovedWhilePlanningIsRingedWhereItIsNow() {
        val pushed = settings.copy(elements = settings.elements.map { it.copy(id = "e4", bounds = Bounds(0, 600, 1_080, 700)) })
        val t = machine.reduce(
            thinking(),
            StepReceived(response(StepStatus.TASK_DONE, spoken = false), settings, 5_000, baseline = pushed),
        )
        assertEquals(SessionState(Phase.DONE), t.state)
        assertEquals(Effect.HighlightAnswer(Bounds(0, 600, 1_080, 700), pushed, "e4"), t.effects[1])
    }

    /** Never a ring on something the screen does not show: the task_done is then exactly as before. */
    @Test
    fun anAnswerNotOnTheScreenIsNotHighlighted() {
        val done = response(StepStatus.TASK_DONE, instruction = "All set", spoken = false)
        val asBefore = listOf(ClearHighlight, ShowInstruction("All set", true), EndSession)
        val cases = mapOf(
            "the read at arrival was blocked" to StepReceived(done, settings, 5_000, baseline = null),
            "the element is gone" to StepReceived(done, settings, 5_000, baseline = display),
            "another app is in front" to StepReceived(done, settings, 5_000, baseline = screen("Display", "com.other")),
            "bounds without an element" to received(done.copy(elementId = null)),
            "an element the bounds miss" to received(done.copy(bounds = Bounds(0, 500, 100, 600))),
            "an unknown element" to received(done.copy(elementId = "e7")),
        )
        for ((case, event) in cases) {
            val t = machine.reduce(thinking(), event)
            assertEquals(SessionState(Phase.DONE), t.state, case)
            assertEquals(asBefore, t.effects, case)
        }
        // A refusal never points at anything.
        val refused = machine.reduce(thinking(), received(done.copy(status = StepStatus.REFUSED)))
        assertEquals(asBefore, refused.effects)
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

    /** Feature E: a retry while an app is still opening says and shows nothing; it only asks again. */
    @Test
    fun cannotSeeRetriesWithAFreshIdAfterADelay() {
        val done = LastStep("s6", StepResult.DONE)
        val t = machine.reduce(
            thinking(pending = "s7", retries = 1, lastStep = done),
            received(response(StepStatus.CANNOT_SEE, stepId = "s7", instruction = "One moment", bounds = null)),
        )
        assertEquals(thinking(pending = "s1", retries = 2, lastStep = done), t.state)
        assertEquals(listOf(SendStep("s1", done, withRecording = false, delayMs = 1_500)), t.effects)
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

    /** Feature E: the first retry of a wait shows the quiet "waiting for the app" caption, never the backend's line. */
    @Test
    fun theFirstCannotSeeRetryShowsOnlyTheWaitingCaption() {
        for (spoken in listOf(true, false)) {
            val t = machine.reduce(
                thinking(pending = "s0"),
                received(response(StepStatus.CANNOT_SEE, stepId = "s0", instruction = "Tap me again", bounds = null, spoken = spoken)),
            )
            assertEquals(Phase.THINKING, t.state.phase)
            assertEquals(1, t.state.cannotSeeRetries)
            assertEquals(listOf(Effect.ShowWaitingForApp, SendStep(t.state.pendingStepId!!, null, false, delayMs = 1_500)), t.effects)
        }
    }

    @Test
    fun cannotSeeAtTheRetryLimitHandsOverToTheUser() {
        val max = SessionMachine.MAX_CANNOT_SEE_RETRIES
        val t = machine.reduce(
            thinking(retries = max),
            received(response(StepStatus.CANNOT_SEE, instruction = "I can't see the screen", bounds = null)),
        )
        assertEquals(SessionState(Phase.NEED_USER, cannotSeeRetries = max, resendOnTap = true), t.state)
        assertEquals(listOf(ShowInstruction("I can't see the screen", false), PlayAudio(audio)), t.effects)

        val silent = machine.reduce(
            thinking(retries = max),
            received(response(StepStatus.CANNOT_SEE, instruction = "I can't see", bounds = null, spoken = false)),
        )
        assertEquals(Phase.NEED_USER, silent.state.phase)
        assertEquals(listOf(ShowInstruction("I can't see", true)), silent.effects)
    }

    /**
     * Feature E: while an app opens the backend answers cannot_see again and again. Every automatic
     * retry is silent (no speech, no line shown); only when the whole wait has run out is the line
     * said and shown, once, and the person's tap tries again (item 5).
     */
    @Test
    fun cannotSeeRetriesAreSilentUntilTheWaitRunsOut() {
        var state = machine.reduce(SessionState(Phase.LISTENING), BubbleTapped).state
        val retries = mutableListOf<List<Effect>>()
        repeat(SessionMachine.MAX_CANNOT_SEE_RETRIES) {
            val t = machine.reduce(
                state,
                received(response(StepStatus.CANNOT_SEE, stepId = state.pendingStepId!!, instruction = "Tap me again", bounds = null)),
            )
            state = t.state
            assertEquals(Phase.THINKING, state.phase)
            retries += t.effects
        }
        for ((i, effects) in retries.withIndex()) {
            assertTrue(effects.none { it is ShowInstruction || it is PlayAudio }, "retry ${i + 1} must be silent: $effects")
            assertEquals(SendStep(effects.filterIsInstance<SendStep>().single().stepId, null, withRecording = true, delayMs = 1_500), effects.last())
        }
        assertEquals(listOf(Effect.ShowWaitingForApp), retries.first().filterIsInstance<Effect.ShowWaitingForApp>())
        assertTrue(retries.drop(1).flatten().none { it is Effect.ShowWaitingForApp }, "the waiting caption is shown once")

        val last = machine.reduce(
            state,
            received(response(StepStatus.CANNOT_SEE, stepId = state.pendingStepId!!, instruction = "Tap me again", bounds = null)),
        )
        assertEquals(Phase.NEED_USER, last.state.phase)
        assertTrue(last.state.resendOnTap)
        assertEquals(listOf(ShowInstruction("Tap me again", false), PlayAudio(audio)), last.effects)
    }

    /** Feature E: the automatic retries wait about 12 s in all, long enough for a slow app to open. */
    @Test
    fun theWaitForAnOpeningAppLastsAboutTwelveSeconds() {
        assertEquals(1_500L, SessionMachine.CANNOT_SEE_RETRY_DELAY_MS)
        assertEquals(12_000L, SessionMachine.MAX_CANNOT_SEE_RETRIES * SessionMachine.CANNOT_SEE_RETRY_DELAY_MS)
    }

    /** Feature E: Stop ends the wait at once, and an answer for the retry that was pending is ignored. */
    @Test
    fun stopEndsTheWaitAndALateAnswerIsIgnored() {
        var state = machine.reduce(SessionState(Phase.LISTENING), BubbleTapped).state
        repeat(2) {
            state = machine.reduce(state, received(response(StepStatus.CANNOT_SEE, stepId = state.pendingStepId!!, bounds = null))).state
        }
        val pending = state.pendingStepId!!
        val stopped = machine.reduce(state, StopRequested)
        assertEquals(SessionState(), stopped.state)
        assertEquals(listOf(StopAudio, ClearHighlight, EndSession), stopped.effects)
        assertNoOp(stopped.state, received(response(StepStatus.CANNOT_SEE, stepId = pending, bounds = null)))
        assertNoOp(stopped.state, received(response(stepId = pending)))
    }

    @Test
    fun anyOtherResponseResetsTheRetries() {
        val t = machine.reduce(thinking(retries = 3), received(response()))
        assertEquals(0, t.state.cannotSeeRetries)
    }

    /**
     * Item 5: when the cannot_see retries run out, the person hears "wait a moment and tap me again".
     * That tap sends the same request again, under a fresh id: no recording, no answer turn.
     */
    @Test
    fun tapAfterTheCannotSeeRetriesRunOutSendsTheStepAgain() {
        val notDone = LastStep("s0", StepResult.NOT_DONE)
        var state = machine.reduce(waiting(response(stepId = "s0"), since = 0), Tick(45_000)).state // s1
        repeat(SessionMachine.MAX_CANNOT_SEE_RETRIES + 1) {
            state = machine.reduce(
                state,
                received(response(StepStatus.CANNOT_SEE, stepId = state.pendingStepId!!, bounds = null)),
            ).state
        }
        assertEquals(Phase.NEED_USER, state.phase)
        assertEquals(notDone, state.lastSentLastStep)

        // s1 and its MAX retries are spent: the tap's request is the next id.
        val tapId = "s${SessionMachine.MAX_CANNOT_SEE_RETRIES + 2}"
        val tap = machine.reduce(state, BubbleTapped)
        assertEquals(listOf(StopAudio, SendStep(tapId, notDone, withRecording = false)), tap.effects)
        assertEquals(
            SessionState(
                Phase.THINKING,
                pendingStepId = tapId,
                cannotSeeRetries = SessionMachine.MAX_CANNOT_SEE_RETRIES,
                lastSentLastStep = notDone,
            ),
            tap.state,
        )

        // One try per tap: a cannot_see again hands back to the person at once, with the same tap.
        val again = machine.reduce(tap.state, received(response(StepStatus.CANNOT_SEE, stepId = tapId, bounds = null)))
        assertEquals(Phase.NEED_USER, again.state.phase)
        assertTrue(again.effects.none { it is SendStep })
        assertEquals(
            SendStep("s${SessionMachine.MAX_CANNOT_SEE_RETRIES + 3}", notDone, withRecording = false),
            machine.reduce(again.state, BubbleTapped).effects.last(),
        )

        // A step for the retry is accepted as usual, and the next need_user is an answer turn again.
        val shown = machine.reduce(tap.state, received(response(stepId = tapId, spoken = false)))
        assertEquals(Phase.WAITING, shown.state.phase)
        assertEquals(0, shown.state.cannotSeeRetries)
        assertEquals(false, shown.state.resendOnTap)
    }

    /** Item 5: a NEED_USER that is not an exhausted cannot_see keeps the answer turn. */
    @Test
    fun otherHandOversStillTakeAnAnswerTurn() {
        val asked = machine.reduce(
            thinking(retries = 3),
            received(response(StepStatus.NEED_USER, instruction = "Which song?", bounds = null, spoken = false)),
        ).state
        val failed = machine.reduce(thinking(retries = 3), RequestFailed("s1")).state
        for (handedOver in listOf(asked, failed)) {
            assertEquals(Phase.NEED_USER, handedOver.phase)
            val t = machine.reduce(handedOver, BubbleTapped)
            assertEquals(SessionState(Phase.LISTENING), t.state)
            assertEquals(listOf(StartRecording), t.effects)
        }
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
    fun doneAndNotDoneActWhileSpeaking() {
        // Unchanged screen: KEEP_WAITING.
        assertNoOp(speaking(), ScreenSettled(settings, 6_000))
        // CD-18: an app switch on a text_visible step is NOT_DONE while speaking too, and the audio stops.
        val t = machine.reduce(speaking(response(stepId = "s9")), ScreenSettled(screen("Inbox", "com.example.mail"), 6_000))
        assertEquals(
            listOf(StopAudio, ClearHighlight, SendStep("s1", LastStep("s9", StepResult.NOT_DONE), withRecording = false)),
            t.effects,
        )
    }

    /** 30 Dec: "Tap Chrome" on the home screen is done once Chrome, as the phone names it, is in front. */
    @Test
    fun theAppATappedIconNamesOpeningIsDoneWhileSpeakingOrWaiting() {
        val home = screen("Chrome", packageName = "com.google.android.apps.nexuslauncher")
        val tapChrome = response(stepId = "s9", instruction = "Tap Chrome", doneWhen = DoneWhen(DoneWhenKind.SCREEN_CHANGED))
        val chrome = screen("Search or type URL", packageName = "com.android.chrome")
        val opened = ScreenSettled(chrome, 12_000, currentAppNames = listOf("Chrome"))

        val whileSpeaking = SessionState(Phase.SPEAKING, active = ActiveStep(tapChrome, home, waitingSinceMs = null))
        assertEquals(
            listOf(StopAudio, ClearHighlight, SendStep("s1", LastStep("s9", StepResult.DONE), withRecording = false)),
            machine.reduce(whileSpeaking, opened).effects,
        )
        val whileWaiting = SessionState(Phase.WAITING, active = ActiveStep(tapChrome, home, waitingSinceMs = 10_000))
        assertEquals(
            listOf(ClearHighlight, SendStep("s2", LastStep("s9", StepResult.DONE), withRecording = false)),
            machine.reduce(whileWaiting, opened).effects,
        )
        // Without the app's name, CD-12 as before.
        assertEquals(
            listOf(ClearHighlight, SendStep("s3", LastStep("s9", StepResult.NOT_DONE), withRecording = false)),
            machine.reduce(whileWaiting, ScreenSettled(chrome, 12_000)).effects,
        )
    }

    /** CD-18: a wrong screen in the same app, with the target gone, ends the step at once while speaking. */
    @Test
    fun aWrongScreenWhileSpeakingStopsTheAudioAndIsNotDone() {
        val t = machine.reduce(speaking(response(stepId = "s9")), ScreenSettled(screen("Sound & vibration"), 6_000))
        assertEquals(Phase.THINKING, t.state.phase)
        assertEquals(
            listOf(StopAudio, ClearHighlight, SendStep("s1", LastStep("s9", StepResult.NOT_DONE), withRecording = false)),
            t.effects,
        )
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

    /** CD-12: the target is gone and the screen is not the expected one. No need to wait out the limit. */
    @Test
    fun aWrongScreenWhileWaitingIsNotDone() {
        val t = machine.reduce(waiting(response(stepId = "s9")), ScreenSettled(screen("Sound & vibration"), 20_000))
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

    // --- Blocked windows (P0-1a): a protected window is never verified ---

    @Test
    fun blockedScreenWhileWaitingClearsTheSpotlightAndGivesNoVerdict() {
        val t = machine.reduce(waiting(), ScreenBlocked(20_000))
        assertEquals(Phase.WAITING, t.state.phase)
        assertEquals(20_000L, t.state.active?.blockedSinceMs)
        assertEquals(listOf(ClearHighlight), t.effects)
    }

    @Test
    fun blockedScreenWhileSpeakingKeepsTheAudio() {
        val t = machine.reduce(speaking(), ScreenBlocked(6_000))
        assertEquals(Phase.SPEAKING, t.state.phase)
        assertEquals(listOf(ClearHighlight), t.effects)
    }

    @Test
    fun aSecondBlockedReadIsANoOp() =
        assertNoOp(machine.reduce(waiting(), ScreenBlocked(20_000)).state, ScreenBlocked(21_000))

    @Test
    fun blockedScreenOutsideGuidingIsANoOp() {
        assertNoOp(thinking(), ScreenBlocked(1_000))
        assertNoOp(SessionState(), ScreenBlocked(1_000))
    }

    @ParameterizedTest
    @EnumSource(Phase::class, mode = EnumSource.Mode.EXCLUDE, names = ["SPEAKING", "WAITING"])
    fun blockedScreenInAnyOtherPhaseIsANoOp(phase: Phase) {
        assertNoOp(stateIn(phase, pending = "s4"), ScreenBlocked(1_000))
    }

    @Test
    fun readableScreenAfterABlockRestoresTheStep() {
        val blocked = machine.reduce(waiting(), ScreenBlocked(20_000)).state
        val t = machine.reduce(blocked, ScreenSettled(settings, 25_000))
        assertNull(t.state.active?.blockedSinceMs)
        assertEquals(listOf(ShowInstruction("Tap Display", prominent = false), Highlight(target)), t.effects)
    }

    @Test
    fun readableScreenAfterABlockStillGetsItsVerdict() {
        val blocked = machine.reduce(waiting(response(stepId = "s9")), ScreenBlocked(20_000)).state
        val t = machine.reduce(blocked, ScreenSettled(display, 25_000))
        assertEquals(listOf(ClearHighlight, SendStep("s1", LastStep("s9", StepResult.DONE), withRecording = false)), t.effects)
    }

    @Test
    fun readableScreenAfterABlockWhileSpeakingRestoresTheStep() {
        val blocked = machine.reduce(speaking(), ScreenBlocked(6_000)).state
        val t = machine.reduce(blocked, ScreenSettled(settings, 7_000))
        assertEquals(Phase.SPEAKING, t.state.phase)
        assertNull(t.state.active?.blockedSinceMs)
        assertEquals(listOf(ShowInstruction("Tap Display", prominent = false), Highlight(target)), t.effects)
    }

    @Test
    fun restoringAStepWithoutBoundsShowsOnlyItsInstruction() {
        val blocked = machine.reduce(waiting(response(bounds = null, spoken = false)), ScreenBlocked(20_000)).state
        val t = machine.reduce(blocked, ScreenSettled(settings, 25_000))
        assertEquals(listOf(ShowInstruction("Tap Display", prominent = true)), t.effects)
    }

    /** A3 stale evidence: a ring comes back only where an element of the fresh read lies at its bounds. */
    @Test
    fun restoringAStepWhoseBoundsHoldNothingGetsNoRing() {
        val blocked = machine.reduce(waiting(), ScreenBlocked(20_000)).state
        // "Display" is still on screen, so the step goes on, but nothing lies at the step's bounds now.
        val moved = ScreenSnapshot(
            "com.android.settings",
            "Settings",
            elements = listOf(UiElement("e1", "button", "Display", null, Bounds(0, 1500, 1080, 1600), clickable = true)),
        )
        val t = machine.reduce(blocked, ScreenSettled(moved, 25_000))
        assertNull(t.state.active?.blockedSinceMs)
        assertEquals(listOf(ShowInstruction("Tap Display", prominent = false)), t.effects)
    }

    @Test
    fun restoringAScrollStepKeepsTheScrollCue() {
        val scroll = response().copy(action = StepAction.SCROLL)
        val blocked = machine.reduce(waiting(scroll), ScreenBlocked(20_000)).state
        val t = machine.reduce(blocked, ScreenSettled(settings, 25_000))
        assertEquals(listOf(ShowInstruction("Tap Display", prominent = false), Highlight(target, scrollCue = true)), t.effects)
    }

    @Test
    fun blockedScreenWhileThinkingWithAStepIsANoOp() {
        // THINKING keeps the step it reported, so only the phase guard stops a block from marking it.
        assertNoOp(thinking(active = ActiveStep(response(), settings, waitingSinceMs = 10_000)), ScreenBlocked(20_000))
    }

    @Test
    fun readableScreenWhileThinkingWithABlockedStepIsANoOp() {
        // The step was already reported: no verdict, and no restored instruction or spotlight.
        val reported = ActiveStep(response(), settings, waitingSinceMs = 10_000, blockedSinceMs = 1L)
        assertNoOp(thinking(active = reported), ScreenSettled(display, 20_000))
        assertNoOp(thinking(active = reported), ScreenSettled(settings, 20_000))
    }

    // --- Blocked windows (P0-1a+): the wait is paused while the screen is blocked ---

    @Test
    fun theWaitDoesNotRunWhileTheScreenIsBlocked() {
        val blocked = machine.reduce(waiting(since = 10_000), ScreenBlocked(20_000)).state
        assertNoOp(blocked, Tick(10_000 + VerificationPolicy.WAIT_LIMIT_MS + 30_000))
    }

    @Test
    fun blockedTimeIsAddedBackToTheWait() {
        val blocked = machine.reduce(waiting(since = 10_000), ScreenBlocked(20_000)).state
        val resumed = machine.reduce(blocked, ScreenSettled(settings, 80_000)).state // 60 s blocked
        assertEquals(70_000L, resumed.active?.waitingSinceMs)
        assertNoOp(resumed, Tick(70_000 + 44_999))
        assertEquals(Phase.THINKING, machine.reduce(resumed, Tick(70_000 + 45_000)).state.phase)
    }

    @Test
    fun playbackEndingWhileBlockedStartsTheWaitAtUnblock() {
        val blocked = machine.reduce(speaking(), ScreenBlocked(6_000)).state
        val waiting = machine.reduce(blocked, PlaybackEnded(8_000)).state
        val resumed = machine.reduce(waiting, ScreenSettled(settings, 30_000)).state
        assertEquals(30_000L, resumed.active?.waitingSinceMs)
    }

    // --- The blocked pause is capped (L11): a continuous 120 s block ends the session as Stop does ---

    @Test
    fun aBlockedWaitIsStillPausedJustBeforeTheLimit() {
        val blocked = machine.reduce(waiting(since = 10_000), ScreenBlocked(20_000)).state
        assertNoOp(blocked, Tick(20_000 + 119_999))
    }

    @Test
    fun aBlockOfTheFullLimitEndsTheSessionAsStopDoes() {
        val blocked = machine.reduce(waiting(since = 10_000), ScreenBlocked(20_000)).state
        val t = machine.reduce(blocked, Tick(20_000 + 120_000))
        assertEquals(machine.reduce(blocked, StopRequested), t)
        assertEquals(SessionState(), t.state)
        assertEquals(listOf(StopAudio, ClearHighlight, EndSession), t.effects)
    }

    @Test
    fun aBlockThatClearsBeforeTheLimitResumesTheWait() {
        val blocked = machine.reduce(waiting(since = 10_000), ScreenBlocked(20_000)).state
        val resumed = machine.reduce(blocked, ScreenSettled(settings, 20_000 + 119_000)).state
        assertEquals(Phase.WAITING, resumed.phase)
        assertEquals(129_000L, resumed.active?.waitingSinceMs) // 10 s of the wait had run before the block
        assertNoOp(resumed, Tick(20_000 + 120_000)) // the cleared block no longer counts
        assertNoOp(resumed, Tick(129_000 + 44_999))
        assertEquals(Phase.THINKING, machine.reduce(resumed, Tick(129_000 + 45_000)).state.phase)

        // Only a continuous block counts: a new block starts its own 120 s.
        val reblocked = machine.reduce(resumed, ScreenBlocked(140_000)).state
        assertNoOp(reblocked, Tick(140_000 + 119_999))
        assertEquals(SessionState(), machine.reduce(reblocked, Tick(140_000 + 120_000)).state)
    }

    /** Carry 2: a readable screen that settles after the limit, before the overdue Tick, does not resume the step. */
    @Test
    fun aReadableScreenAfterTheFullLimitEndsTheSessionAsStopDoes() {
        val blocked = machine.reduce(waiting(since = 10_000), ScreenBlocked(20_000)).state
        // Even a screen that would complete the step: the session already outlived the limit.
        val t = machine.reduce(blocked, ScreenSettled(display, 20_000 + 120_000))
        assertEquals(machine.reduce(blocked, StopRequested), t)
    }

    // --- Fresh baseline and stale targets (P0-2b) ---

    @Test
    fun aStepStartsFromTheFreshBaseline() {
        val fresh = settings.copy(title = "Settings home")
        val t = machine.reduce(thinking(), StepReceived(response(), settings, 5_000, baseline = fresh))
        assertEquals(fresh, t.state.active?.snapshot)
        assertEquals("e1", t.state.active?.targetId)
    }

    @Test
    fun theTargetIdIsTheOneInTheFreshBaseline() {
        // Ids are renumbered on every read: verification must use the target's id in the baseline.
        val fresh = settings.copy(elements = listOf(settings.elements[0].copy(id = "e5")))
        val toggle = response(doneWhen = DoneWhen(DoneWhenKind.TOGGLE_STATE, "on"), spoken = false)
        val t = machine.reduce(thinking(), StepReceived(toggle, settings, 5_000, baseline = fresh))
        assertEquals("e5", t.state.active?.targetId)
        val on = fresh.copy(elements = listOf(fresh.elements[0].copy(id = "e1", state = "on")))
        assertEquals(Phase.THINKING, machine.reduce(t.state, ScreenSettled(on, 6_000)).state.phase)
    }

    /** Ruling X6: the silent re-plan sends no `last_step`; the backend would read "skipped" as done. */
    @Test
    fun aMovedTargetIsReplannedSilentlyOnce() {
        val moved = settings.copy(elements = settings.elements.map { it.copy(bounds = Bounds(0, 300, 1080, 400)) })
        val t = machine.reduce(thinking(pending = "s9"), StepReceived(response(stepId = "s9"), settings, 5_000, baseline = moved))
        assertEquals(Phase.THINKING, t.state.phase)
        assertEquals("s1", t.state.pendingStepId)
        assertEquals(1, t.state.staleReplans)
        assertEquals(listOf(SendStep("s1", null, withRecording = false)), t.effects)
    }

    @Test
    fun aBlockedBaselineCountsAsStale() {
        val t = machine.reduce(thinking(pending = "s9"), StepReceived(response(stepId = "s9"), settings, 5_000, baseline = null))
        assertEquals(listOf(SendStep("s1", null, withRecording = false)), t.effects)
    }

    /** A3 follow-up: giving up on a stale step says it cannot be seen here, never "connection problem". */
    @Test
    fun aSecondStaleTargetGivesUp() {
        val t = machine.reduce(
            thinking(pending = "s9").copy(staleReplans = 1),
            StepReceived(response(stepId = "s9"), settings, 5_000, baseline = null),
        )
        assertEquals(Phase.NEED_USER, t.state.phase)
        assertEquals(listOf(ClearHighlight, ShowCannotSee), t.effects)
        // Stale by its bounds (A3) gives up the same way.
        val moved = settings.copy(elements = settings.elements.map { it.copy(bounds = Bounds(0, 1500, 1080, 1600)) })
        val unlocated = response(stepId = "s9", bounds = target).copy(elementId = null)
        val byBounds = machine.reduce(
            thinking(pending = "s9").copy(staleReplans = 1),
            StepReceived(unlocated, settings, 5_000, baseline = moved),
        )
        assertEquals(listOf(ClearHighlight, ShowCannotSee), byBounds.effects)
    }

    @Test
    fun anAcceptedStepResetsTheStaleCount() {
        val t = machine.reduce(thinking(pending = "s9").copy(staleReplans = 1), StepReceived(response(stepId = "s9"), settings, 5_000))
        assertEquals(0, t.state.staleReplans)
    }

    @Test
    fun userInputIsNeverStale() {
        val ask = response(status = StepStatus.USER_INPUT, stepId = "s9")
        val t = machine.reduce(thinking(pending = "s9"), StepReceived(ask, settings, 5_000, baseline = null))
        assertEquals(settings, t.state.active?.snapshot)
    }

    /** Ruling X6: the step the backend already counted (s8) is not reported again by a retry after a re-plan. */
    @Test
    fun aStaleReplanReportsNoStepResultAndARetryAfterItNeither() {
        val done = LastStep("s8", StepResult.DONE)
        val stale = machine.reduce(
            thinking(pending = "s9", lastStep = done),
            StepReceived(response(stepId = "s9"), settings, 5_000, baseline = null),
        )
        assertNull(stale.state.lastSentLastStep)
        val retry = machine.reduce(stale.state, received(response(StepStatus.CANNOT_SEE, stepId = "s1", bounds = null)))
        assertEquals(SendStep("s2", null, withRecording = false, delayMs = 1_500), retry.effects.last())
    }

    /** A user_input target that moved is not re-planned, so its planned id names nothing in the fresh baseline. */
    @Test
    fun aMovedUserInputTargetKeepsNoTargetId() {
        val moved = settings.copy(elements = settings.elements.map { it.copy(bounds = Bounds(0, 300, 1080, 400)) })
        val ask = response(status = StepStatus.USER_INPUT, stepId = "s9")
        val t = machine.reduce(thinking(pending = "s9"), StepReceived(ask, settings, 5_000, baseline = moved))
        assertEquals(moved, t.state.active?.snapshot)
        assertNull(t.state.active?.targetId)
    }

    /**
     * Carry 1 (Task 3 review): a protected window that opened while the request was in flight. The
     * step starts blocked: no spotlight under the window, and the wait does not run until it closes.
     */
    @Test
    fun aStepThatArrivesUnderAProtectedWindowStartsBlocked() {
        val ask = response(status = StepStatus.USER_INPUT, stepId = "s9", spoken = false)
        val t = machine.reduce(thinking(pending = "s9"), StepReceived(ask, settings, 5_000, baseline = null))
        assertEquals(Phase.WAITING, t.state.phase)
        assertEquals(5_000L, t.state.active?.blockedSinceMs)
        assertEquals(listOf(ShowInstruction("Tap Display", true)), t.effects)
        assertNoOp(t.state, Tick(5_000 + VerificationPolicy.WAIT_LIMIT_MS + 10_000))

        val resumed = machine.reduce(t.state, ScreenSettled(settings, 70_000))
        assertEquals(listOf(ShowInstruction("Tap Display", true), Highlight(target)), resumed.effects)
        assertEquals(70_000L, resumed.state.active?.waitingSinceMs)
    }

    // --- Fix round 1: a step that arrives without a usable baseline takes the first non-empty read as one ---

    private val changed = DoneWhen(DoneWhenKind.SCREEN_CHANGED)

    /**
     * The screen changed during the round trip (S0 was sent) and the read at arrival was blocked. The
     * first readable screen (S1) is the baseline, not a verdict: comparing it with S0 would pass
     * `screen_changed` without the user doing anything.
     */
    @Test
    fun aStepThatStartsBlockedTakesItsBaselineFromTheFirstReadableScreen() {
        val ask = response(status = StepStatus.USER_INPUT, stepId = "s9", doneWhen = changed, spoken = false)
        val blocked = machine.reduce(thinking(pending = "s9"), StepReceived(ask, settings, 5_000, baseline = null)).state
        assertEquals(true, blocked.active?.baselinePending)

        val s1 = screen("Wi-Fi")
        val first = machine.reduce(blocked, ScreenSettled(s1, 6_000))
        assertEquals(Phase.WAITING, first.state.phase)
        assertEquals(s1, first.state.active?.snapshot)
        assertEquals(false, first.state.active?.baselinePending)
        assertNull(first.state.active?.blockedSinceMs)
        // Restored with no verdict, and with no ring: "Display" is not on S1, and its old bounds are Wi-Fi's now.
        assertEquals(listOf(ShowInstruction("Tap Display", true)), first.effects)

        val done = machine.reduce(first.state, ScreenSettled(screen("Bluetooth"), 7_000))
        assertEquals(listOf(ClearHighlight, SendStep("s1", LastStep("s9", StepResult.DONE), withRecording = false)), done.effects)
    }

    /** An empty read at arrival (a loading frame) is no baseline either; empty reads that follow change nothing. */
    @Test
    fun anEmptyBaselineIsTakenFromTheFirstNonEmptyRead() {
        val ask = response(status = StepStatus.USER_INPUT, stepId = "s9", doneWhen = changed, spoken = false)
        val loading = settings.copy(elements = emptyList())
        val t = machine.reduce(thinking(pending = "s9"), StepReceived(ask, settings, 5_000, baseline = loading))
        assertEquals(Phase.WAITING, t.state.phase)
        assertEquals(listOf(ShowInstruction("Tap Display", true), Highlight(target)), t.effects) // readable: not blocked
        assertNoOp(t.state, ScreenSettled(loading, 6_000))

        val s1 = screen("Wi-Fi")
        val first = machine.reduce(t.state, ScreenSettled(s1, 7_000))
        assertEquals(Phase.WAITING, first.state.phase)
        assertEquals(s1, first.state.active?.snapshot)
        assertEquals(listOf(ClearHighlight), first.effects) // the target is not on S1: the arrival ring goes

        val done = machine.reduce(first.state, ScreenSettled(screen("Bluetooth"), 8_000))
        assertEquals(Phase.THINKING, done.state.phase)
        assertEquals(LastStep("s9", StepResult.DONE), done.state.lastSentLastStep)
    }

    /** Ids are renumbered on every read: the adopted baseline names the target by its id there. */
    @Test
    fun anAdoptedBaselineFindsTheTargetUnderItsNewId() {
        val toggle = response(status = StepStatus.USER_INPUT, stepId = "s9", doneWhen = DoneWhen(DoneWhenKind.TOGGLE_STATE, "on"), spoken = false)
        val blocked = machine.reduce(thinking(pending = "s9"), StepReceived(toggle, settings, 5_000, baseline = null)).state
        val fresh = settings.copy(elements = listOf(settings.elements[0].copy(id = "e5", state = "off")))
        val adopted = machine.reduce(blocked, ScreenSettled(fresh, 6_000)).state
        assertEquals("e5", adopted.active?.targetId)
        val on = settings.copy(elements = listOf(settings.elements[0].copy(state = "on")))
        assertEquals(Phase.THINKING, machine.reduce(adopted, ScreenSettled(on, 7_000)).state.phase)
    }

    // --- Fix round 2: the ring follows the adopted baseline, and only the step's own app is a baseline ---

    /** The ring is drawn where the target is on the adopted baseline, not at the response's bounds. */
    @Test
    fun adoptionDrawsTheRingAtTheLocatedBounds() {
        val planned = Bounds(0, 0, 540, 50) // not where e1 is: only the located element counts
        val ask = response(status = StepStatus.USER_INPUT, stepId = "s9", bounds = planned, doneWhen = changed, spoken = false)
        val renumbered = settings.copy(elements = listOf(settings.elements[0].copy(id = "e5")))

        val blocked = machine.reduce(thinking(pending = "s9"), StepReceived(ask, settings, 5_000, baseline = null)).state
        val restored = machine.reduce(blocked, ScreenSettled(renumbered, 6_000))
        assertEquals(listOf(ShowInstruction("Tap Display", true), Highlight(target)), restored.effects)

        val loading = settings.copy(elements = emptyList())
        val empty = machine.reduce(thinking(pending = "s9"), StepReceived(ask, settings, 5_000, baseline = loading))
        assertEquals(listOf(ShowInstruction("Tap Display", true), Highlight(planned)), empty.effects)
        assertEquals(listOf(Highlight(target)), machine.reduce(empty.state, ScreenSettled(renumbered, 6_000)).effects)
    }

    @Test
    fun aBlockedStepWithAnEmptyReadDrawsNoRingUntilItsTargetIsFound() {
        val ask = response(status = StepStatus.USER_INPUT, stepId = "s9", doneWhen = changed, spoken = false)
        val blocked = machine.reduce(thinking(pending = "s9"), StepReceived(ask, settings, 5_000, baseline = null)).state
        val loading = machine.reduce(blocked, ScreenSettled(settings.copy(elements = emptyList()), 6_000))
        assertEquals(listOf(ShowInstruction("Tap Display", true)), loading.effects) // back, but no ring
        assertNull(loading.state.active?.blockedSinceMs)
        assertEquals(true, loading.state.active?.baselinePending)

        val found = machine.reduce(loading.state, ScreenSettled(settings, 7_000))
        assertEquals(listOf(Highlight(target)), found.effects)
        assertEquals(Phase.WAITING, found.state.phase)
    }

    /**
     * Another app (the launcher, say) is no baseline: adopted, it would make the unchanged task
     * screen look like a change when the user comes back without doing the step.
     */
    @Test
    fun anotherAppIsNoBaseline() {
        val launcher = screen("Settings", packageName = "com.android.launcher3")
        for (doneWhen in listOf(changed, DoneWhen(DoneWhenKind.TEXT_VISIBLE, "Display"))) {
            val ask = response(status = StepStatus.USER_INPUT, stepId = "s9", doneWhen = doneWhen, spoken = false)
            val blocked = machine.reduce(thinking(pending = "s9"), StepReceived(ask, settings, 5_000, baseline = null)).state
            val away = machine.reduce(blocked, ScreenSettled(launcher, 6_000))
            assertEquals(listOf(ShowInstruction("Tap Display", true)), away.effects, "$doneWhen")
            assertEquals(true, away.state.active?.baselinePending, "$doneWhen")

            val back = machine.reduce(away.state, ScreenSettled(settings, 7_000)) // the task screen, unchanged
            assertEquals(Phase.WAITING, back.state.phase, "$doneWhen")
            assertEquals(settings, back.state.active?.snapshot, "$doneWhen")
            assertEquals(false, back.state.active?.baselinePending, "$doneWhen")
        }
    }

    /** A step waiting for its baseline loses its ring when another app is read, so the ring never points into it. */
    @Test
    fun anotherAppClearsTheRingOfAStepWaitingForItsBaseline() {
        val ask = response(status = StepStatus.USER_INPUT, stepId = "s9", doneWhen = changed, spoken = false)
        val loading = settings.copy(elements = emptyList())
        val waiting = machine.reduce(thinking(pending = "s9"), StepReceived(ask, settings, 5_000, baseline = loading)).state
        val away = machine.reduce(waiting, ScreenSettled(screen("Inbox", "com.example.mail"), 6_000))
        assertEquals(listOf(ClearHighlight), away.effects)
        assertEquals(Phase.WAITING, away.state.phase)
        assertEquals(true, away.state.active?.baselinePending)
    }

    @Test
    fun aBlockedStepWaitingForItsBaselineIsStillCapped() {
        val ask = response(status = StepStatus.USER_INPUT, stepId = "s9", doneWhen = changed, spoken = false)
        val blocked = machine.reduce(thinking(pending = "s9"), StepReceived(ask, settings, 5_000, baseline = null)).state
        assertEquals(machine.reduce(blocked, StopRequested), machine.reduce(blocked, ScreenSettled(settings, 5_000 + 120_000)))
    }

    // --- Final review F1: a user_input step takes its baseline and its ring only from its own app ---

    /** The focused password field. Production sends its bounds as a user_input step's bounds. */
    private val passwordField = Bounds(0, 400, 1080, 500)

    /** The screen a production user_input step is planned from: a focused password field. */
    private val passwordDialog = ScreenSnapshot(
        "com.android.settings",
        "Wi-Fi",
        hasFocusedPassword = true,
        focusedPasswordBounds = passwordField,
        elements = listOf(UiElement("e1", "button", "Connect", null, Bounds(0, 600, 1080, 700), clickable = true)),
    )

    /**
     * Core review M5: a user_input step in the shape the backend sends it (`steps.py`): no element
     * id, the focused password field's bounds, and `screen_changed`.
     */
    private fun userInput(spoken: Boolean = false) = StepResponse(
        status = StepStatus.USER_INPUT,
        stepId = "s9",
        elementId = null,
        bounds = passwordField,
        instruction = "Type the password yourself",
        doneWhen = DoneWhen(DoneWhenKind.SCREEN_CHANGED),
        audioMp3B64 = if (spoken) audio else null,
        delivery = if (spoken) Delivery.SPOKEN else Delivery.TEXT_ONLY,
    )

    /** [userInput] arrives for a request that carried [passwordDialog]; [baseline] is the read at arrival. */
    private fun userInputArrives(baseline: ScreenSnapshot?, spoken: Boolean = false) =
        machine.reduce(thinking(pending = "s9"), StepReceived(userInput(spoken), passwordDialog, 5_000, baseline = baseline))

    private val typeThePassword = ShowInstruction("Type the password yourself", true)
    private val messages = screen("Home router", packageName = "com.google.android.apps.messaging")

    /** How the phone reads a deny-listed app: an empty read under its package. */
    private val bank = ScreenSnapshot("com.example.bank", null, elements = emptyList())

    /** The user switched apps before the step arrived: no ring over that app, and its screen is no baseline. */
    @Test
    fun aUserInputStepArrivingOverAnotherAppDrawsNoRingThere() {
        for (other in listOf(messages, bank)) {
            val t = userInputArrives(baseline = other)
            assertEquals(Phase.WAITING, t.state.phase, other.packageName)
            assertEquals(listOf(typeThePassword), t.effects, other.packageName)
            assertEquals(passwordDialog, t.state.active?.snapshot, other.packageName)
            assertEquals(true, t.state.active?.baselinePending, other.packageName)
            assertNull(t.state.active?.blockedSinceMs, other.packageName)
        }
    }

    /** Core review I1(a): a scroll in the other app is no screen change of the step, so never DONE. */
    @Test
    fun aChangeInTheAppReadAtArrivalNeverCompletesTheStep() {
        val arrived = userInputArrives(baseline = messages).state
        val scrolled = machine.reduce(arrived, ScreenSettled(screen("Mum", "com.google.android.apps.messaging"), 7_000))
        assertEquals(Phase.WAITING, scrolled.state.phase)
        assertNull(scrolled.state.lastSentLastStep)
        assertTrue(scrolled.effects.none { it is SendStep || it is Highlight })

        // Back on the unchanged dialog: that is the baseline, not a change. Only a later change completes the step.
        val back = machine.reduce(scrolled.state, ScreenSettled(passwordDialog, 8_000))
        assertEquals(Phase.WAITING, back.state.phase)
        assertEquals(passwordDialog, back.state.active?.snapshot)
        assertEquals(false, back.state.active?.baselinePending)
        val connected = machine.reduce(back.state, ScreenSettled(screen("Connected"), 9_000))
        assertEquals(LastStep("s9", StepResult.DONE), connected.state.lastSentLastStep)
    }

    /**
     * Core review I1(b): an empty read of another app is no loading frame of the step's app. It is how
     * a deny-listed app reads, so the step ends at once as on any other app switch (NOT_DONE): the
     * ring goes, the step's caption goes with the step, and the backend refuses that app's screen.
     */
    @Test
    fun anEmptyReadOfAnotherAppEndsAStepWaitingForItsBaseline() {
        val loading = userInputArrives(baseline = passwordDialog.copy(elements = emptyList()))
        assertEquals(listOf(typeThePassword, Highlight(passwordField)), loading.effects) // a loading frame: ring kept
        val left = machine.reduce(loading.state, ScreenSettled(bank, 6_000))
        assertEquals(Phase.THINKING, left.state.phase)
        assertEquals(listOf(ClearHighlight, SendStep("s1", LastStep("s9", StepResult.NOT_DONE), withRecording = false)), left.effects)

        val arrivedThere = userInputArrives(baseline = bank)
        val stillThere = machine.reduce(arrivedThere.state, ScreenSettled(bank, 6_000))
        assertEquals(Phase.THINKING, stillThere.state.phase)
        assertEquals(listOf(ClearHighlight, SendStep("s2", LastStep("s9", StepResult.NOT_DONE), withRecording = false)), stillThere.effects)
    }

    /** After a block, an empty read of another app does not show the step again over that app. */
    @Test
    fun anEmptyReadOfAnotherAppAfterABlockDoesNotShowTheStepAgain() {
        val blocked = userInputArrives(baseline = null)
        assertEquals(listOf(typeThePassword), blocked.effects)
        val t = machine.reduce(blocked.state, ScreenSettled(bank, 6_000))
        assertEquals(Phase.THINKING, t.state.phase)
        assertEquals(listOf(ClearHighlight, SendStep("s1", LastStep("s9", StepResult.NOT_DONE), withRecording = false)), t.effects)
    }

    @Test
    fun anEmptyReadOfAnotherAppWhileSpeakingStopsTheAudio() {
        val speaking = userInputArrives(baseline = passwordDialog.copy(elements = emptyList()), spoken = true)
        assertEquals(Phase.SPEAKING, speaking.state.phase)
        val t = machine.reduce(speaking.state, ScreenSettled(bank, 6_000))
        assertEquals(Phase.THINKING, t.state.phase)
        assertEquals(
            listOf(StopAudio, ClearHighlight, SendStep("s1", LastStep("s9", StepResult.NOT_DONE), withRecording = false)),
            t.effects,
        )
    }

    /** The same-app paths in the production shape are unchanged by F1. */
    @Test
    fun aUserInputStepInItsOwnAppIsUnchanged() {
        val usable = userInputArrives(baseline = passwordDialog)
        assertEquals(listOf(typeThePassword, Highlight(passwordField)), usable.effects)
        assertEquals(passwordDialog, usable.state.active?.snapshot)
        assertEquals(false, usable.state.active?.baselinePending)
        assertNull(usable.state.active?.targetId)
        val done = machine.reduce(usable.state, ScreenSettled(screen("Connected"), 7_000))
        assertEquals(LastStep("s9", StepResult.DONE), done.state.lastSentLastStep)

        // A loading frame of the step's app: the ring stays, empty reads that follow change nothing,
        // and the first non-empty read of that app is the baseline, with no verdict.
        val loadingFrame = ScreenSnapshot("com.android.settings", null, elements = emptyList())
        val loading = userInputArrives(baseline = loadingFrame)
        assertEquals(listOf(typeThePassword, Highlight(passwordField)), loading.effects)
        assertEquals(true, loading.state.active?.baselinePending)
        assertNoOp(loading.state, ScreenSettled(loadingFrame, 6_000))
        val adopted = machine.reduce(loading.state, ScreenSettled(passwordDialog, 7_000))
        assertEquals(listOf(ClearHighlight), adopted.effects) // element-less: no located ring (deferred minor 199)
        assertEquals(false, adopted.state.active?.baselinePending)
        assertEquals(Phase.WAITING, adopted.state.phase)

        // Ruling 193: a non-empty read of another app leaves the baseline pending and clears the ring.
        val away = machine.reduce(loading.state, ScreenSettled(messages, 7_000))
        assertEquals(listOf(ClearHighlight), away.effects)
        assertEquals(Phase.WAITING, away.state.phase)
        assertEquals(true, away.state.active?.baselinePending)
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
        val max = SessionMachine.MAX_CANNOT_SEE_RETRIES
        var state = machine.reduce(SessionState(Phase.LISTENING), BubbleTapped).state
        val sends = mutableListOf<SendStep>()
        repeat(max) {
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
            (2..max + 1).map { SendStep("s$it", null, withRecording = true, delayMs = 1_500) },
            sends,
        )

        val last = machine.reduce(
            state,
            received(response(StepStatus.CANNOT_SEE, stepId = "s${max + 1}", instruction = "I can't see", bounds = null, spoken = false)),
        )
        assertEquals(Phase.NEED_USER, last.state.phase)
        assertNull(last.state.pendingStepId)
        assertEquals(listOf(ShowInstruction("I can't see", true)), last.effects)
    }

    // --- The person says the step is done (A4 typing card) ---

    @Test
    fun stepDoneByUserReportsTheStepDone() {
        val spoken = machine.reduce(speaking(), SessionEvent.StepDoneByUser("s1"))
        assertEquals(Phase.THINKING, spoken.state.phase)
        assertEquals("s1", spoken.state.pendingStepId)
        assertEquals(LastStep("s1", StepResult.DONE), spoken.state.lastSentLastStep)
        assertEquals(listOf(StopAudio, ClearHighlight, SendStep("s1", LastStep("s1", StepResult.DONE), withRecording = false)), spoken.effects)

        val waited = machine.reduce(waiting(), SessionEvent.StepDoneByUser("s1"))
        assertEquals(listOf(ClearHighlight, SendStep("s2", LastStep("s1", StepResult.DONE), withRecording = false)), waited.effects)
    }

    /**
     * Feature H: after the guide types into a search box the app needs a moment to show its
     * suggestions, so the next step is asked only then, and its read shows the list to choose from.
     */
    @Test
    fun aTypedStepIsReadAgainOnlyAfterTheAppCanShowItsSuggestions() {
        val type = response().copy(action = StepAction.TYPE, textToType = "airport")
        val t = machine.reduce(waiting(type), SessionEvent.StepDoneByUser("s1"))
        assertEquals(Phase.THINKING, t.state.phase)
        assertEquals(
            listOf(ClearHighlight, SendStep("s1", LastStep("s1", StepResult.DONE), withRecording = false, delayMs = SessionMachine.AFTER_TYPING_READ_DELAY_MS)),
            t.effects,
        )
        assertEquals(2_000L, SessionMachine.AFTER_TYPING_READ_DELAY_MS)
    }

    @Test
    fun stepDoneByUserForAnotherStepIsANoOp() {
        assertNoOp(waiting(), SessionEvent.StepDoneByUser("old"))
        assertNoOp(thinking(), SessionEvent.StepDoneByUser("s1"))
        assertNoOp(SessionState(), SessionEvent.StepDoneByUser("s1"))
        assertNoOp(SessionState(Phase.DONE), SessionEvent.StepDoneByUser("s1"))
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

    // --- A3 follow-up: scroll rings after a late baseline, and rings lost to a loading frame ---

    /** The list a scroll step names. The backend sends a scroll step with the list's bounds and no element_id. */
    private val list = Bounds(0, 300, 1080, 1800)
    private val listScreen = ScreenSnapshot(
        "com.android.settings",
        "Settings",
        elements = listOf(UiElement("e1", "button", "Display", null, Bounds(0, 400, 1080, 500), clickable = true)),
    )

    private fun scrollStep(elementId: String? = null, status: StepStatus = StepStatus.NEXT_STEP) = StepResponse(
        status = status,
        stepId = "s9",
        elementId = elementId,
        bounds = list,
        instruction = "Scroll down",
        doneWhen = changed,
        audioMp3B64 = null,
        delivery = Delivery.TEXT_ONLY,
        action = StepAction.SCROLL,
    )

    /** Items 1 and 2: with no element_id nothing is located, yet the adopted baseline still shows the list ring. */
    @Test
    fun aScrollStepThatStartsBlockedGetsItsListRingOnAdoption() {
        val blocked = machine.reduce(thinking(pending = "s9"), StepReceived(scrollStep(), listScreen, 5_000, baseline = null))
        assertEquals(Phase.WAITING, blocked.state.phase)
        assertEquals(true, blocked.state.active?.baselinePending)
        assertEquals(listOf(ShowInstruction("Scroll down", true)), blocked.effects)

        val adopted = machine.reduce(blocked.state, ScreenSettled(listScreen, 6_000))
        assertEquals(listOf(ShowInstruction("Scroll down", true), Highlight(list, scrollCue = true)), adopted.effects)
        assertEquals(false, adopted.state.active?.baselinePending)

        // Still no ring where nothing of the adopted read lies inside the list's bounds (A3 stale evidence).
        val elsewhere = listScreen.copy(elements = listOf(listScreen.elements[0].copy(bounds = Bounds(0, 1900, 1080, 2000))))
        val stale = machine.reduce(blocked.state, ScreenSettled(elsewhere, 6_000))
        assertEquals(listOf(ShowInstruction("Scroll down", true)), stale.effects)
    }

    /** Item 1: a located scroll step's ring is the list (its bounds), not the located element, after a blocked or empty arrival. */
    @Test
    fun aLateBaselineGivesALocatedScrollStepTheListRing() {
        val ask = scrollStep(elementId = "e1", status = StepStatus.USER_INPUT)
        val renumbered = listScreen.copy(elements = listOf(listScreen.elements[0].copy(id = "e5")))

        val blocked = machine.reduce(thinking(pending = "s9"), StepReceived(ask, listScreen, 5_000, baseline = null)).state
        val adopted = machine.reduce(blocked, ScreenSettled(renumbered, 6_000))
        assertEquals("e5", adopted.state.active?.targetId)
        assertEquals(listOf(ShowInstruction("Scroll down", true), Highlight(list, scrollCue = true)), adopted.effects)

        val loading = listScreen.copy(elements = emptyList())
        val empty = machine.reduce(thinking(pending = "s9"), StepReceived(ask, listScreen, 5_000, baseline = loading))
        assertEquals(listOf(ShowInstruction("Scroll down", true), Highlight(list, scrollCue = true)), empty.effects)
        assertEquals(listOf(Highlight(list, scrollCue = true)), machine.reduce(empty.state, ScreenSettled(renumbered, 6_000)).effects)
    }

    /** An empty read at arrival holds nothing at a next_step's bounds, so the step is re-planned unshown, as an unlocated target is. */
    @Test
    fun aScrollNextStepArrivingOnAnEmptyReadIsReplanned() {
        val loading = listScreen.copy(elements = emptyList())
        val t = machine.reduce(thinking(pending = "s9"), StepReceived(scrollStep(), listScreen, 5_000, baseline = loading))
        assertEquals(Phase.THINKING, t.state.phase)
        assertEquals(listOf(SendStep("s1", null, withRecording = false)), t.effects)
    }

    /** Item 3: a ring held back after a block (a loading frame had nothing at its bounds) comes back on a later read. */
    @Test
    fun aRestoredRingLostToALoadingFrameComesBackOnALaterRead() {
        val blocked = machine.reduce(waiting(), ScreenBlocked(20_000)).state
        val partial = ScreenSnapshot(
            "com.android.settings",
            "Settings",
            elements = listOf(UiElement("e1", "button", "Display", null, Bounds(0, 1500, 1080, 1600), clickable = true)),
        )
        val restored = machine.reduce(blocked, ScreenSettled(partial, 25_000))
        assertEquals(listOf(ShowInstruction("Tap Display", prominent = false)), restored.effects)
        assertNoOp(restored.state, ScreenSettled(partial, 26_000)) // still nothing there: still no ring

        val settled = machine.reduce(restored.state, ScreenSettled(settings, 27_000))
        assertEquals(listOf(Highlight(target)), settled.effects)
        assertEquals(Phase.WAITING, settled.state.phase)
        assertNoOp(settled.state, ScreenSettled(settings, 28_000)) // drawn once

        // A step that never had a ring (no bounds) never gets one this way.
        val noBounds = machine.reduce(waiting(response(bounds = null)), ScreenBlocked(20_000)).state
        val back = machine.reduce(noBounds, ScreenSettled(partial, 25_000)).state
        assertNoOp(back, ScreenSettled(settings, 27_000))
    }

    /** Item 3, the late-baseline path: a scroll ring held back by the adopted read comes back on a later one. */
    @Test
    fun anAdoptedScrollStepGetsItsRingWhenTheListFillsIn() {
        val step = scrollStep().copy(doneWhen = fontSize) // not met by the list filling in
        val blocked = machine.reduce(thinking(pending = "s9"), StepReceived(step, listScreen, 5_000, baseline = null)).state
        val header = listScreen.copy(elements = listOf(listScreen.elements[0].copy(bounds = Bounds(0, 100, 1080, 200))))
        val adopted = machine.reduce(blocked, ScreenSettled(header, 6_000))
        assertEquals(listOf(ShowInstruction("Scroll down", true)), adopted.effects)
        val filled = header.copy(elements = header.elements + listScreen.elements[0].copy(id = "e2"))
        val later = machine.reduce(adopted.state, ScreenSettled(filled, 7_000))
        assertEquals(listOf(Highlight(list, scrollCue = true)), later.effects)
        assertEquals(Phase.WAITING, later.state.phase)
    }
}
