package app.nativeguide.net

import app.nativeguide.core.contract.CancelStatus
import app.nativeguide.core.contract.CancelTranscriptionRequest
import app.nativeguide.core.contract.Language
import app.nativeguide.core.contract.StepRequest
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.TranscribeRequest
import app.nativeguide.core.contract.TranscribeResponse

sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T> {
        /** The value can hold a transcript or an instruction, which must not reach a log. */
        override fun toString(): String = "Ok"
    }

    /** `404`: the session is unknown, expired or closed. */
    data object SessionGone : ApiResult<Nothing>

    /**
     * [httpStatus] is null when no response arrived: a network error or a timeout. [error] is the
     * backend's error code when it sent a known one (`401`, `402` and `429` only), else null.
     */
    data class Failed(val httpStatus: Int?, val error: ApiError? = null) : ApiResult<Nothing>
}

/**
 * The error codes of the hosted, bring-your-own-key backend (spec 13.1, 13.2), with the plain line a
 * person hears or reads for each. [wire] is the `error` value of the response body.
 */
enum class ApiError(val wire: String, val message: String) {
    KEY_REQUIRED("key_required", "Please add your Sarvam key in the NativeGuide app."),
    KEY_INVALID("key_invalid", "Your Sarvam key did not work. Please check it in the NativeGuide app."),
    NO_CREDITS("no_credits", "Your Sarvam key has no credits left. Please add credits, then try again."),
    RATE_LIMITED("rate_limited", "Too many requests. Please wait a minute, then try again."),
    UNAUTHORIZED(
        "unauthorized",
        "The server did not accept the demo token. Please check it in the NativeGuide app.",
    ),
    ;

    companion object {
        fun fromWire(value: String?): ApiError? = entries.firstOrNull { it.wire == value }
    }
}

/** What `POST /v1/key/check` found, or why it could not tell, with the line shown in the app. */
enum class KeyCheckStatus(val message: String) {
    // v2-D: the NativeGuide server and Sarvam accepted the key, which is kept encrypted on the phone.
    OK("Tested and encrypted"),
    KEY_INVALID("Sarvam did not accept this key. Please check it and save it again."),
    NO_CREDITS("This key has no credits left. Please add credits in your Sarvam account."),
    UNAVAILABLE("Sarvam could not check the key just now. Please try again in a minute."),
    KEY_REQUIRED("Please save your Sarvam key first."),
    RATE_LIMITED(ApiError.RATE_LIMITED.message),
    // T2: the person's wording; a dev-settings build says more (home/DevSetupCopy.kt).
    UNAUTHORIZED("The NativeGuide server did not accept this app. Please try again later."),
    FAILED("Could not reach the NativeGuide server. Please try again in a minute."),
}

/** The backend calls of `shared/contract/step-api.md`. All of them block: never call on the main thread. */
interface GuideApi {
    /** The new session's id. */
    fun createSession(language: Language): ApiResult<String>

    fun transcribe(request: TranscribeRequest, wav: ByteArray): ApiResult<TranscribeResponse>

    /**
     * Spec 14.2, `POST /v1/text-turn`: stage 1 of a turn the person typed instead of speaking. The
     * same record, filters and response as [transcribe]; [text] is never logged or kept.
     */
    fun textTurn(sessionId: String, transcriptionId: String, language: Language, text: String): ApiResult<TranscribeResponse>

    /** One attempt only. The backend's expiry is the backstop when it fails. */
    fun cancelTranscription(request: CancelTranscriptionRequest): ApiResult<CancelStatus>

    fun step(request: StepRequest): ApiResult<StepResponse>

    /**
     * Asks the backend whether the saved Sarvam key works. Never returns or carries the key. The
     * default lets test fakes that never check a key stay as they are.
     */
    fun checkKey(): KeyCheckStatus = KeyCheckStatus.FAILED
}
