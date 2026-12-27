package app.nativeguide.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Colours with no Material 3 slot: spotlight/attention and success. */
@Immutable
data class NativeGuideExtraColors(val attention: Color, val success: Color)

val LocalNativeGuideColors = staticCompositionLocalOf {
    NativeGuideExtraColors(attention = Amber500, success = Green700)
}

private val LightColors = lightColorScheme(
    primary = Teal700,
    onPrimary = OnPrimary,
    primaryContainer = PrimaryContainer,
    onPrimaryContainer = Slate900,
    background = Surface,
    onBackground = Slate900,
    surface = Surface,
    onSurface = Slate900,
    surfaceContainerLowest = Card,
    onSurfaceVariant = Slate600,
    outline = Outline,
    error = Red700,
    onError = OnPrimary,
)

@Composable
fun NativeGuideTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColors,
        typography = NativeGuideTypography,
        content = content,
    )
}
