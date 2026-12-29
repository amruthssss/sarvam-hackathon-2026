package app.nativeguide.net

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.CancelStatus
import app.nativeguide.core.contract.CancelTranscriptionRequest
import app.nativeguide.core.contract.ConfirmedGoal
import app.nativeguide.core.contract.ContractJson
import app.nativeguide.core.contract.Language
import app.nativeguide.core.contract.ScreenSnapshot
import app.nativeguide.core.contract.StepRequest
import app.nativeguide.core.contract.StepResponse
import app.nativeguide.core.contract.StepStatus
import app.nativeguide.core.contract.TranscribeRequest
import app.nativeguide.core.contract.TranscribeStatus
import app.nativeguide.core.contract.UiElement
import app.nativeguide.settings.FakeCipher
import app.nativeguide.settings.KeyVault
import app.nativeguide.settings.MapStore
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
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

        // Item 4: the backend's step budget is 40 s and its response deadline 45 s.
        assertEquals(50_000, client.callTimeoutMillis)
        // OkHttp's 10 s default would cut off a response the backend may take 45 s to send.
        assertEquals(50_000, client.readTimeoutMillis)
        assertEquals(50_000, client.writeTimeoutMillis)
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

    // ---- Task A6: the person's own Sarvam key and the anonymous install id ------------------------

    // Made up: not a real key.
    private val sarvamKey = "sk_test_fake_0123456789abcdef"
    private val installId = "3f1c2a9e-7b4d-4e8a-9c1f-0a2b3c4d5e6f"

    private fun keyed(
        key: String? = sarvamKey,
        demoToken: String = token,
        client: OkHttpClient = OkHttpGuideApi.defaultClient(),
    ) = OkHttpGuideApi(
        server.url("/").toString().removeSuffix("/"),
        demoToken,
        client,
        sleep = { sleeps.add(it) },
        sarvamKey = { key },
        installId = installId,
    )

    private val secretHeaders = listOf("X-Sarvam-Key", "X-Install-Id", "X-Demo-Token")

    @Test
    fun headersSentOnlyToBackendHost() {
        val other = MockWebServer()
        other.start()
        try {
            // A client that follows redirects, so that a response can send the next request elsewhere.
            val following = OkHttpGuideApi.defaultClient().newBuilder().followRedirects(true).build()
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/elsewhere")))
            other.enqueue(MockResponse().setBody(example("step-response.json")))

            keyed(client = following).step(step)

            val toBackend = taken()
            assertEquals(sarvamKey, toBackend.getHeader("X-Sarvam-Key"))
            assertEquals(installId, toBackend.getHeader("X-Install-Id"))
            assertEquals(token, toBackend.getHeader("X-Demo-Token"))
            val elsewhere = other.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("/elsewhere", elsewhere.path)
            secretHeaders.forEach { assertNull(elsewhere.getHeader(it), it) }
        } finally {
            other.shutdown()
        }

        // Only the configured backend's scheme, host and port count as the backend.
        val api = OkHttpGuideApi("https://guide.example.com", token, sarvamKey = { sarvamKey }, installId = installId)
        assertTrue(api.isBackend("https://guide.example.com/v1/step".toHttpUrl()))
        assertTrue(api.isBackend("https://GUIDE.example.com:443/v1/key/check".toHttpUrl()))
        assertFalse(api.isBackend("https://other.example.com/v1/step".toHttpUrl()))
        assertFalse(api.isBackend("https://guide.example.com.evil.example/v1/step".toHttpUrl()))
        assertFalse(api.isBackend("http://guide.example.com/v1/step".toHttpUrl()))
        assertFalse(api.isBackend("https://guide.example.com:8443/v1/step".toHttpUrl()))
    }

    /**
     * A6 fix round 1: the guide service builds a client on the main thread for every call. Building one
     * opens nothing; the key is opened when a request is sent, on that call's own (background) thread,
     * and only again after the saved key changes.
     */
    @Test
    fun apiDoesNotDecryptOnEveryCall() {
        val store = MapStore()
        val cipher = FakeCipher()
        assertTrue(KeyVault(store, cipher).save(sarvamKey)) // saved from the app screen
        val serviceVault = KeyVault(store, cipher) // the guide service's own vault over the same file
        val base = server.url("/").toString().removeSuffix("/")
        fun client() = OkHttpGuideApi(base, token, sleep = { sleeps.add(it) }, sarvamKey = serviceVault::load)

        repeat(3) { client() }
        assertEquals(0, cipher.decrypts)

        repeat(3) {
            reply(200, example("step-response.json"))
            client().step(step)
        }
        assertEquals(1, cipher.decrypts)
        assertEquals(Thread.currentThread(), cipher.decryptThread)
        repeat(3) { assertEquals(sarvamKey, taken().getHeader("X-Sarvam-Key")) }

        val newer = "sk_test_fake_newer_9876543210"
        assertTrue(KeyVault(store, cipher).save(newer))
        repeat(2) {
            reply(200, example("step-response.json"))
            client().step(step)
        }
        assertEquals(2, cipher.decrypts)
        repeat(2) { assertEquals(newer, taken().getHeader("X-Sarvam-Key")) }

        KeyVault(store, cipher).remove()
        reply(200, example("step-response.json"))
        client().step(step)
        assertNull(taken().getHeader("X-Sarvam-Key"))
    }

    @Test
    fun noKeyHeaderWhenNoKeySaved() {
        reply(200, example("step-response.json"))
        reply(200, example("step-response.json"))

        keyed(key = null).step(step)
        keyed(key = "").step(step)

        repeat(2) {
            val request = taken()
            assertNull(request.getHeader("X-Sarvam-Key"))
            assertEquals(installId, request.getHeader("X-Install-Id"))
            assertEquals(token, request.getHeader("X-Demo-Token"))
        }
    }

    @Test
    fun emptyDemoTokenIsNotSent() {
        // Hosted user-key mode: the server enforces the demo token only when its owner set one.
        reply(200, """{"session_id":"abc"}""")

        assertEquals(ApiResult.Ok("abc"), keyed(demoToken = "").createSession(Language.EN))

        val request = taken()
        assertNull(request.getHeader("X-Demo-Token"))
        assertEquals(sarvamKey, request.getHeader("X-Sarvam-Key"))
        assertEquals(installId, request.getHeader("X-Install-Id"))
    }

    @Test
    fun keyNeverInToStringOrErrors() {
        val api = keyed()
        val results = mutableListOf<Any>()
        val echoes = listOf(
            401 to """{"error":"$sarvamKey"}""",
            401 to """{"error":"key_invalid","detail":"$sarvamKey"}""",
            402 to sarvamKey,
            429 to """{"error":"rate_limited","key":"$sarvamKey"}""",
            400 to sarvamKey,
            200 to sarvamKey,
        )
        for ((code, body) in echoes) {
            reply(code, body)
            results += api.step(step)
        }
        repeat(3) { reply(503, sarvamKey) }
        results += api.step(step)
        reply(200, """{"status":"$sarvamKey"}""")
        results += api.checkKey()
        reply(401, """{"error":"key_invalid","detail":"$sarvamKey"}""")
        results += api.checkKey()

        results.forEach { assertFalse(sarvamKey in it.toString(), it.toString()) }
        assertFalse(sarvamKey in api.toString())

        // A key that cannot be a header value is left out. OkHttp would otherwise throw, quoting it.
        repeat(server.requestCount) { taken() }
        val broken = "sk_test_line\nbreak_fake"
        reply(401, """{"error":"key_required"}""")
        val result = assertDoesNotThrow<ApiResult<StepResponse>> { keyed(key = broken).step(step) }
        assertEquals(ApiResult.Failed(401, ApiError.KEY_REQUIRED), result)
        assertNull(taken().getHeader("X-Sarvam-Key"))
    }

    @Test
    fun keyRequiredErrorMapsToMessage() {
        val api = keyed(key = null)

        reply(401, """{"error":"key_required"}""")
        assertEquals(ApiResult.Failed(401, ApiError.KEY_REQUIRED), api.step(step))
        assertEquals("Please add your Sarvam key in the NativeGuide app.", ApiError.KEY_REQUIRED.message)

        // Every call reads the error, and none of these is retried.
        reply(401, """{"error":"key_invalid"}""")
        assertEquals(ApiResult.Failed(401, ApiError.KEY_INVALID), api.transcribe(transcribe, wav))
        reply(402, """{"error":"no_credits"}""")
        assertEquals(ApiResult.Failed(402, ApiError.NO_CREDITS), api.createSession(Language.EN))
        reply(429, """{"error":"rate_limited"}""")
        assertEquals(ApiResult.Failed(429, ApiError.RATE_LIMITED), api.cancelTranscription(cancel))
        reply(401, """{"error":"unauthorized"}""")
        assertEquals(ApiResult.Failed(401, ApiError.UNAUTHORIZED), api.step(step))
        reply(401, """{"error":"something_new"}""")
        assertEquals(ApiResult.Failed(401), api.step(step))
        assertEquals(6, server.requestCount)
        assertEquals(emptyList<Long>(), sleeps)

        assertEquals(
            mapOf(
                ApiError.KEY_REQUIRED to "Please add your Sarvam key in the NativeGuide app.",
                ApiError.KEY_INVALID to "Your Sarvam key did not work. Please check it in the NativeGuide app.",
                ApiError.NO_CREDITS to "Your Sarvam key has no credits left. Please add credits, then try again.",
                ApiError.RATE_LIMITED to "Too many requests. Please wait a minute, then try again.",
                ApiError.UNAUTHORIZED to
                    "The server did not accept the demo token. Please check it in the NativeGuide app.",
            ),
            ApiError.entries.associateWith { it.message },
        )
    }

    @Test
    fun checkKeyParsesStatuses() {
        val api = keyed()
        val wire = listOf(
            "ok" to KeyCheckStatus.OK,
            "key_invalid" to KeyCheckStatus.KEY_INVALID,
            "no_credits" to KeyCheckStatus.NO_CREDITS,
            "unavailable" to KeyCheckStatus.UNAVAILABLE,
        )
        for ((status, expected) in wire) {
            reply(200, """{"status":"$status"}""")

            assertEquals(expected, api.checkKey())

            val request = taken()
            assertEquals("POST", request.method)
            assertEquals("/v1/key/check", request.path)
            assertEquals(0L, request.bodySize)
            assertEquals(sarvamKey, request.getHeader("X-Sarvam-Key"))
            assertEquals(installId, request.getHeader("X-Install-Id"))
            assertEquals(token, request.getHeader("X-Demo-Token"))
        }

        val failures = listOf(
            MockResponse().setResponseCode(401).setBody("""{"error":"key_required"}""") to KeyCheckStatus.KEY_REQUIRED,
            MockResponse().setResponseCode(401).setBody("""{"error":"key_invalid"}""") to KeyCheckStatus.KEY_INVALID,
            MockResponse().setResponseCode(402).setBody("""{"error":"no_credits"}""") to KeyCheckStatus.NO_CREDITS,
            MockResponse().setResponseCode(429).setBody("""{"error":"rate_limited"}""") to KeyCheckStatus.RATE_LIMITED,
            MockResponse().setResponseCode(401).setBody("""{"error":"unauthorized"}""") to KeyCheckStatus.UNAUTHORIZED,
            MockResponse().setBody("""{"status":"something_new"}""") to KeyCheckStatus.FAILED,
            MockResponse().setBody("""{"status":null}""") to KeyCheckStatus.FAILED,
            MockResponse().setBody("not json") to KeyCheckStatus.FAILED,
            MockResponse().setResponseCode(404) to KeyCheckStatus.FAILED,
        )
        for ((response, expected) in failures) {
            server.enqueue(response)
            assertEquals(expected, api.checkKey())
        }
        repeat(3) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        assertEquals(KeyCheckStatus.FAILED, api.checkKey())

        // v2-D: a key that passed the test is "Tested and encrypted".
        assertEquals("Tested and encrypted", KeyCheckStatus.OK.message)
        KeyCheckStatus.entries.forEach { assertTrue(it.message.isNotBlank(), it.name) }
    }

    // ---- v2-C: the remembered app names go with every step request ------------------------------

    private fun withApps(apps: () -> List<String>) =
        OkHttpGuideApi(server.url("/").toString().removeSuffix("/"), token, sleep = { sleeps.add(it) }, installedApps = apps)

    private fun stepJson(request: RecordedRequest) =
        ContractJson.parseToJsonElement(parts(request).single { it.name == "request" }.body.toString(Charsets.UTF_8)).jsonObject

    @Test
    fun stepCarriesTheRememberedAppNames() {
        reply(200, example("step-response.json"))
        val apps = listOf("Chrome", "Ola", "YouTube")

        withApps { apps }.step(step)

        val sent = stepPart(taken())
        assertEquals(step.copy(installedApps = apps), sent) // everything else unchanged
    }

    @Test
    fun noAppNamesLeavesTheFieldOut() {
        reply(200, example("step-response.json"))
        reply(200, example("step-response.json"))
        reply(200, example("step-response.json"))

        api.step(step) // the default: no provider
        withApps { emptyList() }.step(step)
        withApps { throw IllegalStateException("store failed") }.step(step) // a failing read counts as none

        repeat(3) { assertFalse("installed_apps" in stepJson(taken()), "attempt $it") }
    }

    @Test
    fun theProviderReplacesAnyListAlreadyOnTheRequest() {
        reply(200, example("step-response.json"))
        reply(200, example("step-response.json"))

        withApps { listOf("Ola") }.step(step.copy(installedApps = listOf("Stale")))
        withApps { emptyList() }.step(step.copy(installedApps = listOf("Stale")))

        assertEquals(listOf("Ola"), stepPart(taken()).installedApps)
        assertNull(stepPart(taken()).installedApps) // forgotten apps are not sent
    }

    @Test
    fun theListIsReadForEachStepAndARetrySendsTheSameOne() {
        var apps = listOf("Ola")
        val client = withApps { apps }
        reply(503)
        reply(200, example("step-response.json"))
        reply(200, example("step-response.json"))

        client.step(step)
        apps = emptyList() // "Forget my apps" between two steps
        client.step(step.copy(stepId = "step-2"))

        val first = stepPart(taken())
        val retry = stepPart(taken())
        val second = stepPart(taken())
        assertEquals(listOf("Ola"), first.installedApps)
        assertEquals(first, retry)
        assertEquals("step-2", second.stepId)
        assertNull(second.installedApps)
    }

    @Test
    fun appNamesGoOnlyWithStepRequests() {
        reply(200, """{"session_id":"s-1"}""")
        reply(200, example("transcribe-response.json"))
        val client = withApps { listOf("SecretApp") }

        client.createSession(Language.EN)
        client.transcribe(transcribe, wav)

        repeat(2) { assertFalse("SecretApp" in taken().body.readUtf8()) }
        assertFalse("SecretApp" in client.toString())
    }

    // ---- Spec 14.2: the typed turn --------------------------------------------------------------

    private val typedWords = "open YouTube and play a song"

    @Test
    fun textTurnPostsTheJsonWithTheSameHeaders() {
        reply(200, """{"status":"heard","transcription_id":"t-1","transcript":"open YouTube and play a song"}""")

        val result = keyed().textTurn("s-1", "t-1", Language.KN, typedWords) as ApiResult.Ok

        assertEquals(TranscribeStatus.HEARD, result.value.status)
        assertEquals(typedWords, result.value.transcript)
        val request = taken()
        assertEquals("POST", request.method)
        assertEquals("/v1/text-turn", request.path)
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        assertEquals(
            """{"session_id":"s-1","transcription_id":"t-1","language":"kn-IN","text":"open YouTube and play a song"}""",
            request.body.readUtf8(),
        )
        assertEquals(token, request.getHeader("X-Demo-Token"))
        assertEquals(sarvamKey, request.getHeader("X-Sarvam-Key"))
        assertEquals(installId, request.getHeader("X-Install-Id"))
    }

    @Test
    fun textTurnRetriesTheSameBodyAndMapsErrors() {
        reply(503)
        reply(200, """{"status":"withheld","transcription_id":"t-1"}""")
        val withheld = api.textTurn("s-1", "t-1", Language.EN, typedWords) as ApiResult.Ok
        assertEquals(TranscribeStatus.WITHHELD, withheld.value.status)
        assertEquals(taken().body.readUtf8(), taken().body.readUtf8()) // the same transcription id and words
        assertFalse(typedWords in withheld.toString())

        reply(401, """{"error":"key_required"}""")
        assertEquals(ApiResult.Failed(401, ApiError.KEY_REQUIRED), api.textTurn("s-1", "t-2", Language.EN, typedWords))
        reply(404)
        assertEquals(ApiResult.SessionGone, api.textTurn("s-1", "t-3", Language.EN, typedWords))
        reply(422, """{"detail":"text must be 1 to 500 characters"}""")
        val refused = api.textTurn("s-1", "t-4", Language.EN, typedWords)
        assertEquals(ApiResult.Failed(422), refused)
        assertFalse(typedWords in refused.toString())
    }
}
