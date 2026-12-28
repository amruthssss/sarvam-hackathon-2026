package app.nativeguide.net

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.CancelStatus
import app.nativeguide.core.contract.CancelTranscriptionRequest
import app.nativeguide.core.contract.ConfirmedGoal
import app.nativeguide.core.contract.ContractJson
import app.nativeguide.core.contract.Language
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.StepRequest
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.contract.TranscribeRequest
import app.nativeguide.core.contract.TranscribeStatus
import app.nativeguide.core.contract.UiElement
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class OkHttpGuideApiTest {
    private val token = "secret-demo-token-0123456789"
    private val server = MockWebServer()
    private val sleeps = mutableListOf<Long>()
    private lateinit var api: GuideApi

    private val screen = ScreenSnapshot(
        "com.android.settings",
        "Settings",
        elements = listOf(UiElement("e1", "list_item", "Display", null, Bounds(0, 450, 1080, 600), true)),
    )
    private val step = StepRequest(
        "s-1", "step-1", Language.KN, screen,
        confirmedGoal = ConfirmedGoal("t-1", "Make the text bigger"),
    )
    private val transcribe = TranscribeRequest("s-1", "t-1", Language.EN)
    private val cancel = CancelTranscriptionRequest("s-1", "t-1")

    // Every byte value, so a text conversion anywhere on the way would show.
    private val wav = ByteArray(2048) { it.toByte() }

    private class Part(val headers: String, val body: ByteArray) {
        val name = Regex("""\bname="([^"]*)"""").find(headers)!!.groupValues[1]
        val contentType = Regex("""(?im)^Content-Type: *([^\r\n]+)""").find(headers)?.groupValues?.get(1)
    }

    /** ISO-8859-1 maps each byte to one char, so binary parts survive the split. */
    private fun parts(request: RecordedRequest): List<Part> {
        val type = request.getHeader("Content-Type")!!
        assertTrue(type.startsWith("multipart/form-data"), type)
        val boundary = "--" + type.substringAfter("boundary=")
        val text = request.body.clone().readByteArray().toString(Charsets.ISO_8859_1)
        return text.split(boundary).drop(1).dropLast(1).map { chunk ->
            val content = chunk.removePrefix("\r\n").removeSuffix("\r\n")
            Part(
                content.substringBefore("\r\n\r\n"),
                content.substringAfter("\r\n\r\n").toByteArray(Charsets.ISO_8859_1),
            )
        }
    }

    private fun stepPart(request: RecordedRequest): StepRequest =
        ContractJson.decodeFromString(
            StepRequest.serializer(),
            parts(request).single { it.name == "request" }.body.toString(Charsets.UTF_8),
        )

    private fun transcribePart(request: RecordedRequest): String =
        parts(request).single { it.name == "request" }.body.toString(Charsets.UTF_8)

    private fun example(name: String): String =
        File(System.getProperty("repo.dir"), "shared/contract/examples/$name").readText()

    private fun reply(code: Int, body: String = "") {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    private fun taken(): RecordedRequest = server.takeRequest(5, TimeUnit.SECONDS)!!

    @BeforeEach
    fun start() {
        server.start()
        api = OkHttpGuideApi(server.url("/").toString().removeSuffix("/"), token, sleep = { sleeps.add(it) })
    }

    @AfterEach
    fun stop() {
        Thread.interrupted() // a failed test must not leave the flag set for the next one
        server.shutdown()
    }

    @Test
    fun stepSendsTokenHeaderAndOnlyTheRequestPart() {
        reply(200, example("step-response.json"))

        api.step(step)

        val request = taken()
        assertEquals("POST", request.method)
        assertEquals("/v1/step", request.path)
        assertEquals(token, request.getHeader("X-Demo-Token"))
        val part = parts(request).single()
        assertEquals("request", part.name)
        assertEquals("application/json", part.contentType)
        assertEquals(step, stepPart(request))
        assertFalse("name=\"audio\"" in request.body.readUtf8())
    }

    @Test
    fun transcribeSendsTheRequestAndTheWav() {
        reply(200, example("transcribe-response.json"))

        val result = api.transcribe(transcribe, wav) as ApiResult.Ok

        assertEquals(TranscribeStatus.HEARD, result.value.status)
        assertEquals("Make the text bigger", result.value.transcript)
        val request = taken()
        assertEquals("POST", request.method)
        assertEquals("/v1/transcribe", request.path)
        assertEquals(token, request.getHeader("X-Demo-Token"))
        val parts = parts(request)
        assertEquals(listOf("request", "audio"), parts.map { it.name })
        val json = transcribePart(request)
        assertEquals(transcribe, ContractJson.decodeFromString(TranscribeRequest.serializer(), json))
        assertFalse("screen" in ContractJson.parseToJsonElement(json).jsonObject)
        assertEquals("audio/wav", parts[1].contentType)
        // The backend only reads a part as a file upload when it has a file name.
        assertTrue("filename=" in parts[1].headers, parts[1].headers)
        assertArrayEquals(wav, parts[1].body)
    }

    @Test
    fun transcribeRetriesWithTheSameTranscriptionIdAndBytes() {
        reply(503)
        reply(200, example("transcribe-response.json"))

        val result = api.transcribe(transcribe, wav)

        assertTrue(result is ApiResult.Ok)
        val sent = listOf(parts(taken()), parts(taken()))
        sent.forEach { parts ->
            val json = parts[0].body.toString(Charsets.UTF_8)
            assertEquals("t-1", ContractJson.decodeFromString(TranscribeRequest.serializer(), json).transcriptionId)
            assertArrayEquals(wav, parts[1].body)
        }
        assertEquals(listOf(1000L), sleeps)
    }

    @Test
    fun retriesOn503WithTheSameStepIdThenSucceeds() {
        reply(503)
        reply(503)
        reply(200, example("step-response.json"))

        val result = api.step(step) as ApiResult.Ok

        assertEquals(StepStatus.NEXT_STEP, result.value.status)
        assertEquals(3, server.requestCount)
        assertEquals(List(3) { "step-1" }, List(3) { stepPart(taken()).stepId })
        assertEquals(listOf(1000L, 2000L), sleeps)
    }

    @Test
    fun givesUpAfterThreeAttempts() {
        repeat(4) { reply(503) }

        assertEquals(ApiResult.Failed(503), api.step(step))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun droppedConnectionIsRetriedWithTheSameStepId() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        reply(200, example("step-response.json"))

        val result = api.step(step)

        assertTrue(result is ApiResult.Ok, result.toString())
        assertEquals(2, server.requestCount)
        assertEquals(listOf("step-1", "step-1"), List(2) { stepPart(taken()).stepId })
    }

    @Test
    fun brokenResponseBodyIsRetried() {
        server.enqueue(
            MockResponse().setBody(example("step-response.json"))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        reply(200, example("step-response.json"))

        assertTrue(api.step(step) is ApiResult.Ok)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun unreachableBackendFailsWithoutAStatus() {
        repeat(3) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }

        assertEquals(ApiResult.Failed(null), api.step(step))
        assertEquals(listOf(1000L, 2000L), sleeps)
    }

    @Test
    fun conflictIsFailed409WithoutRetry() {
        reply(409, """{"error":"transcription_invalid"}""")
        reply(409, """{"error":"transcription_invalid"}""")

        assertEquals(ApiResult.Failed(409), api.step(step))
        assertEquals(1, server.requestCount)
        assertEquals(ApiResult.Failed(409), api.transcribe(transcribe, wav))
        assertEquals(2, server.requestCount)
        assertEquals(emptyList<Long>(), sleeps)
    }

    @Test
    fun cancelIsOneAttemptWithoutRetry() {
        reply(503)

        assertEquals(ApiResult.Failed(503), api.cancelTranscription(cancel))
        assertEquals(1, server.requestCount)
        val request = taken()
        assertEquals("POST", request.method)
        assertEquals("/v1/transcribe/cancel", request.path)
        assertEquals(token, request.getHeader("X-Demo-Token"))
        assertEquals(
            cancel,
            ContractJson.decodeFromString(CancelTranscriptionRequest.serializer(), request.body.readUtf8()),
        )

        reply(200, """{"status":"already_confirmed"}""")

        assertEquals(ApiResult.Ok(CancelStatus.ALREADY_CONFIRMED), api.cancelTranscription(cancel))
        assertEquals(emptyList<Long>(), sleeps)
    }

    @Test
    fun cancelOfAGoneSessionOrAConflictIsNotRetried() {
        reply(404)
        reply(409)

        assertEquals(ApiResult.SessionGone, api.cancelTranscription(cancel))
        assertEquals(ApiResult.Failed(409), api.cancelTranscription(cancel))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun okHttpDoesNotResendACancelOn503WithRetryAfterZero() {
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        reply(200, """{"status":"cancelled"}""")

        assertEquals(ApiResult.Failed(503), api.cancelTranscription(cancel))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun okHttpAddsNoAttemptsOn503WithRetryAfterZero() {
        repeat(6) { server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0")) }

        assertEquals(ApiResult.Failed(503), api.step(step))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun okHttpAddsNoAttemptsOn408() {
        repeat(6) { reply(408) }

        // RetryPolicy retries a 408, so our loop makes its three attempts and nothing else does.
        assertEquals(ApiResult.Failed(408), api.step(step))
        assertEquals(3, server.requestCount)
        assertEquals(listOf(1000L, 2000L), sleeps)
    }

    @Test
    fun interruptedBackoffStopsRetryingAndKeepsTheFlag() {
        val interrupted = OkHttpGuideApi(
            server.url("/").toString().removeSuffix("/"),
            token,
            sleep = { throw InterruptedException() },
        )
        repeat(3) { reply(503) }

        assertEquals(ApiResult.Failed(null), interrupted.step(step))
        assertTrue(Thread.interrupted())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun interruptedCallIsNotRetried() {
        reply(200, example("step-response.json"))
        Thread.currentThread().interrupt()

        val result = api.step(step)

        assertTrue(Thread.interrupted())
        assertEquals(ApiResult.Failed(null), result)
        assertEquals(emptyList<Long>(), sleeps)
    }

    @Test
    fun notFoundIsSessionGoneWithoutRetry() {
        reply(404)

        assertEquals(ApiResult.SessionGone, api.step(step))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun unauthorizedFailsWithoutRetry() {
        reply(401)

        assertEquals(ApiResult.Failed(401), api.step(step))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun redirectsAreNotFollowed() {
        // Following one would hand the token to whatever address the response names.
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/elsewhere"))
        reply(200, example("step-response.json"))

        assertEquals(ApiResult.Failed(307), api.step(step))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun malformedSuccessBodyFails() {
        reply(200, """{"x":1}""")
        reply(200, "not json")

        assertEquals(ApiResult.Failed(200), api.step(step))
        assertEquals(ApiResult.Failed(200), api.transcribe(transcribe, wav))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun createSessionPostsOnlyTheLanguage() {
        reply(200, """{"session_id":"abc"}""")

        assertEquals(ApiResult.Ok("abc"), api.createSession(Language.KN))
        val request = taken()
        assertEquals("POST", request.method)
        assertEquals("/v1/sessions", request.path)
        assertEquals(token, request.getHeader("X-Demo-Token"))
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        assertEquals("""{"language":"kn-IN"}""", request.body.readUtf8())
    }

    @Test
    fun timeoutsOutlastTheBackendDeadline() {
        val client = OkHttpGuideApi.defaultClient()

        assertEquals(35_000, client.callTimeoutMillis)
        // OkHttp's 10 s default would cut off a response the backend may take 32 s to send.
        assertEquals(35_000, client.readTimeoutMillis)
        assertEquals(35_000, client.writeTimeoutMillis)
    }

    @Test
    fun resultsNeverContainTheToken() {
        val results = mutableListOf<ApiResult<Any>>()
        reply(200, """{"session_id":"abc"}""")
        results += api.createSession(Language.EN)
        reply(200, example("transcribe-response.json"))
        results += api.transcribe(transcribe, wav)
        reply(200, """{"status":"cancelled"}""")
        results += api.cancelTranscription(cancel)
        reply(200, example("step-response.json"))
        results += api.step(step)
        for (code in listOf(401, 404, 409)) {
            reply(code, token)
            results += api.step(step)
        }
        reply(200, token)
        results += api.step(step)
        repeat(3) { reply(503, token) }
        results += api.step(step)

        results.forEach { assertFalse(token in it.toString()) }
        assertFalse(token in api.toString())
    }
}
