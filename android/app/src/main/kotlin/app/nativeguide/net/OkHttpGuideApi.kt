package app.nativeguide.net

import app.nativeguide.core.contract.CancelStatus
import app.nativeguide.core.contract.CancelTranscriptionRequest
import app.nativeguide.core.contract.CancelTranscriptionResponse
import app.nativeguide.core.contract.ContractJson
import app.nativeguide.core.contract.CreateSessionRequest
import app.nativeguide.core.contract.CreateSessionResponse
import app.nativeguide.core.contract.Language
import app.nativeguide.core.contract.StepRequest
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.TranscribeRequest
import app.nativeguide.core.contract.TranscribeResponse
import app.nativeguide.core.net.Outcome
import app.nativeguide.core.net.RetryPolicy
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.KSerializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

/**
 * [GuideApi] over OkHttp. A retry sends the same request object again, so it carries the same id and
 * the backend replays. Nothing here logs, and no result carries the token or a response body.
 */
class OkHttpGuideApi(
    private val baseUrl: String,
    private val demoToken: String,
    private val client: OkHttpClient = defaultClient(),
    private val sleep: (Long) -> Unit = Thread::sleep,
) : GuideApi {

    override fun createSession(language: Language): ApiResult<String> {
        val body = json(CreateSessionRequest.serializer(), CreateSessionRequest(language))
        return when (val result = withRetries(post("v1/sessions", body), CreateSessionResponse.serializer())) {
            is ApiResult.Ok -> ApiResult.Ok(result.value.sessionId)
            is ApiResult.SessionGone -> result
            is ApiResult.Failed -> result
        }
    }

    override fun transcribe(request: TranscribeRequest, wav: ByteArray): ApiResult<TranscribeResponse> {
        val body = multipart(TranscribeRequest.serializer(), request)
            .addFormDataPart("audio", "speech.wav", wav.toRequestBody(WAV))
            .build()
        return withRetries(post("v1/transcribe", body), TranscribeResponse.serializer())
    }

    override fun cancelTranscription(request: CancelTranscriptionRequest): ApiResult<CancelStatus> {
        val body = json(CancelTranscriptionRequest.serializer(), request)
        val attempt = attempt(post("v1/transcribe/cancel", body), CancelTranscriptionResponse.serializer())
        return when (val result = attempt.result) {
            is ApiResult.Ok -> ApiResult.Ok(result.value.status)
            is ApiResult.SessionGone -> result
            is ApiResult.Failed -> result
        }
    }

    override fun step(request: StepRequest): ApiResult<StepResponse> {
        val body = multipart(StepRequest.serializer(), request).build()
        return withRetries(post("v1/step", body), StepResponse.serializer())
    }

    private fun <T> json(serializer: KSerializer<T>, value: T): RequestBody =
        // As bytes, so that OkHttp adds no charset to the media type.
        ContractJson.encodeToString(serializer, value).toByteArray().toRequestBody(JSON)

    private fun <T> multipart(serializer: KSerializer<T>, value: T): MultipartBody.Builder =
        MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("request", null, json(serializer, value))

    private fun post(path: String, body: RequestBody): Request =
        Request.Builder()
            .url("$baseUrl/$path")
            .header("X-Demo-Token", demoToken)
            .post(SentOncePerCall(body))
            .build()

    /**
     * OkHttp re-sends some requests by itself, a `503` with `Retry-After: 0` among them, which no
     * client setting turns off. It never does so for a one-shot body. Our loop can still send this
     * body again, in a new call, because [writeTo] can run any number of times.
     */
    private class SentOncePerCall(private val body: RequestBody) : RequestBody() {
        override fun contentType() = body.contentType()

        override fun contentLength() = body.contentLength()

        override fun isOneShot() = true

        override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    }

    private class Attempt<T>(val result: ApiResult<T>, val retryable: Boolean = false)

    private fun <T> withRetries(request: Request, serializer: KSerializer<T>): ApiResult<T> {
        var number = 1
        while (true) {
            val wait = RetryPolicy.delayBeforeAttemptMs(number) ?: 0
            if (wait > 0) {
                try {
                    sleep(wait)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return ApiResult.Failed(null)
                }
            }
            val attempt = attempt(request, serializer)
            if (!attempt.retryable || number == RetryPolicy.MAX_ATTEMPTS) return attempt.result
            number++
        }
    }

    private fun <T> attempt(request: Request, serializer: KSerializer<T>): Attempt<T> {
        var status: Int? = null
        var text = ""
        try {
            client.newCall(request).execute().use { response ->
                if (RetryPolicy.classify(response.code) == Outcome.SUCCESS) text = response.body!!.string()
                status = response.code
            }
        } catch (_: IOException) {
            // Counts as no response, also when the body broke off after a good status.
            status = null
            // OkHttp leaves the flag set on an interrupted thread. A timeout does not set it.
            if (Thread.currentThread().isInterrupted) return Attempt(ApiResult.Failed(null))
        }
        return when (RetryPolicy.classify(status)) {
            Outcome.SUCCESS -> Attempt(decode(serializer, text, status))
            Outcome.NEW_SESSION -> Attempt(ApiResult.SessionGone)
            Outcome.FATAL -> Attempt(ApiResult.Failed(status))
            Outcome.RETRY -> Attempt(ApiResult.Failed(status), retryable = true)
        }
    }

    private fun <T> decode(serializer: KSerializer<T>, text: String, status: Int?): ApiResult<T> =
        try {
            ApiResult.Ok(ContractJson.decodeFromString(serializer, text))
        } catch (_: IllegalArgumentException) {
            // SerializationException is one. Its message quotes the body, so it is dropped here.
            ApiResult.Failed(status)
        }

    companion object {
        /** The backend answers within 32 s, so a retry normally finds the stored result. */
        private const val TIMEOUT_SECONDS = 35L

        private val JSON = "application/json".toMediaType()
        private val WAV = "audio/wav".toMediaType()

        fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                // The 10 s defaults would end a call long before the call timeout.
                .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                // A redirect would carry the token header to an address the response chose.
                // Every attempt comes from our own loop. This also gives up OkHttp's fallback to a host's
                // other addresses within one attempt.
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
    }
}
