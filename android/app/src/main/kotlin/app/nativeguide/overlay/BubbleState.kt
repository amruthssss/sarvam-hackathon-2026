package app.nativeguide.overlay

import app.nativeguide.core.session.Phase

enum class BubbleState { IDLE, LISTENING, THINKING, SPEAKING, WAITING }

fun bubbleStateFor(phase: Phase): BubbleState = when (phase) {
    Phase.IDLE, Phase.DONE, Phase.NEED_USER -> BubbleState.IDLE
    Phase.LISTENING -> BubbleState.LISTENING
    Phase.THINKING -> BubbleState.THINKING
    Phase.SPEAKING -> BubbleState.SPEAKING
    Phase.WAITING -> BubbleState.WAITING
}
