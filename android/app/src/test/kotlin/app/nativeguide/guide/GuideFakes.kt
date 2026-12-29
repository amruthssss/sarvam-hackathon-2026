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
import app.nativeguide.core.audio.EndOfSpeech
import app.nativeguide.core.screen.Blocked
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

    /** Spec 14.2: typed turns, and scripted answers to them; unscripted, the words are heard as typed. */
    val textTurns = mutableListOf<TextTurnCall>()
    val textTurnResults = ArrayDeque<(TextTurnCall) -> ApiResult<TranscribeResponse>>()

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

    override fun textTurn(sessionId: String, transcriptionId: String, language: Language, text: String): ApiResult<TranscribeResponse> {
        val call = TextTurnCall(sessionId, transcriptionId, language, text)
        textTurns += call
        return textTurnResults.removeFirstOrNull()?.invoke(call) ?: heard(transcriptionId, text)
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

internal data class TextTurnCall(val sessionId: String, val transcriptionId: String, val language: Language, val text: String)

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

    /** Feature A: where the recording reports that listening should end by itself. */
    var onEndOfSpeech: ((EndOfSpeech) -> Unit)? = null
    var onStopped: ((ByteArray?) -> Unit)? = null

    /** Shared with other fakes to check call order across ports. */
    var order: MutableList<String> = mutableListOf()

    override fun isSupported(): Boolean = supported

    override fun hasPermission(): Boolean = permission

    override fun start(
        onCapReached: () -> Unit,
        onBlocked: () -> Unit,
        onFailed: () -> Unit,
        onEndOfSpeech: (EndOfSpeech) -> Unit,
    ): StartResult {
        starts += 1
        order += "recorder.start"
        this.onCapReached = onCapReached
        this.onBlocked = onBlocked
        this.onFailed = onFailed
        this.onEndOfSpeech = onEndOfSpeech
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

    /** Spec 14.1: whether the last sheet offered "Type", and where its typed words go. */
    var typingAllowed: Boolean? = null
    var onTyped: ((String) -> Unit)? = null
    var language: Language? = null

    /** Item 6: where the last sheet reports its top edge on screen. */
    var onSheetTop: ((Int) -> Unit)? = null

    /** Feature B: whether the last sheet asked "Start a new task?", and where its "Type" choice goes. */
    var newTask: Boolean? = null
    var onChooseType: (() -> Unit)? = null

    override fun open(
        onShown: () -> Unit,
        onTapToSpeak: () -> Unit,
        onDone: () -> Unit,
        onCancel: () -> Unit,
        typingAllowed: Boolean,
        onTyped: (String) -> Unit,
        language: Language,
        onSheetTop: (Int) -> Unit,
        newTask: Boolean,
        onChooseType: () -> Unit,
    ) {
        opens += 1
        this.newTask = newTask
        this.onChooseType = onChooseType
        this.language = language
        this.onSheetTop = onSheetTop
        this.onShown = onShown
        this.onTapToSpeak = onTapToSpeak
        this.onDone = onDone
        this.onCancel = onCancel
        this.typingAllowed = typingAllowed
        this.onTyped = onTyped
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

    /** This player's own "play" and "stop" calls, in order (review minor 3: a stop comes before the next clip). */
    val calls = mutableListOf<String>()

    override fun play(mp3: ByteArray, onEnded: () -> Unit): Int? {
        plays += mp3
        this.onEnded += onEnded
        calls += "play"
        return duration
    }

    override fun stop() {
        stops += 1
        order += "player.stop"
        calls += "stop"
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
    /** The card's replay button; null when there is no spoken-back clip to replay. */
    val onReplay: (() -> Unit)? = null,
)

/** Records every call in order in [log]. */
internal class FakeOverlay : OverlayPort {
    val log = mutableListOf<String>()
    val bubbles = mutableListOf<BubbleState>()
    val instructions = mutableListOf<Pair<String, Boolean>>()

    /** The replay button each caption in [instructions] carried; null for none. */
    val instructionReplays = mutableListOf<(() -> Unit)?>()

    /** The screen-reader label given with each caption in [instructions]; null for none. */
    val instructionReplayLabels = mutableListOf<String?>()
    val highlights = mutableListOf<Bounds>()

    /** Whether each highlight in [highlights] carried the scroll cue. */
    val scrollCues = mutableListOf<Boolean>()
    val confirmations = mutableListOf<Confirmation>()
    val voiceMessages = mutableListOf<String>()

    /** Item 6: each sheet top the bubble was told to keep above; null when the sheet went. Not in [log]. */
    val sheetTops = mutableListOf<Int?>()

    /** Feature B: the caption's Stop button: its label while shown, null once cleared; and what it does. */
    val stopButtons = mutableListOf<String?>()
    var onStop: (() -> Unit)? = null

    /** Feature G: the short notices shown (the bubble is hidden). */
    val notices = mutableListOf<String>()

    fun count(entry: String): Int = log.count { it == entry }

    override fun showBubble(state: BubbleState) {
        bubbles += state
        log += "bubble:$state"
    }

    override fun showInstruction(text: String, prominent: Boolean, onReplay: (() -> Unit)?, replayLabel: String?) {
        instructions += text to prominent
        instructionReplays += onReplay
        instructionReplayLabels += replayLabel
        log += "instruction"
    }

    override fun clearInstruction() {
        log += "clearInstruction"
    }

    override fun highlight(bounds: Bounds, scrollCue: Boolean) {
        highlights += bounds
        scrollCues += scrollCue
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
        onReplay: (() -> Unit)?,
    ) {
        confirmations += Confirmation(transcript, labels, onConfirm, onReject, onReplay)
        log += "confirmation"
    }

    override fun clearGoalConfirmation() {
        log += "clearConfirmation"
    }

    override fun showVoiceMessage(text: String) {
        voiceMessages += text
        log += "voice"
    }

    override fun keepBubbleOffSheet(sheetTopPx: Int?) {
        sheetTops += sheetTopPx
    }

    override fun showStopButton(label: String, onStop: () -> Unit) {
        stopButtons += label
        this.onStop = onStop
        log += "stopButton"
    }

    override fun clearStopButton() {
        stopButtons += null
        onStop = null
        log += "clearStopButton"
    }

    override fun showNotice(text: String) {
        notices += text
        log += "notice"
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

    /** I-1: what the content-free probe says; null follows [next]. A probe is never a read. */
    var window: WindowProbe? = null
    var probes = 0

    override fun activeWindow(): WindowProbe {
        probes += 1
        window?.let { return it }
        return when (val shown = next) {
            is ScreenRead -> WindowProbe.App(shown.snapshot.packageName)
            is Blocked -> WindowProbe.Protected(shown.kind)
        }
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
