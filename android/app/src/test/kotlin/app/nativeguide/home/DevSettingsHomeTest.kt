package app.nativeguide.home

import app.nativeguide.BuildConfig
import app.nativeguide.audio.SheetText
import app.nativeguide.core.contract.Language
import app.nativeguide.net.ApiError
import app.nativeguide.net.KeyCheckStatus
import app.nativeguide.overlay.ApiErrorText
import app.nativeguide.overlay.ConfirmationText
import app.nativeguide.settings.FakeCipher
import app.nativeguide.settings.KeyVault
import app.nativeguide.settings.MapStore
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * T2: in the person's build (dev settings off) the home screen never shows or names the backend URL.
 * The server is baked in; "Demo setup" exists only in a dev-settings build.
 */
class DevSettingsHomeTest {
    private val devOnlyPhrases = listOf("backend url", "demo setup")

    @Test
    fun thePersonsBuildShowsOnlyWhatAPersonNeeds() {
        // P-AN item 6: readiness, language, how it works, the typed-request switch, the key and privacy;
        // v2-C: "Your apps" between the key and privacy.
        assertEquals(
            listOf(
                HomeSection.READINESS, HomeSection.LANGUAGE, HomeSection.HOW_IT_WORKS,
                HomeSection.TYPED_REQUESTS, HomeSection.SARVAM_KEY, HomeSection.APPS, HomeSection.PRIVACY,
            ),
            homeSections(devSettings = false),
        )
        assertTrue(HomeSection.PRIVACY in homeSections(devSettings = true))
    }

    @Test
    fun demoSetupHiddenWhenDevSettingsOff() {
        assertFalse(HomeSection.DEMO_SETUP in homeSections(devSettings = false))
        assertTrue(HomeSection.DEMO_SETUP in homeSections(devSettings = true))
        // Everything else stays, in the same order, "Your Sarvam key" among it.
        assertEquals(homeSections(devSettings = true) - HomeSection.DEMO_SETUP, homeSections(devSettings = false))
        assertTrue(HomeSection.SARVAM_KEY in homeSections(devSettings = false))

        // With nothing baked in, the server row offers no "Set up" (there is nothing to set up) and does not spin.
        fun serverRow(dev: Boolean) =
            readinessRows(serviceOn = true, micAllowed = true, server = ServerStatus.NOT_SET, devSettings = dev)
                .single { it.kind == ReadinessKind.SERVER }
        assertEquals(ReadinessRow(ReadinessKind.SERVER, ready = false, status = NO_SERVER_YET, actionLabel = null, waiting = false), serverRow(false))
        assertEquals(ReadinessRow(ReadinessKind.SERVER, ready = false, status = "Not set up", actionLabel = "Set up"), serverRow(true))
    }

    @Test
    fun keyCardSaysNoServerWhenDevSettingsOff() {
        assertEquals("This app has no server set up yet.", NO_SERVER_YET)
        assertEquals(NO_SERVER_YET, needsServerNote(devSettings = false))
        assertEquals("Save the backend URL in Demo setup to test the key.", needsServerNote(devSettings = true))
    }

    @Test
    fun keyCheckWordingFollowsTheMode() {
        assertEquals("Could not reach the NativeGuide server. Please try again in a minute.", keyCheckLine(KeyCheckStatus.FAILED, devSettings = false))
        assertEquals(
            "Could not reach the NativeGuide server. Please check the backend URL and try again.",
            keyCheckLine(KeyCheckStatus.FAILED, devSettings = true),
        )
        assertEquals(
            "The server did not accept the demo token. Please check it in Demo setup.",
            keyCheckLine(KeyCheckStatus.UNAUTHORIZED, devSettings = true),
        )
        for (status in KeyCheckStatus.entries.filter { it != KeyCheckStatus.FAILED && it != KeyCheckStatus.UNAUTHORIZED }) {
            assertEquals(status.message, keyCheckLine(status, devSettings = false), status.name)
            assertEquals(status.message, keyCheckLine(status, devSettings = true), status.name)
        }

        // The key card's Test key uses it: the person's wording unless dev settings say otherwise.
        val store = MapStore()
        val cipher = FakeCipher()
        KeyVault(store, cipher).save("sk_test_fake_0123456789abcdef") // made up: not a real key
        val unreachable = checkSavedKey(KeyVault(store, cipher)) { KeyCheckStatus.FAILED }
        assertEquals(keyCheckLine(KeyCheckStatus.FAILED, devSettings = false), unreachable.line.text)
        val devUnreachable = checkSavedKey(KeyVault(store, cipher), devSettings = true) { KeyCheckStatus.FAILED }
        assertEquals(keyCheckLine(KeyCheckStatus.FAILED, devSettings = true), devUnreachable.line.text)
    }

    @Test
    fun noBackendUrlInUserFacingText() {
        // Every line the person's build can show on the home screen or in the guide.
        val texts = buildList {
            addAll(HOW_IT_WORKS)
            add(KEY_PRIVACY_NOTE)
            add(needsServerNote(devSettings = false))
            KeyCheckStatus.entries.forEach { add(keyCheckLine(it, devSettings = false)) }
            for (status in ServerStatus.entries) {
                readinessRows(serviceOn = false, micAllowed = false, server = status, devSettings = false).forEach { row ->
                    add(row.status)
                    row.actionLabel?.let(::add)
                }
            }
            for (language in Language.entries) {
                add(ConfirmationText.forLanguage(language).toString())
                add(TypedRequestCopy.forLanguage(language).toString())
                add(SheetText.forLanguage(language).toString())
                ApiError.entries.forEach { add(ApiErrorText.forLanguage(language, it)) }
            }
        }
        // The messages name the line by number only: a leaked address must not reach the test log.
        texts.forEachIndexed { index, text ->
            for (phrase in devOnlyPhrases) assertFalse(phrase in text.lowercase(), "\"$phrase\" in line $index")
            assertFalse("http" in text.lowercase(), "an address in line $index")
        }
        // The URL this build was made with (if any) appears in none of them. Never printed here.
        val baked = BuildConfig.DEFAULT_BACKEND_URL.removeSuffix("/")
        if (baked.isNotEmpty()) assertTrue(texts.none { baked in it }, "a user-facing line contains the baked URL")

        // In the sources, a string naming the backend URL or Demo setup lives only in the dev-only copy.
        val main = File(System.getProperty("repo.dir"), "android/app/src/main")
        val literal = Regex(""""(?:[^"\\\n]|\\.)*"""")
        val found = main.walk()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }
            .filter { !it.invariantSeparatorsPath.endsWith("home/DevSetupCopy.kt") }
            .flatMap { file ->
                val text = file.readText()
                val candidates = if (file.extension == "xml") sequenceOf(text) else literal.findAll(text).map { it.value }
                candidates.filter { c -> devOnlyPhrases.any { it in c.lowercase() } }.map { "${file.name}: ${it.take(80)}" }
            }
            .toList()
        assertEquals(emptyList<String>(), found)
    }
}
