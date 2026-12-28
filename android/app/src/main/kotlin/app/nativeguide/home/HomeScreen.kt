package app.nativeguide.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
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
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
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
import app.nativeguide.core.contract.Language
import app.nativeguide.net.HealthProbe
import app.nativeguide.service.GuideAccessibilityService
import app.nativeguide.settings.BackendConfig
import app.nativeguide.settings.BackendUrl
import app.nativeguide.settings.DemoToken
import app.nativeguide.settings.SettingsStore
import app.nativeguide.ui.theme.LocalNativeGuideColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

/**
 * The app's home screen: what NativeGuide is, whether it is ready to guide, the language, how it works,
 * and, folded away, the demo server setup. The service and microphone states are read again on every
 * resume, so coming back from Settings or the permission prompt updates the rows without a restart.
 * Every action only opens a system screen or the permission prompt; the user does the rest.
 */
@Composable
fun HomeScreen(store: SettingsStore, probe: HealthProbe) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    var saved by remember { mutableStateOf(store.load()) }
    var language by rememberSaveable { mutableStateOf(saved?.language ?: Language.EN) }
    var serviceOn by remember { mutableStateOf(guideServiceOn(context)) }
    var micAllowed by remember { mutableStateOf(microphoneAllowed(context)) }
    val server = remember(probe) {
        ServerCheck(probe, if (saved == null) ServerStatus.NOT_SET else ServerStatus.CHECKING)
    }
    var setupOpen by rememberSaveable { mutableStateOf(false) }
    var scrollToSetup by remember { mutableIntStateOf(0) }
    var url by rememberSaveable { mutableStateOf(saved?.baseUrl.orEmpty()) }
    // Never pre-filled, and kept out of saved instance state.
    var token by remember { mutableStateOf("") }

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

    val validUrl = BackendUrl.validate(url, BuildConfig.DEBUG)
    val tokenToSave = DemoToken.toSave(token, saved?.demoToken)

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .verticalScroll(scroll)
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            BrandHeader()

            ReadinessSection(rows = readinessRows(serviceOn, micAllowed, server.status)) { kind ->
                when (kind) {
                    ReadinessKind.GUIDE_SERVICE ->
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    ReadinessKind.MICROPHONE -> microphone.launch(Manifest.permission.RECORD_AUDIO)
                    ReadinessKind.SERVER ->
                        if (server.status == ServerStatus.NOT_SET) {
                            setupOpen = true
                            scrollToSetup++
                        } else {
                            server.check(scope, saved)
                        }
                }
            }

            LanguageSection(selected = language) { option ->
                language = option
                // Kept straight away only when a config exists; otherwise Save stores it with the rest.
                val current = saved
                if (current != null) {
                    store.save(BackendConfig(current.baseUrl, current.demoToken, option))
                    saved = store.load()
                }
            }

            HowItWorksSection()

            DemoSetupSection(
                open = setupOpen,
                onToggle = { setupOpen = !setupOpen },
                url = url,
                onUrlChange = { url = it },
                urlError = url.isNotBlank() && validUrl == null,
                token = token,
                onTokenChange = { token = it },
                tokenError = token.isNotEmpty() && !DemoToken.isValid(token),
                tokenSaved = saved != null,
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
private fun BrandHeader() {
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
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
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
private fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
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
        if (tile.beta) BetaBadge(Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun BetaBadge(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Text(
        text = "Beta",
        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, lineHeight = 18.sp),
        color = colors.onSecondaryContainer,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.secondaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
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
                Text(text = "Demo setup", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "Backend URL and demo token",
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
                    label = { Text("Backend URL") },
                    singleLine = true,
                    isError = urlError,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (urlError) {
                    ErrorText(if (BuildConfig.DEBUG) "Enter an http or https address" else "Enter an https address")
                }

                OutlinedTextField(
                    value = token,
                    onValueChange = onTokenChange,
                    label = { Text("Demo token") },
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
