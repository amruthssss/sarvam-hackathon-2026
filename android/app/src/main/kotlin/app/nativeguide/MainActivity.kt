package app.nativeguide

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.nativeguide.core.contract.Language
import app.nativeguide.settings.BackendConfig
import app.nativeguide.settings.BackendUrl
import app.nativeguide.settings.DemoToken
import app.nativeguide.settings.SettingsStore
import app.nativeguide.ui.theme.NativeGuideTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = SettingsStore(this)
        setContent {
            NativeGuideTheme {
                SetupScreen(store)
            }
        }
    }
}

@Composable
private fun SetupScreen(store: SettingsStore) {
    val context = LocalContext.current
    var saved by remember { mutableStateOf(store.load()) }
    var url by rememberSaveable { mutableStateOf(saved?.baseUrl.orEmpty()) }
    // Never pre-filled, and kept out of saved instance state.
    var token by remember { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf(saved?.language ?: Language.EN) }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    val validUrl = BackendUrl.validate(url, BuildConfig.DEBUG)
    val tokenToSave = DemoToken.toSave(token, saved?.demoToken)
    val button = Modifier.fillMaxWidth().heightIn(min = 56.dp)
    val urlError = url.isNotBlank() && validUrl == null
    val tokenError = token.isNotEmpty() && !DemoToken.isValid(token)

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = "NativeGuide setup", style = MaterialTheme.typography.headlineMedium)

            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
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
                onValueChange = { token = it },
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
            if (saved != null) {
                Text(text = "Token saved", style = MaterialTheme.typography.bodyLarge)
            }

            Text(text = "Language", style = MaterialTheme.typography.titleLarge)
            Column(modifier = Modifier.selectableGroup()) {
                Language.entries.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .selectable(
                                selected = option == language,
                                onClick = { language = option },
                                role = Role.RadioButton,
                            ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option == language, onClick = null)
                        Text(
                            text = if (option.tested) option.displayName else "${option.displayName} (untested)",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }

            OutlinedButton(onClick = { microphone.launch(Manifest.permission.RECORD_AUDIO) }, modifier = button) {
                Text("Allow microphone")
            }
            OutlinedButton(
                onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                modifier = button,
            ) {
                Text("Open accessibility settings")
            }
            Button(
                onClick = {
                    if (validUrl != null && tokenToSave != null) {
                        store.save(BackendConfig(validUrl, tokenToSave, language))
                        saved = store.load()
                        url = validUrl
                        token = ""
                    }
                },
                enabled = validUrl != null && tokenToSave != null,
                modifier = button,
            ) {
                Text("Save")
            }
        }
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
}

private val Language.displayName: String
    get() = when (this) {
        Language.KN -> "Kannada"
        Language.HI -> "Hindi"
        Language.EN -> "English"
        Language.BN -> "Bengali"
        Language.GU -> "Gujarati"
        Language.ML -> "Malayalam"
        Language.MR -> "Marathi"
        Language.OD -> "Odia"
        Language.PA -> "Punjabi"
        Language.TA -> "Tamil"
        Language.TE -> "Telugu"
    }
