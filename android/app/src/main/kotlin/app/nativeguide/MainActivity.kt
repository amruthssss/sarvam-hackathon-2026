package app.nativeguide

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.nativeguide.home.HomeScreen
import app.nativeguide.net.HealthProbe
import app.nativeguide.settings.SettingsStore
import app.nativeguide.ui.theme.NativeGuideTheme
import okhttp3.OkHttpClient

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = SettingsStore(this)
        // Its own client, not the guide's: the probe sends no token and sets its own 3 s call timeout.
        val probe = HealthProbe(OkHttpClient())
        setContent {
            NativeGuideTheme {
                HomeScreen(store, probe)
            }
        }
    }
}
