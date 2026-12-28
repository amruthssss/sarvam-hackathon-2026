package app.nativeguide.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PlaybackWatchdogTest {
    @Test
    fun timeoutIsTheDurationPlusGraceOrTheUnknownDefault() {
        assertEquals(7_000L, PlaybackWatchdog.timeoutMs(4_000))
        assertEquals(33_000L, PlaybackWatchdog.timeoutMs(null))
        assertEquals(33_000L, PlaybackWatchdog.timeoutMs(0))
        assertEquals(33_000L, PlaybackWatchdog.timeoutMs(-1))
    }
}
