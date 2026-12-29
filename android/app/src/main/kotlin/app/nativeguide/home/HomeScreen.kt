package app.nativeguide.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.nativeguide.BuildConfig
import app.nativeguide.R
import app.nativeguide.apps.LauncherApps
import app.nativeguide.core.contract.Language
import app.nativeguide.privacy.ConsentText
import app.nativeguide.privacy.consentLanguage
import java.util.Locale
import app.nativeguide.net.HealthProbe
import app.nativeguide.net.OkHttpGuideApi
import app.nativeguide.service.GuideAccessibilityService
import app.nativeguide.settings.BackendConfig
import app.nativeguide.settings.DemoToken
import app.nativeguide.settings.KeyStatus
import app.nativeguide.settings.SarvamKey
import app.nativeguide.settings.SettingsStore
import app.nativeguide.settings.devBackendUrl
import app.nativeguide.ui.theme.LocalNativeGuideColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The "How it works" copy, exactly as in the approved design, with one change the owner approved on
// 28 Dec 2026 (final review F4): the first line was "Tap the bubble, say the task", which invited
// speaking the task on this screen, where a request is held.
internal val HOW_IT_WORKS = listOf(
    "Open the app you need help with, then tap the bubble",
    "Tap the button that glows",
    "NativeGuide checks each step",
)
private const val SAFETY_NOTE = "Never taps for you. Never reads passwords or codes."

// Spec 13.3, verbatim.
internal const val KEY_PRIVACY_NOTE =
    "Your key is stored encrypted on this phone. It is sent over a secure connection to the " +
        "NativeGuide server only to talk to Sarvam, and is never saved there or written to any log."

/**
 * Spec 14.1: the typed-request switch's words, in the chosen language. English is the brief's, verbatim;
 * every other language has its own line (L-AN): machine drafts, native review pending (U9).
 */
internal data class TypedRequestCopy(val title: String, val helper: String) {
    companion object {
        private val english = TypedRequestCopy(
            "Type my request instead of speaking",
            "Shows a Type button next to the microphone.",
        )
        private val drafts = mapOf(
            Language.HI to TypedRequestCopy(
                "बोलने के बजाय अपना अनुरोध टाइप करें",
                "माइक्रोफ़ोन के पास एक टाइप करें बटन दिखाता है।",
            ),
            Language.KN to TypedRequestCopy(
                "ಮಾತನಾಡುವ ಬದಲು ನನ್ನ ವಿನಂತಿಯನ್ನು ಟೈಪ್ ಮಾಡಿ",
                "ಮೈಕ್ರೊಫೋನ್ ಪಕ್ಕದಲ್ಲಿ ಟೈಪ್ ಬಟನ್ ತೋರಿಸುತ್ತದೆ.",
            ),
            Language.BN to TypedRequestCopy(
                "বলার বদলে আমার অনুরোধ টাইপ করুন",
                "মাইক্রোফোনের পাশে একটি টাইপ বোতাম দেখায়।",
            ),
            Language.GU to TypedRequestCopy(
                "બોલવાને બદલે મારી વિનંતી ટાઇપ કરો",
                "માઇક્રોફોનની બાજુમાં ટાઇપ બટન બતાવે છે.",
            ),
            Language.ML to TypedRequestCopy(
                "സംസാരിക്കുന്നതിന് പകരം എന്റെ അഭ്യർത്ഥന ടൈപ്പ് ചെയ്യുക",
                "മൈക്രോഫോണിന് അടുത്ത് ഒരു ടൈപ്പ് ബട്ടൺ കാണിക്കുന്നു.",
            ),
            Language.MR to TypedRequestCopy(
                "बोलण्याऐवजी माझी विनंती टाइप करा",
                "मायक्रोफोनच्या शेजारी टाइप बटण दाखवते.",
            ),
            Language.OD to TypedRequestCopy(
                "କହିବା ବଦଳରେ ମୋ ଅନୁରୋଧ ଟାଇପ୍ କରନ୍ତୁ",
                "ମାଇକ୍ରୋଫୋନ୍ ପାଖରେ ଏକ ଟାଇପ୍ ବଟନ୍ ଦେଖାଏ।",
            ),
            Language.PA to TypedRequestCopy(
                "ਬੋਲਣ ਦੀ ਬਜਾਏ ਮੇਰੀ ਬੇਨਤੀ ਟਾਈਪ ਕਰੋ",
                "ਮਾਈਕ੍ਰੋਫ਼ੋਨ ਦੇ ਕੋਲ ਇੱਕ ਟਾਈਪ ਬਟਨ ਦਿਖਾਉਂਦਾ ਹੈ।",
            ),
            Language.TA to TypedRequestCopy(
                "பேசுவதற்குப் பதிலாக என் கோரிக்கையைத் தட்டச்சு செய்",
                "மைக்ரோஃபோனுக்கு அருகில் தட்டச்சு பொத்தானைக் காட்டும்.",
            ),
            Language.TE to TypedRequestCopy(
                "మాట్లాడే బదులు నా అభ్యర్థనను టైప్ చేయండి",
                "మైక్రోఫోన్ పక్కన టైప్ బటన్‌ను చూపిస్తుంది.",
            ),
        )

        fun forLanguage(language: Language): TypedRequestCopy = drafts[language] ?: english
    }
}

/** T2: the home screen's sections, top to bottom. v2-C added "Your apps". */
internal enum class HomeSection { READINESS, LANGUAGE, HOW_IT_WORKS, TYPED_REQUESTS, SARVAM_KEY, APPS, PRIVACY, DEMO_SETUP }

/** T2: Demo setup (the backend URL and demo token) only in a dev-settings build. */
internal fun homeSections(devSettings: Boolean): List<HomeSection> =
    HomeSection.entries.filter { devSettings || it != HomeSection.DEMO_SETUP }

/**
 * The app's home screen: what NativeGuide is, whether it is ready to guide, the language, how it works,
 * the person's own Sarvam key and, folded away in a dev-settings build only, the demo server setup
 * ([homeSections]). The person's build never shows or names the backend URL (T2). The service and microphone
 * states are read again on every resume, so coming back from Settings or the permission prompt updates
 * the rows without a restart. Every action only opens a system screen or the permission prompt, saves,
 * tests or removes the key, or reads, refreshes or forgets the app list (v2-C, only on the person's own
 * tap after consent); the user does the rest. A saved key is never shown again.
 */
@Composable
fun HomeScreen(store: SettingsStore, probe: HealthProbe) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    val devSettings = store.devSettings
    var saved by remember { mutableStateOf(store.load()) }
    var language by rememberSaveable { mutableStateOf(store.language()) }
    var serviceOn by remember { mutableStateOf(guideServiceOn(context)) }
    var micAllowed by remember { mutableStateOf(microphoneAllowed(context)) }
    val server = remember(probe) {
        ServerCheck(probe, if (saved == null) ServerStatus.NOT_SET else ServerStatus.CHECKING)
    }
    var setupOpen by rememberSaveable { mutableStateOf(false) }
    var scrollToSetup by remember { mutableIntStateOf(0) }
    // Demo setup's box: never filled in the person's build, so the address is not even held here.
    var url by rememberSaveable { mutableStateOf(if (devSettings) saved?.baseUrl.orEmpty() else "") }
    // Never pre-filled, and kept out of saved instance state.
    var token by remember { mutableStateOf("") }
    // The same for the key: the box is never pre-filled, and a saved key shows only as SarvamKey.MASK.
    var keyInput by remember { mutableStateOf("") }
    // hasKey() reads only the preferences. Whether the key still opens is found off the main thread below.
    var keyStatus by remember { mutableStateOf(if (store.sarvamKey.hasKey()) KeyStatus.SAVED else KeyStatus.NONE) }
    var keyEdits by remember { mutableIntStateOf(0) }
    // Spec 14.1: a plain preference, off by default.
    var typedRequests by remember { mutableStateOf(store.typedRequests.get()) }
    // P-AN: nothing else is usable before the person agrees to the privacy notice.
    var consented by remember { mutableStateOf(store.consent.agreed()) }
    var noticeOpen by rememberSaveable { mutableStateOf(false) }
    var withdrawn by rememberSaveable { mutableStateOf(false) }
    // v2-C: the remembered app names (preferences only) and the card's state. Never logged.
    var appsOptedIn by remember { mutableStateOf(store.installedApps.optedIn()) }
    var apps by remember { mutableStateOf(store.installedApps.apps()) }
    var appsBusy by remember { mutableStateOf(false) }
    var appsLine by remember { mutableStateOf<String?>(null) }
    var appsExpanded by rememberSaveable { mutableStateOf(false) }
    var appsEdits by remember { mutableIntStateOf(0) }
    val keyCard = remember { KeyCardRunner() }
    val keyClient = remember { OkHttpGuideApi.defaultClient() }
    LaunchedEffect(Unit) {
        // A key whose Keystore key was lost is never shown as saved. A save or removal meanwhile wins.
        val edits = keyEdits
        val found = withContext(Dispatchers.IO) { store.sarvamKey.status() }
        if (edits == keyEdits) keyStatus = found
    }

    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micAllowed = granted
    }

    OnResume {
        serviceOn = guideServiceOn(context)
        micAllowed = microphoneAllowed(context)
        server.check(scope, saved)
    }
    LaunchedEffect(scrollToSetup) {
        if (scrollToSetup > 0) {
            withFrameNanos { } // the opened section is laid out by the next frame
            scroll.animateScrollTo(scroll.maxValue)
        }
    }

    val validUrl = devBackendUrl(url, store.build.debug)
    // The token is optional (a hosted server in user-key mode needs none), so "none saved" is "".
    val tokenToSave = DemoToken.toSave(token, saved?.demoToken.orEmpty())
    val keyToSave = SarvamKey.normalize(keyInput)

    val openAccessibility = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    if (noticeOpen) {
        BackHandler { noticeOpen = false }
        PrivacyNoticeScreen(
            consentGiven = consented,
            onBack = { noticeOpen = false },
            onWithdraw = {
                // The key, the app list and the agreement go from this phone; the person turns the
                // service off themselves.
                keyEdits++
                appsEdits++
                store.withdrawConsent() // preferences only: no Keystore call
                keyStatus = KeyStatus.NONE
                keyInput = ""
                appsOptedIn = false
                apps = emptyList()
                appsLine = null
                appsBusy = false
                consented = false
                withdrawn = true
                noticeOpen = false
            },
        )
        return
    }
    if (!consented) {
        ConsentScreen(
            labels = ConsentText.forLanguage(consentLanguage(Locale.getDefault().language, language)),
            withdrawn = withdrawn,
            onAgree = {
                store.consent.agree()
                consented = true
                withdrawn = false
            },
            onReadFull = { noticeOpen = true },
            onOpenAccessibility = openAccessibility,
        )
        return
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .verticalScroll(scroll)
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            BrandHeader()

            for (section in homeSections(devSettings)) {
                when (section) {
                    HomeSection.READINESS ->
                        ReadinessSection(rows = readinessRows(serviceOn, micAllowed, server.status, devSettings)) { kind ->
                            when (kind) {
                                ReadinessKind.GUIDE_SERVICE ->
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                ReadinessKind.MICROPHONE -> microphone.launch(Manifest.permission.RECORD_AUDIO)
                                ReadinessKind.SERVER ->
                                    if (server.status != ServerStatus.NOT_SET) {
                                        server.check(scope, saved)
                                    } else if (devSettings) {
                                        setupOpen = true
                                        scrollToSetup++
                                    }
                            }
                        }

                    HomeSection.LANGUAGE ->
                        LanguageSection(selected = language) { option ->
                            language = option
                            // Kept straight away: the person's build never asks for a backend URL to save it with.
                            store.saveLanguage(option)
                            saved = store.load()
                        }

                    HomeSection.HOW_IT_WORKS -> HowItWorksSection()

                    HomeSection.TYPED_REQUESTS ->
                        TypedRequestSwitch(copy = TypedRequestCopy.forLanguage(language), on = typedRequests) { on ->
                            store.typedRequests.set(on)
                            typedRequests = on
                        }

                    HomeSection.SARVAM_KEY ->
                        SarvamKeySection(
                            input = keyInput,
                            onInputChange = { keyInput = it },
                            inputError = keyInput.isNotBlank() && keyToSave == null,
                            keyStatus = keyStatus,
                            canSave = keyToSave != null && !keyCard.busy,
                            canCheck = keyStatus != KeyStatus.NONE && saved != null && !keyCard.busy,
                            canRemove = keyStatus != KeyStatus.NONE && !keyCard.busy,
                            serverNote = if (keyStatus != KeyStatus.NONE && saved == null) needsServerNote(devSettings) else null,
                            line = keyCard.line,
                            checking = keyCard.checking,
                            checkingNote = keyCard.note,
                            onSave = {
                                if (keyToSave != null) {
                                    keyEdits++
                                    // Sealed on the IO thread: the first save also creates the Keystore key.
                                    keyCard.save(scope, seal = { store.sarvamKey.save(keyToSave) }) { sealed ->
                                        if (sealed) {
                                            keyStatus = KeyStatus.SAVED
                                            keyInput = ""
                                        }
                                    }
                                }
                            },
                            onCheck = {
                                val config = saved
                                if (config != null) {
                                    keyCard.check(
                                        scope,
                                        call = {
                                            // On the IO thread: the key is opened here for this one call and never kept.
                                            checkSavedKey(store.sarvamKey, devSettings) { key ->
                                                OkHttpGuideApi(
                                                    config.baseUrl,
                                                    config.demoToken,
                                                    keyClient,
                                                    sarvamKey = { key },
                                                    installId = store.installId.get(),
                                                ).checkKey()
                                            }
                                        },
                                    ) { result -> keyStatus = result.keyStatus }
                                }
                            },
                            onRemove = {
                                keyEdits++
                                store.sarvamKey.remove() // preferences only: no Keystore call
                                keyStatus = KeyStatus.NONE
                                keyInput = ""
                                keyCard.show("Key removed.")
                            },
                        )

                    HomeSection.APPS ->
                        AppsSection(
                            optedIn = appsOptedIn,
                            apps = apps,
                            busy = appsBusy,
                            line = appsLine,
                            expanded = appsExpanded,
                            onToggleExpanded = { appsExpanded = !appsExpanded },
                            onRead = {
                                // The person's own tap, after consent (this screen is not reachable before).
                                if (!appsBusy && store.consent.agreed()) {
                                    val edits = appsEdits
                                    appsBusy = true
                                    appsLine = null
                                    scope.launch {
                                        val found = withContext(Dispatchers.IO) { LauncherApps.read(context) }
                                        // A Forget or a withdrawal meanwhile wins: the result is dropped.
                                        if (edits != appsEdits || !store.consent.agreed()) return@launch
                                        appsBusy = false
                                        if (found == null) {
                                            appsLine = AppsCopy.READ_FAILED
                                        } else {
                                            store.installedApps.remember(found)
                                            apps = store.installedApps.apps()
                                            appsOptedIn = true
                                        }
                                    }
                                }
                            },
                            onForget = {
                                appsEdits++
                                store.installedApps.forget()
                                appsOptedIn = false
                                apps = emptyList()
                                appsExpanded = false
                                appsBusy = false
                                appsLine = AppsCopy.FORGOTTEN
                            },
                        )

                    HomeSection.PRIVACY -> PrivacySection(onOpen = { noticeOpen = true })

                    HomeSection.DEMO_SETUP ->
                        DemoSetupSection(
                            open = setupOpen,
                            onToggle = { setupOpen = !setupOpen },
                            url = url,
                            onUrlChange = { url = it },
                            urlError = url.isNotBlank() && validUrl == null,
                            token = token,
                            onTokenChange = { token = it },
                            tokenError = token.isNotEmpty() && !DemoToken.isValid(token),
                            tokenSaved = !saved?.demoToken.isNullOrEmpty(),
                            canSave = validUrl != null && tokenToSave != null,
                            onSave = {
                                if (validUrl != null && tokenToSave != null) {
                                    store.save(BackendConfig(validUrl, tokenToSave, language))
                                    saved = store.load()
                                    url = validUrl
                                    token = ""
                                    server.check(scope, saved)
                                }
                            },
                        )
                }
            }
        }
    }
}

/**
 * Runs the key card's Keystore and network work on the IO dispatcher, never the main thread, and holds
 * what the card shows. A newer action replaces one still running. The key never passes through here:
 * the save's and the check's own calls handle it.
 */
private class KeyCardRunner {
    var line by mutableStateOf<KeyLine?>(null)
        private set

    /** Saving or checking: the card's buttons wait. */
    var busy by mutableStateOf(false)
        private set
    var checking by mutableStateOf(false)
        private set

    /** The waking-up line, once a check has run for [WAKING_UP_AFTER_MS]. */
    var note by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    fun show(text: String, good: Boolean? = null) {
        stop()
        line = KeyLine(text, good)
    }

    fun save(scope: CoroutineScope, seal: () -> Boolean, onDone: (Boolean) -> Unit) {
        stop()
        busy = true
        line = null
        job = scope.launch {
            val sealed = withContext(Dispatchers.IO) { seal() }
            busy = false
            line = if (sealed) {
                KeyLine("Key saved.", good = true)
            } else {
                KeyLine("Could not save the key on this phone. Please try again.", good = false)
            }
            onDone(sealed)
        }
    }

    fun check(scope: CoroutineScope, call: () -> KeyCheckResult, onDone: (KeyCheckResult) -> Unit) {
        stop()
        busy = true
        checking = true
        line = null
        job = scope.launch {
            val started = System.nanoTime()
            val clock = launch {
                while (isActive) {
                    note = checkingNote((System.nanoTime() - started) / 1_000_000)
                    delay(CLOCK_TICK_MS)
                }
            }
            val result = withContext(Dispatchers.IO) { call() }
            clock.cancel()
            busy = false
            checking = false
            note = null
            line = result.line
            onDone(result)
        }
    }

    private fun stop() {
        job?.cancel()
        busy = false
        checking = false
        note = null
    }

    private companion object {
        const val CLOCK_TICK_MS = 500L
    }
}

/** Runs [HealthProbe] off the main thread. A newer check replaces one still running. */
private class ServerCheck(private val probe: HealthProbe, initial: ServerStatus) {
    var status by mutableStateOf(initial)
        private set
    private var job: Job? = null

    fun check(scope: CoroutineScope, config: BackendConfig?) {
        job?.cancel()
        if (config == null) {
            // No saved address: nothing to ask, and no network call.
            status = ServerStatus.NOT_SET
            return
        }
        status = ServerStatus.CHECKING
        val baseUrl = config.baseUrl
        job = scope.launch {
            status = withContext(Dispatchers.IO) { probe.check(baseUrl) }
        }
    }
}

@Composable
private fun OnResume(action: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(action)
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) latest()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

private fun guideServiceOn(context: Context): Boolean = isServiceEnabled(
    Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
    context.packageName,
    GuideAccessibilityService::class.java.name,
)

private fun microphoneAllowed(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

// --- Sections ---------------------------------------------------------------------------------------

@Composable
internal fun BrandHeader() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Image(
            painter = painterResource(R.drawable.ic_brand_mark),
            contentDescription = "NativeGuide logo",
            modifier = Modifier.size(56.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "NativeGuide",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = "Learn your phone, in your own language",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 16.sp, letterSpacing = 1.2.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        content()
    }
}

@Composable
internal fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        content = content,
    )
}

@Composable
private fun ReadinessSection(rows: List<ReadinessRow>, onAction: (ReadinessKind) -> Unit) {
    Section("READY TO GUIDE") {
        SectionCard {
            rows.forEachIndexed { index, row ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ReadinessLine(row, onAction)
            }
        }
    }
}

private val ReadinessKind.title: String
    get() = when (this) {
        ReadinessKind.GUIDE_SERVICE -> "Guide service"
        ReadinessKind.MICROPHONE -> "Microphone"
        ReadinessKind.SERVER -> "Server"
    }

@Composable
private fun ReadinessLine(row: ReadinessRow, onAction: (ReadinessKind) -> Unit) {
    val extra = LocalNativeGuideColors.current
    val colors = MaterialTheme.colorScheme
    // Not ready and nothing for the user to do: the server check is still running.
    val waiting = !row.ready && row.actionLabel == null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(
                    when {
                        row.ready -> extra.success
                        waiting -> colors.outline
                        else -> extra.attention
                    },
                ),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = row.kind.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(
                text = row.status,
                style = MaterialTheme.typography.bodyMedium,
                color = if (row.ready) extra.success else colors.onSurfaceVariant,
            )
        }
        val action = row.actionLabel
        when {
            row.ready -> Icon(
                imageVector = HomeIcons.Check,
                contentDescription = "Ready",
                tint = extra.success,
                modifier = Modifier.size(28.dp),
            )
            action != null -> Button(
                onClick = { onAction(row.kind) },
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(action)
            }
            waiting -> CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
        }
    }
}

@Composable
private fun LanguageSection(selected: Language, onSelect: (Language) -> Unit) {
    val tiles = remember { languageTiles() }
    Section("YOUR LANGUAGE") {
        Column(
            modifier = Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            tiles.chunked(2).forEach { pair ->
                // Both tiles of a row take the taller one's height, so wrapped text never clips.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    pair.forEach { tile ->
                        LanguageTileCard(
                            tile = tile,
                            selected = tile.language == selected,
                            onClick = { onSelect(tile.language) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun LanguageTileCard(
    tile: LanguageTile,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .heightIn(min = 72.dp)
            .clip(shape)
            .background(if (selected) colors.primaryContainer else colors.surfaceContainerLowest)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.primary else colors.outline,
                shape = shape,
            )
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = tile.nativeName,
                style = MaterialTheme.typography.titleLarge,
                color = if (selected) colors.onPrimaryContainer else colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                // The tile's own semantics already say "selected", so the mark adds nothing to read.
                Icon(
                    imageVector = HomeIcons.Check,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Text(
            text = tile.englishName,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun HowItWorksSection() {
    val colors = MaterialTheme.colorScheme
    Section("HOW IT WORKS") {
        SectionCard {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                HOW_IT_WORKS.forEachIndexed { index, text ->
                    Row(
                        modifier = Modifier.semantics(mergeDescendants = true) {},
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(colors.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${index + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.onPrimary,
                            )
                        }
                        Text(text = text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.primaryContainer)
                        .semantics(mergeDescendants = true) {}
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = HomeIcons.Lock,
                        contentDescription = "Safety",
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(24.dp),
                    )
                    Text(
                        text = SAFETY_NOTE,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onPrimaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** Spec 14.1: "Type my request instead of speaking". The whole row is the switch for TalkBack. */
@Composable
private fun TypedRequestSwitch(copy: TypedRequestCopy, on: Boolean, onChange: (Boolean) -> Unit) {
    SectionCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = copy.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = copy.helper,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = on, onCheckedChange = null)
        }
    }
}

/**
 * The person's own Sarvam API key (spec 13.3): the box, Save, Test key (v2-D) and Remove key, and the
 * privacy line. The box is masked while typing and emptied on save; a saved key is shown only as
 * [SarvamKey.MASK], and one that can no longer be opened is never shown as saved. A passed test reads
 * "Tested and encrypted" in green with a check mark. The status line is a polite live region, so
 * TalkBack reads the result.
 */
@Composable
private fun SarvamKeySection(
    input: String,
    onInputChange: (String) -> Unit,
    inputError: Boolean,
    keyStatus: KeyStatus,
    canSave: Boolean,
    canCheck: Boolean,
    canRemove: Boolean,
    /** Why Test key cannot run yet (no server), or null. */
    serverNote: String?,
    line: KeyLine?,
    checking: Boolean,
    checkingNote: String?,
    onSave: () -> Unit,
    onCheck: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val extra = LocalNativeGuideColors.current
    Section("YOUR SARVAM KEY") {
        SectionCard {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = keyStatusText(keyStatus),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (keyStatus == KeyStatus.UNREADABLE) colors.error else colors.onSurface,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    label = { Text("Your Sarvam API key") },
                    singleLine = true,
                    isError = inputError,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (inputError) {
                    ErrorText("Paste the whole key, with no spaces")
                }
                Text(text = KEY_PRIVACY_NOTE, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)

                Button(
                    onClick = onSave,
                    enabled = canSave,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp),
                ) {
                    Text("Save")
                }
                OutlinedButton(
                    onClick = onCheck,
                    enabled = canCheck,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp),
                ) {
                    Text(TEST_KEY_LABEL)
                }
                OutlinedButton(
                    onClick = onRemove,
                    enabled = canRemove,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp),
                ) {
                    Text("Remove key")
                }
                if (serverNote != null) {
                    Text(
                        text = serverNote,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }

                Column(
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (checking) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                            Text(text = TESTING, style = MaterialTheme.typography.bodyLarge)
                        }
                        if (checkingNote != null) {
                            Text(
                                text = checkingNote,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    } else if (line != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (line.good == true) {
                                // v2-D: a passed test ("Tested and encrypted") or a saved key. The words say it.
                                Icon(
                                    imageVector = HomeIcons.Check,
                                    contentDescription = null,
                                    tint = extra.success,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (line.good == true) FontWeight.SemiBold else null,
                                color = when (line.good) {
                                    true -> extra.success
                                    false -> colors.error
                                    null -> colors.onSurface
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (line.detail != null) {
                            Text(
                                text = line.detail,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DemoSetupSection(
    open: Boolean,
    onToggle: () -> Unit,
    url: String,
    onUrlChange: (String) -> Unit,
    urlError: Boolean,
    token: String,
    onTokenChange: (String) -> Unit,
    tokenError: Boolean,
    tokenSaved: Boolean,
    canSave: Boolean,
    onSave: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    SectionCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clickable(onClickLabel = if (open) "Hide" else "Show", role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = DevSetupCopy.SECTION_TITLE, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    text = DevSetupCopy.SECTION_SUMMARY,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            // The row's state description says expanded or collapsed, so the chevron is not read.
            Icon(
                imageVector = if (open) HomeIcons.ExpandLess else HomeIcons.ExpandMore,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
            )
        }
        if (open) {
            HorizontalDivider(color = colors.outlineVariant)
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = onUrlChange,
                    label = { Text(DevSetupCopy.URL_LABEL) },
                    singleLine = true,
                    isError = urlError,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (urlError) {
                    ErrorText(if (BuildConfig.DEBUG) "Enter an https address, or http to 10.0.2.2 or localhost" else "Enter an https address")
                }

                OutlinedTextField(
                    value = token,
                    onValueChange = onTokenChange,
                    label = { Text("Demo token (if needed)") },
                    singleLine = true,
                    isError = tokenError,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (tokenError) {
                    ErrorText("At least ${DemoToken.MIN_LENGTH} characters, no spaces")
                }
                if (tokenSaved) {
                    Text(text = "Token saved", style = MaterialTheme.typography.bodyLarge)
                }

                Button(
                    onClick = onSave,
                    enabled = canSave,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp),
                ) {
                    Text("Save")
                }
            }
        }
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
}
