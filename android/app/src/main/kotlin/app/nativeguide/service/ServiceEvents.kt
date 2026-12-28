package app.nativeguide.service

import android.view.accessibility.AccessibilityEvent

/**
 * The accessibility events the service subscribes to. While idle it subscribes to none, so nothing
 * about the screen reaches it; events are subscribed only from a session's first confirmed goal until
 * the session ends (P3-L).
 */
object ServiceEvents {
    fun typesFor(active: Boolean): Int =
        if (active) AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED else 0
}
