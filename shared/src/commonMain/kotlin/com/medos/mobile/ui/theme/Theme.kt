package com.medos.mobile.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.medos.mobile.SystemBarsEffect
import com.medos.mobile.rememberSystemColorScheme

enum class ThemeMode(val label: String) { System("System"), Light("Light"), Dark("Dark"), Black("AMOLED") }

/** Brand accent. Neutrals never change with it; only the primary roles do. */
enum class Accent(val label: String) {
    Teal("Teal"), Blue("Blue"), Indigo("Indigo"), Violet("Violet"),
    Green("Green"), Amber("Amber"), Orange("Orange"), Rose("Rose");

    internal val light: AccentRoles get() = when (this) {
        Teal -> AccentRoles(Color(0xFF0F766E), Color.White, Color(0xFFD3F0EB), Color(0xFF053F3A))
        Blue -> AccentRoles(Color(0xFF1B5E9E), Color.White, Color(0xFFD6E7FA), Color(0xFF0A2B4A))
        Indigo -> AccentRoles(Color(0xFF3F51B5), Color.White, Color(0xFFE0E4FB), Color(0xFF161C4A))
        Violet -> AccentRoles(Color(0xFF6A4BC4), Color.White, Color(0xFFE6DDFB), Color(0xFF2A1A55))
        Green -> AccentRoles(Color(0xFF15803D), Color.White, Color(0xFFD5F2DE), Color(0xFF04331A))
        Amber -> AccentRoles(Color(0xFF9A5B00), Color.White, Color(0xFFFFE3B8), Color(0xFF3D2600))
        Orange -> AccentRoles(Color(0xFFB34A00), Color.White, Color(0xFFFFDFC7), Color(0xFF3D1800))
        Rose -> AccentRoles(Color(0xFFB0185C), Color.White, Color(0xFFFBD9E6), Color(0xFF3F0A22))
    }

    internal val dark: AccentRoles get() = when (this) {
        Teal -> AccentRoles(Color(0xFF4FD1C0), Color(0xFF00201C), Color(0xFF12403B), Color(0xFFB9F2EA))
        Blue -> AccentRoles(Color(0xFF8FC2F5), Color(0xFF00213A), Color(0xFF0E3556), Color(0xFFCDE5FF))
        Indigo -> AccentRoles(Color(0xFFAAB6F5), Color(0xFF141A47), Color(0xFF262E66), Color(0xFFDFE3FF))
        Violet -> AccentRoles(Color(0xFFC4B0FF), Color(0xFF2A1A55), Color(0xFF3A2A66), Color(0xFFE9E1FF))
        Green -> AccentRoles(Color(0xFF6EDB8F), Color(0xFF04240F), Color(0xFF124A26), Color(0xFFC6F5D3))
        Amber -> AccentRoles(Color(0xFFF5C56B), Color(0xFF3D2600), Color(0xFF4A3208), Color(0xFFFFE7BE))
        Orange -> AccentRoles(Color(0xFFFFB27A), Color(0xFF3A1700), Color(0xFF4E2200), Color(0xFFFFDFC7))
        Rose -> AccentRoles(Color(0xFFF79ABF), Color(0xFF3F0A22), Color(0xFF5A1232), Color(0xFFFBD9E6))
    }
}

internal data class AccentRoles(val primary: Color, val onPrimary: Color, val container: Color, val onContainer: Color)

/** Muted category colour. Used ONLY for small icon chips, dots and category labels. */
@Immutable data class Tone(val fg: Color) { val bg: Color get() = fg.copy(alpha = 0.14f) }

@Immutable
data class MedExtras(val teal: Tone, val violet: Tone, val green: Tone, val amber: Tone, val rose: Tone, val blue: Tone) {
    /** Stable tone order used for categorical colouring across screens. */
    val all: List<Tone> get() = listOf(teal, violet, green, amber, rose, blue)
}

private val LightExtras = MedExtras(Tone(Color(0xFF0F766E)), Tone(Color(0xFF6D4AE0)), Tone(Color(0xFF15803D)),
    Tone(Color(0xFFB45309)), Tone(Color(0xFFBE185D)), Tone(Color(0xFF1D6FB8)))
private val DarkExtras = MedExtras(Tone(Color(0xFF2DD4BF)), Tone(Color(0xFFA78BFA)), Tone(Color(0xFF4ADE80)),
    Tone(Color(0xFFFBBF24)), Tone(Color(0xFFF472B6)), Tone(Color(0xFF60A5FA)))

val LocalMedExtras = staticCompositionLocalOf<MedExtras> { error("Wrap content in MedTheme") }
object Med { val extras: MedExtras @Composable get() = LocalMedExtras.current }

/** Floating nav bar / dock colours. Dark = raised slate with shadow. AMOLED = near-black with a bright edge, no shadow. */
@Immutable data class NavColors(val container: Color, val border: Color, val selected: Color, val onSelected: Color, val idle: Color, val elevated: Boolean)
val LocalNavColors = staticCompositionLocalOf { NavColors(Color.Black, Color.Gray, Color.DarkGray, Color.White, Color.Gray, false) }

/** Nav colours follow the active scheme, so an accent or wallpaper palette reaches the floating bar too. */
private fun navColors(mode: ThemeMode, dark: Boolean, scheme: ColorScheme) = when {
    mode == ThemeMode.Black -> NavColors(Color(0xFF0A0D0E), Color(0xFF2A3135), scheme.primaryContainer, scheme.onPrimaryContainer, scheme.onSurfaceVariant, false)
    dark -> NavColors(Color(0xFF111A1E), Color(0xFF26343A), scheme.primaryContainer, scheme.onPrimaryContainer, scheme.onSurfaceVariant, true)
    else -> NavColors(Color.White, Color(0xFFD6DEE0), scheme.primaryContainer, scheme.onPrimaryContainer, scheme.onSurfaceVariant, true)
}

private val LightScheme = lightColorScheme(
    primary = Color(0xFF0F766E), onPrimary = Color.White,
    primaryContainer = Color(0xFFD3F0EB), onPrimaryContainer = Color(0xFF053F3A),
    secondary = Color(0xFF4A635F), onSecondary = Color.White,
    background = Color(0xFFF5F7F8), onBackground = Color(0xFF111718),
    surface = Color(0xFFF5F7F8), onSurface = Color(0xFF111718),
    surfaceVariant = Color(0xFFE6ECED), onSurfaceVariant = Color(0xFF566366),
    outline = Color(0xFF8A9699), outlineVariant = Color(0xFFDCE3E5),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFEFF3F4), surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE6ECED), error = Color(0xFFBA1A1A),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF4FD1C0), onPrimary = Color(0xFF00201C),
    primaryContainer = Color(0xFF12403B), onPrimaryContainer = Color(0xFFB9F2EA),
    secondary = Color(0xFFA9C7C1), onSecondary = Color(0xFF133530),
    background = Color(0xFF0D1214), onBackground = Color(0xFFE6EDEE),
    surface = Color(0xFF0D1214), onSurface = Color(0xFFE6EDEE),
    surfaceVariant = Color(0xFF1D292E), onSurfaceVariant = Color(0xFF9AAAAE),
    outline = Color(0xFF677579), outlineVariant = Color(0xFF26343A),
    surfaceContainerLowest = Color(0xFF090D0F), surfaceContainerLow = Color(0xFF121A1D),
    surfaceContainer = Color(0xFF172125), surfaceContainerHigh = Color(0xFF1D292E),
    surfaceContainerHighest = Color(0xFF243238), error = Color(0xFFFFB4AB),
)

/** True AMOLED: pure black canvas, near-black raised surfaces, accent roles kept. */
private fun ColorScheme.amoled(): ColorScheme = copy(
    background = Color.Black, surface = Color.Black,
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF0A0B0B),
    surfaceContainer = Color(0xFF101213), surfaceContainerHigh = Color(0xFF161819),
    surfaceContainerHighest = Color(0xFF1E2122), surfaceVariant = Color(0xFF161819),
    outlineVariant = Color(0xFF232627),
)

/** The neutral base for a mode, with only the primary roles taken from [accent]. */
private fun accentScheme(accent: Accent, dark: Boolean, amoled: Boolean): ColorScheme {
    val base = when {
        amoled -> DarkScheme.amoled()
        dark -> DarkScheme
        else -> LightScheme
    }
    val a = if (dark) accent.dark else accent.light
    return base.copy(
        primary = a.primary, onPrimary = a.onPrimary,
        primaryContainer = a.container, onPrimaryContainer = a.onContainer,
    )
}

/** Swatch colour for pickers: the accent's primary in the mode currently on screen. */
@Composable
fun Accent.swatch(): Color {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (dark) this.dark.primary else this.light.primary
}

private val MedShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(28.dp),
)

/**
 * @param dynamicColor Material You: use the wallpaper palette (Android 12+). Ignored where unsupported.
 * @param accent brand accent when [dynamicColor] is off or unavailable.
 */
@Composable
fun MedTheme(
    mode: ThemeMode,
    dynamicColor: Boolean = false,
    accent: Accent = Accent.Teal,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) { ThemeMode.System -> isSystemInDarkTheme(); ThemeMode.Light -> false; else -> true }
    val system = if (dynamicColor) rememberSystemColorScheme(dark) else null
    val scheme = when {
        mode == ThemeMode.Black -> (system ?: accentScheme(accent, true, amoled = true)).amoled()
        system != null -> system
        else -> accentScheme(accent, dark, amoled = false)
    }
    SystemBarsEffect(dark)
    MaterialTheme(colorScheme = scheme, typography = MedTypography, shapes = MedShapes) {
        // MaterialTheme does not provide LocalContentColor itself — components such as Surface do.
        // The app draws its own background with a Box, so without this every Text without an
        // explicit colour falls back to black, which is invisible in Dark/AMOLED.
        CompositionLocalProvider(
            LocalContentColor provides scheme.onSurface,
            LocalMedExtras provides if (dark) DarkExtras else LightExtras,
            LocalNavColors provides navColors(mode, dark, scheme),
            content = content,
        )
    }
}
