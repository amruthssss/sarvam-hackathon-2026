package app.nativeguide.guide

import app.nativeguide.core.audio.EndOfSpeech
import app.nativeguide.core.contract.Language
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.screen.ScreenRead
import app.nativeguide.core.session.Phase
import app.nativeguide.core.session.SessionMachine
import app.nativeguide.core.verify.VerificationPolicy
import app.nativeguide.net.ApiResult
import app.nativeguide.overlay.BubbleState
import app.nativeguide.overlay.ConfirmationText
import app.nativeguide.overlay.TaskControlText
import java.util.Base64
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Feature A (listening ends by itself), B (stop a task, or start a new one, in the middle), E (wait
 * quietly while an app opens) and G (drag the bubble to close). JVM fakes only: these pin the
 * controller's logic, not how the overlays, the microphone or the sheet behave on a phone.
 */
class GuideControllerTaskControlTest {
    private val wav = byteArrayOf(82, 73, 70, 70, 1, 2, 3, 4)
    private val clip = byteArrayOf(9, 8, 7)
    private val clipB64 = Base64.getEncoder().encodeToString(clip)

    private class Rig(var language: Language = Language.EN, var typing: Boolean = false) {
        val scheduler = ManualScheduler()
        val background = FakeBackground()
        val api = FakeApi()
        val screen = FakeScreen(SCREEN_A).also { s -> s.clock = { scheduler.now } }
        val recorder = FakeRecorder()
        val sheet = FakeSheet()
        val player = FakePlayer()
        val overlay = FakeOverlay()
        val active = mutableListOf<Boolean>()
        var consented = true
        private var stepNumber = 0
        private var transcriptionNumber = 0
        val controller = GuideController(
            machine = SessionMachine { "step-${++stepNumber}" },
            api = { api },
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
            typedRequests = { typing },
            consented = { consented },
        )

        val text get() = TaskControlText.forLanguage(language)
        val labels get() = ConfirmationText.forLanguage(language)

        fun tap() = controller.onBubbleTapped()

        /** From IDLE without typing: tap to record, tap to stop, the recorder delivers, and the transcript comes back. */
        fun toConfirmation(audio: ByteArray) {
            tap()
            tap()
            recorder.deliver(audio)
            background.flush()
        }

        fun confirm() = overlay.confirmations.last().onConfirm()

        fun toStep(audio: ByteArray, first: (String) -> app.nativeguide.core.contract.StepResponse) {
            toConfirmation(audio)
            api.stepResults.addLast { ApiResult.Ok(first(it.stepId)) }
            confirm()
            background.flush()
        }
    }

    /** What a read gives while NativeGuide's own request sheet is in front (I-1). */
    private val OWN_SHEET = screen(OWN, "Start a new task?", "Tap to speak", "Keep going")

    // ---- Feature A: listening ends by itself ------------------------------------------------------

    /** End of speech is the Done path: the recording stops and goes to transcription, and the sheet closes. */
    @Test
    fun theEndOfSpeechEndsListeningAsDoneDoes() {
        val rig = Rig()
        rig.tap()
        assertEquals(Phase.LISTENING, rig.controller.phase)
        rig.recorder.onEndOfSpeech!!.invoke(EndOfSpeech.SPEECH_ENDED)
        assertEquals(1, rig.recorder.stops)
        assertEquals(Phase.THINKING, rig.controller.phase)
        rig.recorder.deliver(wav)
        rig.background.flush()
        assertEquals(1, rig.api.transcribes.size)
        assertEquals(1, rig.overlay.confirmations.size)
    }

    @Test
    fun theListeningCapEndsListeningAsDoneDoes() {
        val rig = Rig()
        rig.tap()
        rig.recorder.onEndOfSpeech!!.invoke(EndOfSpeech.LISTEN_LIMIT)
        assertEquals(1, rig.recorder.stops)
        rig.recorder.deliver(wav)
        rig.background.flush()
        assertEquals(1, rig.api.transcribes.size)
    }

    /** In the sheet (path B) too: the sheet closes as after Done. */
    @Test
    fun theEndOfSpeechClosesTheSheet() {
        val rig = Rig(typing = true)
        rig.tap()
        rig.sheet.onShown!!.invoke()
        rig.sheet.onTapToSpeak!!.invoke()
        rig.recorder.onEndOfSpeech!!.invoke(EndOfSpeech.SPEECH_ENDED)
        assertEquals(1, rig.sheet.closes)
        assertEquals(1, rig.recorder.stops)
    }

    /**
     * No speech within the time is the not-heard path the app already has: the turn ends with "say it
     * again". The recording is dropped on the phone and nothing is sent.
     */
    @Test
    fun noSpeechEndsTheTurnWithTheSayItAgainLineAndSendsNothing() {
        val rig = Rig(Language.HI)
        rig.tap()
        rig.recorder.onEndOfSpeech!!.invoke(EndOfSpeech.NO_SPEECH)
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(1, rig.recorder.discards)
        assertEquals(0, rig.recorder.stops)
        assertEquals(listOf(rig.labels.tryAgain), rig.overlay.voiceMessages)
        rig.background.flush()
        assertTrue(rig.api.createdFor.isEmpty())
        assertTrue(rig.api.transcribes.isEmpty())
    }

    /** One event per recording: a late one, after Done or after Cancel, changes nothing. */
    @Test
    fun anEndOfSpeechAfterTheRecordingEndedIsIgnored() {
        val rig = Rig()
        rig.tap()
        val late = rig.recorder.onEndOfSpeech!!
        rig.tap() // Done
        assertEquals(1, rig.recorder.stops)
        late(EndOfSpeech.SPEECH_ENDED)
        late(EndOfSpeech.NO_SPEECH)
        assertEquals(1, rig.recorder.stops)
        assertEquals(0, rig.recorder.discards)
        assertEquals(Phase.THINKING, rig.controller.phase)

        val stopped = Rig()
        stopped.tap()
        val old = stopped.recorder.onEndOfSpeech!!
        stopped.controller.onStopRequested()
        stopped.tap() // a new recording
        old(EndOfSpeech.SPEECH_ENDED)
        assertEquals(0, stopped.recorder.stops)
        assertEquals(Phase.LISTENING, stopped.controller.phase)
    }

    // ---- Feature B1: the Stop button on the caption ------------------------------------------------

    @Test
    fun theCaptionOffersStopFromTheConfirmedGoalUntilTheTaskEnds() {
        val rig = Rig(Language.KN)
        rig.toConfirmation(wav)
        assertTrue(rig.overlay.stopButtons.isEmpty(), "not before the goal is confirmed")
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId)) }
        rig.confirm()
        assertEquals(listOf<String?>(rig.text.stop), rig.overlay.stopButtons)
        rig.background.flush()
        assertEquals(Phase.WAITING, rig.controller.phase)

        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.TASK_DONE, "All done.", bounds = null)) }
        rig.screen.next = SCREEN_B
        rig.controller.onScreenEvent(SETTINGS)
        rig.scheduler.advance(GuideController.SETTLE_QUIET_MS)
        rig.background.flush()
        assertEquals(Phase.DONE, rig.controller.phase)
        assertEquals(listOf(rig.text.stop, null), rig.overlay.stopButtons)
    }

    /** Stop on the caption does what Stop does, then says how to start again, in the person's language. */
    @Test
    fun theStopButtonEndsTheTaskAndSaysHowToAskSomethingNew() {
        val rig = Rig(Language.TA)
        rig.toStep(wav) { response(it, audio = clipB64) }
        assertEquals(Phase.SPEAKING, rig.controller.phase)
        val sent = rig.api.steps.size
        rig.overlay.onStop!!.invoke()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertTrue(rig.player.stops >= 1)
        assertTrue(rig.overlay.count("clearHighlight") >= 1)
        assertEquals(rig.text.stopped, rig.overlay.voiceMessages.last())
        assertNull(rig.overlay.stopButtons.last())
        rig.scheduler.advance(60_000)
        rig.background.flush()
        assertEquals(sent, rig.api.steps.size)
        assertEquals(listOf(true, false), rig.active)
    }

    // ---- Feature B2: a bubble tap during a task offers a new one -----------------------------------

    @Test
    fun aTapDuringATaskAsksWhetherToStartANewOne() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        assertEquals(Phase.WAITING, rig.controller.phase)
        rig.tap()
        assertEquals(1, rig.sheet.opens)
        assertEquals(true, rig.sheet.newTask)
        assertEquals(false, rig.sheet.typingAllowed)
        assertEquals(1, rig.recorder.starts) // only the first request's recording
        assertEquals(Phase.WAITING, rig.controller.phase)
        rig.tap() // the sheet is open: the bubble does nothing more
        assertEquals(1, rig.sheet.opens)
    }

    /** The guide's speech stops when the sheet opens; it counts as said, so the step's wait starts. */
    @Test
    fun theSheetCutsTheGuidesSpeech() {
        val rig = Rig()
        rig.toStep(wav) { response(it, audio = clipB64) }
        assertEquals(Phase.SPEAKING, rig.controller.phase)
        val stops = rig.player.stops
        rig.tap()
        assertEquals(stops + 1, rig.player.stops)
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertEquals(1, rig.sheet.opens)
    }

    @Test
    fun keepGoingChangesNothing() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.tap()
        rig.sheet.onShown!!.invoke()
        rig.sheet.onCancel!!.invoke() // "Keep going", Back, or leaving the sheet
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertTrue(rig.overlay.voiceMessages.isEmpty())
        assertEquals(listOf<String?>(rig.text.stop), rig.overlay.stopButtons)
        // The step goes on: its screen change is still checked and the next step asked for.
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId)) }
        rig.screen.next = SCREEN_B
        rig.controller.onScreenEvent(SETTINGS)
        rig.scheduler.advance(GuideController.SETTLE_QUIET_MS)
        rig.background.flush()
        assertEquals(2, rig.api.steps.size)
        // And the bubble opens the sheet again.
        rig.tap()
        assertEquals(2, rig.sheet.opens)
    }

    /** A sheet that never appears changes nothing either: the task goes on, with no message. */
    @Test
    fun aNewTaskSheetThatNeverShowsLeavesTheTaskAlone() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.tap()
        rig.scheduler.advance(GuideController.SHEET_SHOW_TIMEOUT_MS)
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertTrue(rig.overlay.voiceMessages.isEmpty())
        assertEquals(1, rig.sheet.closes)
    }

    /** "Tap to speak" ends the old task at once, as Stop does, and records the new request in the same sheet. */
    @Test
    fun speakingInTheSheetEndsTheOldTaskAndStartsANewOne() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.tap()
        rig.sheet.onShown!!.invoke()
        rig.sheet.onTapToSpeak!!.invoke()
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertEquals(2, rig.recorder.starts)
        assertEquals(0, rig.sheet.closes) // the same sheet now listens
        assertNull(rig.overlay.stopButtons.last()) // the old task has ended
        assertEquals(BubbleState.LISTENING, rig.overlay.bubbles.last())
        assertEquals(listOf(true, false), rig.active)

        rig.sheet.onDone!!.invoke()
        rig.api.transcript = "open bluetooth"
        rig.recorder.deliver(wav)
        rig.background.flush()
        assertEquals(2, rig.api.createdFor.size) // a new session
        assertEquals("s2", rig.api.transcribes.last().first.sessionId)
        assertEquals("open bluetooth", rig.overlay.confirmations.last().transcript)
    }

    /** After "Tap to speak" the sheet's Cancel is the ordinary Cancel of the new, empty request. */
    @Test
    fun cancelAfterSpeakingEndsTheNewRequest() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.tap()
        rig.sheet.onShown!!.invoke()
        rig.sheet.onTapToSpeak!!.invoke()
        rig.sheet.onCancel!!.invoke()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(1, rig.recorder.discards)
    }

    /** "Type" ends the old task at once as well; the typed words then start the new session. */
    @Test
    fun typingInTheSheetEndsTheOldTaskAndStartsANewOne() {
        val rig = Rig(typing = true)
        rig.tap()
        rig.sheet.onShown!!.invoke()
        rig.sheet.onTyped!!.invoke("open settings")
        rig.background.flush()
        rig.background.flush()
        assertEquals(1, rig.api.textTurns.size)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId)) }
        rig.background.flush()
        assertEquals(Phase.WAITING, rig.controller.phase)

        rig.tap()
        assertEquals(true, rig.sheet.newTask)
        assertEquals(true, rig.sheet.typingAllowed)
        rig.sheet.onShown!!.invoke()
        rig.sheet.onChooseType!!.invoke()
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertEquals(0, rig.recorder.starts) // typing records nothing
        rig.sheet.onTyped!!.invoke("open bluetooth")
        rig.background.flush()
        assertEquals("open bluetooth", rig.api.textTurns.last().text)
        assertEquals(2, rig.api.createdFor.size)
    }

    /**
     * I-1 (final review): the step the person waits for arrives while they have the new-task sheet open.
     * On a phone every read then sees NativeGuide's own sheet, so the step must be held, not checked
     * against that read and planned again. "Keep going" shows it once the sheet has gone.
     */
    @Test
    fun aStepThatArrivesWhileTheNewTaskSheetIsOpenIsShownOnKeepGoing() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, instruction = "Tap Wi-Fi")) }
        rig.confirm() // the request goes out; its answer is still on its way
        assertEquals(Phase.THINKING, rig.controller.phase)
        rig.tap() // "Start a new task?" while the guide plans
        rig.sheet.onShown!!.invoke()
        rig.screen.next = OWN_SHEET // a read now sees NativeGuide's own sheet
        rig.background.flush() // the step arrives while the sheet is open
        assertTrue(rig.overlay.instructions.isEmpty(), "nothing is shown over the sheet")
        assertTrue(rig.player.plays.isEmpty(), "nothing is said over the sheet")

        rig.sheet.onCancel!!.invoke() // "Keep going"
        rig.screen.next = SCREEN_A // the sheet has gone
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
        rig.background.flush()
        assertEquals(1, rig.api.steps.size, "the step is not planned again")
        assertEquals(Phase.WAITING, rig.controller.phase)
        assertEquals(listOf("Tap Wi-Fi"), rig.overlay.instructions.map { it.first })
    }

    /** Speak or Type in the sheet starts a new task: a step held for the old one is dropped. */
    @Test
    fun aStepHeldWhileTheSheetIsOpenIsDroppedWhenANewTaskStarts() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, instruction = "Tap Wi-Fi")) }
        rig.confirm()
        rig.tap()
        rig.sheet.onShown!!.invoke()
        rig.screen.next = OWN_SHEET
        rig.background.flush()
        rig.sheet.onTapToSpeak!!.invoke()
        rig.screen.next = SCREEN_A
        rig.scheduler.advance(5_000)
        rig.background.flush()
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertTrue(rig.overlay.instructions.none { it.first == "Tap Wi-Fi" })
        assertEquals(1, rig.api.steps.size)
    }

    /**
     * I-1: a request due while the sheet is open (here the step's wait ran out) is not read from the
     * sheet, gets no "open the app" caption over it, and does not count sheet time towards giving up.
     * It goes, with a fresh read, once the person keeps going.
     */
    @Test
    fun noRequestReadsTheScreenWhileTheNewTaskSheetIsOpen() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        assertEquals(Phase.WAITING, rig.controller.phase)
        rig.tap()
        rig.sheet.onShown!!.invoke()
        rig.screen.next = OWN_SHEET
        val shown = rig.overlay.instructions.size
        rig.scheduler.advance(VerificationPolicy.WAIT_LIMIT_MS + GuideController.BLOCKED_SEND_LIMIT_MS)
        rig.background.flush()
        assertEquals(1, rig.api.steps.size, "nothing is sent while the sheet is open")
        assertEquals(shown, rig.overlay.instructions.size, "no caption over the sheet")
        assertTrue(rig.overlay.voiceMessages.isEmpty(), "no give-up line either")

        rig.sheet.onCancel!!.invoke() // "Keep going"
        rig.screen.next = SCREEN_B
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
        rig.background.flush()
        assertEquals(2, rig.api.steps.size)
        assertEquals(SCREEN_B.snapshot, rig.api.steps.last().screen)
    }

    /** While the goal is transcribed or confirmed, taps stay ignored. */
    @Test
    fun tapsWhileTheGoalIsConfirmedStayIgnored() {
        val rig = Rig()
        rig.tap()
        rig.tap()
        rig.tap() // transcribing
        rig.recorder.deliver(wav)
        rig.tap() // still transcribing
        rig.background.flush()
        rig.tap() // the card is up
        assertEquals(0, rig.sheet.opens)
        assertEquals(1, rig.recorder.starts)
        assertEquals(1, rig.overlay.confirmations.size)
    }

    /** Before the privacy notice is agreed, the consent gate still answers. */
    @Test
    fun withoutConsentNoSheetIsOffered() {
        val rig = Rig()
        rig.toStep(wav) { response(it) }
        rig.consented = false
        rig.tap()
        assertEquals(0, rig.sheet.opens)
        assertEquals(Phase.IDLE, rig.controller.phase)
    }

    // ---- Feature E: wait quietly while an app opens ------------------------------------------------

    /**
     * cannot_see while an app opens: the phone asks again by itself, each time with the screen as it is
     * then, and says nothing; a quiet caption says it is waiting. The first readable screen goes on.
     */
    @Test
    fun cannotSeeWaitsQuietlyWithAFreshReadEachTime() {
        val rig = Rig()
        rig.toConfirmation(wav)
        val loading = ScreenRead(SCREEN_A.snapshot.copy(packageName = "com.olacabs.customer", elements = emptyList()), false, true)
        val opened = screen("com.olacabs.customer", "Where to?")
        repeat(3) {
            rig.api.stepResults.addLast {
                ApiResult.Ok(response(it.stepId, StepStatus.CANNOT_SEE, "Tap me again", bounds = null, audio = clipB64))
            }
        }
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, instruction = "Tap Where to?")) }
        rig.screen.next = loading
        rig.confirm()
        rig.background.flush()
        repeat(2) {
            rig.scheduler.advance(SessionMachine.CANNOT_SEE_RETRY_DELAY_MS)
            rig.background.flush()
        }
        rig.screen.next = opened
        rig.scheduler.advance(SessionMachine.CANNOT_SEE_RETRY_DELAY_MS)
        rig.background.flush()

        assertEquals(4, rig.api.steps.size)
        assertEquals(listOf(loading.snapshot, loading.snapshot, loading.snapshot, opened.snapshot), rig.api.steps.map { it.screen })
        assertTrue(rig.player.plays.isEmpty(), "the 'tap me again' line is never said while waiting")
        assertTrue(rig.overlay.voiceMessages.isEmpty())
        val shown = rig.overlay.instructions.map { it.first }
        assertEquals(listOf(rig.text.waitingForApp, "Tap Where to?"), shown)
        assertEquals(Phase.WAITING, rig.controller.phase)
    }

    /** Only when the whole wait has run out is the line said, once, and a tap then tries again. */
    @Test
    fun cannotSeeIsSaidOnceWhenTheWaitRunsOut() {
        val rig = Rig()
        rig.toConfirmation(wav)
        repeat(SessionMachine.MAX_CANNOT_SEE_RETRIES + 1) {
            rig.api.stepResults.addLast {
                ApiResult.Ok(response(it.stepId, StepStatus.CANNOT_SEE, "Tap me again", bounds = null, audio = clipB64))
            }
        }
        rig.confirm()
        rig.background.flush()
        repeat(SessionMachine.MAX_CANNOT_SEE_RETRIES) {
            assertTrue(rig.player.plays.isEmpty())
            rig.scheduler.advance(SessionMachine.CANNOT_SEE_RETRY_DELAY_MS)
            rig.background.flush()
        }
        assertTrue(rig.scheduler.now >= 12_000)
        assertEquals(SessionMachine.MAX_CANNOT_SEE_RETRIES + 1, rig.api.steps.size)
        assertEquals(1, rig.player.plays.size)
        assertEquals("Tap me again", rig.overlay.instructions.last().first)
        assertEquals(Phase.NEED_USER, rig.controller.phase)
    }

    /** A Stop while waiting ends the wait at once: the pending retry never goes. */
    @Test
    fun stopEndsTheWaitAtOnce() {
        val rig = Rig()
        rig.toConfirmation(wav)
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.CANNOT_SEE, "Wait", bounds = null)) }
        rig.confirm()
        rig.background.flush()
        rig.controller.onStopRequested()
        rig.scheduler.advance(30_000)
        rig.background.flush()
        assertEquals(1, rig.api.steps.size)
        assertEquals(Phase.IDLE, rig.controller.phase)
    }

    // ---- Feature G: drag the bubble to close --------------------------------------------------------

    /** Closing the bubble ends a running task as Stop does, and says how to bring it back; nothing is sent. */
    @Test
    fun closingTheBubbleEndsTheTaskAsStopDoes() {
        val rig = Rig(Language.BN)
        rig.toStep(wav) { response(it, audio = clipB64) }
        val sent = rig.api.steps.size
        val stops = rig.player.stops
        rig.controller.onBubbleClosed()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertTrue(rig.player.stops > stops)
        assertTrue(rig.overlay.count("clearHighlight") >= 1)
        assertEquals(listOf(rig.text.hidden), rig.overlay.notices)
        assertTrue(rig.overlay.voiceMessages.isEmpty(), "no caption is left behind")
        rig.scheduler.advance(60_000)
        rig.background.flush()
        assertEquals(sent, rig.api.steps.size)
        assertEquals(1, rig.api.createdFor.size)
    }

    @Test
    fun closingTheBubbleWhileIdleOnlySaysHowToBringItBack() {
        val rig = Rig()
        rig.controller.onBubbleClosed()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals(listOf(rig.text.hidden), rig.overlay.notices)
        assertEquals(0, rig.screen.reads)
        assertTrue(rig.api.createdFor.isEmpty())
        assertTrue(rig.player.plays.isEmpty())
    }

    /** A message caption left from before goes too, with the bubble. */
    @Test
    fun closingTheBubbleClearsALastingCaption() {
        val rig = Rig()
        rig.tap()
        rig.recorder.onEndOfSpeech!!.invoke(EndOfSpeech.NO_SPEECH)
        assertEquals(1, rig.overlay.voiceMessages.size)
        val clears = rig.overlay.count("clearInstruction")
        rig.controller.onBubbleClosed()
        assertEquals(clears + 1, rig.overlay.count("clearInstruction"))
    }
}
