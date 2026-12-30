package app.nativeguide.service

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import app.nativeguide.apps.AppNames
import app.nativeguide.audio.AndroidListenSheet
import app.nativeguide.audio.AndroidPlayer
import app.nativeguide.audio.AndroidRecorder
import app.nativeguide.core.screen.ScreenObservation
import app.nativeguide.core.session.SessionMachine
import app.nativeguide.guide.Background
import app.nativeguide.guide.Cancellable
import app.nativeguide.guide.GuideController
import app.nativeguide.guide.ScreenPort
import app.nativeguide.guide.Scheduler
import app.nativeguide.guide.WindowProbe
import app.nativeguide.net.OkHttpGuideApi
import app.nativeguide.overlay.BubbleState
import app.nativeguide.overlay.OverlayManager
import app.nativeguide.overlay.OwnAppWatcher
import app.nativeguide.screen.ScreenReader
import app.nativeguide.settings.SettingsStore
import app.nativeguide.typing.TypeForMe
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Connects the guide loop to the phone. It reads windows and draws overlays; its one action on the
 * screen is [TypeForMe] filling a text box after the user taps "Type it for me" for that step (A4).
 * While idle it subscribes to no events, and it reads the screen only through the controller, which
 * reads nothing before the session's first confirmed goal (P3-L). After the final step, reads go on
 * only for the short window its answer stays on screen, in the same app only; they stop on another
 * app, a protected window, the read timer or the next tap. The controller and every read
 * run on the main thread (P3-I); network calls run on one background thread. No foreground service is
 * started (P3-K). Nothing here is logged.
 */
class GuideAccessibilityService : AccessibilityService() {
    private var guide: GuideController? = null
    private var overlay: OverlayManager? = null
    private var executor: ExecutorService? = null

    /** Feature G: brings back a bubble the person dragged away when they open NativeGuide. */
    private var ownApp: OwnAppWatcher? = null

    private val buttonCallback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) {
            // Feature G: a hidden bubble comes back first, so the person sees it listen.
            overlay?.restoreBubble()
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
            onDragClose = { guide?.onBubbleClosed() },
        )
        overlay = overlays
        ownApp = OwnAppWatcher(application) { overlay?.restoreBubble() }.also { it.start() }
        guide = GuideController(
            machine = SessionMachine { UUID.randomUUID().toString() },
            // Read at each use, so a settings change applies without restarting the service. Built on the
            // main thread, so the key is passed as a reader: the client opens it only when it sends, on the
            // background thread, and the vault reopens it only after it changes. It goes, with the install
            // id, only to the configured backend (A6).
            api = {
                settings.load()?.let {
                    OkHttpGuideApi(
                        it.baseUrl,
                        it.demoToken,
                        httpClient,
                        sarvamKey = settings.sarvamKey::load,
                        installId = settings.installId.get(),
                        // v2-C: the app names the person let NativeGuide know, read per step; none until they opt in.
                        installedApps = settings.installedApps::apps,
                    )
                }
            },
            language = settings::language,
            screen = object : ScreenPort {
                override fun read(): ScreenObservation = reader.read()

                override fun activeWindow(): WindowProbe = reader.activeWindow()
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
            // A4: the only action on another app, ACTION_SET_TEXT, after "Type it for me". Its own
            // copy of the deny list loads the same way, throwing rather than typing without it.
            typeCard = overlays,
            typer = TypeForMe(this, ScreenReader.loadDenyList(this)),
            // Spec 14.1: read at each turn, so the home screen's switch applies at once.
            typedRequests = settings.typedRequests::get,
            // P-AN: nothing is read, heard or sent before the person agrees to the privacy notice.
            consented = settings.consent::agreed,
            // 30 Dec: "Tap Chrome" is done when Chrome opens. Names stay on the phone, for the verdict only.
            appNames = { app -> AppNames.of(packageManager, app) },
        )
        subscribe(false)
        accessibilityButtonController.registerAccessibilityButtonCallback(buttonCallback)
        overlays.showBubble(BubbleState.IDLE)
    }

    /**
     * Events reach the service only from a session's first confirmed goal until it ends, and after the
     * final step only while its answer stays on screen in the same app (until another app, a protected
     * window, the read timer or the next tap).
     */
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
        ownApp?.stop()
        ownApp = null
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
