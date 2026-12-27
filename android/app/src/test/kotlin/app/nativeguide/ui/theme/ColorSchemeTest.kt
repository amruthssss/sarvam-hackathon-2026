package app.nativeguide.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ColorSchemeTest {
    private val scheme = NativeGuideLightColors

    private fun slots(s: ColorScheme): Map<String, Color> = mapOf(
        "primary" to s.primary, "onPrimary" to s.onPrimary,
        "primaryContainer" to s.primaryContainer, "onPrimaryContainer" to s.onPrimaryContainer,
        "inversePrimary" to s.inversePrimary,
        "secondary" to s.secondary, "onSecondary" to s.onSecondary,
        "secondaryContainer" to s.secondaryContainer, "onSecondaryContainer" to s.onSecondaryContainer,
        "tertiary" to s.tertiary, "onTertiary" to s.onTertiary,
        "tertiaryContainer" to s.tertiaryContainer, "onTertiaryContainer" to s.onTertiaryContainer,
        "background" to s.background, "onBackground" to s.onBackground,
        "surface" to s.surface, "onSurface" to s.onSurface,
        "surfaceVariant" to s.surfaceVariant, "onSurfaceVariant" to s.onSurfaceVariant,
        "surfaceTint" to s.surfaceTint,
        "inverseSurface" to s.inverseSurface, "inverseOnSurface" to s.inverseOnSurface,
        "error" to s.error, "onError" to s.onError,
        "errorContainer" to s.errorContainer, "onErrorContainer" to s.onErrorContainer,
        "outline" to s.outline, "outlineVariant" to s.outlineVariant,
        "surfaceBright" to s.surfaceBright, "surfaceDim" to s.surfaceDim,
        "surfaceContainer" to s.surfaceContainer,
        "surfaceContainerHigh" to s.surfaceContainerHigh,
        "surfaceContainerHighest" to s.surfaceContainerHighest,
        "surfaceContainerLow" to s.surfaceContainerLow,
        "surfaceContainerLowest" to s.surfaceContainerLowest,
    )

    /** Hue in degrees and saturation (HSV) of an opaque colour. */
    private fun hueSat(c: Color): Pair<Float, Float> {
        val r = c.red; val g = c.green; val b = c.blue
        val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
        if (d == 0f) return 0f to 0f
        val h = when (max) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * (((b - r) / d) + 2f)
            else -> 60f * (((r - g) / d) + 4f)
        }
        return (if (h < 0) h + 360f else h) to (d / max)
    }

    @Test
    fun noSlotIsPurple() {
        val purple = slots(scheme).filter { (_, c) ->
            val (h, s) = hueSat(c)
            s > 0.15f && h in 250f..330f
        }
        assertTrue(purple.isEmpty(), "purple slots: ${purple.keys}")
    }

    @Test
    fun specRolesMapToMaterialSlots() {
        assertEquals(Color(0xFF0F766E), scheme.primary)
        assertEquals(Color(0xFFFFFFFF), scheme.onPrimary)
        assertEquals(Color(0xFFCCFBF1), scheme.primaryContainer)
        assertEquals(Color(0xFF0F172A), scheme.onSurface)
        assertEquals(Color(0xFF475569), scheme.onSurfaceVariant)
        assertEquals(Color(0xFFF8FAFC), scheme.surface)
        assertEquals(Color(0xFFCBD5E1), scheme.outline)
        assertEquals(Color(0xFFB91C1C), scheme.error)
        // Material 3 Card reads surfaceContainerHighest; the spec's card colour is white.
        assertEquals(Color(0xFFFFFFFF), scheme.surfaceContainerHighest)
    }
}
