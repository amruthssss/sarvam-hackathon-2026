package app.nativeguide.typing

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.StepAction
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.session.ActiveStep
import app.nativeguide.core.session.Phase
import app.nativeguide.core.session.SessionState
import app.nativeguide.overlay.TypeCardContent
import app.nativeguide.overlay.TypeCardLabels
import app.nativeguide.overlay.TypeCardPort

/**
 * Fills the field at a step's bounds with the words, after re-reading and re-checking the screen
 * ([TypeForMe] on the phone). True only when the platform accepted the text; the field is never
 * read back.
 */
fun interface Typer {
    fun fill(stepPackage: String, stepBounds: Bounds, words: String): Boolean

    companion object {
        /** Types nothing: every "Type it for me" becomes "Please type it yourself". */
        val NONE = Typer { _, _, _ -> false }
    }
}

/**
 * A4: typing help with consent (rule 6 as changed). A type step on screen, a `next_step` with
 * action `type`, its words and its field's bounds, gets the typing card: the words, "I'll type it"
 * and "Type it for me". Consent is that tap, for that step only, and it is never remembered: the
 * next type step asks again. "Type it for me" fills the field once; when the platform accepts the
 * text, or the person taps "Done", the step is reported done. A refused or failed fill asks the
 * person to type the words themselves; the step's own ring still marks the field. The card goes
 * when its step ends. Plain Kotlin on the controller thread. The words are never logged.
 */
class TypingHelp(
    private val card: TypeCardPort,
    private val typer: Typer,
    private val labels: () -> TypeCardLabels,
    private val onDone: (stepId: String) -> Unit,
) {
    /** One showing of the card, for one step. Its buttons act only while it is the one shown. */
    private class Shown(val stepId: String, val content: TypeCardContent) {
        /** "I'll type it" or "Type it for me" was chosen: the choice is made once. */
        var chosen = false
    }

    private var shown: Shown? = null

    /** m-4: a typing card is up, so the bubble keeps clear of it and of a keyboard opened under it. */
    val cardShown: Boolean get() = shown != null

    /**
     * The step whose person is typing the words themselves, and the card's notice. "I'll type it"
     * asks nothing of the phone, so a card hidden by a block comes back as their Done button, not as
     * a new offer; only "Type it for me" is asked afresh.
     */
    private var typingThemselves: Pair<String, String?>? = null

    /** Called after every change of the session state. */
    fun onState(state: SessionState) {
        val active = typeStep(state)
        val step = active?.response
        val current = shown
        if (step != null && current?.stepId == step.stepId) return
        if (current != null) {
            shown = null
            card.clearTypeCard()
        }
        if (active == null || step == null) return
        val words = step.textToType ?: return
        val field = step.bounds ?: return
        val content = TypeCardContent(step.instruction, words, field, active.snapshot.packageName, labels())
        val offer = Shown(step.stepId, content)
        shown = offer
        val themselves = typingThemselves?.takeIf { it.first == step.stepId }
        typingThemselves = themselves
        if (themselves != null) {
            offer.chosen = true
            askToTypeIt(offer, themselves.second)
            return
        }
        card.showTypeOffer(offer.content, onTypeMyself = { typeMyself(offer) }, onTypeForMe = { typeForMe(offer) })
    }

    /**
     * The step being carried out when it is a type step the card can serve, else null. While a
     * protected window covers the step there is none: the card is hidden, so a tap cannot fill
     * whatever lies at the bounds then, and it is offered afresh when the step comes back. Words with
     * a line break or control character are never offered ([TypeCheck.wordsAllowed]).
     */
    private fun typeStep(state: SessionState): ActiveStep? {
        if (state.phase != Phase.SPEAKING && state.phase != Phase.WAITING) return null
        val active = state.active ?: return null
        if (active.blockedSinceMs != null) return null
        val step = active.response
        val words = step.textToType ?: return null
        val offered = step.status == StepStatus.NEXT_STEP && step.action == StepAction.TYPE &&
            step.bounds != null && TypeCheck.wordsAllowed(words)
        return active.takeIf { offered }
    }

    private fun typeForMe(offer: Shown) {
        if (!choose(offer)) return
        if (typer.fill(offer.content.stepPackage, offer.content.field, offer.content.words)) {
            finish(offer)
        } else {
            askToTypeIt(offer, notice = offer.content.labels.typeItYourself)
        }
    }

    private fun typeMyself(offer: Shown) {
        if (choose(offer)) askToTypeIt(offer, notice = null)
    }

    /** True once, for the card on screen: a late or repeated tap does nothing. */
    private fun choose(offer: Shown): Boolean {
        if (shown !== offer || offer.chosen) return false
        offer.chosen = true
        return true
    }

    private fun askToTypeIt(offer: Shown, notice: String?) {
        typingThemselves = offer.stepId to notice
        card.showTypeDone(offer.content, notice) { if (shown === offer) finish(offer) }
    }

    private fun finish(offer: Shown) {
        shown = null
        typingThemselves = null
        card.clearTypeCard()
        onDone(offer.stepId)
    }
}
