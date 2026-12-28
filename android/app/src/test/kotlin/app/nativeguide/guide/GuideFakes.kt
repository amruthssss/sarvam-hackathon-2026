package app.nativeguide.guide

import app.nativeguide.audio.ListenSheetPort
import app.nativeguide.audio.PlayerPort
import app.nativeguide.audio.RecorderPort
import app.nativeguide.audio.StartResult
import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.Delivery
import app.nativeguide.core.contract.DoneWhen
import app.nativeguide.core.contract.DoneWhenKind
import app.nativeguide.core.contract.CancelStatus
import app.nativeguide.core.contract.CancelTranscriptionRequest
import app.nativeguide.core.contract.Language
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.StepRequest
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.contract.TranscribeRequest
import app.nativeguide.core.contract.TranscribeResponse
import app.nativeguide.core.contract.TranscribeStatus
import app.nativeguide.core.contract.UiElement
import app.nativeguide.core.screen.ScreenObservation
import app.nativeguide.core.screen.ScreenRead
import app.nativeguide.net.ApiResult
import app.nativeguide.net.GuideApi
import app.nativeguide.overlay.BubbleState
import app.nativeguide.overlay.ConfirmationLabels
import app.nativeguide.overlay.OverlayPort

// JVM fakes for every port of GuideController. They check the controller's coordination logic only;
// device behaviour (overlays, microphone, playback, accessibility events) is not verified here.

/** Runs tasks only when the test advances time; the clock is [now]. */
internal class ManualScheduler : Scheduler {
    private class Task(val at: Long, val seq: Long, val run: () -> Unit)

    var now = 0L
        private set
    private var seq = 0L
    private val tasks = mutableListOf<Task>()

    val pendingCount: Int get() = tasks.size

    override fun post(delayMs: Long, task: () -> Unit): Cancellable {
        val t = Task(now + delayMs, seq++, task)
        tasks += t
        return object : Cancellable {
            override fun cancel() {
                tasks.remove(t)
            }
        }
    }

    fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = tasks.filter { it.at <= end }.minWithOrNull(compareBy({ it.at }, { it.seq })) ?: break
            tasks.remove(next)
            now = next.at
            next.run()
        }
        now = end
    }
}

/**
 * The work runs at once (the request is issued when the controller asks), and its result is held
 * until the test delivers it with [runNext] or [flush], as if it were still in flight.
 */
internal class FakeBackground : Background {
    private val results = ArrayDeque<() -> Unit>()

    val inFlight: Int get() = results.size

    override fun <T> run(work: () -> T, onResult: (T) -> Unit) {
        val value = work()
        results.addLast { onResult(value) }
    }

    fun runNext() {
        results.removeFirst().invoke()
    }

    fun flush() {
        while (results.isNotEmpty()) runNext()
    }
}

internal class FakeApi : GuideApi {
    private var sessionNumber = 0
    val createdFor = mutableListOf<Language>()
    val createResults = ArrayDeque<ApiResult<String>>()

    val transcribes = mutableListOf<Pair<TranscribeRequest, ByteArray>>()
    val transcribeResults = ArrayDeque<(TranscribeRequest) -> ApiResult<TranscribeResponse>>()
    var transcript = "open settings"

    val cancels = mutableListOf<CancelTranscriptionRequest>()

    val steps = mutableListOf<StepRequest>()
    val stepResults = ArrayDeque<(StepRequest) -> ApiResult<StepResponse>>()

    override fun createSession(language: Language): ApiResult<String> {
        createdFor += language
        sessionNumber += 1
        return createResults.removeFirstOrNull() ?: ApiResult.Ok("s$sessionNumber")
    }

    override fun transcribe(request: TranscribeRequest, wav: ByteArray): ApiResult<TranscribeResponse> {
        transcribes += request to wav
        val scripted = transcribeResults.removeFirstOrNull()
        return scripted?.invoke(request) ?: heard(request.transcriptionId, transcript)
    }

    override fun cancelTranscription(request: CancelTranscriptionRequest): ApiResult<CancelStatus> {
        cancels += request
        return ApiResult.Ok(CancelStatus.CANCELLED)
    }

    override fun step(request: StepRequest): ApiResult<StepResponse> {
        steps += request
        val scripted = stepResults.removeFirstOrNull()
        return scripted?.invoke(request) ?: ApiResult.Ok(response(request.stepId))
    }
}

internal fun heard(id: String, text: String): ApiResult<TranscribeResponse> =
    ApiResult.Ok(TranscribeResponse(TranscribeStatus.HEARD, id, text))

internal fun transcribeStatus(status: TranscribeStatus): (TranscribeRequest) -> ApiResult<TranscribeResponse> =
    { ApiResult.Ok(TranscribeResponse(status, it.transcriptionId, null)) }

internal class FakeRecorder : RecorderPort {
    var supported = true
    var permission = true
    val startResults = ArrayDeque<StartResult>()
    var starts = 0
    var stops = 0
    var discards = 0
    var onCapReached: (() -> Unit)? = null
    var onBlocked: (() -> Unit)? = null
    var onFailed: (() -> Unit)? = null
    var onStopped: ((ByteArray?) -> Unit)? = null

    /** Shared with other fakes to check call order across ports. */
    var order: MutableList<String> = mutableListOf()

    override fun isSupported(): Boolean = supported

    override fun hasPermission(): Boolean = permission

    override fun start(onCapReached: () -> Unit, onBlocked: () -> Unit, onFailed: () -> Unit): StartResult {
        starts += 1
        order += "recorder.start"
        this.onCapReached = onCapReached
        this.onBlocked = onBlocked
        this.onFailed = onFailed
        return startResults.removeFirstOrNull() ?: StartResult.RECORDING
    }

    override fun stop(onStopped: (ByteArray?) -> Unit) {
        stops += 1
        this.onStopped = onStopped
    }

    override fun discard() {
        discards += 1
    }

    /** Delivers the pending stop's result, as the real recorder does later on the main thread. */
    fun deliver(wav: ByteArray?) {
        val callback = checkNotNull(onStopped) { "no stop is pending" }
        onStopped = null
        callback(wav)
    }
}

internal class FakeSheet : ListenSheetPort {
    var opens = 0
    var closes = 0
    var onShown: (() -> Unit)? = null
    var onTapToSpeak: (() -> Unit)? = null
    var onDone: (() -> Unit)? = null
    var onCancel: (() -> Unit)? = null

    override fun open(onShown: () -> Unit, onTapToSpeak: () -> Unit, onDone: () -> Unit, onCancel: () -> Unit) {
        opens += 1
        this.onShown = onShown
        this.onTapToSpeak = onTapToSpeak
        this.onDone = onDone
        this.onCancel = onCancel
    }

    override fun close() {
        closes += 1
    }
}

internal class FakePlayer : PlayerPort {
    val plays = mutableListOf<ByteArray>()
    val onEnded = mutableListOf<() -> Unit>()
    var duration: Int? = 2_000
    var stops = 0
    var tones = 0

    /** Shared with other fakes to check call order across ports. */
    var order: MutableList<String> = mutableListOf()

    override fun play(mp3: ByteArray, onEnded: () -> Unit): Int? {
        plays += mp3
        this.onEnded += onEnded
        return duration
    }

    override fun stop() {
        stops += 1
        order += "player.stop"
    }

    override fun thinkingTone() {
        tones += 1
    }
}

internal class Confirmation(
    val transcript: String,
    val labels: ConfirmationLabels,
    val onConfirm: () -> Unit,
    val onReject: () -> Unit,
)

/** Records every call in order in [log]. */
internal class FakeOverlay : OverlayPort {
    val log = mutableListOf<String>()
    val bubbles = mutableListOf<BubbleState>()
    val instructions = mutableListOf<Pair<String, Boolean>>()
    val highlights = mutableListOf<Bounds>()
    val confirmations = mutableListOf<Confirmation>()
    val voiceMessages = mutableListOf<String>()

    fun count(entry: String): Int = log.count { it == entry }

    override fun showBubble(state: BubbleState) {
        bubbles += state
        log += "bubble:$state"
    }

    override fun showInstruction(text: String, prominent: Boolean) {
        instructions += text to prominent
        log += "instruction"
    }

    override fun clearInstruction() {
        log += "clearInstruction"
    }

    override fun highlight(bounds: Bounds) {
        highlights += bounds
        log += "highlight"
    }

    override fun clearHighlight() {
        log += "clearHighlight"
    }

    override fun showConnectionProblem() {
        log += "connectionProblem"
    }

    override fun showMicrophoneProblem() {
        log += "micProblem"
    }

    override fun showVoiceUnsupported() {
        log += "voiceUnsupported"
    }

    override fun showGoalConfirmation(
        transcript: String,
        labels: ConfirmationLabels,
        onConfirm: () -> Unit,
        onReject: () -> Unit,
    ) {
        confirmations += Confirmation(transcript, labels, onConfirm, onReject)
        log += "confirmation"
    }

    override fun clearGoalConfirmation() {
        log += "clearConfirmation"
    }

    override fun showVoiceMessage(text: String) {
        voiceMessages += text
        log += "voice"
    }

    override fun removeAll() {
        log += "removeAll"
    }
}

internal class FakeScreen(var next: ScreenObservation) : ScreenPort {
    var reads = 0
    val readTimes = mutableListOf<Long>()
    var clock: () -> Long = { 0L }

    override fun read(): ScreenObservation {
        reads += 1
        readTimes += clock()
        return next
    }
}

internal const val OWN = "in.nativeguide.app"
internal const val SETTINGS = "com.android.settings"
internal val TARGET = Bounds(10, 20, 110, 120)

internal fun screen(packageName: String, vararg labels: String): ScreenRead = ScreenRead(
    ScreenSnapshot(
        packageName,
        null,
        elements = labels.mapIndexed { i, label ->
            UiElement("e${i + 1}", "button", label, null, Bounds(0, i * 100, 100, i * 100 + 90), true)
        },
    ),
    passwordFieldVisible = false,
    complete = true,
)

internal val SCREEN_A = screen(SETTINGS, "Wi-Fi", "Bluetooth")
internal val SCREEN_B = screen(SETTINGS, "Network name", "Password hint")

/** A step response; spoken when [audio] is given, text-only otherwise. */
internal fun response(
    stepId: String,
    status: StepStatus = StepStatus.NEXT_STEP,
    instruction: String = "Tap Wi-Fi",
    bounds: Bounds? = TARGET,
    audio: String? = null,
    doneWhen: DoneWhen? = DoneWhen(DoneWhenKind.SCREEN_CHANGED),
): StepResponse = StepResponse(
    status = status,
    stepId = stepId,
    elementId = if (bounds != null) "e1" else null,
    bounds = bounds,
    instruction = instruction,
    doneWhen = doneWhen,
    audioMp3B64 = audio,
    delivery = if (audio != null) Delivery.SPOKEN else Delivery.TEXT_ONLY,
)
