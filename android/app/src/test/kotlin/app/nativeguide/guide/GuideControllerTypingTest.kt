package app.nativeguide.guide

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.DoneWhen
import app.nativeguide.core.contract.DoneWhenKind
import app.nativeguide.core.contract.Language
import app.nativeguide.core.contract.LastStep
import app.nativeguide.core.contract.StepAction
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.StepResult
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.screen.BlockKind
import app.nativeguide.core.screen.Blocked
import app.nativeguide.core.session.Phase
import app.nativeguide.core.session.SessionMachine
import app.nativeguide.net.ApiResult
import app.nativeguide.overlay.TypeCardContent
import app.nativeguide.overlay.TypeCardPort
import app.nativeguide.typing.Typer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A4: typing help with consent, as the controller runs it. A type step shows its words with "I'll
 * type it" and "Type it for me"; only that tap, for that step, lets the phone fill the field. JVM
 * tests with fakes: the card's look and the real fill are device behaviour, not verified here.
 */
class GuideControllerTypingTest {
    private val wav = byteArrayOf(82, 73, 70, 70, 1, 2, 3, 4)

    private class Offer(val content: TypeCardContent, val onTypeMyself: () -> Unit, val onTypeForMe: () -> Unit)

    private class Done(val content: TypeCardContent, val notice: String?, val onDone: () -> Unit)

    private class FakeTypeCard : TypeCardPort {
        val offers = mutableListOf<Offer>()
        val dones = mutableListOf<Done>()
        var clears = 0

        override fun showTypeOffer(content: TypeCardContent, onTypeMyself: () -> Unit, onTypeForMe: () -> Unit) {
            offers += Offer(content, onTypeMyself, onTypeForMe)
        }

        override fun showTypeDone(content: TypeCardContent, notice: String?, onDone: () -> Unit) {
            dones += Done(content, notice, onDone)
        }

        override fun clearTypeCard() {
            clears += 1
        }
    }

    private class FakeTyper : Typer {
        val fills = mutableListOf<Triple<String, Bounds, String>>()
        var result = true

        override fun fill(stepPackage: String, stepBounds: Bounds, words: String): Boolean {
            fills += Triple(stepPackage, stepBounds, words)
            return result
        }
    }

    private class Rig(var language: Language = Language.EN) {
        val scheduler = ManualScheduler()
        val background = FakeBackground()
        val api = FakeApi()
        val screen = FakeScreen(SCREEN_A).also { s -> s.clock = { scheduler.now } }
        val recorder = FakeRecorder()
        val overlay = FakeOverlay()
        val typeCard = FakeTypeCard()
        val typer = FakeTyper()
        private var stepNumber = 0
        private var transcriptionNumber = 0
        val controller = GuideController(
            machine = SessionMachine { "step-${++stepNumber}" },
            api = { api },
            language = { language },
            screen = screen,
            recorder = recorder,
            sheet = FakeSheet(),
            player = FakePlayer(),
            overlay = overlay,
            scheduler = scheduler,
            background = background,
            clock = { scheduler.now },
            newTranscriptionId = { "t-${++transcriptionNumber}" },
            ownPackage = OWN,
            onActiveChanged = { },
            typeCard = typeCard,
            typer = typer,
        )

        /** From IDLE to the presented first step: [first] answers the confirming request. */
        fun toStep(audio: ByteArray, first: (String) -> StepResponse) {
            controller.onBubbleTapped()
            controller.onBubbleTapped()
            recorder.deliver(audio)
            background.flush()
            api.stepResults.addLast { ApiResult.Ok(first(it.stepId)) }
            overlay.confirmations.last().onConfirm()
            background.flush()
        }

        /** The next step request is answered with [next]. */
        fun thenAnswer(next: (String) -> StepResponse) {
            api.stepResults.addLast { ApiResult.Ok(next(it.stepId)) }
        }

        fun settleOn(read: app.nativeguide.core.screen.ScreenObservation) {
            screen.next = read
            controller.onScreenEvent(SETTINGS)
            scheduler.advance(GuideController.SETTLE_QUIET_MS)
            background.flush()
        }
    }

    private fun typeStep(
        stepId: String,
        words: String? = "cooking videos",
        action: StepAction? = StepAction.TYPE,
    ) = StepResponse(
        status = StepStatus.NEXT_STEP,
        stepId = stepId,
        elementId = "e1",
        bounds = TARGET,
        instruction = "Type the words in the search box",
        doneWhen = DoneWhen(DoneWhenKind.SCREEN_CHANGED),
        action = action,
        textToType = words,
    )

    @Test
    fun consentIsPerStep() {
        val rig = Rig()
        rig.toStep(wav) { typeStep(it) }
        val first = rig.typeCard.offers.single()
        assertEquals("cooking videos", first.content.words)
        assertEquals("Type the words in the search box", first.content.instruction)
        assertEquals(TARGET, first.content.field)
        assertEquals(SETTINGS, first.content.stepPackage)
        assertEquals("I'll type it", first.content.labels.typeItMyself)
        assertEquals("Type it for me", first.content.labels.typeItForMe)
        assertTrue(rig.typer.fills.isEmpty(), "nothing is typed before the person chooses")

        rig.thenAnswer { typeStep(it, words = "news") }
        first.onTypeForMe()
        // The step's app goes with the fill: nothing is typed into another app in front.
        assertEquals(listOf(Triple(SETTINGS, TARGET, "cooking videos")), rig.typer.fills)
        rig.scheduler.advance(SessionMachine.AFTER_TYPING_READ_DELAY_MS) // Feature H: read once suggestions can show
        assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep)
        rig.background.flush()

        // The next type step asks again: the consent was for step-1 only.
        assertEquals(2, rig.typeCard.offers.size)
        assertEquals("news", rig.typeCard.offers.last().content.words)
        assertEquals(1, rig.typer.fills.size)
        // The first step's button is dead: it types nothing and reports nothing.
        first.onTypeForMe()
        first.onTypeMyself()
        assertEquals(1, rig.typer.fills.size)
        assertEquals(2, rig.api.steps.size)
        assertTrue(rig.typeCard.dones.isEmpty())
    }

    /**
     * Feature H: typing "airport" brings a list of places a moment later. The next step is asked only
     * after [SessionMachine.AFTER_TYPING_READ_DELAY_MS], so its read shows the list and the guide can
     * say which one to choose. Nothing is read or sent the moment the words go in.
     */
    @Test
    fun theNextStepSeesTheSuggestionsTheFillBrings() {
        val rig = Rig()
        rig.toStep(wav) { typeStep(it, words = "airport") }
        val reads = rig.screen.reads
        rig.thenAnswer { response(it) }
        rig.typeCard.offers.single().onTypeForMe()
        assertEquals(listOf(Triple(SETTINGS, TARGET, "airport")), rig.typer.fills)
        assertEquals(1, rig.api.steps.size, "nothing is asked the moment the words go in")
        assertEquals(reads, rig.screen.reads, "nor is the screen read before the list can show")
        assertEquals(Phase.THINKING, rig.controller.phase)

        val listed = screen(SETTINGS, "airport", "Kempegowda International Airport", "Airport Road")
        rig.screen.next = listed
        rig.scheduler.advance(SessionMachine.AFTER_TYPING_READ_DELAY_MS - 1)
        assertEquals(1, rig.api.steps.size)
        rig.scheduler.advance(1)
        rig.background.flush()
        assertEquals(2, rig.api.steps.size)
        assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep)
        assertEquals(listed.snapshot, rig.api.steps.last().screen)
    }

    @Test
    fun refusedTypingAsksThePersonToTypeIt() {
        val rig = Rig()
        rig.typer.result = false
        rig.toStep(wav) { typeStep(it) }
        val highlightsBefore = rig.overlay.highlights.size
        rig.typeCard.offers.single().onTypeForMe()
        assertEquals(1, rig.typer.fills.size)
        assertEquals(1, rig.api.steps.size, "a refused fill reports nothing")
        assertEquals(Phase.WAITING, rig.controller.phase)
        val done = rig.typeCard.dones.single()
        assertEquals("Please type it yourself.", done.notice)
        assertEquals("cooking videos", done.content.words)
        assertEquals(0, rig.overlay.count("clearHighlight"), "the field stays highlighted")
        assertEquals(highlightsBefore, rig.overlay.highlights.size)

        done.onDone()
        rig.scheduler.advance(SessionMachine.AFTER_TYPING_READ_DELAY_MS) // Feature H: read once suggestions can show
        assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep)
        done.onDone() // a second tap reports nothing more
        assertEquals(2, rig.api.steps.size)
    }

    /** m-4: while a typing card shows, a screen event lays the bubble out again: a keyboard opened later is kept clear. */
    @Test
    fun aScreenEventWhileTheCardShowsLaysTheBubbleOutAgain() {
        val rig = Rig()
        rig.toStep(wav) { typeStep(it) }
        rig.typeCard.offers.single().onTypeMyself()
        val bubbles = rig.overlay.bubbles.size
        rig.controller.onScreenEvent(SETTINGS) // the person taps the field and the keyboard opens
        assertEquals(bubbles + 1, rig.overlay.bubbles.size)

        val plain = Rig() // no card: events leave the bubble alone
        plain.toStep(wav) { typeStep(it, words = null, action = null) }
        val before = plain.overlay.bubbles.size
        plain.controller.onScreenEvent(SETTINGS)
        assertEquals(before, plain.overlay.bubbles.size)
    }

    @Test
    fun illTypeItShowsDoneAndTypesNothing() {
        val rig = Rig(Language.HI)
        rig.toStep(wav) { typeStep(it) }
        rig.typeCard.offers.single().onTypeMyself()
        val done = rig.typeCard.dones.single()
        assertNull(done.notice)
        assertEquals("हो गया", done.content.labels.done)
        assertTrue(rig.typer.fills.isEmpty())
        assertEquals(1, rig.api.steps.size)
        done.onDone()
        assertEquals(Phase.THINKING, rig.controller.phase)
        rig.scheduler.advance(SessionMachine.AFTER_TYPING_READ_DELAY_MS) // Feature H: read once suggestions can show
        assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep)
    }

    @Test
    fun onlyATypeStepWithWordsGetsTheCard() {
        val noWords = Rig()
        noWords.toStep(wav) { typeStep(it, words = null) }
        assertTrue(noWords.typeCard.offers.isEmpty())

        val tap = Rig()
        tap.toStep(wav) { typeStep(it, action = StepAction.TAP) }
        assertTrue(tap.typeCard.offers.isEmpty())

        val userInput = Rig()
        userInput.toStep(wav) { typeStep(it).copy(status = StepStatus.USER_INPUT) }
        assertTrue(userInput.typeCard.offers.isEmpty())
    }

    /** Fix round 1 (Important 2): some apps send on a line break, so such words are never offered. */
    @Test
    fun wordsWithALineBreakAreNeverOffered() {
        for (words in listOf("news\n", "news\r", "a\tb", "cooking\u2028videos")) {
            val rig = Rig()
            rig.toStep(wav) { typeStep(it, words = words) }
            assertTrue(rig.typeCard.offers.isEmpty(), words)
            assertEquals(Phase.WAITING, rig.controller.phase) // the step itself is still shown
        }
    }

    /**
     * Ruling after fix round 2: a zero-width joiner or non-joiner in an Indic spelling only shapes
     * the letters, so the card shows the same words, and they are offered and typed exactly.
     */
    @Test
    fun wordsWithZeroWidthJoinerInIndicSpellingAreOffered() {
        for (words in listOf("എന്\u200Dറെ പാട്ടുകൾ", "ಕನ್\u200Cನಡ ಹಾಡುಗಳು", "ಕನ್\u200Dನಡ")) {
            val rig = Rig()
            rig.toStep(wav) { typeStep(it, words = words) }
            val offer = rig.typeCard.offers.singleOrNull()
            assertTrue(offer != null, words.codePoints().toArray().joinToString { "U+%04X".format(it) })
            assertEquals(words, offer!!.content.words)
            offer.onTypeForMe()
            assertEquals(listOf(Triple(SETTINGS, TARGET, words)), rig.typer.fills)
        }
    }

    /**
     * Fix round 1 (Minor 1): while a protected window covers the step the card is hidden, so a tap
     * cannot fill whatever lies at the bounds then. When the step comes back, it is offered afresh.
     */
    @Test
    fun cardHiddenWhileBlocked() {
        val rig = Rig()
        rig.toStep(wav) { typeStep(it) }
        val before = rig.typeCard.offers.single()
        val clears = rig.typeCard.clears
        rig.settleOn(Blocked(BlockKind.SYSTEM_UI)) // the notification shade opened
        assertTrue(rig.typeCard.clears > clears)
        before.onTypeForMe() // the hidden card's button does nothing
        assertTrue(rig.typer.fills.isEmpty())

        rig.settleOn(SCREEN_A) // closed again, nothing changed
        assertEquals(Phase.WAITING, rig.controller.phase)
        val again = rig.typeCard.offers.last()
        assertEquals(2, rig.typeCard.offers.size)
        again.onTypeForMe()
        assertEquals(1, rig.typer.fills.size)
        rig.scheduler.advance(SessionMachine.AFTER_TYPING_READ_DELAY_MS) // Feature H: read once suggestions can show
        assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep)
    }

    /**
     * "I'll type it" asks nothing of the phone, so after a block the person gets their Done button
     * back, not the offer: only "Type it for me" is asked afresh.
     */
    @Test
    fun typingItYourselfSurvivesABlock() {
        val rig = Rig()
        rig.toStep(wav) { typeStep(it) }
        rig.typeCard.offers.single().onTypeMyself()
        rig.settleOn(Blocked(BlockKind.KEYGUARD))
        rig.typeCard.dones.single().onDone() // hidden: does nothing
        assertEquals(1, rig.api.steps.size)
        rig.settleOn(SCREEN_A)
        assertEquals(1, rig.typeCard.offers.size)
        assertEquals(2, rig.typeCard.dones.size)
        rig.typeCard.dones.last().onDone()
        rig.scheduler.advance(SessionMachine.AFTER_TYPING_READ_DELAY_MS) // Feature H: read once suggestions can show
        assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep)
        assertTrue(rig.typer.fills.isEmpty())
    }

    @Test
    fun theCardGoesWhenTheStepEnds() {
        val rig = Rig()
        rig.toStep(wav) { typeStep(it) }
        assertEquals(1, rig.typeCard.offers.size)
        val clearsWhileShown = rig.typeCard.clears
        rig.settleOn(SCREEN_B) // the person typed and the screen changed
        assertEquals(LastStep("step-1", StepResult.DONE), rig.api.steps.last().lastStep)
        assertTrue(rig.typeCard.clears > clearsWhileShown)

        val stopped = Rig()
        stopped.toStep(wav) { typeStep(it) }
        val before = stopped.typeCard.clears
        stopped.controller.onStopRequested()
        assertTrue(stopped.typeCard.clears > before)
        stopped.typeCard.offers.single().onTypeForMe() // too late: the session ended
        assertTrue(stopped.typer.fills.isEmpty())
    }
}
