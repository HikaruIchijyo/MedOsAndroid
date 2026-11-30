package com.example.myapplication.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// ── Dark scheme ──────────────────────────────────────────────────────────────
private val MedOSDarkScheme = darkColorScheme(
    primary              = Color(0xFF8AD5BE),
    onPrimary            = Color(0xFF12392E),
    primaryContainer     = Color(0xFF284A3D),
    onPrimaryContainer   = Color(0xFFD1F3DF),
    secondary            = MedPurple,
    onSecondary          = Color.White,
    secondaryContainer   = MedPurple.copy(alpha = 0.15f),
    onSecondaryContainer = MedPurple,
    tertiary             = MedGreen,
    onTertiary           = Color(0xFF07120B),
    background           = DarkBg,
    onBackground         = OnDarkBg,
    surface              = DarkSurface,
    onSurface            = OnDarkSurface,
    surfaceVariant       = DarkSurfaceVariant,
    onSurfaceVariant     = OnDarkSurface,
    error                = MedRed,
    onError              = Color.White,
    outline              = BorderColor,
    outlineVariant       = BorderColor.copy(alpha = 0.5f)
)

// ── Light scheme ─────────────────────────────────────────────────────────────
private val MedOSLightScheme = lightColorScheme(
    primary              = Color(0xFF286D58),
    onPrimary            = Color.White,
    primaryContainer     = Color(0xFFDCECDF),
    onPrimaryContainer   = Color(0xFF214B38),
    secondary            = Color(0xFF7C3AED),   // violet-700
    onSecondary          = Color.White,
    secondaryContainer   = MedPurple.copy(alpha = 0.12f),
    onSecondaryContainer = Color(0xFF7C3AED),
    tertiary             = Color(0xFF16A34A),   // green-600
    onTertiary           = Color.White,
    background           = LightBg,
    onBackground         = OnLightBg,
    surface              = LightSurface,
    onSurface            = OnLightSurface,
    surfaceVariant       = LightSurfaceVariant,
    onSurfaceVariant     = OnLightSurface,
    error                = Color(0xFFDC2626),
    onError              = Color.White,
    outline              = BorderColorLight,
    outlineVariant       = BorderColorLight.copy(alpha = 0.5f)
)

// ── Composition local for theme state ────────────────────────────────────────
val LocalDarkTheme = compositionLocalOf { true }

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) MedOSDarkScheme else MedOSLightScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        val activity = remember(view) { view.context.themeActivity() }
        SideEffect {
            activity?.window?.let { window ->
                // The in-app theme may differ from Android's system theme.
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    CompositionLocalProvider(LocalDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography   = Typography,
            content      = content
        )
    }
}

private tailrec fun Context.themeActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext !== this) baseContext.themeActivity() else null
    else -> null
}
