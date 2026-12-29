package app.nativeguide.core.contract

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.KeepGeneratedSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer

// Kotlin side of shared/contract/step-api.md, which is the source of truth for every name here.

const val MAX_ELEMENTS = 60

/**
 * The 11 session languages. [tested]: L-AN, all 11 have run end to end (scorecard
 * docs/scorecard/2026-12-29-multilingual-run1.md, 0 wrong of 88), so every language is offered the
 * same way as English; none is set apart.
 */
@Serializable
enum class Language(val code: String, val tested: Boolean) {
    @SerialName("kn-IN") KN("kn-IN", true),
    @SerialName("hi-IN") HI("hi-IN", true),
    @SerialName("en-IN") EN("en-IN", true),
    @SerialName("bn-IN") BN("bn-IN", true),
    @SerialName("gu-IN") GU("gu-IN", true),
    @SerialName("ml-IN") ML("ml-IN", true),
    @SerialName("mr-IN") MR("mr-IN", true),
    @SerialName("od-IN") OD("od-IN", true),
    @SerialName("pa-IN") PA("pa-IN", true),
    @SerialName("ta-IN") TA("ta-IN", true),
    @SerialName("te-IN") TE("te-IN", true),
}

/** Screen pixels, written on the wire as `[left, top, right, bottom]`. */
@Serializable(with = BoundsSerializer::class)
data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    init {
        require(left < right && top < bottom) { "bounds must have left < right and top < bottom" }
    }
}

object BoundsSerializer : KSerializer<Bounds> {
    private val ints = ListSerializer(Int.serializer())

    override val descriptor: SerialDescriptor = ints.descriptor

    override fun serialize(encoder: Encoder, value: Bounds) =
        ints.serialize(encoder, listOf(value.left, value.top, value.right, value.bottom))

    override fun deserialize(decoder: Decoder): Bounds {
        // The Int decoder alone would also accept quoted numbers.
        val json = (decoder as? JsonDecoder)
            ?: throw SerializationException("bounds are only read from JSON")
        val array = json.decodeJsonElement()
        if (array is JsonArray && array.any { it is JsonPrimitive && it.isString }) {
            throw SerializationException("bounds must be 4 integers")
        }
        val values = json.json.decodeFromJsonElement(ints, array)
        if (values.size != 4) throw SerializationException("bounds must be 4 integers")
        return try {
            Bounds(values[0], values[1], values[2], values[3])
        } catch (e: IllegalArgumentException) {
            throw SerializationException(e.message, e)
        }
    }
}

@Serializable
data class UiElement(
    val id: String,
    val role: String,
    val label: String,
    val state: String? = null,
    val bounds: Bounds,
    val clickable: Boolean,
)

@Serializable
data class ScreenSnapshot(
    @SerialName("package") val packageName: String,
    val title: String? = null,
    @SerialName("has_focused_password") val hasFocusedPassword: Boolean = false,
    @SerialName("focused_password_bounds") val focusedPasswordBounds: Bounds? = null,
    val elements: List<UiElement>,
    /** v0.3: the page's main list can still scroll forward. For code only; never shown to the planner. */
    @SerialName("more_below") val moreBelow: Boolean = false,
    /** v0.3: the bounds of that scrolling list, when known. */
    @SerialName("more_below_bounds") val moreBelowBounds: Bounds? = null,
) {
    init {
        require(elements.size <= MAX_ELEMENTS) { "at most $MAX_ELEMENTS elements" }
        require(!hasFocusedPassword || focusedPasswordBounds != null) {
            "a focused password field needs its bounds"
        }
    }
}

@Serializable
enum class StepResult {
    @SerialName("done") DONE,
    @SerialName("not_done") NOT_DONE,
    @SerialName("skipped") SKIPPED,
}

@Serializable
data class LastStep(val id: String, val result: StepResult)

@Serializable
enum class DoneWhenKind {
    @SerialName("text_visible") TEXT_VISIBLE,
    @SerialName("element_gone") ELEMENT_GONE,
    @SerialName("screen_changed") SCREEN_CHANGED,
    @SerialName("toggle_state") TOGGLE_STATE,
}

@Serializable
data class DoneWhen(val kind: DoneWhenKind, val value: String = "")

@Serializable
enum class StepStatus {
    @SerialName("next_step") NEXT_STEP,
    @SerialName("task_done") TASK_DONE,
    @SerialName("need_user") NEED_USER,
    @SerialName("user_input") USER_INPUT,
    @SerialName("cannot_see") CANNOT_SEE,
    @SerialName("refused") REFUSED,
}

/** v0.3: what the person does for a `next_step`. */
@Serializable
enum class StepAction {
    @SerialName("tap") TAP,
    @SerialName("type") TYPE,
    @SerialName("scroll") SCROLL,
    @SerialName("go_back") GO_BACK,
}

@Serializable
enum class Delivery {
    @SerialName("spoken") SPOKEN,
    @SerialName("text_only") TEXT_ONLY,
}

/** The transcript the user confirmed, exactly as `/v1/transcribe` returned it. */
@Serializable
data class ConfirmedGoal(
    @SerialName("transcription_id") val transcriptionId: String,
    val text: String,
)

@Serializable
data class StepRequest(
    @SerialName("session_id") val sessionId: String,
    @SerialName("step_id") val stepId: String,
    val language: Language,
    val screen: ScreenSnapshot,
    @SerialName("last_step") val lastStep: LastStep? = null,
    @SerialName("confirmed_goal") val confirmedGoal: ConfirmedGoal? = null,
    /**
     * v2-C: the names of the apps on the phone, only after the person turned on "Your apps"; banking and
     * payment apps are never in it. Null (and so left out of the JSON) when there are none. Never logged.
     */
    @SerialName("installed_apps") val installedApps: List<String>? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@KeepGeneratedSerializer
@Serializable(with = StepResponseSerializer::class)
data class StepResponse(
    val status: StepStatus,
    @SerialName("step_id") val stepId: String,
    @SerialName("element_id") val elementId: String? = null,
    val bounds: Bounds? = null,
    val instruction: String,
    @SerialName("done_when") val doneWhen: DoneWhen? = null,
    @SerialName("audio_mp3_b64") val audioMp3B64: String? = null,
    val delivery: Delivery = Delivery.TEXT_ONLY,
    val transcript: String? = null,
    /** v0.3: null on a v0.2 response. */
    val action: StepAction? = null,
    /** v0.3: the words for a `type` step. Never logged. */
    @SerialName("text_to_type") val textToType: String? = null,
) {
    /** There is audio to play; otherwise the instruction must be shown. */
    val playable: Boolean get() = delivery == Delivery.SPOKEN && audioMp3B64 != null
}

/**
 * Reads a step response with a lenient `action` (A3 ruling): a value the phone does not know, or
 * any non-string, is dropped before decoding, so it becomes null and the step is shown as a tap.
 * Every other field, the other enums included, stays strict. Encoding is unchanged.
 */
object StepResponseSerializer : JsonTransformingSerializer<StepResponse>(StepResponse.generatedSerializer()) {
    private val knownActions: Set<String> =
        StepAction.serializer().descriptor.let { d -> (0 until d.elementsCount).map(d::getElementName).toSet() }

    override fun transformDeserialize(element: JsonElement): JsonElement {
        if (element !is JsonObject) return element
        val action = element["action"] ?: return element
        val known = action is JsonPrimitive && action.isString && action.content in knownActions
        return if (known) element else JsonObject(element - "action")
    }
}

@Serializable
data class CreateSessionRequest(val language: Language)

@Serializable
data class CreateSessionResponse(@SerialName("session_id") val sessionId: String)

@Serializable
enum class TranscribeStatus {
    @SerialName("heard") HEARD,
    @SerialName("not_heard") NOT_HEARD,
    @SerialName("withheld") WITHHELD,
    @SerialName("failed") FAILED,
}

/** Sent with the recording. It carries no screen. */
@Serializable
data class TranscribeRequest(
    @SerialName("session_id") val sessionId: String,
    @SerialName("transcription_id") val transcriptionId: String,
    val language: Language,
)

@Serializable
data class TranscribeResponse(
    val status: TranscribeStatus,
    @SerialName("transcription_id") val transcriptionId: String,
    val transcript: String? = null,
    /** v0.3: speech of "I heard: <transcript>. Is that right?". */
    @SerialName("confirmation_audio_mp3_b64") val confirmationAudioMp3B64: String? = null,
    /** v0.3: the short line said after the person confirms, and its speech. */
    @SerialName("ack_text") val ackText: String? = null,
    @SerialName("ack_audio_mp3_b64") val ackAudioMp3B64: String? = null,
    /** v0.3: speech of "One moment.", played once when a step is slow. */
    @SerialName("wait_audio_mp3_b64") val waitAudioMp3B64: String? = null,
)

@Serializable
data class CancelTranscriptionRequest(
    @SerialName("session_id") val sessionId: String,
    @SerialName("transcription_id") val transcriptionId: String,
)

@Serializable
enum class CancelStatus {
    @SerialName("cancelled") CANCELLED,
    @SerialName("already_confirmed") ALREADY_CONFIRMED,
    @SerialName("already_closed") ALREADY_CLOSED,
}

@Serializable
data class CancelTranscriptionResponse(val status: CancelStatus)

@Serializable
data class ExplainRequest(
    @SerialName("session_id") val sessionId: String,
    val language: Language,
    val screen: ScreenSnapshot,
)

@Serializable
data class ExplainResponse(
    val text: String,
    @SerialName("audio_mp3_b64") val audioMp3B64: String? = null,
    val delivery: Delivery = Delivery.TEXT_ONLY,
)

@Serializable
data class HealthResponse(val status: String, val sarvam: String)

@Serializable
data class ErrorBody(val error: String)
