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

/** Every Material 3 slot is set, so no baseline (purple) default can leak into a component. */
internal val NativeGuideLightColors = lightColorScheme(
    primary = Teal700,
    onPrimary = OnPrimary,
    primaryContainer = PrimaryContainer,
    onPrimaryContainer = Teal900,
    inversePrimary = Teal300,
    secondary = Slate700,
    onSecondary = OnPrimary,
    secondaryContainer = Slate200,
    onSecondaryContainer = Slate900,
    tertiary = Teal700,
    onTertiary = OnPrimary,
    tertiaryContainer = Teal100,
    onTertiaryContainer = Teal900,
    background = Surface,
    onBackground = Slate900,
    surface = Surface,
    onSurface = Slate900,
    surfaceVariant = Slate100,
    onSurfaceVariant = Slate600,
    surfaceTint = Teal700,
    inverseSurface = Slate900,
    inverseOnSurface = Surface,
    error = Red700,
    onError = OnPrimary,
    errorContainer = Red100,
    onErrorContainer = Red900,
    outline = Outline,
    outlineVariant = Slate200,
    scrim = Color.Black,
    surfaceBright = Card,
    surfaceDim = Slate200,
    surfaceContainer = Slate100,
    surfaceContainerHigh = Card,
    // Material 3 Card reads surfaceContainerHighest: the spec's card colour.
    surfaceContainerHighest = Card,
    surfaceContainerLow = Surface,
    surfaceContainerLowest = Card,
)

@Composable
fun NativeGuideTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NativeGuideLightColors,
        typography = NativeGuideTypography,
        content = content,
    )
}
