package com.example.myapplication.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// ── Dark clinical palette ────────────────────────────────────────────────────
val DarkBg              = Color(0xFF101918)
val DarkSurface         = Color(0xFF182321)
val DarkSurfaceVariant  = Color(0xFF23332F)
val DarkElevated        = Color(0xFF2A3C36)

// Accent colours (shared between light/dark)
val MedTeal         = Color(0xFF5CB5A4)
val MedTealLight    = Color(0xFF99F6E4)
val MedPurple       = Color(0xFF9D99BF)
val MedGreen        = Color(0xFF73B797)
val MedOrange       = Color(0xFFCA9B56)
val MedPink         = Color(0xFFC389A0)
val MedCyan         = Color(0xFF7AB1C6)
val MedRed          = Color(0xFFE18A83)

// Dark text / border tokens
val OnDarkBg            = Color(0xFFF8FAFC)
val OnDarkSurface       = Color(0xFFE5EDF7)
val TextSecondary       = Color(0xFFAABBB6)
val BorderColor         = Color(0xFF354740)

// Aliases used in Calculators / other screens (map to dark tokens)
val MutedText   = TextSecondary
val DarkBorder  = BorderColor

// ── Light clinical palette ───────────────────────────────────────────────────
val LightBg             = Color(0xFFF6F7F3)
val LightSurface        = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFE9EFEB)
val LightElevated       = Color(0xFFDFEAE3)

val OnLightBg           = Color(0xFF20332D)
val OnLightSurface      = Color(0xFF253831)
val TextSecondaryLight  = Color(0xFF5A6D64)
val BorderColorLight    = Color(0xFFCDDAD2)

// ── AMOLED palette ───────────────────────────────────────────────────────────
val AmoledBg             = Color(0xFF000000)
val AmoledSurface        = Color(0xFF0A0B0B)
val AmoledSurfaceVariant = Color(0xFF101213)
val AmoledElevated       = Color(0xFF161819)
val AmoledSurfaceHigh    = Color(0xFF1E2122)

// ── Theme-aware accessors ─────────────────────────────────────────────────────
// Resolve light/dark/AMOLED at usage time from LocalDarkTheme + LocalAmoledTheme
// (provided by MyApplicationTheme), so a single token works everywhere. Screens
// use these (appBg, appSurface, …) instead of the hardcoded Dark* constants.
val appBg: Color @Composable get() = when {
    LocalAmoledTheme.current -> AmoledBg
    LocalDarkTheme.current -> DarkBg
    else -> LightBg
}
val appSurface: Color @Composable get() = when {
    LocalAmoledTheme.current -> AmoledSurface
    LocalDarkTheme.current -> DarkSurface
    else -> LightSurface
}
val appSurfaceVariant: Color @Composable get() = when {
    LocalAmoledTheme.current -> AmoledSurfaceVariant
    LocalDarkTheme.current -> DarkSurfaceVariant
    else -> LightSurfaceVariant
}
val appElevated: Color @Composable get() = when {
    LocalAmoledTheme.current -> AmoledElevated
    LocalDarkTheme.current -> DarkElevated
    else -> LightElevated
}
val appSurfaceHigh: Color @Composable get() = when {
    LocalAmoledTheme.current -> AmoledSurfaceHigh
    LocalDarkTheme.current -> DarkElevated
    else -> LightElevated
}
val appOnBg: Color @Composable get() = when {
    LocalAmoledTheme.current -> OnDarkBg
    LocalDarkTheme.current -> OnDarkBg
    else -> OnLightBg
}
val appOnSurface: Color @Composable get() = when {
    LocalAmoledTheme.current -> OnDarkSurface
    LocalDarkTheme.current -> OnDarkSurface
    else -> OnLightSurface
}
val appTextSecondary: Color @Composable get() = when {
    LocalAmoledTheme.current -> TextSecondary
    LocalDarkTheme.current -> TextSecondary
    else -> TextSecondaryLight
}
val appBorder: Color @Composable get() = when {
    LocalAmoledTheme.current -> BorderColor
    LocalDarkTheme.current -> BorderColor
    else -> BorderColorLight
}

// ── Shared card system ────────────────────────────────────────────────────────
// One fill/border pair for every card surface in the app, including the More
// sheet, headers, list rows and nested subject/bank rows.
val appCard: Color @Composable get() = when {
    LocalAmoledTheme.current -> AmoledSurfaceVariant
    LocalDarkTheme.current -> DarkSurface
    else -> LightSurface
}
val appCardInset: Color @Composable get() = when {
    LocalAmoledTheme.current -> AmoledElevated
    LocalDarkTheme.current -> DarkElevated
    else -> LightElevated
}
val appCardBorder: Color @Composable get() = when {
    LocalAmoledTheme.current -> BorderColor.copy(alpha = 0.55f)
    LocalDarkTheme.current -> BorderColor.copy(alpha = 0.55f)
    else -> BorderColorLight.copy(alpha = 0.55f)
}
