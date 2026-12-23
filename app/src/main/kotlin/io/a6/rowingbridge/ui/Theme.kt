package io.a6.rowingbridge.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.a6.rowingbridge.ThemeMode
import io.a6.rowingbridge.Zone

/** Colours with a fixed meaning on the instruments; the Material colours are derived from them. */
@Immutable
class Palette(
    val dark: Boolean,
    val background: Color,
    val panel: Color,
    val raised: Color,
    val line: Color,
    val track: Color,
    val trackMajor: Color,
    val ink: Color,
    val muted: Color,
    val distance: Color,
    val pace: Color,
    val accent: Color,
    val rate: Color,
    val power: Color,
    val alert: Color,
    val onAccent: Color,
) {
    fun zone(zone: Zone) =
        when (zone) {
            Zone.IN -> power
            Zone.HIGH -> alert
            Zone.LOW, Zone.NONE -> rate
        }
}

private val DarkPalette =
    Palette(
        dark = true,
        background = Color(0xff001b23),
        panel = Color(0xff002b36),
        raised = Color(0xff073642),
        line = Color(0xff1d5361),
        track = Color(0xff0e4150),
        trackMajor = Color(0xff1d5868),
        ink = Color(0xfff2efe4),
        muted = Color(0xff9fb0b0),
        distance = Color(0xffd4a017),
        pace = Color(0xffe2632a),
        accent = Color(0xff2aa198),
        rate = Color(0xff3b9ae1),
        power = Color(0xff8fb339),
        alert = Color(0xffe0453a),
        onAccent = Color(0xff00141a),
    )

private val LightPalette =
    Palette(
        dark = false,
        background = Color(0xfff4f0e4),
        panel = Color(0xfffcf9f1),
        raised = Color(0xffebe5d4),
        line = Color(0xffcbc0a5),
        track = Color(0xffddd5c0),
        trackMajor = Color(0xffb9ad8f),
        ink = Color(0xff0f2a33),
        muted = Color(0xff4f6569),
        distance = Color(0xffa67700),
        pace = Color(0xffc4481a),
        accent = Color(0xff16807a),
        rate = Color(0xff1f6fb8),
        power = Color(0xff557a10),
        alert = Color(0xffc4302a),
        onAccent = Color(0xffffffff),
    )

private val LocalPalette = staticCompositionLocalOf { DarkPalette }

val palette: Palette
    @Composable @ReadOnlyComposable
    get() = LocalPalette.current

/** Narrow digits of equal width, so readings are big and don't jump around. */
val NumberStyle =
    TextStyle(
        fontFamily =
            FontFamily(
                Font(DeviceFontFamilyName("sans-serif-condensed"), FontWeight.Medium),
                Font(DeviceFontFamilyName("sans-serif-condensed"), FontWeight.Bold),
            ),
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = "tnum",
    )

@Composable
fun RowingBridgeTheme(
    mode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val dark =
        when (mode) {
            ThemeMode.SYSTEM -> isSystemInDarkTheme()
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
        }
    val palette = if (dark) DarkPalette else LightPalette
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val colors =
        base.copy(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.accent,
            onPrimaryContainer = palette.onAccent,
            secondary = palette.accent,
            onSecondary = palette.onAccent,
            secondaryContainer = palette.raised,
            onSecondaryContainer = palette.ink,
            background = palette.background,
            onBackground = palette.ink,
            surface = palette.background,
            onSurface = palette.ink,
            surfaceVariant = palette.raised,
            onSurfaceVariant = palette.muted,
            surfaceContainerLowest = palette.background,
            surfaceContainerLow = palette.panel,
            surfaceContainer = palette.panel,
            surfaceContainerHigh = palette.raised,
            surfaceContainerHighest = palette.raised,
            outline = palette.muted,
            outlineVariant = palette.line,
            error = palette.alert,
            onError = palette.onAccent,
        )
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}
