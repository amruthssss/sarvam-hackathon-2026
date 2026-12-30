package app.nativeguide.guide

import app.nativeguide.audio.StartResult
import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.CancelTranscriptionRequest
import app.nativeguide.core.contract.ConfirmedGoal
import app.nativeguide.core.contract.ContractJson
import app.nativeguide.core.contract.Delivery
import app.nativeguide.core.contract.DoneWhen
import app.nativeguide.core.contract.DoneWhenKind
import app.nativeguide.core.contract.Language
import app.nativeguide.core.contract.LastStep
import app.nativeguide.core.contract.StepRequest
import app.nativeguide.core.contract.StepAction
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.StepResult
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.contract.TranscribeRequest
import app.nativeguide.core.contract.TranscribeResponse
import app.nativeguide.core.contract.TranscribeStatus
import app.nativeguide.core.screen.BlockKind
import app.nativeguide.core.screen.Blocked
import app.nativeguide.core.screen.ScreenObservation
import app.nativeguide.core.screen.ScreenRead
import app.nativeguide.core.session.Phase
import app.nativeguide.core.session.SessionMachine
import app.nativeguide.core.verify.VerificationPolicy
import app.nativeguide.net.ApiError
import app.nativeguide.net.ApiResult
import app.nativeguide.overlay.ApiErrorText
import app.nativeguide.overlay.BubbleState
import app.nativeguide.overlay.ConfirmationText
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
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

        /** P-AN: whether the person has agreed to the privacy notice. */
        var consented = true

        /** 30 Dec: each app's names, as the phone would look them up, and every lookup made. */
        val appNames = mutableMapOf<String, List<String>>()
        val nameLookups = mutableListOf<String>()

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
            consented = { consented },
            appNames = { packageName ->
                nameLookups += packageName
                appNames[packageName].orEmpty()
            },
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

        fun settleOn(read: ScreenObservation) {
            screen.next = read
            controller.onScreenEvent(SETTINGS)
            scheduler.advance(GuideController.SETTLE_QUIET_MS)
            background.flush()
        }
    }

    // ---- P-AN: nothing before the privacy notice is agreed --------------------------------------

    /** Without consent a tap says one fixed line, in the session language, and nothing is read, heard or sent. */
    @Test
    fun withoutConsentATapOnlyAsksToAgreeFirst() {
        val rig = Rig(Language.TA)
        rig.consented = false
        rig.tap()
        rig.tap()
        rig.controller.onScreenEvent(SETTINGS)
        rig.scheduler.advance(60_000)
        rig.background.flush()
        assertEquals(
            List(2) { app.nativeguide.privacy.ConsentText.forLanguage(Language.TA).bubbleLine },
            rig.overlay.voiceMessages,
        )
        assertEquals(0, rig.recorder.starts)
        assertEquals(0, rig.screen.reads)
        assertEquals(0, rig.screen.probes)
        assertTrue(rig.api.createdFor.isEmpty())
        assertTrue(rig.active.isEmpty())
        assertEquals(Phase.IDLE, rig.controller.phase)

        rig.consented = true // agreed in the app: the next tap starts as usual
        rig.tap()
        assertEquals(1, rig.recorder.starts)
        assertEquals(Phase.LISTENING, rig.controller.phase)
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
        // One pre-send read, and one fresh baseline read when the next_step response is accepted (CD-15).
        assertEquals(2, rig.screen.reads)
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
        assertEquals(listOf(true), rig.active) // the screen is watched while the final line shows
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

    /**
     * Item 5: after the cannot_see retries run out the person hears "wait a moment and tap me again".
     * That tap sends the step again with the held goal and a fresh screen: no sheet, no recording.
     */
    @Test
    fun aTapAfterCannotSeeRunsOutSendsTheStepAgain() {
        val rig = Rig()
        val goal = ConfirmedGoal("t-1", "open settings")
        rig.toConfirmation(wav)
        repeat(SessionMachine.MAX_CANNOT_SEE_RETRIES) {
            rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.CANNOT_SEE, "Wait", bounds = null)) }
        }
        rig.api.stepResults.addLast {
            ApiResult.Ok(response(it.stepId, StepStatus.CANNOT_SEE, "Tap me again", bounds = null, audio = clipB64))
        }
        rig.confirm()
        rig.background.flush()
        repeat(SessionMachine.MAX_CANNOT_SEE_RETRIES) {
            rig.scheduler.advance(SessionMachine.CANNOT_SEE_RETRY_DELAY_MS)
            rig.background.flush()
        }
        assertEquals(Phase.NEED_USER, rig.controller.phase)
        val sent = rig.api.steps.size
        assertEquals(SessionMachine.MAX_CANNOT_SEE_RETRIES + 1, sent)
        assertEquals(1, rig.recorder.starts)

        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId)) }
        rig.screen.next = SCREEN_B
        rig.order.clear()
        rig.tap()
        rig.background.flush()
        assertEquals(listOf("player.stop"), rig.order) // the "tap me again" line stops; nothing records
        assertEquals(1, rig.recorder.starts)
        assertEquals(0, rig.sheet.opens)
        assertEquals(sent + 1, rig.api.steps.size)
        val again = rig.api.steps.last()
        assertEquals(goal, again.confirmedGoal)
        assertEquals("s1", again.sessionId)
        assertEquals(SCREEN_B.snapshot, again.screen)
        assertEquals(1, rig.api.createdFor.size)
        assertEquals(1, rig.api.transcribes.size)
        assertEquals(1, rig.overlay.confirmations.size)
        assertEquals(Phase.WAITING, rig.controller.phase)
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

    /** CD-12: Home shows the launcher, another app, which never completes a `screen_changed` step. */
    @Test
    fun pressingHomeIsNeverAStepDone() {
        val rig = Rig()
        rig.toStep(wav) { response(it) } // the default done_when: screen_changed
        rig.settleOn(screen("com.android.launcher3", "Phone", "Chrome"))
        assertEquals(StepResult.NOT_DONE, rig.api.steps.last().lastStep?.result)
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
        // The finished task's caption is watched only while it shows (owner rule; FINAL_READ_MS).
        rig.scheduler.advance(GuideController.FINAL_READ_MS)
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
        assertEquals(listOf(true), rig.active) // the screen is watched while the final line shows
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
        assertTrue(rig.player.plays.isEmpty()) // Feature E: the automatic retry says nothing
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

    /**
     * Ruling X1 (Task 3): NativeGuide never sends its own window, not even as an empty read. A read
     * that is still the own package is held like a protected window until the screen is readable.
     * Final review F4: the hold asks the user to open the app they need help with.
     */
    @Test
    fun readAfterConfirmationThatIsStillOwnPackageIsHeld() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.screen.next = screen(OWN, "Tap to speak", "Done")
        rig.confirm()
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(listOf(rig.labels.openTheApp to false), rig.overlay.instructions)
        rig.screen.next = SCREEN_A
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
        val request = rig.api.steps.single()
        assertEquals(SCREEN_A.snapshot, request.screen)
        assertEquals(ConfirmedGoal("t-1", "open settings"), request.confirmedGoal)
    }

    // ---- P0-1a: a protected window is never read into a verdict or a request ----------------

    @Test
    fun blockedSettleReadIsNeverVerifiedOrSent() {
        val rig = Rig()
        rig.toStep(wav) { response(it) } // text-only: WAITING
        val sent = rig.api.steps.size
        rig.settleOn(Blocked(BlockKind.SYSTEM_UI))
        rig.scheduler.advance(10_000)
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertEquals(sent, rig.api.steps.size)
        assertEquals("Close the notification panel to continue." to false, rig.overlay.instructions.last())
        assertEquals("clearHighlight", rig.overlay.log.last { it == "clearHighlight" || it == "highlight" })
    }

    @Test
    fun lockScreenShowsTheUnlockCaption() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.settleOn(Blocked(BlockKind.KEYGUARD))
        assertEquals("Unlock the phone to continue." to false, rig.overlay.instructions.last())
    }

    @Test
    fun aTransientUnknownWindowShowsNoCaption() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        val shown = rig.overlay.instructions.size
        rig.settleOn(Blocked(BlockKind.UNKNOWN))
        assertEquals(shown, rig.overlay.instructions.size)
    }

    @Test
    fun aReadableScreenAfterABlockRestoresInstructionAndSpotlight() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.settleOn(Blocked(BlockKind.SYSTEM_UI))
        rig.settleOn(SCREEN_A)
        assertEquals("Tap Wi-Fi" to true, rig.overlay.instructions.last()) // text-only steps are prominent
        assertEquals(TARGET, rig.overlay.highlights.last())
    }

    @Test
    fun aBlockedWindowIsReadAgainUntilItCloses() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.settleOn(Blocked(BlockKind.SYSTEM_UI))
        val reads = rig.screen.reads
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
        assertEquals(reads + 1, rig.screen.reads)
        rig.screen.next = SCREEN_A
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
        assertEquals(TARGET, rig.overlay.highlights.last())
        val after = rig.screen.reads
        rig.scheduler.advance(5_000)
        assertEquals(after, rig.screen.reads) // re-checks stop once readable
    }

    @Test
    fun stopWhileBlockedEndsTheRechecks() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.settleOn(Blocked(BlockKind.SYSTEM_UI))
        rig.stop()
        val reads = rig.screen.reads
        rig.scheduler.advance(10_000)
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(reads, rig.screen.reads)
        assertEquals(0, rig.scheduler.pendingCount)
    }

    /**
     * Ruling X1: a blocked read is never sent, not even as the own-package empty read (blueprint
     * D-23 is not followed). Task 3 holds the request: no step wait runs and the hold does not give
     * up before its limit, and the request goes once, with the first readable screen.
     */
    @Test
    fun aBlockedReadAtSendTimeIsNeverSent() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        val sent = rig.api.steps.size
        rig.screen.next = Blocked(BlockKind.SYSTEM_UI)
        rig.scheduler.advance(45_000) // wait limit: NOT_DONE, the next request is held
        rig.scheduler.advance(GuideController.BLOCKED_SEND_LIMIT_MS - GuideController.BLOCKED_RECHECK_MS)
        rig.background.flush()
        assertEquals(sent, rig.api.steps.size)
        assertEquals(Phase.THINKING, rig.controller.phase)
        assertEquals(0, rig.overlay.count("connectionProblem"))
        assertEquals(1, rig.scheduler.pendingCount) // only the hold's next read: no step wait runs
        rig.screen.next = SCREEN_B
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS) // readable at the limit: it still sends
        assertEquals(sent + 1, rig.api.steps.size)
        val request = rig.api.steps.last()
        assertEquals(SCREEN_B.snapshot, request.screen)
        assertEquals(LastStep("step-1", StepResult.NOT_DONE), request.lastStep)
        // The panel is closed, so its caption goes; the response brings the next one.
        assertEquals("clearInstruction", rig.overlay.log.last { it == "instruction" || it == "clearInstruction" })
        val reads = rig.screen.reads
        rig.scheduler.advance(10_000)
        assertEquals(reads, rig.screen.reads) // the hold has ended
        assertEquals(sent + 1, rig.api.steps.size)
    }

    /** Ruling X1, as above, for the request that carries the confirmed goal: held, never dropped early. */
    @Test
    fun aBlockedReadAtConfirmationIsNeverSent() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.screen.next = Blocked(BlockKind.OWN_APP)
        rig.confirm()
        rig.scheduler.advance(GuideController.BLOCKED_SEND_LIMIT_MS - GuideController.BLOCKED_RECHECK_MS)
        rig.background.flush()
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(Phase.THINKING, rig.controller.phase)
        assertEquals(ConfirmedGoal("t-1", "open settings"), rig.controller.heldGoal.goal)
        assertTrue(rig.api.cancels.isEmpty())
        assertTrue(rig.overlay.voiceMessages.isEmpty())
        assertEquals(listOf(rig.labels.openTheApp to false), rig.overlay.instructions) // F4: once, not at every recheck
        rig.screen.next = SCREEN_A
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
        val request = rig.api.steps.single()
        assertEquals("step-1", request.stepId)
        assertEquals(SCREEN_A.snapshot, request.screen)
        assertEquals(ConfirmedGoal("t-1", "open settings"), request.confirmedGoal)
    }

    // ---- P0-1a+: blocked-window continuity, the send is held and the wait is paused -----------

    @Test
    fun aStepRequestIsHeldWhileTheScreenIsBlocked() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        val sent = rig.api.steps.size
        rig.screen.next = Blocked(BlockKind.SYSTEM_UI)
        rig.scheduler.advance(45_000) // NOT_DONE, THINKING, send held
        assertEquals(Phase.THINKING, rig.controller.phase)
        assertEquals(sent, rig.api.steps.size)
        assertEquals("Close the notification panel to continue." to false, rig.overlay.instructions.last())
        rig.screen.next = SCREEN_B
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
        assertEquals(sent + 1, rig.api.steps.size)
        assertEquals(SCREEN_B.snapshot, rig.api.steps.last().screen)
    }

    @Test
    fun aHeldRequestShowsItsCaptionOnceTheWindowIsKnownAndNotAtEveryRead() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.screen.next = Blocked(BlockKind.UNKNOWN) // a transient window first: no caption
        rig.scheduler.advance(45_000)
        val shown = rig.overlay.instructions.size
        rig.screen.next = Blocked(BlockKind.SYSTEM_UI)
        rig.scheduler.advance(3 * GuideController.BLOCKED_RECHECK_MS)
        assertEquals(shown + 1, rig.overlay.instructions.size)
        assertEquals("Close the notification panel to continue." to false, rig.overlay.instructions.last())
    }

    @Test
    fun aHeldRequestGivesUpAfterTheLimit() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        val sent = rig.api.steps.size
        rig.screen.next = Blocked(BlockKind.SYSTEM_UI)
        rig.scheduler.advance(45_000 + GuideController.BLOCKED_SEND_LIMIT_MS)
        assertEquals(Phase.NEED_USER, rig.controller.phase)
        assertEquals(sent, rig.api.steps.size)
        assertEquals("connectionProblem", rig.overlay.log.last { !it.startsWith("bubble:") }) // refreshBubble logs last
    }

    /** The existing give-up path for a request that carries the goal: the session ends and the goal is cancelled. */
    @Test
    fun aHeldConfirmationGivesUpAfterTheLimitAndCancelsTheGoal() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.screen.next = Blocked(BlockKind.KEYGUARD)
        rig.confirm()
        assertEquals("Unlock the phone to continue." to false, rig.overlay.instructions.last())
        rig.scheduler.advance(GuideController.BLOCKED_SEND_LIMIT_MS)
        rig.background.flush()
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(DropReason.FAILED, rig.controller.heldGoal.lastDropReason)
        assertEquals(listOf(CancelTranscriptionRequest("s1", "t-1")), rig.api.cancels)
        assertEquals(rig.labels.connectionProblem, rig.overlay.voiceMessages.last())
    }

    @Test
    fun stopDuringAHeldSendSendsNothing() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        val sent = rig.api.steps.size
        rig.screen.next = Blocked(BlockKind.KEYGUARD)
        rig.scheduler.advance(45_000)
        rig.stop()
        rig.screen.next = SCREEN_A
        rig.scheduler.advance(60_000)
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(sent, rig.api.steps.size)
    }

    // ---- 30 Dec: "Tap Chrome" on the home screen is done when Chrome opens ----------------------------

    private val launcher = "com.google.android.apps.nexuslauncher"

    @Test
    fun tappingAnAppIconIsDoneWhenThatAppOpens() {
        val rig = Rig()
        rig.appNames["com.android.chrome"] = listOf("Chrome")
        rig.screen.next = screen(launcher, "Chrome", "Gmail")
        rig.toStep(wav) { response(it, instruction = "Tap Chrome") }
        rig.settleOn(screen("com.android.chrome", "Search or type URL"))
        assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep)
        assertEquals(listOf("com.android.chrome"), rig.nameLookups)
    }

    /** Only another app's names are looked up, never the step's own app's; they are never sent. */
    @Test
    fun anAppsNamesAreLookedUpOnlyWhenAnotherAppIsInFront() {
        val rig = Rig()
        rig.appNames["com.example.mail"] = listOf("Mail")
        rig.toStep(wav) { response(it) }
        rig.settleOn(SCREEN_A) // the step's app: no lookup
        assertTrue(rig.nameLookups.isEmpty())
        rig.settleOn(screen("com.example.mail", "Inbox")) // "Tap Wi-Fi" names no app: as before
        assertEquals(listOf("com.example.mail"), rig.nameLookups)
        assertEquals(LastStep("step-1", StepResult.NOT_DONE), rig.api.steps.last().lastStep)
        assertFalse(ContractJson.encodeToString(StepRequest.serializer(), rig.api.steps.last()).contains("\"Mail\""))
    }

    // ---- 30 Dec: a web page is sent once it has stopped changing, not while it still loads ----------

    private val chrome = "com.android.chrome"

    private fun page(vararg labels: String): ScreenRead = screen(chrome, *labels).copy(web = true)

    /**
     * The live case: the person taps a search suggestion in Chrome, and the results page draws its
     * parts over several seconds with quiet gaps between them. The screen goes quiet with [first]
     * showing, and the tap step is done.
     */
    private fun Rig.toLoadingPage(first: ScreenRead) {
        screen.next = screen(chrome, "weather in Bangalore", "Search")
        toStep(wav) { response(it, instruction = "Tap weather in Bangalore") }
        screen.next = first
        controller.onScreenEvent(chrome)
        scheduler.advance(GuideController.SETTLE_QUIET_MS)
    }

    @Test
    fun aWebPageStillLoadingIsSentOnlyOnceItStopsChanging() {
        val rig = Rig()
        rig.toLoadingPage(page("Search", "All"))
        assertEquals(1, rig.api.steps.size) // it may still be loading: nothing sent yet
        val loaded = page("Search", "All", "27°C Mostly cloudy")
        rig.screen.next = loaded
        rig.scheduler.advance(GuideController.WEB_SETTLED_MS) // it changed, so its quiet time starts again
        assertEquals(1, rig.api.steps.size)
        rig.scheduler.advance(GuideController.WEB_SETTLED_MS)
        assertEquals(2, rig.api.steps.size)
        val request = rig.api.steps.last()
        assertEquals(loaded.snapshot, request.screen)
        assertEquals(LastStep("step-1", StepResult.DONE), request.lastStep)
    }

    @Test
    fun aWebPageThatNeverSettlesIsSentAtTheLimitWithTheLatestRead() {
        val rig = Rig()
        rig.toLoadingPage(page("Loading 0"))
        val start = rig.scheduler.now
        var frame = 0
        while (rig.api.steps.size == 1 && rig.scheduler.now < start + 4 * GuideController.WEB_SETTLE_LIMIT_MS) {
            rig.screen.next = page("Loading ${++frame}") // a new part at every read
            rig.scheduler.advance(GuideController.WEB_SETTLE_POLL_MS)
        }
        assertEquals(2, rig.api.steps.size)
        assertEquals(start + GuideController.WEB_SETTLE_LIMIT_MS, rig.scheduler.now)
        assertEquals(page("Loading $frame").snapshot, rig.api.steps.last().screen)
    }

    @Test
    fun aNativeScreenAfterAStepIsSentAtOnce() {
        val rig = Rig()
        rig.toLoadingPage(screen(chrome, "Search", "All")) // no web view on it
        assertEquals(2, rig.api.steps.size)
        assertEquals(screen(chrome, "Search", "All").snapshot, rig.api.steps.last().screen)
    }

    /** The goal's first request is not after a step: the screen the person chose is sent as it is. */
    @Test
    fun theFirstRequestOnAWebPageIsSentAtOnce() {
        val rig = Rig()
        rig.screen.next = page("Search", "All")
        rig.toConfirmation(wav)
        rig.confirm()
        assertEquals(1, rig.api.steps.size)
        assertEquals(page("Search", "All").snapshot, rig.api.steps.single().screen)
    }

    @Test
    fun stopWhileAWebPageSettlesSendsAndReadsNothing() {
        val rig = Rig()
        rig.toLoadingPage(page("Search", "All"))
        rig.stop()
        val reads = rig.screen.reads
        rig.screen.next = page("Search", "All", "27°C Mostly cloudy")
        rig.scheduler.advance(4 * GuideController.WEB_SETTLE_LIMIT_MS)
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(1, rig.api.steps.size)
        assertEquals(reads, rig.screen.reads)
    }

    /** Ruling X1 holds during the wait: a protected window is never sent, even once the wait's limit has passed. */
    @Test
    fun aProtectedWindowWhileAWebPageSettlesIsHeldAndNeverSent() {
        val rig = Rig()
        rig.toLoadingPage(page("Search", "All"))
        rig.screen.next = Blocked(BlockKind.SYSTEM_UI)
        rig.scheduler.advance(2 * GuideController.WEB_SETTLE_LIMIT_MS)
        assertEquals(1, rig.api.steps.size)
        assertEquals("Close the notification panel to continue." to false, rig.overlay.instructions.last())
        val loaded = page("Search", "All", "27°C Mostly cloudy")
        rig.screen.next = loaded
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS + GuideController.WEB_SETTLED_MS)
        assertEquals(2, rig.api.steps.size)
        assertEquals(loaded.snapshot, rig.api.steps.last().screen)
    }

    /**
     * L11: the paused wait is capped. A step blocked for 120 s ends the session as Stop does: every
     * timer is cancelled, the overlay and the spotlight are cleared, and the subscription ends.
     * Nothing is said, shown or sent.
     */
    @Test
    fun aStepBlockedForTheLimitEndsTheSessionLikeStop() {
        val rig = Rig()
        rig.toStep(wav) { response(it) } // text-only: its caption is a lasting message
        val sent = rig.api.steps.size
        val plays = rig.player.plays.size
        rig.scheduler.advance(9_500)
        rig.settleOn(Blocked(BlockKind.UNKNOWN)) // blocked at 10 s; no caption replaces the step's
        rig.scheduler.advance(119_000) // the tick at 129 s
        assertEquals(Phase.WAITING, rig.controller.phase)
        val stops = rig.player.stops
        rig.scheduler.advance(1_000) // the tick at 130 s: blocked for 120 s
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(0, rig.scheduler.pendingCount) // re-reads and ticks included
        assertEquals(listOf(true, false), rig.active)
        assertEquals("clearInstruction", rig.overlay.log.last { it == "instruction" || it == "clearInstruction" })
        assertEquals("clearHighlight", rig.overlay.log.last { it == "clearHighlight" || it == "highlight" })
        assertEquals(BubbleState.IDLE, rig.overlay.bubbles.last())
        assertTrue(rig.player.stops > stops)
        assertEquals(plays, rig.player.plays.size)
        assertTrue(rig.overlay.voiceMessages.isEmpty())
        assertEquals(0, rig.overlay.count("connectionProblem"))
        rig.background.flush()
        assertEquals(sent, rig.api.steps.size)
        assertTrue(rig.api.cancels.isEmpty())
        val reads = rig.screen.reads
        rig.scheduler.advance(60_000)
        assertEquals(reads, rig.screen.reads)
    }

    /** Acceptance: the 45 s step wait does not advance while a protected window is open. */
    @Test
    fun theStepWaitIsPausedWhileTheScreenIsBlocked() {
        val rig = Rig()
        rig.toStep(wav) { response(it) } // text-only: WAITING from 0 s
        val sent = rig.api.steps.size
        rig.scheduler.advance(10_000)
        rig.settleOn(Blocked(BlockKind.SYSTEM_UI)) // blocked at 10.5 s
        rig.scheduler.advance(60_000)
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertEquals(sent, rig.api.steps.size)
        rig.settleOn(SCREEN_A) // readable at 71 s: 10.5 s of the wait had run, so it now ends at 105.5 s
        rig.scheduler.advance(105_000 - rig.scheduler.now)
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertEquals(sent, rig.api.steps.size)
        rig.scheduler.advance(1_000) // the next tick
        assertEquals(Phase.THINKING, rig.controller.phase)
        assertEquals(LastStep("step-1", StepResult.NOT_DONE), rig.api.steps.last().lastStep)
        assertEquals(sent + 1, rig.api.steps.size)
    }

    // ---- P0-2b: a fresh baseline when the step arrives, and a silent re-plan for a stale target ----

    /** Ruling X6: the re-plan sends no `last_step`, because the backend reads "skipped" as done. */
    @Test
    fun aTargetThatMovedWhilePlanningIsReplannedSilentlyOnce() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, instruction = "Tap Wi-Fi", audio = clipB64)) }
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, instruction = "Tap Network name")) }
        rig.confirm() // request 1 carries SCREEN_A
        rig.screen.next = SCREEN_B // Wi-Fi gone while thinking
        rig.background.flush()
        assertEquals(2, rig.api.steps.size)
        assertEquals("step-2", rig.api.steps[1].stepId)
        assertNull(rig.api.steps[1].lastStep)
        assertEquals(SCREEN_B.snapshot, rig.api.steps[1].screen)
        assertEquals("Tap Network name" to true, rig.overlay.instructions.last())
        assertTrue(rig.overlay.instructions.none { it.first == "Tap Wi-Fi" }) // the stale step was never shown
        assertTrue(rig.player.plays.isEmpty()) // nor spoken
        assertTrue(rig.overlay.highlights.size <= 1) // only the accepted step's spotlight
        assertEquals(1, rig.player.tones) // the re-plan is silent: no second thinking tone
    }

    /** A3 follow-up: giving up on a stale step says it cannot be seen here, in the session language. */
    @Test
    fun aSecondStaleTargetSaysItCannotSeeIt() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, instruction = "Tap Wi-Fi")) }
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, instruction = "Tap Network name")) }
        rig.confirm()
        rig.screen.next = SCREEN_B
        rig.background.runNext() // request 1's target is gone: re-planned with SCREEN_B
        rig.screen.next = SCREEN_A
        rig.background.runNext() // request 2's target is gone too
        assertEquals(2, rig.api.steps.size)
        assertEquals(Phase.NEED_USER, rig.controller.phase)
        assertEquals(0, rig.overlay.count("connectionProblem"))
        assertEquals(listOf(rig.labels.cannotSee), rig.overlay.voiceMessages)
        assertTrue(rig.overlay.instructions.isEmpty())
        assertTrue(rig.overlay.highlights.isEmpty())

        val hindi = Rig(Language.HI) // the same outcome, in the session language
        hindi.toConfirmation(wav)
        hindi.confirm()
        hindi.screen.next = SCREEN_B
        hindi.background.runNext()
        hindi.screen.next = SCREEN_A
        hindi.background.runNext()
        assertEquals(listOf(ConfirmationText.forLanguage(Language.HI).cannotSee), hindi.overlay.voiceMessages)
    }

    // ---- Action-aware steps (Task A3) -----------------------------------------------------------

    /** The list a scroll step names: the backend sends the list's bounds for a scroll step. */
    private val list = Bounds(0, 0, 1080, 2000)

    private fun scrollStep(stepId: String, bounds: Bounds = list, elementId: String? = "e1") = StepResponse(
        status = StepStatus.NEXT_STEP,
        stepId = stepId,
        elementId = elementId,
        bounds = bounds,
        instruction = "Scroll down",
        doneWhen = DoneWhen(DoneWhenKind.SCREEN_CHANGED),
        action = StepAction.SCROLL,
    )

    @Test
    fun scrollStepShowsScrollCue() {
        val rig = Rig()
        rig.toStep(wav) { scrollStep(it) }
        assertEquals("Scroll down" to true, rig.overlay.instructions.last())
        assertEquals(listOf(list), rig.overlay.highlights) // the list, not one row
        assertEquals(listOf(true), rig.overlay.scrollCues)
        assertEquals(Phase.WAITING, rig.controller.phase)
    }

    @Test
    fun scrollStepVerifiesOnScreenChange() {
        val rig = Rig()
        rig.toStep(wav) { scrollStep(it) }
        rig.settleOn(SCREEN_A) // nothing moved yet
        assertEquals(1, rig.api.steps.size)
        assertEquals(Phase.WAITING, rig.controller.phase)
        rig.settleOn(screen(SETTINGS, "Bluetooth", "Display")) // the list moved on
        assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep)
        // The scroll ring goes before the next step (a tap) gets its own, without the cue.
        assertEquals(listOf(true, false), rig.overlay.scrollCues)
        val log = rig.overlay.log
        val rings = log.indices.filter { log[it] == "highlight" }
        assertTrue((rings[0] + 1 until rings[1]).any { log[it] == "clearHighlight" }, log.toString())
    }

    /** A3 ruling: an unknown wire value for `action` decodes to null and the step is shown as a tap. */
    @Test
    fun unknownActionBehavesAsTap() {
        val rig = Rig()
        rig.toStep(wav) { stepId ->
            ContractJson.decodeFromString(
                StepResponse.serializer(),
                """{"status":"next_step","step_id":"$stepId","element_id":"e1","bounds":[10,20,110,120],""" +
                    """"instruction":"Tap Wi-Fi","done_when":{"kind":"screen_changed"},"action":"swipe"}""",
            )
        }
        assertEquals("Tap Wi-Fi" to true, rig.overlay.instructions.last())
        assertEquals(listOf(TARGET), rig.overlay.highlights)
        assertEquals(listOf(false), rig.overlay.scrollCues)
        rig.settleOn(SCREEN_B)
        assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep)
    }

    /**
     * A3 stale evidence: when the step arrives, nothing on the fresh read lies at its bounds. It is
     * never shown, spoken or highlighted; it is re-planned through the unshown-step path (a new
     * step id, no `last_step`, no confirmed goal), which the backend takes back.
     */
    @Test
    fun staleTargetIsNotHighlighted() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast {
            ApiResult.Ok(scrollStep(it.stepId, bounds = Bounds(0, 1500, 1080, 2400), elementId = null).copy(audioMp3B64 = clipB64, delivery = Delivery.SPOKEN))
        }
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, instruction = "Tap Wi-Fi")) }
        rig.confirm()
        rig.background.flush()
        assertEquals(2, rig.api.steps.size)
        val replan = rig.api.steps[1]
        assertEquals("step-2", replan.stepId)
        assertNull(replan.lastStep)
        assertNull(replan.confirmedGoal)
        assertTrue(rig.overlay.instructions.none { it.first == "Scroll down" }) // never shown
        assertTrue(rig.player.plays.isEmpty()) // nor spoken
        assertEquals(listOf(TARGET), rig.overlay.highlights) // only the accepted step's spotlight
        assertEquals("Tap Wi-Fi" to true, rig.overlay.instructions.last())
    }

    @Test
    fun textAlreadyOnScreenWhenTheStepArrivesCannotCompleteIt() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, doneWhen = DoneWhen(DoneWhenKind.TEXT_VISIBLE, "Network name"))) }
        rig.confirm()
        val withHint = screen(SETTINGS, "Wi-Fi", "Bluetooth", "Network name") // Wi-Fi unmoved
        rig.screen.next = withHint
        rig.background.flush()
        rig.settleOn(withHint)
        assertEquals(1, rig.api.steps.size)
        assertEquals(Phase.WAITING, rig.controller.phase)
    }

    /**
     * Carry 1 (Task 3 review): a panel that opened while the request was in flight is seen when the
     * step arrives. The step starts blocked: its caption, no spotlight, and a paused wait.
     */
    @Test
    fun aStepArrivingUnderAProtectedWindowStartsBlocked() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.USER_INPUT, "Type the name")) }
        rig.confirm()
        rig.screen.next = Blocked(BlockKind.SYSTEM_UI) // the shade opened while thinking
        rig.background.flush()
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertTrue(rig.overlay.highlights.isEmpty())
        assertEquals("Close the notification panel to continue." to false, rig.overlay.instructions.last())
        rig.scheduler.advance(VerificationPolicy.WAIT_LIMIT_MS + 10_000) // the wait does not run
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertEquals(1, rig.api.steps.size)
        rig.screen.next = SCREEN_A
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS) // the panel is closed
        assertEquals("Type the name" to true, rig.overlay.instructions.last())
        // The first readable screen is the baseline: the ring goes where the target is on it.
        assertEquals(listOf(SCREEN_A.snapshot.elements[0].bounds), rig.overlay.highlights)
        rig.scheduler.advance(VerificationPolicy.WAIT_LIMIT_MS - GuideController.TICK_MS) // the wait starts now
        assertEquals(1, rig.api.steps.size)
        rig.scheduler.advance(GuideController.TICK_MS)
        assertEquals(LastStep("step-1", StepResult.NOT_DONE), rig.api.steps.last().lastStep)
    }

    /**
     * Fix round 1: an empty read when the step arrives (a loading frame) is no baseline. The first
     * non-empty read becomes it, with no verdict; only a later change completes the step.
     */
    @Test
    fun anEmptyReadWhenTheStepArrivesIsNotItsBaseline() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.USER_INPUT, "Type the name")) }
        rig.confirm()
        rig.screen.next = screen(SETTINGS) // a loading frame
        rig.background.flush()
        assertEquals(Phase.WAITING, rig.controller.phase)
        rig.settleOn(SCREEN_B) // the first non-empty read: the baseline, not a screen change
        assertEquals(1, rig.api.steps.size)
        assertEquals(Phase.WAITING, rig.controller.phase)
        rig.settleOn(SCREEN_A)
        assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep)
    }

    /** Carry 1, for a step with a target: it cannot be checked, so it is re-planned, and that request is held. */
    @Test
    fun aTargetUnderAProtectedWindowWhenTheStepArrivesIsNeverShown() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, instruction = "Tap Wi-Fi")) }
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, instruction = "Tap Wi-Fi to open it")) }
        rig.confirm()
        rig.screen.next = Blocked(BlockKind.KEYGUARD) // locked while thinking
        rig.background.flush()
        assertEquals(Phase.THINKING, rig.controller.phase)
        assertEquals(1, rig.api.steps.size) // the re-plan is held: a locked screen is never sent
        assertTrue(rig.overlay.highlights.isEmpty())
        assertTrue(rig.overlay.instructions.none { it.first == "Tap Wi-Fi" })
        assertEquals("Unlock the phone to continue." to false, rig.overlay.instructions.last())
        rig.screen.next = SCREEN_A
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
        rig.background.flush()
        assertEquals(2, rig.api.steps.size)
        assertNull(rig.api.steps[1].lastStep)
        assertEquals("Tap Wi-Fi to open it" to true, rig.overlay.instructions.last())
        assertEquals(listOf(TARGET), rig.overlay.highlights)
    }

    /**
     * Carry 3 (Task 4 review): a label holding a code is dropped from every read by the code filter, so
     * a `text_visible` or `element_gone` value holding one can never be checked. Such a step falls back
     * to `screen_changed`, the condition of a step without `done_when`. Dummy code from otp-cases.json.
     */
    @Test
    fun aDoneWhenValueHoldingACodeFallsBackToScreenChanged() {
        for (kind in listOf(DoneWhenKind.ELEMENT_GONE, DoneWhenKind.TEXT_VISIBLE)) {
            val rig = Rig()
            rig.toStep(wav) { response(it, doneWhen = DoneWhen(kind, "Your code is 482913")) }
            rig.settleOn(SCREEN_A) // unchanged: never a false DONE
            assertEquals(1, rig.api.steps.size, "$kind")
            assertEquals(Phase.WAITING, rig.controller.phase, "$kind")
            rig.settleOn(SCREEN_B)
            assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep, "$kind")
        }
    }

    // ---- Final review F1: a user_input step's baseline and ring come only from its own app --------

    /** A user_input step as the backend sends it: no element id, the focused password field's bounds. */
    private fun passwordStep(stepId: String, audio: String? = null): StepResponse =
        response(stepId, StepStatus.USER_INPUT, "Type the password", audio = audio).copy(elementId = null)

    /** The user switched to another app while the step was planned: no ring there, and a change there is no DONE. */
    @Test
    fun aUserInputStepArrivingOverAnotherAppIsNotCompletedThere() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(passwordStep(it.stepId)) }
        rig.confirm() // the request carries SCREEN_A
        rig.screen.next = screen("com.google.android.apps.messaging", "Home router")
        rig.background.flush()
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertTrue(rig.overlay.highlights.isEmpty())
        rig.settleOn(screen("com.google.android.apps.messaging", "Mum")) // a scroll in that app
        assertEquals(1, rig.api.steps.size)
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertTrue(rig.overlay.highlights.isEmpty())
    }

    /**
     * A deny-listed app reads as an empty read under its package. A step waiting for its baseline
     * ends there at once: the ring and the step's caption go, and the backend refuses that app.
     */
    @Test
    fun anEmptyReadOfAnotherAppEndsAStepWaitingForItsBaseline() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(passwordStep(it.stepId, audio = clipB64)) }
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.REFUSED, "Refused here", bounds = null)) }
        rig.confirm()
        rig.screen.next = screen(SETTINGS) // a loading frame of the step's app
        rig.background.flush()
        assertEquals(Phase.SPEAKING, rig.controller.phase)
        assertEquals(listOf(TARGET), rig.overlay.highlights)
        val mark = rig.overlay.log.size

        val bank = screen("com.example.bank")
        rig.settleOn(bank)
        val after = rig.overlay.log.drop(mark)
        assertTrue("clearHighlight" in after)
        assertTrue("clearInstruction" in after)
        assertTrue(after.indexOf("clearInstruction") < after.indexOf("instruction"))
        assertEquals(2, rig.api.steps.size)
        assertEquals(LastStep("step-1", StepResult.NOT_DONE), rig.api.steps[1].lastStep)
        assertEquals(bank.snapshot, rig.api.steps[1].screen)
        assertEquals("Refused here" to true, rig.overlay.instructions.last())
        assertEquals(Phase.DONE, rig.controller.phase)
    }

    // ---- Final review F4: a request held on NativeGuide's own screen asks the user to open the app ----

    /** App review I-1: the goal spoken on NativeGuide's home screen is held there, now with a caption. */
    @Test
    fun aSendHeldOnNativeGuidesOwnScreenAsksTheUserToOpenTheApp() {
        assertEquals("Open the app you need help with.", ConfirmationText.forLanguage(Language.EN).openTheApp)
        for (language in listOf(Language.EN, Language.HI)) {
            val rig = Rig(language)
            rig.toConfirmation(wav)
            rig.screen.next = Blocked(BlockKind.OWN_APP)
            rig.confirm()
            assertTrue(rig.api.steps.isEmpty(), "$language")
            assertEquals(rig.labels.openTheApp to false, rig.overlay.instructions.lastOrNull(), "$language")
            rig.scheduler.advance(3 * GuideController.BLOCKED_RECHECK_MS)
            assertEquals(1, rig.overlay.instructions.size, "$language: shown once, not at every recheck")
        }
    }

    /** A transient window, a keyboard, or one of NativeGuide's own overlays is not "NativeGuide in front". */
    @Test
    fun aSendHeldOnAnUnknownKeyboardOrOverlayWindowStillShowsNoCaption() {
        for (kind in listOf(BlockKind.UNKNOWN, BlockKind.INPUT_METHOD, BlockKind.ACCESSIBILITY_OVERLAY)) {
            val rig = Rig()
            rig.toConfirmation(wav)
            rig.screen.next = Blocked(kind)
            rig.confirm()
            rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
            assertTrue(rig.api.steps.isEmpty(), "$kind")
            assertTrue(rig.overlay.instructions.isEmpty(), "$kind")
        }
    }

    /** Mid-step, NativeGuide's own screen only pauses the step, with no caption, as before. */
    @Test
    fun aMidStepBlockOnNativeGuidesOwnScreenShowsNoCaption() {
        val rig = Rig()
        rig.toStep(wav) { response(it) } // text-only: WAITING
        val shown = rig.overlay.instructions.size
        rig.settleOn(Blocked(BlockKind.OWN_APP))
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertEquals(shown, rig.overlay.instructions.size)
    }

    @Test
    fun theOpenTheAppCaptionClearsWhenTheHoldEnds() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, instruction = "Tap Wi-Fi")) }
        rig.screen.next = Blocked(BlockKind.OWN_APP)
        rig.confirm()
        assertEquals(rig.labels.openTheApp to false, rig.overlay.instructions.lastOrNull())
        val mark = rig.overlay.log.size
        rig.screen.next = SCREEN_A // the user opened Settings
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
        assertEquals("clearInstruction", rig.overlay.log.drop(mark).firstOrNull { it == "instruction" || it == "clearInstruction" })
        rig.background.flush()
        assertEquals(SCREEN_A.snapshot, rig.api.steps.single().screen)
        assertEquals("Tap Wi-Fi" to true, rig.overlay.instructions.last())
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
    fun noServerMessageWhenNothingConfigured() {
        // T2: no usable server URL at all ends the turn without a request, in plain words, with no address.
        val rig = Rig()
        rig.configured = false
        rig.record(wav)
        rig.background.flush()
        assertTrue(rig.api.createdFor.isEmpty())
        assertTrue(rig.api.transcribes.isEmpty())
        assertEquals("This app has no server set up yet.", rig.labels.noServer)
        assertEquals(listOf(rig.labels.noServer), rig.overlay.voiceMessages)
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
        assertEquals(1, ended.scheduler.pendingCount) // the read time before the final caption goes
        ended.scheduler.advance(GuideController.FINAL_READ_MS)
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

    // ---- ANS and the owner's rule: a finished task goes back to rest ------------------------

    private fun FakeOverlay.lastCaptionCall() = log.last { it == "instruction" || it == "clearInstruction" }

    private fun FakeOverlay.lastRingCall() = log.last { it == "highlight" || it == "clearHighlight" }

    /** ANS: a task_done naming its answer's element rings it, and the ring stays while the person reads. */
    @Test
    fun theAnswerIsHighlightedUntilItsReadTimeEnds() {
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.") } // text-only: read from now
        assertEquals(Phase.DONE, rig.controller.phase)
        assertEquals(SCREEN_A.snapshot.elements.first().bounds, rig.overlay.highlights.single()) // m-3: the element's own bounds
        assertEquals("highlight", rig.overlay.lastRingCall())
        assertEquals("instruction", rig.overlay.lastCaptionCall())
        assertEquals(BubbleState.IDLE, rig.overlay.bubbles.last()) // at rest at once
        assertEquals(listOf(true), rig.active) // the screen is watched only to see it move on

        rig.scheduler.advance(GuideController.ANSWER_READ_MS - 1)
        assertEquals("highlight", rig.overlay.lastRingCall())
        rig.scheduler.advance(1)
        assertEquals("clearHighlight", rig.overlay.lastRingCall())
        assertEquals("clearInstruction", rig.overlay.lastCaptionCall())
        assertEquals(listOf(true, false), rig.active)
        assertEquals(0, rig.scheduler.pendingCount)
    }

    /** A spoken final is read from the end of its clip; a task_done without an answer gets the short read time. */
    @Test
    fun theReadTimeStartsWhenTheFinalLineHasBeenSaid() {
        val spoken = Rig()
        spoken.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.", audio = clipB64) }
        spoken.scheduler.advance(4_000) // the clip still plays: its watchdog is at 5 s
        assertEquals("highlight", spoken.overlay.lastRingCall())
        spoken.player.onEnded.single().invoke()
        spoken.scheduler.advance(GuideController.ANSWER_READ_MS - 1)
        assertEquals("highlight", spoken.overlay.lastRingCall())
        spoken.scheduler.advance(1)
        assertEquals("clearHighlight", spoken.overlay.lastRingCall())

        for (status in listOf(StepStatus.TASK_DONE, StepStatus.REFUSED)) {
            val plain = Rig()
            plain.toStep(wav) { response(it, status, "All done.", bounds = null, audio = clipB64) }
            assertTrue(plain.overlay.highlights.isEmpty(), "$status")
            plain.player.onEnded.single().invoke()
            plain.scheduler.advance(GuideController.FINAL_READ_MS - 1)
            assertEquals("instruction", plain.overlay.lastCaptionCall(), "$status")
            plain.scheduler.advance(1)
            assertEquals("clearInstruction", plain.overlay.lastCaptionCall(), "$status")
            assertEquals(listOf(true, false), plain.active, "$status")
        }
    }

    /** It goes at once when the screen moves on to another screen or app; a change in place keeps it. */
    @Test
    fun theFinalGoesAtOnceWhenTheScreenMovesOn() {
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.") }
        rig.controller.onScreenEvent(OWN) // NativeGuide's own window changing is not the screen moving on
        rig.settleOn(SCREEN_A) // the same screen
        assertEquals("highlight", rig.overlay.lastRingCall())
        rig.settleOn(SCREEN_B)
        assertEquals("clearHighlight", rig.overlay.lastRingCall())
        assertEquals("clearInstruction", rig.overlay.lastCaptionCall())
        assertEquals(listOf(true, false), rig.active)
        assertEquals(1, rig.api.steps.size) // nothing is sent

        val otherApp = Rig() // a task_done without an answer: its caption alone
        otherApp.toStep(wav) { response(it, StepStatus.TASK_DONE, "All done.", bounds = null) }
        otherApp.settleOn(SCREEN_A)
        assertEquals("instruction", otherApp.overlay.lastCaptionCall())
        otherApp.settleOn(screen("com.android.chrome", "Search"))
        assertEquals("clearInstruction", otherApp.overlay.lastCaptionCall())

        val panel = Rig() // a protected window: the ring must never point into it
        panel.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.") }
        panel.settleOn(Blocked(BlockKind.SYSTEM_UI))
        assertEquals("clearHighlight", panel.overlay.lastRingCall())
    }

    /** [read] scrolled: every label still there, each 400 px lower. */
    private fun scrolledDown(read: ScreenRead) = read.copy(
        snapshot = read.snapshot.copy(
            elements = read.snapshot.elements.map {
                it.copy(bounds = Bounds(it.bounds.left, it.bounds.top + 400, it.bounds.right, it.bounds.bottom + 400))
            },
        ),
    )

    /**
     * Feature I: the answer's ring follows its element on the same page (a scroll, an ad sliding in):
     * its words did not change, so the ring goes where the element is now. Once the element is gone
     * the ring goes, as it would point elsewhere; m-1: the caption that quotes the answer stays, now
     * on the short read time.
     */
    @Test
    fun theAnswersRingFollowsItsElementAndGoesWhenItIsGone() {
        val gone = screen(SETTINGS, "Bluetooth", "Mobile data") // the same page without the answer
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.") } // text-only: 15 s from now
        rig.scheduler.advance(2_000)
        rig.settleOn(scrolledDown(SCREEN_A))
        assertEquals("highlight", rig.overlay.lastRingCall())
        assertEquals(Bounds(0, 400, 100, 490), rig.overlay.highlights.last())
        assertEquals("instruction", rig.overlay.lastCaptionCall())

        rig.settleOn(gone)
        assertEquals("clearHighlight", rig.overlay.lastRingCall())
        assertEquals("instruction", rig.overlay.lastCaptionCall())
        rig.scheduler.advance(GuideController.FINAL_READ_MS - 1)
        assertEquals("instruction", rig.overlay.lastCaptionCall())
        rig.scheduler.advance(1)
        assertEquals("clearInstruction", rig.overlay.lastCaptionCall())
        assertEquals(listOf(true, false), rig.active)
        assertEquals(1, rig.api.steps.size)
        assertEquals(0, rig.scheduler.pendingCount)

        val spoken = Rig() // gone while the line is still said: the short read time starts at its end
        spoken.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.", audio = clipB64) }
        spoken.settleOn(scrolledDown(SCREEN_A))
        assertEquals("highlight", spoken.overlay.lastRingCall())
        spoken.settleOn(gone)
        assertEquals("clearHighlight", spoken.overlay.lastRingCall())
        spoken.player.onEnded.single().invoke()
        spoken.scheduler.advance(GuideController.FINAL_READ_MS - 1)
        assertEquals("instruction", spoken.overlay.lastCaptionCall())
        spoken.scheduler.advance(1)
        assertEquals("clearInstruction", spoken.overlay.lastCaptionCall())
    }

    /** I-1: another app, or a protected window, is told apart before any read: nothing of it is read. */
    @Test
    fun anotherAppClearsTheFinalWithoutReadingIt() {
        for (shown in listOf<ScreenObservation>(screen("com.whatsapp", "Chats"), Blocked(BlockKind.SYSTEM_UI))) {
            val rig = Rig()
            rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.") }
            val reads = rig.screen.reads
            rig.settleOn(shown)
            assertEquals("clearHighlight", rig.overlay.lastRingCall(), "$shown")
            assertEquals("clearInstruction", rig.overlay.lastCaptionCall(), "$shown")
            assertEquals(reads, rig.screen.reads, "$shown: probed, never read")
            assertEquals(1, rig.screen.probes, "$shown")
            assertEquals(listOf(true, false), rig.active, "$shown")
        }
        val sameApp = Rig() // the same app still needs the read: an in-page change, or the answer's element
        sameApp.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.") }
        val reads = sameApp.screen.reads
        sameApp.settleOn(SCREEN_A)
        assertEquals(reads + 1, sameApp.screen.reads)
        assertEquals("highlight", sameApp.overlay.lastRingCall())
    }

    /** I-1: with no read when the final arrived, the sent screen's app is the reference; with neither, nothing is watched. */
    @Test
    fun aFinalWithoutItsOwnReadStillGoesOnAnotherApp() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.TASK_DONE, "All done.", bounds = null)) }
        rig.confirm()
        rig.screen.next = Blocked(BlockKind.SYSTEM_UI) // the shade is open when the final arrives
        rig.background.flush()
        assertEquals(Phase.DONE, rig.controller.phase)
        rig.settleOn(SCREEN_B) // the sent screen's app: kept, there is nothing to compare
        assertEquals("instruction", rig.overlay.lastCaptionCall())
        val reads = rig.screen.reads
        rig.settleOn(screen("com.whatsapp", "Chats"))
        assertEquals("clearInstruction", rig.overlay.lastCaptionCall())
        assertEquals(reads, rig.screen.reads)
        assertEquals(listOf(true, false), rig.active)

        val unknown = Rig()
        unknown.screen.next = screen("", "Wi-Fi") // no app name at all
        unknown.toConfirmation(wav)
        unknown.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.TASK_DONE, "All done.", bounds = null)) }
        unknown.confirm()
        unknown.screen.next = Blocked(BlockKind.SYSTEM_UI)
        unknown.background.flush()
        assertEquals(Phase.DONE, unknown.controller.phase)
        assertEquals(listOf(true, false), unknown.active) // events stop at once
        unknown.settleOn(screen("com.whatsapp", "Chats"))
        assertEquals(0, unknown.screen.probes)
        assertEquals("instruction", unknown.overlay.lastCaptionCall())
        unknown.scheduler.advance(GuideController.FINAL_READ_MS)
        assertEquals("clearInstruction", unknown.overlay.lastCaptionCall())
        assertEquals(listOf(true, false), unknown.active)
    }

    /** m-2: while events keep coming, the final's watch still looks at least once a second. */
    @Test
    fun theFinalWatchLooksAtLeastOnceASecondWhileEventsKeepComing() {
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.") }
        rig.screen.next = scrolledDown(SCREEN_A)
        val reads = rig.screen.reads
        val start = rig.scheduler.now
        repeat(4) { // an event every 300 ms: the 500 ms quiet never comes
            rig.controller.onScreenEvent(SETTINGS)
            rig.scheduler.advance(300)
        }
        assertEquals(reads + 1, rig.screen.reads)
        assertEquals(start + GuideController.FINAL_WATCH_MAX_WAIT_MS, rig.screen.readTimes.last())
        // The look acted on the scroll: the answer's ring followed its element (Feature I).
        assertEquals("highlight", rig.overlay.lastRingCall())
        assertEquals(Bounds(0, 400, 100, 490), rig.overlay.highlights.last())
    }

    /** m-6: the service stopping (or its feedback interrupted) during the read time ends the watch and its timers. */
    @Test
    fun theServiceStoppingDuringTheReadTimeEndsTheWatch() {
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.") }
        rig.controller.onServiceStopping()
        assertEquals(listOf(true, false), rig.active)
        assertEquals(0, rig.scheduler.pendingCount)
        val reads = rig.screen.reads
        rig.settleOn(SCREEN_B)
        rig.scheduler.advance(GuideController.ANSWER_READ_MS)
        assertEquals(0, rig.screen.probes)
        assertEquals(reads, rig.screen.reads)
        assertEquals(listOf(true, false), rig.active)
    }

    /** m-6: a tap while the final line plays, then that clip's late end: nothing of the old final comes back. */
    @Test
    fun aLateEndOfTheOldFinalLineAfterATapChangesNothing() {
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.", audio = clipB64) }
        val oldEnd = rig.player.onEnded.single()
        rig.tap()
        assertEquals(Phase.LISTENING, rig.controller.phase)
        val drawn = rig.overlay.log.size
        oldEnd()
        assertEquals(0, rig.scheduler.pendingCount) // no read time starts
        rig.scheduler.advance(GuideController.ANSWER_READ_MS)
        assertEquals(drawn, rig.overlay.log.size) // nothing drawn or cleared later
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertEquals(listOf(true, false), rig.active)
    }

    /** A tap on the bubble clears it and starts a new request as before, with nothing of the old one. */
    @Test
    fun aBubbleTapClearsTheFinalAndStartsANewRequest() {
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.") }
        rig.tap()
        assertEquals("clearHighlight", rig.overlay.lastRingCall())
        assertEquals("clearInstruction", rig.overlay.lastCaptionCall())
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertEquals(2, rig.recorder.starts)
        assertEquals(listOf(true, false), rig.active)
        assertNull(rig.controller.heldGoal.goal)
        rig.scheduler.advance(GuideController.ANSWER_READ_MS) // no old timer clears anything later
        assertEquals(1, rig.overlay.count("clearHighlight"))

        rig.tap()
        rig.recorder.deliver(wav)
        rig.background.flush()
        rig.confirm()
        rig.background.flush()
        assertEquals(2, rig.api.createdFor.size) // a new session
        assertEquals("s2", rig.api.steps.last().sessionId)
        assertEquals(listOf(true, false, true), rig.active)
        assertNull(rig.api.steps.last().lastStep)
    }

    /** Stop clears it at once too. */
    @Test
    fun stopClearsTheFinalAtOnce() {
        val rig = Rig()
        rig.toStep(wav) { response(it, StepStatus.TASK_DONE, "It is 24 degrees.", audio = clipB64) }
        rig.stop()
        assertEquals("clearHighlight", rig.overlay.lastRingCall())
        assertEquals("clearInstruction", rig.overlay.lastCaptionCall())
        assertEquals(listOf(true, false), rig.active)
        assertEquals(0, rig.scheduler.pendingCount)
        assertEquals(Phase.IDLE, rig.controller.phase)
    }

    /** After a final end nothing more is sent, recorded or re-planned until the person taps the bubble. */
    @Test
    fun nothingHappensAfterTheEndUntilTheNextTap() {
        for (status in listOf(StepStatus.TASK_DONE, StepStatus.REFUSED)) {
            val rig = Rig()
            rig.toStep(wav) { response(it, status, "All done.", audio = clipB64) }
            val steps = rig.api.steps.size
            rig.player.onEnded.single().invoke()
            rig.settleOn(SCREEN_A)
            rig.settleOn(SCREEN_B)
            rig.scheduler.advance(120_000)
            rig.controller.onScreenEvent(SETTINGS)
            rig.scheduler.advance(120_000)
            rig.background.flush()
            assertEquals(steps, rig.api.steps.size, "$status")
            assertEquals(1, rig.api.transcribes.size, "$status")
            assertEquals(1, rig.recorder.starts, "$status")
            assertEquals(1, rig.player.plays.size, "$status")
            assertEquals(Phase.DONE, rig.controller.phase, "$status")
            assertEquals(BubbleState.IDLE, rig.overlay.bubbles.last(), "$status")
            assertEquals(0, rig.scheduler.pendingCount, "$status")
        }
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

    // ---- A5: speak-back, replay, ack and wait audio -------------------------------------------

    private val heardClip = byteArrayOf(1, 1, 1)
    private val ackClip = byteArrayOf(2, 2, 2)
    private val waitClip = byteArrayOf(3, 3, 3)

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun FakePlayer.played(): List<List<Byte>> = plays.map { it.toList() }

    /** The next transcription is heard with the v0.3 speech: spoken back, "I'm on it" and "One moment". */
    private fun Rig.hearsWithAudio(ack: Boolean = true) {
        api.transcribeResults.addLast {
            ApiResult.Ok(
                TranscribeResponse(
                    TranscribeStatus.HEARD,
                    it.transcriptionId,
                    api.transcript,
                    confirmationAudioMp3B64 = b64(heardClip),
                    ackText = "On it.",
                    ackAudioMp3B64 = if (ack) b64(ackClip) else null,
                    waitAudioMp3B64 = b64(waitClip),
                ),
            )
        }
    }

    /** From a spoken step that has finished speaking, the screen changes and the next request goes out unanswered. */
    private fun Rig.slowNextStep() {
        screen.next = SCREEN_B
        controller.onScreenEvent(SETTINGS)
        scheduler.advance(GuideController.SETTLE_QUIET_MS)
    }

    @Test
    fun confirmationAudioPlaysWhenCardOpens() {
        val rig = Rig()
        rig.hearsWithAudio()
        rig.toConfirmation(wav)
        assertEquals(1, rig.overlay.confirmations.size)
        assertEquals(listOf(heardClip.toList()), rig.player.played())
        assertNotNull(rig.card().onReplay)
        // Its end is not a step's: the card stays, and nothing is read or sent.
        rig.player.onEnded.single().invoke()
        assertEquals(GateState.AWAITING_CONFIRMATION, rig.controller.gate.state)
        assertEquals(Phase.THINKING, rig.controller.phase)
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(0, rig.screen.reads)

        val silent = Rig() // a v0.2 backend: nothing to play, so no replay button
        silent.toConfirmation(wav)
        assertTrue(silent.player.plays.isEmpty())
        assertNull(silent.card().onReplay)
    }

    @Test
    fun replayRepeatsConfirmation() {
        val rig = Rig()
        rig.hearsWithAudio()
        rig.toConfirmation(wav)
        val replay = checkNotNull(rig.card().onReplay)
        val firstEnded = rig.player.onEnded.single()
        replay()
        assertEquals(listOf(heardClip.toList(), heardClip.toList()), rig.player.played())
        firstEnded() // the replaced clip's late end changes nothing
        assertEquals(GateState.AWAITING_CONFIRMATION, rig.controller.gate.state)
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(0, rig.screen.reads)
    }

    @Test
    fun captionReplayRepeatsTheCurrentStepOnly() {
        val rig = Rig()
        rig.toStep(wav) { response(it, audio = clipB64) }
        val replay = checkNotNull(rig.overlay.instructionReplays.last())
        rig.player.onEnded.last().invoke()
        assertEquals(Phase.WAITING, rig.controller.phase)
        replay()
        assertEquals(listOf(clip.toList(), clip.toList()), rig.player.played())
        assertEquals(Phase.WAITING, rig.controller.phase)
        // The step ends while its replay plays: the replay stops, and the old button does nothing.
        val stops = rig.player.stops
        rig.settleOn(SCREEN_B) // the next step is text only
        assertEquals(stops + 1, rig.player.stops)
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertNull(rig.overlay.instructionReplays.last())
        replay()
        assertEquals(2, rig.player.plays.size)
    }

    @Test
    fun stepAudioPreemptsAck() {
        val rig = Rig()
        rig.hearsWithAudio()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, audio = clipB64)) }
        rig.confirm()
        assertEquals(ackClip.toList(), rig.player.played().last())
        assertEquals(1, rig.api.steps.size) // the ack plays while the step is planned
        val ackEnded = rig.player.onEnded.last()
        rig.background.flush()
        assertEquals(clip.toList(), rig.player.played().last())
        assertEquals(Phase.SPEAKING, rig.controller.phase)
        ackEnded() // the pre-empted ack's late end changes nothing
        assertEquals(Phase.SPEAKING, rig.controller.phase)
        rig.player.onEnded.last().invoke()
        assertEquals(Phase.WAITING, rig.controller.phase)

        // A text-only step pre-empts it too: the ack stops when the step is shown.
        val textOnly = Rig()
        textOnly.hearsWithAudio()
        textOnly.toConfirmation(wav)
        textOnly.api.stepResults.addLast { ApiResult.Ok(response(it.stepId)) }
        textOnly.confirm()
        val stops = textOnly.player.stops
        val textOnlyAckEnded = textOnly.player.onEnded.last()
        textOnly.background.flush()
        assertEquals(Phase.WAITING, textOnly.controller.phase)
        assertEquals(stops + 1, textOnly.player.stops)
        textOnlyAckEnded()
        assertEquals(Phase.WAITING, textOnly.controller.phase)
        assertEquals(listOf(heardClip.toList(), ackClip.toList()), textOnly.player.played())
    }

    @Test
    fun waitAudioAfterTwoSecondsOnce() {
        val rig = Rig()
        rig.hearsWithAudio()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, audio = clipB64)) }
        rig.confirm()
        rig.scheduler.advance(3_000) // the ack covers the first step: no "One moment"
        assertEquals(listOf(heardClip.toList(), ackClip.toList()), rig.player.played())
        rig.background.flush()
        rig.player.onEnded.last().invoke()
        assertEquals(Phase.WAITING, rig.controller.phase)

        rig.slowNextStep()
        assertEquals(Phase.THINKING, rig.controller.phase)
        assertEquals(2, rig.api.steps.size)
        val before = rig.player.plays.size
        rig.scheduler.advance(1_999)
        assertEquals(before, rig.player.plays.size)
        rig.scheduler.advance(1)
        assertEquals(before + 1, rig.player.plays.size)
        assertEquals(waitClip.toList(), rig.player.played().last())
        rig.scheduler.advance(20_000) // once: never repeated while the same wait goes on
        assertEquals(before + 1, rig.player.plays.size)
        rig.background.flush() // a text-only step
        assertEquals(Phase.WAITING, rig.controller.phase)

        rig.settleOn(SCREEN_A) // a fast step, answered at once: no "One moment"
        rig.scheduler.advance(5_000)
        assertEquals(before + 1, rig.player.plays.size)

        // Without an ack, "One moment" covers the first step too.
        val noAck = Rig()
        noAck.hearsWithAudio(ack = false)
        noAck.toConfirmation(wav)
        noAck.confirm()
        noAck.scheduler.advance(1_999)
        assertEquals(listOf(heardClip.toList()), noAck.player.played())
        noAck.scheduler.advance(1)
        assertEquals(listOf(heardClip.toList(), waitClip.toList()), noAck.player.played())
    }

    @Test
    fun audioDroppedWhenCardCloses() {
        // "Yes": the spoken-back clip stops as the card closes, and its replay does nothing.
        val confirmed = Rig()
        confirmed.hearsWithAudio()
        confirmed.toConfirmation(wav)
        val replay = checkNotNull(confirmed.card().onReplay)
        val stops = confirmed.player.stops
        confirmed.confirm()
        assertEquals(stops + 1, confirmed.player.stops)
        replay()
        assertEquals(listOf(heardClip.toList(), ackClip.toList()), confirmed.player.played())

        // "No", and the confirmation timeout.
        val rejected = Rig()
        rejected.hearsWithAudio()
        rejected.toConfirmation(wav)
        val rejectedReplay = checkNotNull(rejected.card().onReplay)
        rejected.card().onReject()
        rejectedReplay()
        assertEquals(1, rejected.player.plays.size)

        val timedOut = Rig()
        timedOut.hearsWithAudio()
        timedOut.toConfirmation(wav)
        val timedOutReplay = checkNotNull(timedOut.card().onReplay)
        timedOut.scheduler.advance(GuideController.CONFIRM_TIMEOUT_MS)
        timedOutReplay()
        assertEquals(1, timedOut.player.plays.size)

        // The session's speech goes with the session: "One moment" is held for its later waits, and
        // Stop drops it from memory.
        val ended = Rig()
        ended.hearsWithAudio()
        ended.toStep(wav) { response(it, audio = clipB64) }
        assertTrue(ended.controller.holdsSpeech)
        ended.stop()
        assertFalse(ended.controller.holdsSpeech)
        // This part pins only that a new session heard without speech plays no cue.
        ended.toStep(wav) { response(it, audio = clipB64) } // heard without speech
        ended.player.onEnded.last().invoke()
        val plays = ended.player.plays.size
        ended.slowNextStep()
        ended.scheduler.advance(5_000)
        assertEquals(plays, ended.player.plays.size)
    }

    /** Review minor 3: a step that arrives while "One moment" plays stops it before its own speech starts. */
    @Test
    fun aStepArrivingDuringTheWaitCueStopsItFirst() {
        val rig = Rig()
        rig.hearsWithAudio(ack = false)
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, audio = clipB64)) }
        rig.confirm()
        rig.scheduler.advance(GuideController.WAIT_CUE_MS)
        assertEquals(waitClip.toList(), rig.player.played().last()) // still playing: it has not ended
        val waitEnded = rig.player.onEnded.last()
        val mark = rig.player.calls.size
        rig.background.flush() // the step arrives, with speech
        val calls = rig.player.calls.drop(mark)
        assertEquals("play", calls.last())
        assertEquals(1, calls.count { it == "play" })
        assertTrue("stop" in calls.dropLast(1), "the wait cue is stopped before the step's speech starts: $calls")
        assertEquals(clip.toList(), rig.player.played().last())
        assertEquals(Phase.SPEAKING, rig.controller.phase)
        waitEnded() // the stopped cue's late end changes nothing
        assertEquals(Phase.SPEAKING, rig.controller.phase)

        // A text-only step stops it too, though nothing plays after it.
        val textOnly = Rig()
        textOnly.hearsWithAudio(ack = false)
        textOnly.toConfirmation(wav)
        textOnly.api.stepResults.addLast { ApiResult.Ok(response(it.stepId)) }
        textOnly.confirm()
        textOnly.scheduler.advance(GuideController.WAIT_CUE_MS)
        assertEquals(waitClip.toList(), textOnly.player.played().last())
        val textMark = textOnly.player.calls.size
        textOnly.background.flush()
        assertEquals(listOf("stop"), textOnly.player.calls.drop(textMark))
        assertEquals(Phase.WAITING, textOnly.controller.phase)
    }

    /** Review minor 4: both replay buttons are labelled for a screen reader in the session language. */
    @Test
    fun replayButtonsAreLabelledInTheSessionLanguage() {
        val kannada = ConfirmationText.forLanguage(Language.KN).replay
        val card = Rig(Language.KN)
        card.hearsWithAudio()
        card.toConfirmation(wav)
        assertNotNull(card.card().onReplay)
        assertEquals(kannada, card.card().labels.replay)

        val step = Rig(Language.KN)
        step.toStep(wav) { response(it, audio = clipB64) }
        assertNotNull(step.overlay.instructionReplays.last())
        assertEquals(kannada, step.overlay.instructionReplayLabels.last())
    }

    // ---- A6 follow-up: key, credit and rate errors are said plainly, never as a connection problem ----

    @Test
    fun keyRequiredShowsAddKeyMessage() {
        val rig = Rig()
        rig.api.transcribeResults.addLast { ApiResult.Failed(401, ApiError.KEY_REQUIRED) }
        rig.toConfirmation(wav)
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(listOf(ApiError.KEY_REQUIRED.message), rig.overlay.voiceMessages)
        assertEquals(0, rig.overlay.count("connectionProblem"))
        assertTrue(rig.overlay.confirmations.isEmpty())
    }

    @Test
    fun createSessionKeyRequiredShowsAddKeyMessage() {
        val rig = Rig()
        rig.api.createResults.addLast(ApiResult.Failed(401, ApiError.KEY_REQUIRED))
        rig.toConfirmation(wav)
        assertTrue(rig.api.transcribes.isEmpty())
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(listOf(ApiError.KEY_REQUIRED.message), rig.overlay.voiceMessages)

        val hindi = Rig(Language.HI) // in the session language
        hindi.api.createResults.addLast(ApiResult.Failed(401, ApiError.KEY_REQUIRED))
        hindi.toConfirmation(wav)
        assertEquals(listOf(ApiErrorText.forLanguage(Language.HI, ApiError.KEY_REQUIRED)), hindi.overlay.voiceMessages)

        // A session created again for a later step: the same line, not "connection problem".
        val later = Rig()
        later.toStep(wav) { response(it, audio = clipB64) }
        later.player.onEnded.last().invoke()
        later.api.stepResults.addLast { ApiResult.SessionGone }
        later.api.createResults.addLast(ApiResult.Failed(401, ApiError.KEY_INVALID))
        later.settleOn(SCREEN_B)
        assertEquals(Phase.NEED_USER, later.controller.phase)
        assertEquals(0, later.overlay.count("connectionProblem"))
        assertEquals(listOf(ApiError.KEY_INVALID.message), later.overlay.voiceMessages)
    }

    @Test
    fun noCreditsShowsCreditsMessage() {
        // The confirming request carries the goal: the turn ends with the credits line.
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Failed(402, ApiError.NO_CREDITS) }
        rig.confirm()
        rig.background.flush()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(listOf(ApiError.NO_CREDITS.message), rig.overlay.voiceMessages)
        assertEquals(0, rig.overlay.count("connectionProblem"))

        // A later step (no goal) goes through the machine's failure path: the credits line again.
        val later = Rig()
        later.toStep(wav) { response(it, audio = clipB64) }
        later.player.onEnded.last().invoke()
        later.api.stepResults.addLast { ApiResult.Failed(402, ApiError.NO_CREDITS) }
        later.settleOn(SCREEN_B)
        assertEquals(Phase.NEED_USER, later.controller.phase)
        assertEquals(0, later.overlay.count("connectionProblem"))
        assertEquals(listOf(ApiError.NO_CREDITS.message), later.overlay.voiceMessages)
    }

    @Test
    fun rateLimitedShowsWaitMessage() {
        val rig = Rig(Language.KN)
        rig.api.transcribeResults.addLast { ApiResult.Failed(429, ApiError.RATE_LIMITED) }
        rig.toConfirmation(wav)
        assertEquals(listOf(ApiErrorText.forLanguage(Language.KN, ApiError.RATE_LIMITED)), rig.overlay.voiceMessages)
        assertEquals(0, rig.overlay.count("connectionProblem"))

        val step = Rig(Language.TA) // L-AN: Tamil has its own line too, never the English one
        step.toConfirmation(wav)
        step.api.stepResults.addLast { ApiResult.Failed(429, ApiError.RATE_LIMITED) }
        step.confirm()
        step.background.flush()
        assertEquals(listOf(ApiErrorText.forLanguage(Language.TA, ApiError.RATE_LIMITED)), step.overlay.voiceMessages)
        assertNotEquals(ApiError.RATE_LIMITED.message, step.overlay.voiceMessages.single())
    }

    @Test
    fun networkFailureStillSaysConnection() {
        for (failure in listOf(ApiResult.Failed(null), ApiResult.Failed(500))) {
            val rig = Rig()
            rig.api.transcribeResults.addLast { failure }
            rig.toConfirmation(wav)
            assertEquals(listOf(rig.labels.connectionProblem), rig.overlay.voiceMessages, "$failure")
        }

        val created = Rig()
        created.api.createResults.addLast(ApiResult.Failed(null))
        created.toConfirmation(wav)
        assertEquals(listOf(created.labels.connectionProblem), created.overlay.voiceMessages)

        val later = Rig()
        later.toStep(wav) { response(it, audio = clipB64) }
        later.player.onEnded.last().invoke()
        later.api.stepResults.addLast { ApiResult.Failed(null) }
        later.settleOn(SCREEN_B)
        assertEquals(1, later.overlay.count("connectionProblem"))
        assertTrue(later.overlay.voiceMessages.isEmpty())

        // After a credits line, a later failure that names no reason is a connection problem again,
        // also on the path that reports the failure without a result (a session gone twice).
        val after = Rig()
        after.toStep(wav) { response(it, audio = clipB64) }
        after.player.onEnded.last().invoke()
        after.api.stepResults.addLast { ApiResult.Failed(402, ApiError.NO_CREDITS) }
        after.settleOn(SCREEN_B)
        after.toStep(wav) { response(it, audio = clipB64) }
        after.player.onEnded.last().invoke()
        after.api.stepResults.addLast { ApiResult.SessionGone }
        after.api.stepResults.addLast { ApiResult.SessionGone }
        after.settleOn(SCREEN_A)
        assertEquals(1, after.overlay.count("connectionProblem"))
        assertEquals(listOf(ApiError.NO_CREDITS.message), after.overlay.voiceMessages)
    }
}
