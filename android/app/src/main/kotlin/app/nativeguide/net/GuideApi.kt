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

    /** [httpStatus] is null when no response arrived: a network error or a timeout. */
    data class Failed(val httpStatus: Int?) : ApiResult<Nothing>
}

/** The backend calls of `shared/contract/step-api.md`. All of them block: never call on the main thread. */
interface GuideApi {
    /** The new session's id. */
    fun createSession(language: Language): ApiResult<String>

    fun transcribe(request: TranscribeRequest, wav: ByteArray): ApiResult<TranscribeResponse>

    /** One attempt only. The backend's expiry is the backstop when it fails. */
    fun cancelTranscription(request: CancelTranscriptionRequest): ApiResult<CancelStatus>

    fun step(request: StepRequest): ApiResult<StepResponse>
}
