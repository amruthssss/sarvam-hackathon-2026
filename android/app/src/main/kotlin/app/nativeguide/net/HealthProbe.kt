package app.nativeguide.net

import app.nativeguide.core.contract.ContractJson
import app.nativeguide.core.contract.HealthResponse
import app.nativeguide.home.ServerStatus
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Asks `GET /healthz` whether the backend is up, and whether it runs live or with scripted (fake)
 * responses. The endpoint needs no token, so none is sent. [check] blocks for at most about 3 s, so it
 * must run off the main thread. It never throws, and nothing here logs: not the URL, not the body.
 */
class HealthProbe(client: OkHttpClient) {
    // A redirect is not a health answer, and is never followed, to http or anywhere (review T2 M5).
    private val client = client.newBuilder()
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun check(baseUrl: String): ServerStatus {
        val text = try {
            val request = Request.Builder().url("${baseUrl.trimEnd('/')}/healthz").get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return ServerStatus.UNREACHABLE
                // The real answer is about 30 bytes; a larger body is not a health answer.
                response.peekBody(MAX_BODY_BYTES).string()
            }
        } catch (_: Exception) {
            // An IOException, or an IllegalArgumentException for a URL OkHttp cannot build. The message
            // can quote the URL, so it is dropped.
            return ServerStatus.UNREACHABLE
        }
        val health = try {
            ContractJson.decodeFromString(HealthResponse.serializer(), text)
        } catch (_: IllegalArgumentException) {
            // SerializationException is one. Its message quotes the body, so it is dropped here.
            return ServerStatus.UNREACHABLE
        }
        if (health.status != "ok") return ServerStatus.UNREACHABLE
        return when (health.sarvam) {
            "live" -> ServerStatus.LIVE
            "fake" -> ServerStatus.DEMO
            else -> ServerStatus.UNREACHABLE
        }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 3L
        const val MAX_BODY_BYTES = 4_096L
    }
}
