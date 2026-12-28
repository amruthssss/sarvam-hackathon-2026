package app.nativeguide.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Idle subscribes to no events; a session subscribes to window state and content changes only. */
class ServiceEventsTest {
    @Test
    fun idleSubscribesToNothing() {
        assertEquals(0, ServiceEvents.typesFor(false))
    }

    @Test
    fun activeSubscribesToWindowStateAndContentChanges() {
        assertEquals(0x820, ServiceEvents.typesFor(true))
    }
}
