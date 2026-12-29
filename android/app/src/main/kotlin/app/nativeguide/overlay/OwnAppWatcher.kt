package app.nativeguide.overlay

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Feature G: tells when the person opens NativeGuide, so a bubble they dragged away comes back. The
 * service runs in the app's own process, so its screens' lifecycle reaches it here; no accessibility
 * event is needed (none is subscribed while idle) and nothing about other apps is seen. Main thread.
 */
internal class OwnAppWatcher(private val application: Application, private val onOpened: () -> Unit) {
    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) = onOpened()

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityStarted(activity: Activity) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    fun start() = application.registerActivityLifecycleCallbacks(callbacks)

    fun stop() = application.unregisterActivityLifecycleCallbacks(callbacks)
}
