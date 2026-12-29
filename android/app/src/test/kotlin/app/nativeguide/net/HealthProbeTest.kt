package app.nativeguide.net

import app.nativeguide.home.ServerStatus
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class HealthProbeTest {
    private val server = MockWebServer()
    private val probe = HealthProbe(OkHttpClient())
    private lateinit var base: String

    private fun reply(code: Int, body: String = "") {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    private fun taken(): RecordedRequest = server.takeRequest(5, TimeUnit.SECONDS)!!

    @BeforeEach
    fun start() {
        server.start()
        // Saved URLs have no trailing slash (BackendUrl.validate removes it).
        base = server.url("/").toString().removeSuffix("/")
    }

    @AfterEach
    fun stop() {
        server.shutdown()
    }

    /** Review T2 M5: a redirect is not a health answer, and is never followed (not to http, not anywhere). */
    @Test
    fun redirectIsUnreachableAndNotFollowed() {
        val elsewhere = MockWebServer()
        elsewhere.start()
        try {
            elsewhere.enqueue(MockResponse().setBody("""{"status":"ok","sarvam":"live"}"""))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", elsewhere.url("/healthz").toString()))

            assertEquals(ServerStatus.UNREACHABLE, probe.check(base))
            assertEquals(0, elsewhere.requestCount)
        } finally {
            elsewhere.shutdown()
        }
    }

    @Test
    fun liveSarvamIsLive() {
        reply(200, """{"status":"ok","sarvam":"live"}""")

        assertEquals(ServerStatus.LIVE, probe.check(base))
    }

    @Test
    fun fakeSarvamIsDemo() {
        reply(200, """{"status":"ok","sarvam":"fake"}""")

        assertEquals(ServerStatus.DEMO, probe.check(base))
    }

    @Test
    fun unknownFieldsAreIgnored() {
        reply(200, """{"status":"ok","sarvam":"live","version":"0.2"}""")

        assertEquals(ServerStatus.LIVE, probe.check(base))
    }

    @Test
    fun sendsAPlainGetToHealthzWithoutTheToken() {
        reply(200, """{"status":"ok","sarvam":"live"}""")

        probe.check(base)

        val request = taken()
        assertEquals("GET", request.method)
        assertEquals("/healthz", request.path)
        assertNull(request.getHeader("X-Demo-Token"))
        assertEquals(0L, request.bodySize)
    }

    @Test
    fun keepsABasePath() {
        reply(200, """{"status":"ok","sarvam":"fake"}""")

        assertEquals(ServerStatus.DEMO, probe.check("$base/api"))
        assertEquals("/api/healthz", taken().path)
    }

    @Test
    fun serverErrorIsUnreachable() {
        reply(500, """{"status":"ok","sarvam":"live"}""")

        assertEquals(ServerStatus.UNREACHABLE, probe.check(base))
    }

    @Test
    fun otherNonSuccessCodesAreUnreachable() {
        for (code in listOf(401, 404, 503)) {
            reply(code, """{"status":"ok","sarvam":"live"}""")
            assertEquals(ServerStatus.UNREACHABLE, probe.check(base), "HTTP $code")
        }
    }

    @Test
    fun malformedJsonIsUnreachable() {
        for (body in listOf("not json", "", "{", """{"status":"ok"}""", "[]", "<html>ok</html>")) {
            reply(200, body)
            assertEquals(ServerStatus.UNREACHABLE, probe.check(base), body)
        }
    }

    @Test
    fun unknownSarvamValueIsUnreachable() {
        for (value in listOf("\"maybe\"", "\"LIVE\"", "\"\"", "null", "1")) {
            reply(200, """{"status":"ok","sarvam":$value}""")
            assertEquals(ServerStatus.UNREACHABLE, probe.check(base), value)
        }
    }

    @Test
    fun statusOtherThanOkIsUnreachable() {
        reply(200, """{"status":"down","sarvam":"live"}""")

        assertEquals(ServerStatus.UNREACHABLE, probe.check(base))
    }

    @Test
    fun droppedConnectionIsUnreachable() {
        // Twice, in case OkHttp retries the connection once by itself.
        repeat(2) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }

        assertEquals(ServerStatus.UNREACHABLE, probe.check(base))
    }

    @Test
    fun brokenBodyIsUnreachable() {
        server.enqueue(
            MockResponse().setBody("""{"status":"ok","sarvam":"live"}""")
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )

        assertEquals(ServerStatus.UNREACHABLE, probe.check(base))
    }

    @Test
    fun refusedConnectionIsUnreachable() {
        server.shutdown()

        assertEquals(ServerStatus.UNREACHABLE, probe.check(base))
    }

    @Test
    fun unusableBaseUrlIsUnreachableAndDoesNotThrow() {
        for (bad in listOf("", "not a url", "ftp://example.com", "http://")) {
            assertEquals(ServerStatus.UNREACHABLE, probe.check(bad), bad)
        }
    }

    @Test
    fun aSilentServerGivesUpAfterAboutThreeSeconds() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        val started = System.nanoTime()
        val status = probe.check(base)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertEquals(ServerStatus.UNREACHABLE, status)
        // OkHttp's own 10 s read timeout would be far later; the probe's call timeout is 3 s.
        assertTrue(elapsedMs in 2_500..6_000, "took $elapsedMs ms")
    }
}
