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
}
