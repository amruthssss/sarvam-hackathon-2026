package app.nativeguide.overlay

import app.nativeguide.core.session.Phase

enum class BubbleState { IDLE, LISTENING, THINKING, SPEAKING, WAITING }

/**
 * Item 7: [recording] is false while the listen sheet waits for "Tap to speak". Nothing records then,
 * so the bubble is plain rather than "Listening".
 */
fun bubbleStateFor(phase: Phase, recording: Boolean = true): BubbleState = when (phase) {
    Phase.IDLE, Phase.DONE, Phase.NEED_USER -> BubbleState.IDLE
    Phase.LISTENING -> if (recording) BubbleState.LISTENING else BubbleState.IDLE
    Phase.THINKING -> BubbleState.THINKING
    Phase.SPEAKING -> BubbleState.SPEAKING
    Phase.WAITING -> BubbleState.WAITING
}
