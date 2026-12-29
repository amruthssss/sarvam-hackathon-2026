package app.nativeguide.overlay

import app.nativeguide.core.session.Phase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BubbleStateTest {
    @Test
    fun phaseMapping() {
        val expected = mapOf(
            Phase.IDLE to BubbleState.IDLE,
            Phase.LISTENING to BubbleState.LISTENING,
            Phase.THINKING to BubbleState.THINKING,
            Phase.SPEAKING to BubbleState.SPEAKING,
            Phase.WAITING to BubbleState.WAITING,
            Phase.DONE to BubbleState.IDLE,
            Phase.NEED_USER to BubbleState.IDLE,
        )
        assertEquals(expected, Phase.entries.associateWith { bubbleStateFor(it) })
    }

    /** Item 7: an open sheet waiting for "Tap to speak" records nothing, so the bubble is plain. */
    @Test
    fun listeningWithoutARecordingIsPlain() {
        assertEquals(BubbleState.IDLE, bubbleStateFor(Phase.LISTENING, recording = false))
        assertEquals(BubbleState.LISTENING, bubbleStateFor(Phase.LISTENING, recording = true))
        // Only the listening label depends on it.
        for (phase in Phase.entries - Phase.LISTENING) {
            assertEquals(bubbleStateFor(phase), bubbleStateFor(phase, recording = false), phase.name)
        }
    }
}
