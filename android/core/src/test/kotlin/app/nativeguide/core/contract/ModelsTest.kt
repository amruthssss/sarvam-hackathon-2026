package app.nativeguide.core.contract

import java.io.File
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ModelsTest {
    private val bounds = Bounds(0, 450, 1080, 600)
    private val element = UiElement("e1", "switch", "Dark theme", "off", bounds, true)
    private val screen = ScreenSnapshot("com.android.settings", "Settings", true, bounds, listOf(element))

    private fun example(name: String): String =
        File(System.getProperty("contract.dir"), "examples/$name").readText()

    private inline fun <reified T> decode(json: String): T =
        ContractJson.decodeFromString(serializer<T>(), json)

    private inline fun <reified T> assertRoundTrip(value: T) {
        val serializer: KSerializer<T> = serializer()
        assertEquals(value, ContractJson.decodeFromString(serializer, ContractJson.encodeToString(serializer, value)))
    }

    @Test
    fun decodesContractStepRequestExample() {
        val request = decode<StepRequest>(example("step-request.json"))

        assertEquals(Language.KN, request.language)
        assertEquals("com.android.settings", request.screen.packageName)
        assertEquals("Display", request.screen.elements[1].label)
        assertEquals(Bounds(0, 450, 1080, 600), request.screen.elements[1].bounds)
        assertNull(request.lastStep)
    }

    @Test
    fun decodesContractStepResponseExample() {
        val response = decode<StepResponse>(example("step-response.json"))

        assertEquals(StepStatus.NEXT_STEP, response.status)
        assertEquals(DoneWhen(DoneWhenKind.TEXT_VISIBLE, "Font size"), response.doneWhen)
        assertEquals(Delivery.SPOKEN, response.delivery)
        assertTrue(response.playable)
        assertNull(response.transcript)
    }

    private inline fun <reified T> assertExampleRoundTrip(name: String) {
        val json = example(name)

        val encoded = ContractJson.encodeToString(serializer<T>(), decode<T>(json))

        assertEquals(ContractJson.parseToJsonElement(json), ContractJson.parseToJsonElement(encoded), name)
    }

    @Test
    fun transcribeExamplesRoundTrip() {
        assertExampleRoundTrip<TranscribeRequest>("transcribe-request.json")
        assertExampleRoundTrip<TranscribeResponse>("transcribe-response.json")
    }

    @Test
    fun cancelExamplesRoundTrip() {
        assertExampleRoundTrip<CancelTranscriptionRequest>("transcribe-cancel-request.json")
        assertExampleRoundTrip<CancelTranscriptionResponse>("transcribe-cancel-response.json")
    }

    @Test
    fun confirmedStepRequestExampleDecodes() {
        val request = decode<StepRequest>(example("step-request-confirmed.json"))
        val heard = decode<TranscribeResponse>(example("transcribe-response.json"))

        assertEquals(ConfirmedGoal(heard.transcriptionId, "Make the text bigger"), request.confirmedGoal)
    }

    @Test
    fun stepRequestWithoutConfirmedGoalOmitsTheField() {
        val json = ContractJson.encodeToString(StepRequest.serializer(), StepRequest("s-1", "s1", Language.EN, screen))

        assertFalse("confirmed_goal" in json, json)
    }

    /** v2-C: the optional app names. Left out when there are none, so an older server sees no new field. */
    @Test
    fun stepRequestCarriesInstalledAppsOnlyWhenSet() {
        fun keys(request: StepRequest) =
            ContractJson.parseToJsonElement(ContractJson.encodeToString(StepRequest.serializer(), request)).jsonObject

        val plain = StepRequest("s-1", "s1", Language.EN, screen)
        assertNull(plain.installedApps)
        assertFalse("installed_apps" in keys(plain), keys(plain).toString())
        assertEquals(setOf("session_id", "step_id", "language", "screen"), keys(plain).keys)

        val apps = listOf("Chrome", "Ola", "\u0CAE\u0CC6\u0CB8\u0CC7\u0C9C\u0CCD")
        val withApps = plain.copy(installedApps = apps)
        assertEquals(
            ContractJson.parseToJsonElement("""["Chrome","Ola","\u0CAE\u0CC6\u0CB8\u0CC7\u0C9C\u0CCD"]"""),
            keys(withApps)["installed_apps"],
        )
        assertRoundTrip(withApps)

        // A request without the field (every contract example) still decodes, with no apps.
        assertNull(decode<StepRequest>(example("step-request.json")).installedApps)
        assertEquals(apps, decode<StepRequest>(ContractJson.encodeToString(StepRequest.serializer(), withApps)).installedApps)
    }

    @Test
    fun transcribeAndSessionRequestsCarryOnlyTheirFields() {
        fun keys(json: String) = ContractJson.parseToJsonElement(json).jsonObject.keys

        assertEquals(
            setOf("session_id", "transcription_id", "language"),
            keys(ContractJson.encodeToString(TranscribeRequest.serializer(), TranscribeRequest("s-1", "t-1", Language.EN))),
        )
        assertEquals(
            setOf("language"),
            keys(ContractJson.encodeToString(CreateSessionRequest.serializer(), CreateSessionRequest(Language.EN))),
        )
    }

    @Test
    fun encodesTranscriptionStatusesAsContractStrings() {
        fun <T> wire(serializer: KSerializer<T>, values: List<T>) =
            values.map { ContractJson.encodeToString(serializer, it).trim('"') }

        assertEquals(
            listOf("heard", "not_heard", "withheld", "failed"),
            wire(TranscribeStatus.serializer(), TranscribeStatus.entries),
        )
        assertEquals(
            listOf("cancelled", "already_confirmed", "already_closed"),
            wire(CancelStatus.serializer(), CancelStatus.entries),
        )
    }

    @Test
    fun roundTripsEveryModel() {
        assertRoundTrip(bounds)
        assertRoundTrip(element)
        assertRoundTrip(screen)
        assertRoundTrip(LastStep("s0", StepResult.NOT_DONE))
        assertRoundTrip(DoneWhen(DoneWhenKind.TOGGLE_STATE, "on"))
        assertRoundTrip(StepRequest("s-1", "s1", Language.HI, screen, LastStep("s0", StepResult.SKIPPED)))
        assertRoundTrip(
            StepResponse(
                StepStatus.USER_INPUT, "s1", "e1", bounds, "Type it",
                DoneWhen(DoneWhenKind.SCREEN_CHANGED), "bXAz", Delivery.SPOKEN, "hello",
            ),
        )
        assertRoundTrip(CreateSessionRequest(Language.EN))
        assertRoundTrip(StepRequest("s-1", "s1", Language.EN, screen, confirmedGoal = ConfirmedGoal("t-1", "bigger text")))
        assertRoundTrip(CreateSessionResponse("s-1"))
        assertRoundTrip(ExplainRequest("s-1", Language.TA, screen))
        assertRoundTrip(ExplainResponse("A settings screen.", "bXAz", Delivery.SPOKEN))
        assertRoundTrip(HealthResponse("ok", "fake"))
        assertRoundTrip(ErrorBody("unauthorized"))
    }

    @Test
    fun encodesWireNames() {
        val request = StepRequest(
            "s-1", "s1", Language.KN,
            ScreenSnapshot("com.android.settings", elements = listOf(element.copy(state = null))),
        )

        val json = ContractJson.encodeToString(StepRequest.serializer(), request)

        assertTrue("\"package\"" in json, json)
        assertTrue("\"has_focused_password\":false" in json, json)
        assertTrue("\"step_id\"" in json, json)
        assertTrue("\"language\":\"kn-IN\"" in json, json)
        assertFalse("null" in json, json)
    }

    @Test
    fun encodesEnumsAsContractStrings() {
        fun <T> wire(serializer: KSerializer<T>, values: List<T>) =
            values.map { ContractJson.encodeToString(serializer, it).trim('"') }

        assertEquals(listOf("done", "not_done", "skipped"), wire(StepResult.serializer(), StepResult.entries))
        assertEquals(
            listOf("text_visible", "element_gone", "screen_changed", "toggle_state"),
            wire(DoneWhenKind.serializer(), DoneWhenKind.entries),
        )
        assertEquals(
            listOf("next_step", "task_done", "need_user", "user_input", "cannot_see", "refused"),
            wire(StepStatus.serializer(), StepStatus.entries),
        )
        assertEquals(listOf("spoken", "text_only"), wire(Delivery.serializer(), Delivery.entries))
    }

    @Test
    fun missingNullableFieldsDecodeAsNull() {
        val done = decode<StepResponse>("""{"status":"task_done","step_id":"s","instruction":"ok"}""")
        assertNull(done.bounds)
        assertEquals(Delivery.TEXT_ONLY, done.delivery)

        val silent = decode<StepResponse>(
            """{"status":"task_done","step_id":"s","instruction":"ok","delivery":"text_only"}""",
        )
        assertFalse(silent.playable)
    }

    /** ANS: a task_done may name the element that shows the answer; older backends send neither field. */
    @Test
    fun taskDoneMayCarryTheAnswersElement() {
        val answer = decode<StepResponse>(
            """{"status":"task_done","step_id":"s9","element_id":"e4","bounds":[0,300,1080,720],""" +
                """"instruction":"It is 24 degrees in Bengaluru.","delivery":"text_only"}""",
        )
        assertEquals(StepStatus.TASK_DONE, answer.status)
        assertEquals("e4", answer.elementId)
        assertEquals(Bounds(0, 300, 1080, 720), answer.bounds)
        assertNull(answer.doneWhen)
        assertRoundTrip(answer)
    }

    // Contract v0.3: every new field is optional, so v0.2 payloads still decode.

    @Test
    fun v02StepResponseStillDecodes() {
        val response = decode<StepResponse>(
            """{"status":"next_step","step_id":"s1","element_id":"e2","bounds":[0,450,1080,600],""" +
                """"instruction":"Tap Display.","done_when":{"kind":"text_visible","value":"Font size"},""" +
                """"audio_mp3_b64":"bXAz","delivery":"spoken"}""",
        )
        val snapshot = decode<ScreenSnapshot>(
            """{"package":"com.android.settings","title":"Settings","has_focused_password":false,"elements":[]}""",
        )

        assertEquals(StepStatus.NEXT_STEP, response.status)
        assertNull(response.action)
        assertNull(response.textToType)
        assertFalse(snapshot.moreBelow)
        assertNull(snapshot.moreBelowBounds)
    }

    @Test
    fun decodesActionAndTextToType() {
        val response = decode<StepResponse>(
            """{"status":"next_step","step_id":"s2","element_id":"e3","bounds":[40,120,1040,220],""" +
                """"instruction":"Type in the search box.","done_when":{"kind":"screen_changed"},""" +
                """"action":"type","text_to_type":"cooking videos"}""",
        )

        assertEquals(StepAction.TYPE, response.action)
        assertEquals("cooking videos", response.textToType)

        val wire = listOf("tap", "type", "scroll", "go_back")
        assertEquals(wire, StepAction.entries.map { ContractJson.encodeToString(StepAction.serializer(), it).trim('"') })
        wire.zip(StepAction.entries).forEach { (name, action) ->
            val step = decode<StepResponse>("""{"status":"next_step","step_id":"s","instruction":"ok","action":"$name"}""")
            assertEquals(action, step.action, name)
        }
        assertRoundTrip(
            StepResponse(
                StepStatus.NEXT_STEP, "s2", "e3", bounds, "Type it", DoneWhen(DoneWhenKind.SCREEN_CHANGED),
                action = StepAction.TYPE, textToType = "cooking videos",
            ),
        )
    }

    /** A3 ruling: an unknown `action` never fails the step; it decodes to null and is treated as a tap. */
    @Test
    fun unknownActionDecodesAsNullAndOtherEnumsStayStrict() {
        fun step(action: String) = decode<StepResponse>(
            """{"status":"next_step","step_id":"s","element_id":"e1","bounds":[0,450,1080,600],""" +
                """"instruction":"Tap Display.","action":$action}""",
        )

        for (unknown in listOf("\"swipe\"", "\"TAP\"", "\"\"", "3", "{\"kind\":\"tap\"}", "null")) {
            val response = step(unknown)
            assertNull(response.action, unknown)
            assertEquals("e1", response.elementId, unknown)
            assertEquals(Bounds(0, 450, 1080, 600), response.bounds, unknown)
        }
        assertEquals(StepAction.SCROLL, step("\"scroll\"").action)
        assertFalse(
            "\"action\"" in ContractJson.encodeToString(StepResponse.serializer(), step("\"swipe\"")),
            "a null action is left out, like every null",
        )

        assertThrows(SerializationException::class.java) {
            decode<StepResponse>("""{"status":"next_step","step_id":"s","instruction":"ok","delivery":"loud"}""")
        }
        assertThrows(SerializationException::class.java) {
            decode<StepResponse>("""{"status":"maybe","step_id":"s","instruction":"ok"}""")
        }
        assertThrows(SerializationException::class.java) {
            decode<StepResponse>("""{"status":"next_step","step_id":"s","instruction":"ok","done_when":{"kind":"wiggle"}}""")
        }
        assertThrows(SerializationException::class.java) {
            ContractJson.decodeFromString(StepAction.serializer(), "\"swipe\"")
        }
    }

    @Test
    fun encodesMoreBelowOnlyWhenTrueOrAlways() {
        fun encoded(snapshot: ScreenSnapshot) =
            ContractJson.parseToJsonElement(ContractJson.encodeToString(ScreenSnapshot.serializer(), snapshot)).jsonObject

        // ContractJson encodes defaults, so more_below is always sent; a null more_below_bounds is left out.
        val plain = encoded(ScreenSnapshot("com.android.settings", elements = listOf(element)))
        assertEquals(JsonPrimitive(false), plain["more_below"])
        assertFalse("more_below_bounds" in plain, plain.toString())

        val listBounds = Bounds(0, 300, 1080, 2200)
        val scrolling = ScreenSnapshot(
            "com.android.settings", elements = listOf(element), moreBelow = true, moreBelowBounds = listBounds,
        )
        val json = encoded(scrolling)
        assertEquals(JsonPrimitive(true), json["more_below"])
        assertEquals(ContractJson.parseToJsonElement("[0,300,1080,2200]"), json["more_below_bounds"])
        assertRoundTrip(scrolling)
    }

    @Test
    fun transcribeResponseNewFieldsDefaultNull() {
        val heard = decode<TranscribeResponse>("""{"status":"heard","transcription_id":"t-1","transcript":"hello"}""")

        assertNull(heard.confirmationAudioMp3B64)
        assertNull(heard.ackText)
        assertNull(heard.ackAudioMp3B64)
        assertNull(heard.waitAudioMp3B64)
        assertEquals(
            setOf("status", "transcription_id", "transcript"),
            ContractJson.parseToJsonElement(ContractJson.encodeToString(TranscribeResponse.serializer(), heard))
                .jsonObject.keys,
        )

        val spoken = decode<TranscribeResponse>(
            """{"status":"heard","transcription_id":"t-1","transcript":"hello","confirmation_audio_mp3_b64":"YzE=",""" +
                """"ack_text":"Okay.","ack_audio_mp3_b64":"YTE=","wait_audio_mp3_b64":"dzE="}""",
        )
        assertEquals("YzE=", spoken.confirmationAudioMp3B64)
        assertEquals("Okay.", spoken.ackText)
        assertEquals("YTE=", spoken.ackAudioMp3B64)
        assertEquals("dzE=", spoken.waitAudioMp3B64)
        assertRoundTrip(spoken)
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val response = decode<StepResponse>("""{"status":"task_done","step_id":"s","instruction":"ok","future":1}""")

        assertEquals("ok", response.instruction)
    }

    @ParameterizedTest
    @ValueSource(strings = ["[0,0,0,10]", "[10,0,5,10]", "[1,2,3]", "[\"a\",1,2,3]", "[\"0\",0,10,10]"])
    fun rejectsBadBounds(badBounds: String) {
        val json = """{"id":"e1","role":"button","label":"OK","bounds":$badBounds,"clickable":true}"""

        assertThrows(SerializationException::class.java) { decode<UiElement>(json) }
    }

    @Test
    fun snapshotInvariants() {
        assertThrows(IllegalArgumentException::class.java) {
            ScreenSnapshot("p", elements = List(61) { element.copy(id = "e$it") })
        }
        assertThrows(IllegalArgumentException::class.java) {
            ScreenSnapshot("p", hasFocusedPassword = true, elements = emptyList())
        }
    }

    @Test
    fun languageCodes() {
        assertEquals(
            listOf(
                "kn-IN", "hi-IN", "en-IN", "bn-IN", "gu-IN", "ml-IN",
                "mr-IN", "od-IN", "pa-IN", "ta-IN", "te-IN",
            ),
            Language.entries.map { it.code },
        )
        // L-AN: all 11 run end to end (docs/scorecard/2026-12-29-multilingual-run1.md); none is set apart.
        assertEquals(Language.entries.toList(), Language.entries.filter { it.tested })
        Language.entries.forEach {
            assertEquals("\"${it.code}\"", ContractJson.encodeToString(Language.serializer(), it))
        }
    }
}
