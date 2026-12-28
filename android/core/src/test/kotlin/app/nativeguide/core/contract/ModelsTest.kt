package app.nativeguide.core.contract

import java.io.File
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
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
        assertEquals(listOf(Language.KN, Language.HI, Language.EN), Language.entries.filter { it.tested })
        Language.entries.forEach {
            assertEquals("\"${it.code}\"", ContractJson.encodeToString(Language.serializer(), it))
        }
    }
}
