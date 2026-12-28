package app.nativeguide.service

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import app.nativeguide.audio.AndroidListenSheet
import app.nativeguide.audio.AndroidPlayer
import app.nativeguide.audio.AndroidRecorder
import app.nativeguide.core.contract.Language
import app.nativeguide.core.screen.ScreenObservation
import app.nativeguide.core.session.SessionMachine
import app.nativeguide.guide.Background
import app.nativeguide.guide.Cancellable
import app.nativeguide.guide.GuideController
import app.nativeguide.guide.ScreenPort
import app.nativeguide.guide.Scheduler
import app.nativeguide.net.OkHttpGuideApi
import app.nativeguide.overlay.BubbleState
import app.nativeguide.overlay.OverlayManager
import app.nativeguide.screen.ScreenReader
import app.nativeguide.settings.SettingsStore
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Connects the guide loop to the phone. It only reads windows and draws overlays; it never acts on the
 * screen. While idle it subscribes to no events, and it reads the screen only through the controller,
 * which reads nothing before the session's first confirmed goal (P3-L). The controller and every read
 * run on the main thread (P3-I); network calls run on one background thread. No foreground service is
 * started (P3-K). Nothing here is logged.
 */
class GuideAccessibilityService : AccessibilityService() {
    private var guide: GuideController? = null
    private var overlay: OverlayManager? = null
    private var executor: ExecutorService? = null

    private val buttonCallback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) {
            guide?.onBubbleTapped()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val main = Handler(mainLooper)
        val background = Executors.newSingleThreadExecutor()
        executor = background
        // Loaded once; it throws rather than let the service run without the list (P3-B).
        val reader = ScreenReader(this, ScreenReader.loadDenyList(this))
        val settings = SettingsStore(this)
        val httpClient = OkHttpGuideApi.defaultClient()
        val overlays = OverlayManager(
            this,
            onTap = { guide?.onBubbleTapped() },
            onLongPress = { guide?.onStopRequested() },
        )
        overlay = overlays
        guide = GuideController(
            machine = SessionMachine { UUID.randomUUID().toString() },
            // Read at each use, so a settings change applies without restarting the service.
            api = { settings.load()?.let { OkHttpGuideApi(it.baseUrl, it.demoToken, httpClient) } },
            language = { settings.load()?.language ?: Language.EN },
            screen = object : ScreenPort {
                override fun read(): ScreenObservation = reader.read()
            },
            recorder = AndroidRecorder(this),
            sheet = AndroidListenSheet(this),
            player = AndroidPlayer(this),
            overlay = overlays,
            scheduler = HandlerScheduler(main),
            background = ExecutorBackground(background, main),
            clock = SystemClock::elapsedRealtime,
            newTranscriptionId = { UUID.randomUUID().toString() },
            ownPackage = packageName,
            onActiveChanged = ::subscribe,
        )
        subscribe(false)
        accessibilityButtonController.registerAccessibilityButtonCallback(buttonCallback)
        overlays.showBubble(BubbleState.IDLE)
    }

    /** Events reach the service only from a session's first confirmed goal until it ends. */
    private fun subscribe(active: Boolean) {
        val info = serviceInfo ?: return
        info.eventTypes = ServiceEvents.typesFor(active)
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Only the package name is taken from an event; the controller decides whether to read.
        guide?.onScreenEvent(event.packageName?.toString())
    }

    /**
     * Interrupting the feedback ends the session, as the service stopping does. The service itself
     * keeps running, so its background thread stays and the bubble is shown again.
     */
    override fun onInterrupt() {
        val controller = guide ?: return
        controller.onServiceStopping()
        overlay?.showBubble(BubbleState.IDLE)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutDown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutDown()
        super.onDestroy()
    }

    /**
     * Stops the microphone, overlays, timers, the listening sheet and playback without waiting for any
     * thread (Review Focus 3). Calls already running finish on their own; their results are dropped.
     */
    private fun shutDown() {
        val controller = guide ?: return
        guide = null
        overlay = null
        controller.onServiceStopping()
        accessibilityButtonController.unregisterAccessibilityButtonCallback(buttonCallback)
        executor?.shutdown()
        executor = null
    }

    private class HandlerScheduler(private val handler: Handler) : Scheduler {
        override fun post(delayMs: Long, task: () -> Unit): Cancellable {
            val runnable = Runnable(task)
            handler.postDelayed(runnable, delayMs)
            return object : Cancellable {
                override fun cancel() = handler.removeCallbacks(runnable)
            }
        }
    }

    /** One background thread; each result is posted back to the main thread. */
    private class ExecutorBackground(private val executor: ExecutorService, private val main: Handler) : Background {
        override fun <T> run(work: () -> T, onResult: (T) -> Unit) {
            try {
                executor.execute {
                    val result = work()
                    main.post { onResult(result) }
                }
            } catch (_: RejectedExecutionException) {
                // The service has stopped: the work is dropped and nothing is delivered.
            }
        }
    }
}
