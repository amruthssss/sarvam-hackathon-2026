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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink

/**
 * [GuideApi] over OkHttp. A retry sends the same request object again, so it carries the same id and
 * the backend replays. Nothing here logs, and no result carries the token, the key or a response body.
 *
 * The demo token (when set), the person's Sarvam key (when saved, spec 13.3) and the anonymous install
 * id (spec 13.2) go only to the configured backend: they are added per network request, and only when
 * that request's scheme, host and port are the backend's. A redirect elsewhere never carries them.
 *
 * [sarvamKey] is a reader, not the key: building a client (the guide service does so on the main thread)
 * opens nothing. The key is read when a backend request is sent, on the thread that makes the call,
 * which is always a background thread because every call here blocks.
 *
 * [installedApps] (v2-C) is read the same way, once per [step]: the app names the person let NativeGuide
 * know, set on every step request as `installed_apps`, and left out when there are none. No other
 * request carries them.
 */
class OkHttpGuideApi(
    private val baseUrl: String,
    demoToken: String,
    client: OkHttpClient = defaultClient(),
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val sarvamKey: () -> String? = { null },
    installId: String? = null,
    private val installedApps: () -> List<String> = { emptyList() },
) : GuideApi {
    private val backend: HttpUrl? = baseUrl.toHttpUrlOrNull()

    // The class keeps Any's toString, so none of these values can reach a log through it.
    private val fixedHeaders: List<Pair<String, String>> = listOfNotNull(
        headerOrNull("X-Demo-Token", demoToken),
        headerOrNull("X-Install-Id", installId),
    )

    private val client: OkHttpClient = client.newBuilder().addNetworkInterceptor(BackendHeaders()).build()

    /** True only for the configured backend's own scheme, host and port. */
    internal fun isBackend(url: HttpUrl): Boolean {
        val home = backend ?: return false
        return url.scheme == home.scheme && url.host == home.host && url.port == home.port
    }

    /** A network interceptor, so that it runs again for a redirect's request and can leave it bare. */
    private inner class BackendHeaders : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            if (!isBackend(request.url)) return chain.proceed(request)
            val headers = fixedHeaders + listOfNotNull(headerOrNull("X-Sarvam-Key", readKey()))
            if (headers.isEmpty()) return chain.proceed(request)
            val builder = request.newBuilder()
            for ((name, value) in headers) builder.header(name, value)
            return chain.proceed(builder.build())
        }
    }

    /** The saved key, or null. A reader that fails counts as no key: nothing is thrown that could quote it. */
    private fun readKey(): String? = try {
        sarvamKey()
    } catch (_: Exception) {
        null
    }

    override fun checkKey(): KeyCheckStatus {
        val request = post("v1/key/check", ByteArray(0).toRequestBody(null))
        return when (val result = withRetries(request, JsonObject.serializer())) {
            is ApiResult.Ok -> when ((result.value["status"] as? JsonPrimitive)?.contentOrNull) {
                "ok" -> KeyCheckStatus.OK
                "key_invalid" -> KeyCheckStatus.KEY_INVALID
                "no_credits" -> KeyCheckStatus.NO_CREDITS
                "unavailable" -> KeyCheckStatus.UNAVAILABLE
                else -> KeyCheckStatus.FAILED
            }
            // No such endpoint: a backend from before hosted mode.
            ApiResult.SessionGone -> KeyCheckStatus.FAILED
            is ApiResult.Failed -> when (result.error) {
                ApiError.KEY_REQUIRED -> KeyCheckStatus.KEY_REQUIRED
                ApiError.KEY_INVALID -> KeyCheckStatus.KEY_INVALID
                ApiError.NO_CREDITS -> KeyCheckStatus.NO_CREDITS
                ApiError.RATE_LIMITED -> KeyCheckStatus.RATE_LIMITED
                ApiError.UNAUTHORIZED -> KeyCheckStatus.UNAUTHORIZED
                null -> KeyCheckStatus.FAILED
            }
        }
    }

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

    override fun textTurn(sessionId: String, transcriptionId: String, language: Language, text: String): ApiResult<TranscribeResponse> {
        val request = buildJsonObject {
            put("session_id", sessionId)
            put("transcription_id", transcriptionId)
            put("language", ContractJson.encodeToJsonElement(Language.serializer(), language))
            put("text", text)
        }
        return withRetries(post("v1/text-turn", json(JsonObject.serializer(), request)), TranscribeResponse.serializer())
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
        // Read once here, so every retry of this step sends the same list.
        val sent = request.copy(installedApps = readInstalledApps().ifEmpty { null })
        val body = multipart(StepRequest.serializer(), sent).build()
        return withRetries(post("v1/step", body), StepResponse.serializer())
    }

    /** The remembered app names, or none. A reader that fails counts as none, as [readKey] does. */
    private fun readInstalledApps(): List<String> = try {
        installedApps()
    } catch (_: Exception) {
        emptyList()
    }

    private fun <T> json(serializer: KSerializer<T>, value: T): RequestBody =
        // As bytes, so that OkHttp adds no charset to the media type.
        ContractJson.encodeToString(serializer, value).toByteArray().toRequestBody(JSON)

    private fun <T> multipart(serializer: KSerializer<T>, value: T): MultipartBody.Builder =
        MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("request", null, json(serializer, value))

    /** The backend's headers are added by [BackendHeaders], never here. */
    private fun post(path: String, body: RequestBody): Request =
        Request.Builder()
            .url("$baseUrl/$path")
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
        var error: ApiError? = null
        try {
            client.newCall(request).execute().use { response ->
                if (RetryPolicy.classify(response.code) == Outcome.SUCCESS) {
                    text = response.body!!.string()
                } else if (response.code in ERROR_BODY_STATUSES) {
                    error = errorOf(response)
                }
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
            Outcome.FATAL -> Attempt(ApiResult.Failed(status, error))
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

    /**
     * The known `error` code of a `401`, `402` or `429` body, or null. A body that breaks off or has
     * another shape counts as none; the status alone still fails the call. The body is never kept.
     */
    private fun errorOf(response: Response): ApiError? {
        val text = try {
            response.peekBody(MAX_ERROR_BODY_BYTES).string()
        } catch (_: IOException) {
            return null
        }
        return try {
            ApiError.fromWire(ContractJson.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.contentOrNull)
        } catch (_: IllegalArgumentException) {
            // Not JSON, not an object, or a non-primitive `error`. The message can quote the body.
            null
        }
    }

    companion object {
        /**
         * The backend answers within its 45 s response deadline (a 40 s step budget: one reasoning
         * planner call took over 25 s live), so a retry normally finds the stored result.
         */
        private const val TIMEOUT_SECONDS = 50L

        /** The statuses whose body names an [ApiError]: key required or invalid, no credits, rate limited. */
        private val ERROR_BODY_STATUSES = setOf(401, 402, 429)

        /** An error body is about 30 bytes. */
        private const val MAX_ERROR_BODY_BYTES = 1_024L

        /** Visible ASCII only: OkHttp rejects other header values with an exception that quotes the value. */
        private fun headerOrNull(name: String, value: String?): Pair<String, String>? =
            value?.takeIf { it.isNotEmpty() && it.all { c -> c in '!'..'~' } }?.let { name to it }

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
