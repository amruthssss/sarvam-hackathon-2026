package app.nativeguide.guide

import app.nativeguide.audio.StartResult
import app.nativeguide.core.contract.ConfirmedGoal
import app.nativeguide.core.contract.Language
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.contract.TranscribeResponse
import app.nativeguide.core.contract.TranscribeStatus
import app.nativeguide.core.screen.BlockKind
import app.nativeguide.core.screen.Blocked
import app.nativeguide.core.session.Phase
import app.nativeguide.core.session.SessionMachine
import app.nativeguide.net.ApiError
import app.nativeguide.net.ApiResult
import app.nativeguide.overlay.ApiErrorText
import app.nativeguide.overlay.BubbleState
import app.nativeguide.overlay.ConfirmationText
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.util.Base64
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Spec 14.1: the person's optional typed request. It takes the same turn as speech, with no read-back:
 * the returned record is confirmed at once. The typed words are held in memory for that turn only.
 */
class GuideControllerTypedRequestTest {
    private val words = "open YouTube and play a song"
    private val ackClip = byteArrayOf(2, 2, 2)
    private val waitClip = byteArrayOf(3, 3, 3)

    private class Rig(var typing: Boolean = true, var language: Language = Language.EN) {
        var configured = true
        val scheduler = ManualScheduler()
        val background = FakeBackground()
        val api = FakeApi()
        val screen = FakeScreen(SCREEN_A).also { s -> s.clock = { scheduler.now } }
        val recorder = FakeRecorder()
        val sheet = FakeSheet()
        val player = FakePlayer()
        val overlay = FakeOverlay()
        val active = mutableListOf<Boolean>()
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
            typedRequests = { typing },
        )

        val labels get() = ConfirmationText.forLanguage(language)

        /** The bubble's tap opens the sheet, which then shows. */
        fun openSheet() {
            controller.onBubbleTapped()
            sheet.onShown!!.invoke()
        }

        /** The person types [text] into the sheet and sends it; the request is still in flight. */
        fun type(text: String) {
            openSheet()
            sheet.onTyped!!.invoke(text)
        }
    }

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    @Test
    fun typeButtonHiddenWhenSettingOff() {
        val rig = Rig(typing = false)
        rig.controller.onBubbleTapped()
        assertEquals(1, rig.recorder.starts) // speaking starts at once, as before
        assertEquals(0, rig.sheet.opens)

        // Path B (the microphone is blocked in the background): the sheet opens, with no typing.
        val blocked = Rig(typing = false)
        blocked.recorder.startResults.addLast(StartResult.BLOCKED)
        blocked.controller.onBubbleTapped()
        assertEquals(1, blocked.sheet.opens)
        assertEquals(false, blocked.sheet.typingAllowed)
    }

    @Test
    fun typeButtonShownWhenSettingOn() {
        val rig = Rig(typing = true)
        rig.openSheet()
        assertEquals(1, rig.sheet.opens)
        assertEquals(true, rig.sheet.typingAllowed)
        assertEquals(0, rig.recorder.starts) // nothing records until the person taps "Tap to speak"
        assertEquals(Phase.LISTENING, rig.controller.phase)

        // Speaking from the same sheet still works, with its read-back card.
        rig.sheet.onTapToSpeak!!.invoke()
        assertEquals(1, rig.recorder.starts)
        rig.sheet.onDone!!.invoke()
        rig.recorder.deliver(byteArrayOf(82, 73, 70, 70, 1, 2, 3, 4))
        rig.background.flush()
        assertEquals(1, rig.api.transcribes.size)
        assertTrue(rig.api.textTurns.isEmpty())
        assertEquals(1, rig.overlay.confirmations.size)
    }

    @Test
    fun typedGoalIsConfirmedWithoutReadBack() {
        val rig = Rig()
        rig.api.textTurnResults.addLast {
            ApiResult.Ok(
                TranscribeResponse(
                    TranscribeStatus.HEARD,
                    it.transcriptionId,
                    "open YouTube and play a song",
                    ackText = "On it.",
                    ackAudioMp3B64 = b64(ackClip),
                    waitAudioMp3B64 = b64(waitClip),
                ),
            )
        }
        rig.type("  $words \n")
        assertTrue(rig.sheet.closes >= 1)
        assertEquals(Phase.THINKING, rig.controller.phase)
        rig.background.runNext() // the session is made, then the typed turn goes
        assertEquals(listOf(TextTurnCall("s1", "t-1", Language.EN, words)), rig.api.textTurns)
        assertTrue(rig.api.transcribes.isEmpty())
        assertEquals(0, rig.recorder.starts)
        assertEquals(0, rig.screen.reads) // nothing is read before the goal is confirmed

        rig.background.runNext() // the typed turn's result
        assertTrue(rig.overlay.confirmations.isEmpty(), "no read-back card")
        val step = rig.api.steps.single()
        assertEquals(ConfirmedGoal("t-1", "open YouTube and play a song"), step.confirmedGoal)
        assertEquals("s1", step.sessionId)
        assertEquals(1, rig.screen.reads)
        assertEquals(listOf(true), rig.active)
        assertEquals(listOf(ackClip.toList()), rig.player.plays.map { it.toList() }) // the ack, as after "Yes"

        rig.background.flush()
        assertEquals(Phase.WAITING, rig.controller.phase) // the step is shown as usual
        assertEquals(listOf("Tap Wi-Fi" to true), rig.overlay.instructions) // text-only steps are prominent
    }

    @Test
    fun typedAnswerGoesToAnswerTurn() {
        val rig = Rig()
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.NEED_USER, "Which song?", bounds = null)) }
        rig.type(words)
        rig.background.flush()
        rig.background.flush()
        assertEquals(Phase.NEED_USER, rig.controller.phase)

        rig.type("the first one")
        assertEquals(TextTurnCall("s1", "t-2", Language.EN, "the first one"), rig.api.textTurns.last())
        rig.background.flush()
        assertTrue(rig.overlay.confirmations.isEmpty())
        val answer = rig.api.steps.last()
        assertEquals(ConfirmedGoal("t-2", "the first one"), answer.confirmedGoal)
        assertEquals("s1", answer.sessionId)
        assertEquals(listOf(Language.EN), rig.api.createdFor) // the same session: the backend makes it an answer turn
    }

    @Test
    fun typedWithheldShowsTypedMessage() {
        val rig = Rig()
        rig.api.textTurnResults.addLast { ApiResult.Ok(TranscribeResponse(TranscribeStatus.WITHHELD, it.transcriptionId)) }
        rig.type("my otp is 482913")
        rig.background.flush()
        assertEquals("Please type only what you want to do. Never type a code or password.", rig.labels.typeOnlyTheTask)
        assertEquals(listOf(rig.labels.typeOnlyTheTask), rig.overlay.voiceMessages)
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertTrue(rig.api.steps.isEmpty())
        assertEquals(0, rig.screen.reads)

        val kannada = Rig(language = Language.KN)
        kannada.api.textTurnResults.addLast { ApiResult.Ok(TranscribeResponse(TranscribeStatus.WITHHELD, it.transcriptionId)) }
        kannada.type("ನನ್ನ ಪಿನ್ 4821")
        kannada.background.flush()
        assertEquals(listOf(ConfirmationText.forLanguage(Language.KN).typeOnlyTheTask), kannada.overlay.voiceMessages)
    }

    @Test
    fun typedErrorsUseTheExistingHandling() {
        val key = Rig()
        key.api.textTurnResults.addLast { ApiResult.Failed(401, ApiError.KEY_REQUIRED) }
        key.type(words)
        key.background.flush()
        assertEquals(listOf(ApiErrorText.forLanguage(Language.EN, ApiError.KEY_REQUIRED)), key.overlay.voiceMessages)
        assertEquals(Phase.IDLE, key.controller.phase)

        val empty = Rig()
        empty.api.textTurnResults.addLast { ApiResult.Ok(TranscribeResponse(TranscribeStatus.NOT_HEARD, it.transcriptionId)) }
        empty.type(words)
        empty.background.flush()
        assertEquals(listOf(empty.labels.typeAgain), empty.overlay.voiceMessages) // follow-up 3: never "say it again"

        val network = Rig()
        network.api.textTurnResults.addLast { ApiResult.Failed(null) }
        network.type(words)
        network.background.flush()
        assertEquals(listOf(network.labels.connectionProblem), network.overlay.voiceMessages)

        // A gone session is made again once, and the same typed turn is sent again under the same id.
        val gone = Rig()
        gone.api.textTurnResults.addLast { ApiResult.SessionGone }
        gone.type(words)
        gone.background.flush()
        assertEquals(listOf(TextTurnCall("s1", "t-1", Language.EN, words), TextTurnCall("s2", "t-1", Language.EN, words)), gone.api.textTurns)
        gone.background.flush()
        assertEquals(ConfirmedGoal("t-1", words), gone.api.steps.single().confirmedGoal)
    }

    @Test
    fun typedTurnWithNoServerSaysSo() {
        val rig = Rig()
        rig.configured = false
        rig.type(words)
        rig.background.flush()
        assertTrue(rig.api.textTurns.isEmpty())
        assertTrue(rig.api.createdFor.isEmpty())
        assertEquals(listOf(rig.labels.noServer), rig.overlay.voiceMessages)
        assertEquals(Phase.IDLE, rig.controller.phase)
    }

    /** Follow-up M5: what is confirmed is the server's record of the words, not the phone's own copy. */
    @Test
    fun confirmedGoalIsTheReturnedRecordNotTheTypedWords() {
        val rig = Rig()
        rig.api.textTurnResults.addLast { ApiResult.Ok(TranscribeResponse(TranscribeStatus.HEARD, it.transcriptionId, "open YouTube")) }
        rig.type("open  YouTube")
        rig.background.flush()
        assertEquals("open  YouTube", rig.api.textTurns.single().text)
        assertEquals(ConfirmedGoal("t-1", "open YouTube"), rig.api.steps.single().confirmedGoal)
    }

    /** Follow-up M5: the setting is read at each turn, so the home switch applies at the next bubble tap. */
    @Test
    fun settingIsReadAtEachTurn() {
        val rig = Rig(typing = false)
        rig.controller.onBubbleTapped()
        assertEquals(1, rig.recorder.starts)
        assertEquals(0, rig.sheet.opens)
        rig.controller.onStopRequested()

        rig.typing = true
        rig.openSheet()
        assertEquals(1, rig.sheet.opens)
        assertEquals(true, rig.sheet.typingAllowed)
        assertEquals(1, rig.recorder.starts)
    }

    /** Follow-up 2: the sheet's words follow the session language. */
    @Test
    fun sheetIsInTheSessionLanguage() {
        val rig = Rig(language = Language.KN)
        rig.openSheet()
        assertEquals(Language.KN, rig.sheet.language)
    }

    /** Follow-up 3: a typed turn never asks the person to say anything again. */
    @Test
    fun typedTurnRetryLinesSayType() {
        assertEquals("Tap the bubble and type it again.", ConfirmationText.forLanguage(Language.EN).typeAgain)
        val outcomes = listOf<(TextTurnCall) -> ApiResult<TranscribeResponse>>(
            { ApiResult.Ok(TranscribeResponse(TranscribeStatus.NOT_HEARD, it.transcriptionId)) },
            { ApiResult.Ok(TranscribeResponse(TranscribeStatus.HEARD, it.transcriptionId, "  ")) },
            { ApiResult.Failed(409) },
        )
        for (outcome in outcomes) {
            val rig = Rig(language = Language.HI)
            rig.api.textTurnResults.addLast(outcome)
            rig.type(words)
            rig.background.flush()
            assertEquals(listOf(rig.labels.typeAgain), rig.overlay.voiceMessages)
        }
        // A step conflict later in a typed session says the same.
        val conflict = Rig()
        conflict.api.stepResults.addLast { ApiResult.Failed(409) }
        conflict.type(words)
        conflict.background.flush()
        assertEquals(listOf(conflict.labels.typeAgain), conflict.overlay.voiceMessages)
    }

    /** Follow-up 3: a sheet that never appears is not the microphone's fault when typing was on offer. */
    @Test
    fun sheetThatNeverShowsDoesNotBlameTheMicrophone() {
        val rig = Rig()
        rig.controller.onBubbleTapped() // the sheet is asked for, but never shows
        rig.scheduler.advance(GuideController.SHEET_SHOW_TIMEOUT_MS)
        assertEquals(listOf(rig.labels.boxDidNotOpen), rig.overlay.voiceMessages)
        assertFalse("micProblem" in rig.overlay.log)
        assertEquals(Phase.IDLE, rig.controller.phase)

        // Without typing (path B) it is still the microphone message.
        val blocked = Rig(typing = false)
        blocked.recorder.startResults.addLast(StartResult.BLOCKED)
        blocked.controller.onBubbleTapped()
        blocked.scheduler.advance(GuideController.SHEET_SHOW_TIMEOUT_MS)
        assertTrue("micProblem" in blocked.overlay.log)
    }

    /** Review T1 M3: on Android 8 and 9 the sheet still offers typing; "Tap to speak" says voice needs Android 10. */
    @Test
    fun tapToSpeakWithoutVoiceSupportSaysSo() {
        val rig = Rig()
        rig.recorder.supported = false
        rig.openSheet()
        rig.sheet.onTapToSpeak!!.invoke()
        assertEquals(0, rig.recorder.starts)
        assertTrue("voiceUnsupported" in rig.overlay.log)
        assertFalse("micProblem" in rig.overlay.log)
        assertEquals(Phase.IDLE, rig.controller.phase)
    }

    @Test
    fun aCancelledSheetSendsNothing() {
        val rig = Rig()
        rig.openSheet()
        val typed = rig.sheet.onTyped!!
        rig.sheet.onCancel!!.invoke()
        assertEquals(Phase.IDLE, rig.controller.phase)
        typed(words) // a late Send from the closed sheet
        rig.background.flush()
        assertTrue(rig.api.textTurns.isEmpty())
        assertTrue(rig.api.createdFor.isEmpty())
    }

    /**
     * NativeGuide's own screen in front (the sheet still closing, say) is never read for the step: the
     * reader blocks it (ScreenReaderTest.ownWindowNeverInSnapshot), and the step waits until it is gone.
     */
    @Test
    fun stepWaitsWhileNativeGuidesOwnScreenIsInFront() {
        val rig = Rig()
        rig.screen.next = Blocked(BlockKind.OWN_APP)
        rig.type(words)
        rig.background.flush()
        assertTrue(rig.api.steps.isEmpty(), "nothing is sent while NativeGuide's own window is in front")
        assertEquals(listOf(rig.labels.openTheApp), rig.overlay.instructions.map { it.first }.distinct())
        rig.screen.next = SCREEN_A
        rig.scheduler.advance(GuideController.BLOCKED_RECHECK_MS)
        rig.background.flush()
        assertEquals(SCREEN_A.snapshot, rig.api.steps.single().screen)
    }

    @Test
    fun typedTextNeverLogged() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val (oldOut, oldErr) = System.out to System.err
        System.setOut(PrintStream(out, true))
        System.setErr(PrintStream(err, true))
        val rig = Rig()
        try {
            rig.type(words)
            rig.background.flush()
            rig.background.flush()
            rig.controller.onStopRequested()
        } finally {
            System.setOut(oldOut)
            System.setErr(oldErr)
        }
        assertFalse(words in out.toString() || words in err.toString(), "nothing printed carries the typed words")
        // Shown nowhere either: no read-back, no caption, no message.
        assertTrue(rig.overlay.confirmations.isEmpty())
        assertTrue(rig.overlay.instructions.none { words in it.first } && rig.overlay.voiceMessages.none { words in it })
        // Results and the controller do not quote it.
        assertFalse(words in ApiResult.Ok(TranscribeResponse(TranscribeStatus.HEARD, "t-1", words)).toString())
        assertFalse(words in rig.controller.toString())
        assertNull(rig.controller.heldGoal.goal) // the session ended: the confirmed words went with it

        // The typed path's sources call no logger at all.
        val root = File(System.getProperty("repo.dir"), "android/app/src/main/kotlin/app/nativeguide")
        val logging = Regex("""\bLog\.[a-z]+\(|android\.util\.Log\b|\bprintln\(|\bprint\(|printStackTrace\(|System\.(out|err)\b|\bTimber\b""")
        for (path in listOf(
            "guide/GuideController.kt", "audio/ListenSheet.kt", "audio/ListenActivity.kt", "audio/TypedRequest.kt",
            "net/GuideApi.kt", "net/OkHttpGuideApi.kt",
        )) {
            val text = File(root, path).readText()
            assertEquals(emptyList<String>(), logging.findAll(text).map { it.value }.toList(), path)
        }
    }

    /** Item 5, typing on: the tap after the cannot_see retries run out opens no sheet and records nothing. */
    @Test
    fun aTapAfterCannotSeeRunsOutSendsTheStepAgain() {
        val rig = Rig()
        repeat(SessionMachine.MAX_CANNOT_SEE_RETRIES + 1) {
            rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.CANNOT_SEE, "Wait", bounds = null)) }
        }
        rig.type(words)
        rig.background.flush()
        rig.background.flush()
        repeat(SessionMachine.MAX_CANNOT_SEE_RETRIES) {
            rig.scheduler.advance(SessionMachine.CANNOT_SEE_RETRY_DELAY_MS)
            rig.background.flush()
        }
        assertEquals(Phase.NEED_USER, rig.controller.phase)
        val sent = rig.api.steps.size

        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId)) }
        rig.controller.onBubbleTapped()
        rig.background.flush()
        assertEquals(1, rig.sheet.opens)
        assertEquals(0, rig.recorder.starts)
        assertEquals(1, rig.api.textTurns.size)
        assertEquals(sent + 1, rig.api.steps.size)
        assertEquals(ConfirmedGoal("t-1", words), rig.api.steps.last().confirmedGoal)
        assertEquals(listOf(Language.EN), rig.api.createdFor)
        assertEquals(Phase.WAITING, rig.controller.phase)
    }

    /** Item 7: the bubble says "Listening" only while something records, not while the sheet waits. */
    @Test
    fun bubbleIsPlainUntilRecordingStarts() {
        val rig = Rig()
        rig.openSheet()
        assertEquals(Phase.LISTENING, rig.controller.phase)
        assertEquals(BubbleState.IDLE, rig.overlay.bubbles.last())
        rig.sheet.onTapToSpeak!!.invoke()
        assertEquals(BubbleState.LISTENING, rig.overlay.bubbles.last())
        rig.sheet.onDone!!.invoke()
        assertEquals(BubbleState.THINKING, rig.overlay.bubbles.last())

        // Path B with typing off (the microphone was blocked in the background): the same until "Tap to speak".
        val blocked = Rig(typing = false)
        blocked.recorder.startResults.addLast(StartResult.BLOCKED)
        blocked.controller.onBubbleTapped()
        assertEquals(1, blocked.sheet.opens)
        assertEquals(BubbleState.IDLE, blocked.overlay.bubbles.last())
        blocked.sheet.onTapToSpeak!!.invoke()
        assertEquals(BubbleState.LISTENING, blocked.overlay.bubbles.last())

        // Speaking at once, with no sheet, is still "Listening" from the tap.
        val direct = Rig(typing = false)
        direct.controller.onBubbleTapped()
        assertEquals(BubbleState.LISTENING, direct.overlay.bubbles.last())

        // A recording the system silences reopens the sheet, which waits again.
        val silenced = Rig(typing = false)
        silenced.controller.onBubbleTapped()
        silenced.recorder.onBlocked!!.invoke()
        assertEquals(1, silenced.sheet.opens)
        assertEquals(BubbleState.IDLE, silenced.overlay.bubbles.last())
    }

    /** Item 6: the open sheet's top edge reaches the overlay, which keeps the bubble off the sheet. */
    @Test
    fun theOpenSheetKeepsTheBubbleOffIt() {
        val rig = Rig()
        rig.openSheet()
        val report = rig.sheet.onSheetTop!!
        report(1_400)
        report(900) // the keyboard pushed the sheet up
        assertEquals(listOf<Int?>(1_400, 900), rig.overlay.sheetTops)

        rig.sheet.onTyped!!.invoke(words) // Send closes the sheet: the bubble goes back to its place
        assertEquals(listOf<Int?>(1_400, 900, null), rig.overlay.sheetTops)
        report(700) // a closed sheet reaches nothing
        assertEquals(listOf<Int?>(1_400, 900, null), rig.overlay.sheetTops)

        val cancelled = Rig()
        cancelled.openSheet()
        cancelled.sheet.onSheetTop!!.invoke(1_000)
        cancelled.sheet.onCancel!!.invoke()
        assertEquals(listOf<Int?>(1_000, null), cancelled.overlay.sheetTops)

        val stopped = Rig()
        stopped.openSheet()
        stopped.sheet.onSheetTop!!.invoke(1_000)
        stopped.controller.onStopRequested()
        assertEquals(listOf<Int?>(1_000, null), stopped.overlay.sheetTops)
    }

    /** Owner rule: Cancel in the sheet is a final end too. What was left on screen goes at once. */
    @Test
    fun cancelInTheSheetClearsWhatWasLeftOnScreen() {
        fun FakeOverlay.lastCaptionCall() = log.last { it == "instruction" || it == "clearInstruction" }
        val rig = Rig()
        rig.api.stepResults.addLast { ApiResult.Ok(response(it.stepId, StepStatus.NEED_USER, "Which song?", bounds = null)) }
        rig.type(words)
        rig.background.flush()
        rig.background.flush()
        assertEquals(Phase.NEED_USER, rig.controller.phase)
        assertEquals("instruction", rig.overlay.lastCaptionCall()) // NEED_USER is not final: its question stays

        rig.openSheet()
        rig.sheet.onCancel!!.invoke()
        assertEquals(Phase.IDLE, rig.controller.phase)
        assertEquals("clearInstruction", rig.overlay.lastCaptionCall())
        assertEquals(BubbleState.IDLE, rig.overlay.bubbles.last())
        assertEquals(listOf(true, false), rig.active)
    }
}
