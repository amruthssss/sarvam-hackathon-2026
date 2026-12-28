package app.nativeguide.guide

import app.nativeguide.audio.StartResult
import app.nativeguide.core.contract.CancelTranscriptionRequest
import app.nativeguide.core.contract.ConfirmedGoal
import app.nativeguide.core.contract.Language
import app.nativeguide.core.contract.LastStep
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.StepResult
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.contract.TranscribeRequest
import app.nativeguide.core.contract.TranscribeStatus
import app.nativeguide.core.screen.ScreenRead
import app.nativeguide.core.screen.SnapshotBuilder
import app.nativeguide.core.session.Phase
import app.nativeguide.core.session.SessionMachine
import app.nativeguide.net.ApiResult
import app.nativeguide.overlay.BubbleState
import app.nativeguide.overlay.ConfirmationText
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

// JVM tests with fakes: they pin the controller's logic, not device behaviour (DT1-DT10, Task 3.9).
class GuideControllerTest {
    private val wav = byteArrayOf(82, 73, 70, 70, 1, 2, 3, 4)
    private val clip = byteArrayOf(9, 8, 7)
    private val clipB64 = Base64.getEncoder().encodeToString(clip)

    private class Rig(var language: Language = Language.EN) {
        val scheduler = ManualScheduler()
        val background = FakeBackground()
        val api = FakeApi()
        var configured = true
        val screen = FakeScreen(SCREEN_A).also { s -> s.clock = { scheduler.now } }
        val recorder = FakeRecorder()
        val sheet = FakeSheet()
        val player = FakePlayer()
        val overlay = FakeOverlay()
        val active = mutableListOf<Boolean>()

        /** Player and recorder calls, in the order they were made. */
        val order = mutableListOf<String>().also { o ->
            recorder.order = o
            player.order = o
        }
        private var stepNumber = 0
        private var transcriptionNumber = 0
        val controller = GuideController(
            machine = SessionMachine { "step-${++stepNumber}" },
            api = { if (configured) api else null },
            language = { language },
            screen = screen,
            recorder = recorder,
            sheet = sheet,
            player = player,
            overlay = overlay,
            scheduler = scheduler,
            background = background,
            clock = { scheduler.now },
            newTranscriptionId = { "t-${++transcriptionNumber}" },
            ownPackage = OWN,
            onActiveChanged = { active += it },
        )

        val labels get() = ConfirmationText.forLanguage(language)

        fun tap() = controller.onBubbleTapped()

        fun stop() = controller.onStopRequested()

        /** From IDLE: tap, tap, and the recorder delivers [audio]. */
        fun record(audio: ByteArray?) {
            tap()
            tap()
            recorder.deliver(audio)
        }

        fun toConfirmation(audio: ByteArray) {
            record(audio)
            background.flush()
        }

        fun card(): Confirmation = overlay.confirmations.last()

        fun confirm() = card().onConfirm()

        /** From IDLE to the presented first step: [first] answers the confirming request. */
        fun toStep(audio: ByteArray, first: (String) -> StepResponse) {
            toConfirmation(audio)
            api.stepResults.addLast { ApiResult.Ok(first(it.stepId)) }
            confirm()
            background.flush()
        }

        fun settleOn(read: ScreenRead) {
            screen.next = read
            controller.onScreenEvent(SETTINGS)
            scheduler.advance(GuideController.SETTLE_QUIET_MS)
            background.flush()
        }
    }

    // ---- 1-11: stage 1 and the confirmation --------------------------------------------------

    @Test
    fun firstTapStartsRecordingAndCreatesTheSessionOnlyForTheTranscription() {
        val rig = Rig()
        rig.tap()
        assertEquals(1, rig.recorder.starts)
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertTrue(rig.api.createdFor.isEmpty())
        rig.tap()
        assertTrue(rig.api.createdFor.isEmpty())
        rig.recorder.deliver(wav)
        assertEquals(listOf(Language.EN), rig.api.createdFor)
        assertTrue(rig.api.transcribes.isEmpty())
        rig.background.flush()
        assertEquals(1, rig.api.transcribes.size)
    }

    @Test
    fun secondTapStopsWithoutWaitingAndShowsThinking() {
        val rig = Rig()
        rig.tap()
        rig.tap()
        assertEquals(1, rig.recorder.stops)
        assertNotNull(rig.recorder.onStopped)
        assertEquals(Phase.THINKING, rig.controller.phase)
        assertEquals(BubbleState.THINKING, rig.overlay.bubbles.last())
        assertTrue(rig.api.transcribes.isEmpty())
    }

    @Test
    fun deliveredRecordingGoesToTranscribeOnly() {
        val rig = Rig()
        rig.toConfirmation(wav)
        assertEquals(1, rig.api.transcribes.size)
        val (request, sent) = rig.api.transcribes.single()
        assertEquals(TranscribeRequest("s1", "t-1", Language.EN), request)
        assertArrayEquals(wav, sent)
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(0, rig.screen.reads)
    }

    @Test
    fun stopDeliveringNoAudioShowsMicrophoneProblem() {
        val rig = Rig()
        rig.record(null)
        rig.background.flush()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(1, rig.overlay.count("micProblem"))
        assertTrue(rig.api.transcribes.isEmpty())
        assertTrue(rig.api.createdFor.isEmpty())
        assertEquals(GateState.IDLE, rig.controller.gate.state)
    }

    @Test
    fun heardTranscriptShowsTheConfirmation() {
        val rig = Rig(Language.HI)
        rig.toConfirmation(wav)
        val card = rig.overlay.confirmations.single()
        assertEquals("open settings", card.transcript)
        assertEquals(ConfirmationText.forLanguage(Language.HI), card.labels)
        assertEquals(Language.HI, rig.api.transcribes.single().first.language)
        assertEquals(GateState.AWAITING_CONFIRMATION, rig.controller.gate.state)
        assertEquals(BubbleState.WAITING, rig.overlay.bubbles.last())
    }

    @Test
    fun noInstructionIsShownBeforeConfirmation() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.scheduler.advance(59_000)
        rig.background.flush()
        assertTrue(rig.overlay.instructions.isEmpty())
        assertTrue(rig.api.steps.isEmpty())
    }

    @Test
    fun noHighlightBeforeConfirmation() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.scheduler.advance(59_000)
        assertTrue(rig.overlay.highlights.isEmpty())
    }

    @Test
    fun noInstructionAudioBeforeConfirmation() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.scheduler.advance(59_000)
        assertTrue(rig.player.plays.isEmpty())
    }

    @Test
    fun noScreenIsReadAndNoEventsAreSubscribedBeforeConfirmation() {
        val rig = Rig()
        rig.tap()
        rig.controller.onScreenEvent(SETTINGS)
        rig.tap()
        rig.controller.onScreenEvent(SETTINGS)
        rig.recorder.deliver(wav)
        rig.background.flush()
        rig.controller.onScreenEvent(SETTINGS)
        rig.scheduler.advance(30_000)
        assertEquals(0, rig.screen.reads)
        assertTrue(rig.active.isEmpty())
        rig.confirm()
        assertEquals(1, rig.screen.reads)
        assertEquals(listOf(true), rig.active)
    }

    @Test
    fun confirmSendsExactlyOneStepWithTheTranscriptionIdAndText() {
        val rig = Rig()
        rig.toConfirmation(wav)
        assertEquals(0, rig.screen.reads)
        rig.confirm()
        val request = rig.api.steps.single()
        assertEquals(ConfirmedGoal("t-1", "open settings"), request.confirmedGoal)
        assertEquals("step-1", request.stepId)
        assertEquals("step-1", rig.controller.gate.deferredStepId)
        assertEquals("s1", request.sessionId)
        assertNull(request.lastStep)
        assertEquals(SCREEN_A.snapshot, request.screen)
        assertEquals(1, rig.screen.reads)
    }

    @Test
    fun confirmingPresentsTheStep() {
        val rig = Rig()
        rig.toStep(wav) { response(it, audio = clipB64) }
        assertEquals(listOf("Tap Wi-Fi" to false), rig.overlay.instructions)
        assertEquals(listOf(TARGET), rig.overlay.highlights)
        assertArrayEquals(clip, rig.player.plays.single())
        assertEquals(Phase.SPEAKING, rig.controller.phase)
        assertEquals(GateState.IDLE, rig.controller.gate.state)
        // The caption is placed before highlight() re-raises the overlay windows.
        val log = rig.overlay.log
        assertTrue(log.lastIndexOf("instruction") < log.lastIndexOf("highlight"))
    }

    // ---- 12-19: reject, stop, timeout, duplicates and late results ---------------------------

    @Test
    fun rejectEndsTheSessionAndCancelsOnTheBackend() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.card().onReject()
        rig.background.flush()
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(listOf(CancelTranscriptionRequest("s1", "t-1")), rig.api.cancels)
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(GateState.IDLE, rig.controller.gate.state)
        assertNull(rig.controller.heldGoal.goal)
        assertEquals(listOf(rig.labels.tryAgain), rig.overlay.voiceMessages)
        assertTrue(rig.overlay.count("clearConfirmation") >= 1)
    }

    @Test
    fun stopWhileConfirmingEndsTheSession() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.stop()
        rig.background.flush()
        rig.card().onConfirm()
        rig.background.flush()
        assertTrue(rig.overlay.count("clearConfirmation") >= 1)
        assertEquals(1, rig.api.cancels.size)
        assertTrue(rig.overlay.instructions.isEmpty())
        assertTrue(rig.overlay.voiceMessages.isEmpty())
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(Phase.IDLE, rig.controller.phase)
    }

    @Test
    fun stopWhileTranscribingEndsTheSession() {
        val rig = Rig()
        rig.record(wav)
        rig.background.runNext() // the session exists; the transcription is in flight
        assertEquals(1, rig.api.transcribes.size)
        rig.stop()
        rig.background.flush()
        assertEquals(listOf(CancelTranscriptionRequest("s1", "t-1")), rig.api.cancels)
        assertTrue(rig.overlay.confirmations.isEmpty())
        assertEquals(Phase.IDLE, rig.controller.phase)

        val early = Rig()
        early.tap()
        early.tap()
        early.stop()
        early.recorder.onStopped?.invoke(wav)
        early.background.flush()
        assertTrue(early.api.createdFor.isEmpty())
        assertTrue(early.api.transcribes.isEmpty())
        assertTrue(early.overlay.confirmations.isEmpty())
        assertEquals(1, early.recorder.discards)
    }

    @Test
    fun unansweredConfirmationTimesOut() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.scheduler.advance(GuideController.CONFIRM_TIMEOUT_MS - 1)
        assertEquals(GateState.AWAITING_CONFIRMATION, rig.controller.gate.state)
        rig.scheduler.advance(1)
        rig.background.flush()
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(listOf(CancelTranscriptionRequest("s1", "t-1")), rig.api.cancels)
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(listOf(rig.labels.tryAgain), rig.overlay.voiceMessages)
        assertTrue(GuideController.CONFIRM_TIMEOUT_MS < 90_000L)
    }

    @Test
    fun duplicateConfirmTapsSendOneStepRequest() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.confirm()
        rig.confirm()
        rig.background.flush()
        rig.confirm()
        assertEquals(1, rig.api.steps.size)
        assertEquals(1, rig.screen.reads)
    }

    @Test
    fun transcriptionResultAfterStopIsIgnored() {
        val rig = Rig()
        rig.record(wav)
        rig.background.runNext()
        rig.stop()
        rig.background.flush()
        assertTrue(rig.overlay.confirmations.isEmpty())
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(GateState.IDLE, rig.controller.gate.state)
    }

    @Test
    fun stepResultAfterStopShowsNothing() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, audio = clipB64)) }
        rig.confirm()
        rig.stop()
        rig.background.flush()
        assertTrue(rig.overlay.instructions.isEmpty())
        assertTrue(rig.overlay.highlights.isEmpty())
        assertTrue(rig.player.plays.isEmpty())
        assertEquals(Phase.IDLE, rig.controller.phase)
    }

    @Test
    fun heardResultForAnOldTranscriptionIsIgnored() {
        val rig = Rig()
        rig.api.transcribeResults.addLast { heard(it.transcriptionId, "old words") }
        rig.record(wav)
        rig.background.runNext() // session 1's transcription is now in flight
        rig.stop()
        rig.record(wav) // session 2
        rig.background.runNext() // session 1's late HEARD
        assertTrue(rig.overlay.confirmations.isEmpty())
        rig.background.flush()
        assertEquals(listOf("open settings"), rig.overlay.confirmations.map { it.transcript })
        assertEquals("t-2", rig.controller.gate.transcriptionId)

        // A HEARD body naming another id than its request is malformed: the turn ends, nothing is shown.
        val other = Rig()
        other.api.transcribeResults.addLast { heard("t-old", "old words") }
        other.toConfirmation(wav)
        other.background.flush()
        assertTrue(other.overlay.confirmations.isEmpty())
        assertEquals(GateState.IDLE, other.controller.gate.state)
        assertEquals(Phase.IDLE, other.controller.phase)
        assertEquals(listOf(other.labels.connectionProblem), other.overlay.voiceMessages)
        assertEquals(listOf(CancelTranscriptionRequest("s1", "t-1")), other.api.cancels)
        assertTrue(other.api.steps.isEmpty())
    }

    // ---- 20-29: failures, withheld, fake mode, taps, session loss ----------------------------

    @Test
    fun transcriptionNetworkFailureEndsTheSessionWithConnectionProblem() {
        val rig = Rig(Language.KN)
        rig.api.transcribeResults.addLast { ApiResult.Failed(null) }
        rig.toConfirmation(wav)
        rig.background.flush()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(listOf(rig.labels.connectionProblem), rig.overlay.voiceMessages)
        assertEquals(0, rig.overlay.count("connectionProblem"))
        assertTrue(rig.overlay.confirmations.isEmpty())
        assertEquals(listOf(CancelTranscriptionRequest("s1", "t-1")), rig.api.cancels)

        rig.tap()
        assertEquals(2, rig.recorder.starts)
        rig.tap()
        rig.recorder.deliver(wav)
        rig.background.flush()
        assertEquals(2, rig.api.createdFor.size)
        assertEquals(TranscribeRequest("s2", "t-2", Language.KN), rig.api.transcribes.last().first)
    }

    @Test
    fun confirmationNetworkFailureEndsTheSessionAndNeverResends() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Failed(null) }
        rig.confirm()
        rig.background.flush()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(listOf(rig.labels.connectionProblem), rig.overlay.voiceMessages)
        assertEquals(listOf(CancelTranscriptionRequest("s1", "t-1")), rig.api.cancels)
        assertEquals(DropReason.FAILED, rig.controller.heldGoal.lastDropReason)

        rig.api.transcript = "turn on wifi"
        rig.toStep(wav) { response(it) }
        assertEquals(2, rig.api.steps.size)
        assertEquals(ConfirmedGoal("t-2", "turn on wifi"), rig.api.steps.last().confirmedGoal)
        assertEquals("s2", rig.api.steps.last().sessionId)
        assertEquals(1, rig.api.steps.count { it.confirmedGoal?.transcriptionId == "t-1" })
    }

    @Test
    fun conflictOnTheConfirmingStepEndsTheTurn() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Failed(409) }
        rig.confirm()
        rig.background.flush()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(listOf(rig.labels.tryAgain), rig.overlay.voiceMessages)
        assertEquals(1, rig.api.cancels.size)
        assertNull(rig.controller.heldGoal.goal)
    }

    @Test
    fun verificationStepFailureKeepsTheSessionInNeedUser() {
        val rig = Rig()
        rig.toStep(wav) { response(it) } // text-only: WAITING at once
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertNull(rig.controller.heldGoal.goal)
        rig.api.stepResults.addLast { ApiResult.Failed(null) }
        rig.settleOn(SCREEN_B)
        val verification = rig.api.steps.last()
        assertEquals(LastStep("step-1", StepResult.DONE), verification.lastStep)
        assertNull(verification.confirmedGoal)
        assertEquals(Phase.NEED_USER, rig.controller.phase)
        assertEquals(1, rig.overlay.count("connectionProblem"))
        assertTrue(rig.api.cancels.isEmpty())

        rig.tap()
        assertEquals(2, rig.recorder.starts)
        assertEquals(Phase.LISTENING, rig.controller.phase)
        rig.tap()
        rig.recorder.deliver(wav)
        rig.background.flush()
        assertEquals(1, rig.api.createdFor.size)
        assertEquals("s1", rig.api.transcribes.last().first.sessionId)
    }

    @Test
    fun withheldResultNeverShowsATranscript() {
        val rig = Rig()
        rig.api.transcribeResults.addLast(transcribeStatus(TranscribeStatus.WITHHELD))
        rig.toConfirmation(wav)
        rig.background.flush()
        assertTrue(rig.overlay.confirmations.isEmpty())
        assertEquals(listOf(rig.labels.sayOnlyTheTask), rig.overlay.voiceMessages)
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertTrue(rig.api.steps.isEmpty())
    }

    @Test
    fun notHeardAndFailedEndTheTurnWithTryAgain() {
        val outcomes = listOf(
            transcribeStatus(TranscribeStatus.NOT_HEARD),
            transcribeStatus(TranscribeStatus.FAILED),
            { _: TranscribeRequest -> ApiResult.Failed(409) },
        )
        for (outcome in outcomes) {
            val rig = Rig()
            rig.api.transcribeResults.addLast(outcome)
            rig.toConfirmation(wav)
            rig.background.flush()
            assertTrue(rig.overlay.confirmations.isEmpty())
            assertEquals(listOf(rig.labels.tryAgain), rig.overlay.voiceMessages)
            assertEquals(Phase.IDLE, rig.controller.phase)
            assertTrue(rig.api.steps.isEmpty())
            assertEquals(1, rig.api.cancels.size)
        }
    }

    @Test
    fun fakeModeFollowsTheSameWorkflow() {
        val rig = Rig()
        rig.api.transcript = "Show me how this works"
        rig.toConfirmation(wav)
        assertEquals("Show me how this works", rig.card().transcript)
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(0, rig.screen.reads)
        rig.confirm()
        assertEquals(ConfirmedGoal("t-1", "Show me how this works"), rig.api.steps.single().confirmedGoal)
    }

    @Test
    fun bubbleTapsAreIgnoredWhileTranscribingOrConfirming() {
        val rig = Rig()
        rig.record(wav)
        rig.tap()
        rig.tap()
        assertEquals(GateState.TRANSCRIBING, rig.controller.gate.state)
        rig.background.flush()
        rig.tap()
        rig.tap()
        assertEquals(GateState.AWAITING_CONFIRMATION, rig.controller.gate.state)
        assertEquals(1, rig.recorder.starts)
        assertEquals(1, rig.recorder.stops)
        assertEquals(Phase.THINKING, rig.controller.phase)
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(1, rig.overlay.confirmations.size)
    }

    @Test
    fun sessionGoneDuringTranscriptionRecreatesOnce() {
        val rig = Rig()
        rig.api.transcribeResults.addLast { ApiResult.SessionGone }
        rig.toConfirmation(wav)
        assertEquals(2, rig.api.createdFor.size)
        assertEquals(2, rig.api.transcribes.size)
        val (first, firstWav) = rig.api.transcribes[0]
        val (second, secondWav) = rig.api.transcribes[1]
        assertEquals("s1", first.sessionId)
        assertEquals("s2", second.sessionId)
        assertEquals(first.transcriptionId, second.transcriptionId)
        assertArrayEquals(firstWav, secondWav)
        assertEquals(1, rig.overlay.confirmations.size)

        val twice = Rig()
        twice.api.transcribeResults.addLast { ApiResult.SessionGone }
        twice.api.transcribeResults.addLast { ApiResult.SessionGone }
        twice.toConfirmation(wav)
        twice.background.flush()
        assertEquals(2, twice.api.transcribes.size)
        assertEquals(listOf(twice.labels.connectionProblem), twice.overlay.voiceMessages)
        assertEquals(Phase.IDLE, twice.controller.phase)
    }

    @Test
    fun sessionGoneWithAConfirmedGoalEndsTheTurn() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.SessionGone }
        rig.confirm()
        rig.background.flush()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(listOf(rig.labels.tryAgain), rig.overlay.voiceMessages)
        assertEquals(1, rig.api.createdFor.size)
        assertEquals(1, rig.api.steps.size)
        assertEquals(DropReason.FAILED, rig.controller.heldGoal.lastDropReason)
        assertEquals(1, rig.api.cancels.size)
    }

    // ---- 30-33: the held goal --------------------------------------------------------------

    @Test
    fun heldGoalRidesAlongThroughCannotSeeAndUserInputUntilClosed() {
        val rig = Rig()
        val goal = ConfirmedGoal("t-1", "open settings")
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.CANNOT_SEE, "Wait", bounds = null)) }
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.USER_INPUT, "Type the name")) }
        rig.confirm()
        rig.background.flush()
        assertEquals(goal, rig.controller.heldGoal.goal)
        assertEquals(1, rig.api.steps.size)
        rig.scheduler.advance(SessionMachine.CANNOT_SEE_RETRY_DELAY_MS)
        rig.background.flush()
        assertEquals(2, rig.api.steps.size)
        assertEquals(goal, rig.api.steps[1].confirmedGoal)
        assertEquals("step-2", rig.api.steps[1].stepId)
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertEquals(goal, rig.controller.heldGoal.goal)

        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId)) }
        rig.settleOn(SCREEN_B)
        assertEquals(3, rig.api.steps.size)
        assertEquals(goal, rig.api.steps[2].confirmedGoal)
        assertNull(rig.controller.heldGoal.goal)

        rig.settleOn(SCREEN_A)
        assertEquals(4, rig.api.steps.size)
        assertNull(rig.api.steps[3].confirmedGoal)
        assertTrue(rig.api.transcribes.size == 1)
    }

    @Test
    fun refusedDropsTheGoalAndEndsTheSessionWithoutACancel() {
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.REFUSED, "I can't help with that", bounds = null, audio = clipB64) }
        rig.background.flush()
        assertEquals(DropReason.RESPONSE, rig.controller.heldGoal.lastDropReason)
        assertEquals(Phase.DONE, rig.controller.phase)
        assertTrue(rig.api.cancels.isEmpty())
        assertArrayEquals(clip, rig.player.plays.single())
        assertEquals(0, rig.player.stops)
        assertEquals(listOf(true, false), rig.active)
    }

    @Test
    fun failedRequestCarryingTheHeldGoalEndsTheSessionAndCancels() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.CANNOT_SEE, "Wait", bounds = null)) }
        rig.api.stepResults.addLast { ApiResult.Failed(null) }
        rig.confirm()
        rig.background.flush()
        rig.scheduler.advance(SessionMachine.CANNOT_SEE_RETRY_DELAY_MS)
        rig.background.flush()
        assertEquals(DropReason.FAILED, rig.controller.heldGoal.lastDropReason)
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(listOf(CancelTranscriptionRequest("s1", "t-1")), rig.api.cancels)
        assertEquals(rig.labels.connectionProblem, rig.overlay.voiceMessages.last())
        assertEquals(2, rig.api.steps.size)
    }

    @Test
    fun verificationSessionGoneRecreatesTheSessionOncePerStep() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.api.stepResults.addLast { ApiResult.SessionGone }
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId)) }
        rig.settleOn(SCREEN_B)
        assertEquals(2, rig.api.createdFor.size)
        val (lost, resent) = rig.api.steps.takeLast(2)
        assertEquals(lost.stepId, resent.stepId)
        assertEquals(lost.screen, resent.screen)
        assertEquals("s1", lost.sessionId)
        assertEquals("s2", resent.sessionId)
        assertEquals(Phase.WAITING, rig.controller.phase)

        rig.api.stepResults.addLast { ApiResult.SessionGone }
        rig.api.stepResults.addLast { ApiResult.SessionGone }
        rig.settleOn(SCREEN_A)
        assertEquals(3, rig.api.createdFor.size)
        assertEquals(5, rig.api.steps.size)
        assertEquals(Phase.NEED_USER, rig.controller.phase)
        assertEquals(1, rig.overlay.count("connectionProblem"))
    }

    // ---- 34-41: verification, settling, playback --------------------------------------------

    @Test
    fun waitingTicksEverySecondAndSendsNotDoneAt45s() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        assertEquals(Phase.WAITING, rig.controller.phase)
        rig.scheduler.advance(44_999)
        rig.background.flush()
        assertEquals(1, rig.api.steps.size)
        rig.scheduler.advance(1)
        val request = rig.api.steps.last()
        assertEquals(2, rig.api.steps.size)
        assertEquals(LastStep("step-1", StepResult.NOT_DONE), request.lastStep)
        assertEquals(Phase.THINKING, rig.controller.phase)
    }

    @Test
    fun screenEventsSettleAfter500msQuiet() {
        val rig = Rig()
        rig.toStep(wav) { response(it, audio = clipB64) }
        assertEquals(Phase.SPEAKING, rig.controller.phase)
        val readsBefore = rig.screen.reads
        val t0 = rig.scheduler.now
        rig.controller.onScreenEvent(SETTINGS)
        rig.scheduler.advance(200)
        rig.controller.onScreenEvent(SETTINGS)
        rig.scheduler.advance(200)
        rig.controller.onScreenEvent(SETTINGS)
        rig.scheduler.advance(499)
        assertEquals(readsBefore, rig.screen.reads)
        rig.scheduler.advance(1)
        assertEquals(readsBefore + 1, rig.screen.reads)
        assertEquals(t0 + 900, rig.screen.readTimes.last())
        rig.scheduler.advance(2_000)
        assertEquals(readsBefore + 1, rig.screen.reads)
    }

    @Test
    fun screenEventsIgnoredWhenIdleOrFromOwnPackage() {
        val rig = Rig()
        rig.controller.onScreenEvent(SETTINGS)
        rig.scheduler.advance(1_000)
        assertEquals(0, rig.screen.reads)
        rig.toStep(wav) { response(it, audio = clipB64) }
        val readsBefore = rig.screen.reads
        rig.controller.onScreenEvent(OWN)
        rig.scheduler.advance(1_000)
        assertEquals(readsBefore, rig.screen.reads)
    }

    @Test
    fun noScreenReadWhileIdle() {
        val rig = Rig()
        rig.scheduler.advance(60_000)
        rig.controller.onScreenEvent(SETTINGS)
        rig.controller.onScreenEvent(null)
        rig.scheduler.advance(60_000)
        assertEquals(0, rig.screen.reads)

        rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "All done.", bounds = null) }
        assertEquals(Phase.DONE, rig.controller.phase)
        val readsBefore = rig.screen.reads
        rig.controller.onScreenEvent(SETTINGS)
        rig.scheduler.advance(60_000)
        assertEquals(readsBefore, rig.screen.reads)
    }

    @Test
    fun playbackEndedFromAnOlderClipIsIgnored() {
        val rig = Rig()
        rig.toStep(wav) { response(it, audio = clipB64) }
        val firstEnded = rig.player.onEnded.single()
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, audio = clipB64)) }
        rig.settleOn(SCREEN_B) // done while speaking: the next step is spoken
        assertEquals(2, rig.player.plays.size)
        assertEquals(Phase.SPEAKING, rig.controller.phase)
        firstEnded()
        assertEquals(Phase.SPEAKING, rig.controller.phase)
        rig.player.onEnded.last().invoke()
        assertEquals(Phase.WAITING, rig.controller.phase)
    }

    @Test
    fun finalTaskDoneAudioIsNotCutByEndSession() {
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "All done.", bounds = null, audio = clipB64) }
        assertEquals(Phase.DONE, rig.controller.phase)
        assertArrayEquals(clip, rig.player.plays.single())
        assertEquals(0, rig.player.stops)
        assertEquals(listOf(true, false), rig.active)
        rig.scheduler.advance(4_000)
        assertEquals(0, rig.player.stops)
    }

    @Test
    fun stopCutsAudioDiscardsRecordingAndCancelsTheDelayedRetry() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast {
            ApiResult.Ok(response(it.stepId, StepStatus.CANNOT_SEE, "One moment", bounds = null, audio = clipB64))
        }
        rig.confirm()
        rig.background.flush()
        assertEquals(1, rig.player.plays.size)
        rig.stop()
        assertTrue(rig.player.stops >= 1)
        assertEquals(0, rig.scheduler.pendingCount)
        rig.scheduler.advance(10_000)
        rig.background.flush()
        assertEquals(1, rig.api.steps.size)

        rig.tap()
        rig.stop()
        assertEquals(1, rig.recorder.discards)
        assertEquals(Phase.IDLE, rig.controller.phase)
    }

    @Test
    fun watchdogEndsSpeakingWhenThePlayerNeverReports() {
        val rig = Rig()
        rig.player.duration = 2_000
        rig.toStep(wav) { response(it, audio = clipB64) }
        rig.scheduler.advance(4_999)
        assertEquals(Phase.SPEAKING, rig.controller.phase)
        rig.scheduler.advance(1)
        assertEquals(Phase.WAITING, rig.controller.phase)
        rig.player.onEnded.single().invoke()
        assertEquals(Phase.WAITING, rig.controller.phase)
    }

    // ---- 42-58: capture -------------------------------------------------------------------

    @Test
    fun permissionIsCheckedAtEveryTap() {
        val rig = Rig()
        rig.tap()
        assertEquals(1, rig.recorder.starts)
        rig.stop()
        rig.recorder.permission = false
        rig.tap()
        assertEquals(1, rig.recorder.starts)
        assertEquals(1, rig.overlay.count("micProblem"))
        assertEquals(Phase.IDLE, rig.controller.phase)
    }

    @Test
    fun unsupportedVersionNeverRecords() {
        val rig = Rig()
        rig.recorder.supported = false
        rig.tap()
        rig.background.flush()
        assertEquals(0, rig.recorder.starts)
        assertEquals(1, rig.overlay.count("voiceUnsupported"))
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertTrue(rig.api.createdFor.isEmpty())
    }

    @Test
    fun busyRecorderShowsMicrophoneProblem() {
        val rig = Rig()
        rig.recorder.startResults.addLast(StartResult.BUSY)
        rig.tap()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(1, rig.overlay.count("micProblem"))
        assertEquals(0, rig.sheet.opens)
    }

    @Test
    fun blockedCaptureOpensTheSheetWithoutRecording() {
        val rig = Rig()
        rig.recorder.startResults.addLast(StartResult.BLOCKED)
        rig.tap()
        assertEquals(1, rig.recorder.starts)
        assertEquals(1, rig.sheet.opens)
        rig.sheet.onShown!!.invoke()
        rig.scheduler.advance(10_000)
        assertEquals(1, rig.recorder.starts)
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertEquals(0, rig.overlay.count("micProblem"))
    }

    @Test
    fun silencedMidRecordingOpensTheSheet() {
        val rig = Rig()
        rig.tap()
        rig.recorder.onBlocked!!.invoke()
        assertEquals(1, rig.sheet.opens)
        assertEquals(1, rig.recorder.discards)
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertEquals(1, rig.recorder.starts)
    }

    @Test
    fun sheetTapToSpeakStartsRecordingAndDoneTranscribesWithoutAScreenRead() {
        val rig = Rig()
        rig.recorder.startResults.addLast(StartResult.BLOCKED)
        rig.tap()
        rig.sheet.onShown!!.invoke()
        rig.sheet.onTapToSpeak!!.invoke()
        assertEquals(2, rig.recorder.starts)
        rig.sheet.onDone!!.invoke()
        assertEquals(1, rig.recorder.stops)
        assertTrue(rig.sheet.closes >= 1)
        assertEquals(Phase.THINKING, rig.controller.phase)
        rig.recorder.deliver(wav)
        rig.background.flush()
        assertEquals(1, rig.api.transcribes.size)
        assertEquals(0, rig.screen.reads)
        assertEquals(1, rig.overlay.confirmations.size)
    }

    @Test
    fun sheetThatNeverAppearsStopsWithMicrophoneProblem() {
        val rig = Rig()
        rig.recorder.startResults.addLast(StartResult.BLOCKED)
        rig.tap()
        rig.scheduler.advance(GuideController.SHEET_SHOW_TIMEOUT_MS - 1)
        assertEquals(Phase.LISTENING, rig.controller.phase)
        rig.scheduler.advance(1)
        assertTrue(rig.sheet.closes >= 1)
        assertEquals(1, rig.overlay.count("micProblem"))
        assertEquals(Phase.IDLE, rig.controller.phase)
    }

    @Test
    fun sheetCancelStops() {
        val rig = Rig()
        rig.recorder.startResults.addLast(StartResult.BLOCKED)
        rig.tap()
        rig.sheet.onShown!!.invoke()
        rig.sheet.onCancel!!.invoke()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(0, rig.scheduler.pendingCount)
        assertEquals(0, rig.overlay.count("micProblem"))
    }

    @Test
    fun bubbleTapsAreIgnoredWhileTheSheetIsOpen() {
        val rig = Rig()
        rig.recorder.startResults.addLast(StartResult.BLOCKED)
        rig.tap()
        rig.sheet.onShown!!.invoke()
        rig.tap()
        rig.tap()
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertEquals(1, rig.recorder.starts)
        assertEquals(0, rig.recorder.stops)
    }

    @Test
    fun failedSheetStartNeverLeavesTheSheetListening() {
        for (result in listOf(StartResult.BUSY, StartResult.NO_PERMISSION, StartResult.BLOCKED)) {
            val rig = Rig()
            rig.recorder.startResults.addLast(StartResult.BLOCKED)
            rig.recorder.startResults.addLast(result)
            rig.tap()
            rig.sheet.onShown!!.invoke()
            rig.sheet.onTapToSpeak!!.invoke()
            assertEquals(2, rig.recorder.starts, "$result")
            assertTrue(rig.sheet.closes >= 1, "$result")
            assertEquals(1, rig.overlay.count("micProblem"), "$result")
            assertEquals(Phase.IDLE, rig.controller.phase, "$result")
        }
    }

    @Test
    fun recordingCapActsAsSecondTap() {
        val rig = Rig()
        rig.tap()
        rig.recorder.onCapReached!!.invoke()
        assertEquals(1, rig.recorder.stops)
        assertEquals(Phase.THINKING, rig.controller.phase)
        rig.recorder.deliver(wav)
        rig.background.flush()
        assertEquals(1, rig.api.transcribes.size)
    }

    @Test
    fun quietRecordingIsTranscribedNormally() {
        val rig = Rig()
        val quiet = ByteArray(44 + 32_000)
        rig.toConfirmation(quiet)
        assertArrayEquals(quiet, rig.api.transcribes.single().second)
        assertEquals(0, rig.sheet.opens)
        assertEquals(0, rig.overlay.count("micProblem"))
    }

    @Test
    fun readFailureMidRecordingStopsWithMicrophoneProblem() {
        val rig = Rig()
        rig.tap()
        rig.recorder.onFailed!!.invoke()
        rig.background.flush()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(1, rig.overlay.count("micProblem"))
        assertTrue(rig.recorder.discards >= 1)
        assertTrue(rig.api.transcribes.isEmpty())
        assertEquals(0, rig.recorder.stops)
    }

    @Test
    fun stopDuringRecordingDiscardsItWithoutWaiting() {
        val rig = Rig()
        rig.tap()
        rig.stop()
        assertEquals(1, rig.recorder.discards)
        assertEquals(BubbleState.IDLE, rig.overlay.bubbles.last())
        assertEquals(Phase.IDLE, rig.controller.phase)
        rig.background.flush()
        assertTrue(rig.api.transcribes.isEmpty())
    }

    @Test
    fun afterAMicrophoneProblemTheNextTapStartsAFreshAttempt() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.api.stepResults.addLast { ApiResult.Failed(null) }
        rig.settleOn(SCREEN_B)
        assertEquals(Phase.NEED_USER, rig.controller.phase)
        rig.recorder.startResults.addLast(StartResult.BUSY)
        rig.tap()
        assertEquals(1, rig.overlay.count("micProblem"))
        assertEquals(Phase.IDLE, rig.controller.phase)

        rig.tap()
        assertEquals(3, rig.recorder.starts)
        assertNull(rig.controller.heldGoal.goal)
        rig.tap()
        rig.recorder.deliver(wav)
        rig.background.flush()
        assertEquals(2, rig.api.createdFor.size)
        assertEquals("s2", rig.api.transcribes.last().first.sessionId)
    }

    @Test
    fun sessionCreatedAfterStopIsDiscarded() {
        val rig = Rig()
        rig.record(wav)
        assertEquals(1, rig.api.createdFor.size)
        rig.stop()
        rig.background.flush()
        assertTrue(rig.api.transcribes.isEmpty())
        assertTrue(rig.api.cancels.isEmpty())

        rig.toConfirmation(wav)
        assertEquals(2, rig.api.createdFor.size)
        assertEquals("s2", rig.api.transcribes.single().first.sessionId)
    }

    @Test
    fun recorderCallbacksAfterStopAreIgnored() {
        val rig = Rig()
        rig.tap()
        val onBlocked = rig.recorder.onBlocked!!
        val onFailed = rig.recorder.onFailed!!
        val onCapReached = rig.recorder.onCapReached!!
        rig.tap()
        val onStopped = rig.recorder.onStopped!!
        rig.stop()
        onBlocked()
        onFailed()
        onCapReached()
        onStopped(wav)
        rig.background.flush()
        assertEquals(0, rig.sheet.opens)
        assertEquals(0, rig.overlay.count("micProblem"))
        assertTrue(rig.api.transcribes.isEmpty())
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(1, rig.recorder.stops)
    }

    @Test
    fun readAfterConfirmationThatIsStillOwnPackageSendsAnEmptyRead() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.screen.next = screen(OWN, "Tap to speak", "Done")
        rig.confirm()
        val request = rig.api.steps.single()
        val empty = SnapshotBuilder.build(null, OWN, null, secureWindow = false).snapshot
        assertEquals(empty, request.screen)
        assertTrue(request.screen.elements.isEmpty())
        assertEquals(ConfirmedGoal("t-1", "open settings"), request.confirmedGoal)
    }

    // ---- 59-62: teardown, tone, active flag, cancels ----------------------------------------

    @Test
    fun serviceStoppingStopsEverythingWithoutWaiting() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.controller.onServiceStopping()
        rig.background.flush()
        assertEquals(0, rig.scheduler.pendingCount)
        assertEquals(1, rig.overlay.count("removeAll"))
        assertTrue(rig.sheet.closes >= 1)
        assertTrue(rig.recorder.discards >= 1)
        assertTrue(rig.player.stops >= 1)
        assertEquals(GateState.IDLE, rig.controller.gate.state)
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(listOf(CancelTranscriptionRequest("s1", "t-1")), rig.api.cancels)
        rig.card().onConfirm()
        rig.background.flush()
        assertTrue(rig.api.steps.isEmpty())
    }

    @Test
    fun enteringThinkingPlaysTheTone() {
        val rig = Rig()
        rig.tap()
        assertEquals(0, rig.player.tones)
        rig.tap()
        assertEquals(1, rig.player.tones)
        rig.recorder.deliver(wav)
        rig.background.flush()
        rig.confirm()
        assertEquals(1, rig.player.tones)
    }

    @Test
    fun activeFlagTurnsOnAtTheFirstConfirmationAndOffAtIdle() {
        val rig = Rig()
        rig.toConfirmation(wav)
        assertTrue(rig.active.isEmpty())
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.NEED_USER, "Which one?", bounds = null)) }
        rig.confirm()
        assertEquals(listOf(true), rig.active)
        rig.background.flush()
        assertEquals(Phase.NEED_USER, rig.controller.phase)

        // A second confirmation in the same session does not subscribe again.
        rig.tap()
        rig.tap()
        rig.recorder.deliver(wav)
        rig.background.flush()
        rig.confirm()
        assertEquals(listOf(true), rig.active)
        rig.background.flush()
        rig.stop()
        assertEquals(listOf(true, false), rig.active)
    }

    @Test
    fun eachDroppedConfirmationIsCancelledAtMostOnce() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.stop()
        rig.controller.onServiceStopping()
        rig.background.flush()
        assertEquals(1, rig.api.cancels.size)
    }

    // ---- Additions: no configuration, player stopped at every session end -----------------

    @Test
    fun noConfigurationEndsTheTurnWithoutARequest() {
        val rig = Rig()
        rig.configured = false
        rig.record(wav)
        rig.background.flush()
        assertTrue(rig.api.createdFor.isEmpty())
        assertTrue(rig.api.transcribes.isEmpty())
        assertEquals(listOf(rig.labels.connectionProblem), rig.overlay.voiceMessages)
        assertEquals(Phase.IDLE, rig.controller.phase)
    }

    @Test
    fun sessionEndsWithoutAFinalClipStopThePlayer() {
        val stopped = Rig()
        stopped.toStep(wav) { response(it) }
        val before = stopped.player.stops
        stopped.stop()
        assertTrue(stopped.player.stops > before, "stop")

        val micError = Rig()
        micError.record(null)
        assertTrue(micError.player.stops >= 1, "microphone problem")

        val netError = Rig()
        netError.api.transcribeResults.addLast { ApiResult.Failed(null) }
        netError.toConfirmation(wav)
        assertTrue(netError.player.stops >= 1, "transcription failure")

        val rejected = Rig()
        rejected.toConfirmation(wav)
        rejected.card().onReject()
        assertTrue(rejected.player.stops >= 1, "reject")

        val silentDone = Rig()
        silentDone.toStep(wav) { response(it, StepStatus.TASK_DONE, "All done.", bounds = null) }
        assertTrue(silentDone.player.stops >= 1, "done without audio")
    }

    @Test
    fun finalClipIsStoppedWhenItEndsOrItsWatchdogFires() {
        val ended = Rig()
        ended.toStep(wav) { response(it, StepStatus.TASK_DONE, "All done.", bounds = null, audio = clipB64) }
        assertEquals(0, ended.player.stops)
        ended.player.onEnded.single().invoke()
        assertEquals(1, ended.player.stops)
        assertEquals(0, ended.scheduler.pendingCount)

        val hung = Rig()
        hung.player.duration = 2_000
        hung.toStep(wav) { response(it, StepStatus.REFUSED, "No.", bounds = null, audio = clipB64) }
        hung.scheduler.advance(4_999)
        assertEquals(0, hung.player.stops)
        hung.scheduler.advance(1)
        assertEquals(1, hung.player.stops)
        assertEquals(Phase.DONE, hung.controller.phase)
    }

    @Test
    fun aStepCaptionIsClearedWhenTheStepEndsAndAMessageStaysUntilTheNextSession() {
        val rig = Rig()
        rig.toStep(wav) { response(it, audio = clipB64) }
        assertEquals(0, rig.overlay.count("clearInstruction"))
        rig.api.stepResults.addLast { ApiResult.Failed(null) }
        rig.settleOn(SCREEN_B) // the step ends: its spoken caption goes
        assertEquals(1, rig.overlay.count("clearInstruction"))
        assertEquals(Phase.NEED_USER, rig.controller.phase)

        val message = Rig()
        message.api.transcribeResults.addLast(transcribeStatus(TranscribeStatus.WITHHELD))
        message.toConfirmation(wav)
        assertEquals(0, message.overlay.count("clearInstruction"))
        message.scheduler.advance(60_000)
        assertEquals(0, message.overlay.count("clearInstruction"))
        message.tap()
        assertEquals(1, message.overlay.count("clearInstruction"))
    }

    @Test
    fun longPressStopClearsAnyCaptionLeftOnScreen() {
        // Checklist row 7: Stop clears the caption too, also one that would otherwise stay.
        fun FakeOverlay.lastCaptionCall() = log.last { it == "instruction" || it == "clearInstruction" }

        val textOnly = Rig()
        textOnly.toStep(wav) { response(it, bounds = null) } // no audio: the caption is a lasting message
        assertEquals(true, textOnly.overlay.instructions.last().second)
        assertEquals("instruction", textOnly.overlay.lastCaptionCall())
        textOnly.stop()
        assertEquals("clearInstruction", textOnly.overlay.lastCaptionCall())

        val message = Rig()
        message.api.transcribeResults.addLast(transcribeStatus(TranscribeStatus.WITHHELD))
        message.toConfirmation(wav)
        assertEquals(0, message.overlay.count("clearInstruction"))
        message.stop()
        assertEquals(1, message.overlay.count("clearInstruction"))
    }

    // ---- Fix round 1: a clip still playing never reaches a new recording -------------------

    @Test
    fun aTapAfterASpokenTaskDoneStopsTheFinalClipBeforeRecording() {
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "All done.", bounds = null, audio = clipB64) }
        assertEquals(Phase.DONE, rig.controller.phase)
        assertEquals(0, rig.player.stops)
        rig.order.clear()
        rig.tap()
        assertEquals(listOf("player.stop", "recorder.start"), rig.order)
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertEquals(0, rig.scheduler.pendingCount)
        rig.player.onEnded.single().invoke()
        rig.scheduler.advance(60_000)
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertEquals(1, rig.player.stops)
    }

    @Test
    fun aTapToAnswerASpokenNeedUserStopsTheQuestionBeforeRecording() {
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.NEED_USER, "Which network?", bounds = null, audio = clipB64) }
        assertEquals(Phase.NEED_USER, rig.controller.phase)
        assertEquals(0, rig.player.stops)
        rig.order.clear()
        rig.tap()
        assertEquals(listOf("player.stop", "recorder.start"), rig.order)
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertEquals(0, rig.scheduler.pendingCount)
    }
}
