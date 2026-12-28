package app.nativeguide.audio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.nativeguide.R
import app.nativeguide.ui.theme.NativeGuideTheme
import app.nativeguide.ui.theme.OnPrimary
import app.nativeguide.ui.theme.Teal700

/**
 * The path-B listening sheet: a white bottom sheet over the theme's flat 55% slate scrim. It records
 * nothing itself; "Tap to speak" only tells the controller, which starts the recorder. "Done" stops,
 * and "Cancel", Back, or leaving the sheet (`onStop`) cancels.
 */
class ListenActivity : ComponentActivity() {
    private var generation = NO_GENERATION
    private var listening by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        generation = intent.getLongExtra(ListenSheetBridge.EXTRA_GENERATION, NO_GENERATION)
        if (!ListenSheetBridge.attach(generation, this)) {
            finish()
            return
        }
        listening = savedInstanceState?.getBoolean(KEY_LISTENING) ?: false
        setContent {
            NativeGuideTheme {
                ListenSheetContent(
                    listening = listening,
                    onTapToSpeak = {
                        listening = true
                        ListenSheetBridge.tapToSpeak(generation)
                    },
                    onDone = {
                        ListenSheetBridge.done(generation)
                        finish()
                    },
                    onCancel = {
                        ListenSheetBridge.cancel(generation)
                        finish()
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ListenSheetBridge.shown(generation)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_LISTENING, listening)
    }

    override fun onStop() {
        super.onStop()
        // A rotation recreates the sheet; anything else that hides it cancels.
        if (isChangingConfigurations) return
        ListenSheetBridge.cancel(generation)
        if (!isFinishing) finish()
    }

    private companion object {
        const val NO_GENERATION = -1L
        const val KEY_LISTENING = "listening"
    }
}

@Composable
private fun ListenSheetContent(
    listening: Boolean,
    onTapToSpeak: () -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    val primary = ButtonDefaults.buttonColors(containerColor = Teal700, contentColor = OnPrimary)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Surface(
            color = Color.White,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.navigationBarsPadding().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(R.string.listen_title), style = MaterialTheme.typography.titleLarge)
                if (!listening) {
                    Button(
                        onClick = onTapToSpeak,
                        colors = primary,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(R.string.listen_tap_to_speak), style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    Text(stringResource(R.string.listen_listening), style = MaterialTheme.typography.bodyLarge)
                    Button(
                        onClick = onDone,
                        colors = primary,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(R.string.listen_done), style = MaterialTheme.typography.labelLarge)
                    }
                }
                TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.listen_cancel), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
