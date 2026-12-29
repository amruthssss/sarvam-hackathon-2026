package app.nativeguide.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Follow-up 1: when the typing field asks for the keyboard. Only the decision is tested here; whether a
 * keyboard really opens is device-only.
 */
class KeyboardRequestTest {
    private var shows = 0
    private val request = KeyboardRequest { shows++ }

    @Test
    fun opensAtOnceWhenTheWindowAlreadyHasFocus() {
        request.onAttached(windowHasFocus = true)
        assertEquals(1, shows)
    }

    @Test
    fun waitsForWindowFocusWhenItHasNoneYet() {
        // After a rotation, say: the new window gets focus only after the field is attached.
        request.onAttached(windowHasFocus = false)
        assertEquals(0, shows)
        request.onWindowFocusChanged(hasFocus = false)
        assertEquals(0, shows)
        request.onWindowFocusChanged(hasFocus = true)
        assertEquals(1, shows)
    }

    @Test
    fun opensOnceOnlySoAClosedKeyboardStaysClosed() {
        request.onAttached(windowHasFocus = true)
        request.onWindowFocusChanged(hasFocus = false) // the notification shade, say
        request.onWindowFocusChanged(hasFocus = true)
        request.onAttached(windowHasFocus = true)
        assertEquals(1, shows)
    }

    @Test
    fun aFieldThatIsGoneAsksForNothing() {
        request.onAttached(windowHasFocus = false)
        request.onDetached()
        request.onWindowFocusChanged(hasFocus = true)
        assertEquals(0, shows)
    }
}
