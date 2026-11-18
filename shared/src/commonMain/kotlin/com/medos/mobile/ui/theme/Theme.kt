package com.medos.mobile.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.medos.mobile.SystemBarsEffect

enum class ThemeMode(val label: String) { System("System"), Light("Light"), Dark("Dark"), Black("AMOLED") }

/** Muted category colour. Used ONLY for small icon chips, dots and category labels. */
@Immutable data class Tone(val fg: Color) { val bg: Color get() = fg.copy(alpha = 0.14f) }

@Immutable
data class MedExtras(val teal: Tone, val violet: Tone, val green: Tone, val amber: Tone, val rose: Tone, val blue: Tone) {
    /** Stable order: Q-Bank providers pick their colour by index into this list. */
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
private fun navColors(mode: ThemeMode, dark: Boolean) = when {
    mode == ThemeMode.Black -> NavColors(Color(0xFF0A0D0E), Color(0xFF2A3135), Color(0xFF123B38), Color(0xFFB9F2EA), Color(0xFF8FA0A4), false)
    dark -> NavColors(Color(0xFF111A1E), Color(0xFF26343A), Color(0xFF2F4A52), Color(0xFFCBF3EC), Color(0xFF9AAAAE), true)
    else -> NavColors(Color.White, Color(0xFFD6DEE0), Color(0xFFD3F0EB), Color(0xFF053F3A), Color(0xFF566366), true)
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

/** True AMOLED: pure black canvas, near-black raised surfaces. */
private val BlackScheme = DarkScheme.copy(
    background = Color.Black, surface = Color.Black,
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF0A0B0B),
    surfaceContainer = Color(0xFF101213), surfaceContainerHigh = Color(0xFF161819),
    surfaceContainerHighest = Color(0xFF1E2122), surfaceVariant = Color(0xFF161819),
    outlineVariant = Color(0xFF232627), primaryContainer = Color(0xFF0E3733),
)

private val MedShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun MedTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.System -> isSystemInDarkTheme(); ThemeMode.Light -> false; else -> true }
    val scheme = when { mode == ThemeMode.Black -> BlackScheme; dark -> DarkScheme; else -> LightScheme }
    SystemBarsEffect(dark)
    MaterialTheme(colorScheme = scheme, typography = MedTypography, shapes = MedShapes) {
        // MaterialTheme does not provide LocalContentColor itself — components such as Surface do.
        // The app draws its own background with a Box, so without this every Text without an
        // explicit colour falls back to black, which is invisible in Dark/AMOLED.
        CompositionLocalProvider(
            LocalContentColor provides scheme.onSurface,
            LocalMedExtras provides if (dark) DarkExtras else LightExtras,
            LocalNavColors provides navColors(mode, dark),
            content = content,
        )
    }
}
