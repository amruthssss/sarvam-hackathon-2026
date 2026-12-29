package app.nativeguide.audio

/**
 * Follow-up 1: when the sheet's own typing field asks for the keyboard. Asking before the window has
 * focus is ignored on some phones (after a rotation, especially), so the request waits for focus. It
 * asks once per field: a keyboard the person closed stays closed. A field that is gone asks for nothing.
 * Main thread only. [show] opens the keyboard for that field and nothing else.
 */
internal class KeyboardRequest(private val show: () -> Unit) {
    private var pending = true

    fun onAttached(windowHasFocus: Boolean) {
        if (windowHasFocus) fire()
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus) fire()
    }

    fun onDetached() {
        pending = false
    }

    private fun fire() {
        if (!pending) return
        pending = false
        show()
    }
}
