package com.example.myapplication.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeMode { Light, Dark, Amoled }

enum class IconStyle { Material, Lucide }

/**
 * App-wide appearance preferences, backed by `medos_prefs`.
 *
 * Follows the [ReaderPrefs] pattern: a single object with Compose state so the
 * whole tree recomposes as soon as a setter runs.
 */
object AppSettings {
    private const val PREFS = "medos_prefs"

    const val KEY_THEME_MODE = "theme_mode"               // String: light|dark|amoled
    const val KEY_ICON_STYLE = "icon_style"               // String: material|lucide
    private const val LEGACY_KEY_DARK = "dark_theme"      // Boolean, read once

    var themeMode by mutableStateOf(ThemeMode.Dark); private set
    var iconStyle by mutableStateOf(IconStyle.Material); private set

    /** Reads the stored preferences and migrates the legacy boolean exactly once. */
    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storedTheme = prefs.getString(KEY_THEME_MODE, null)
        val mode = migratedThemeMode(
            stored = storedTheme,
            hasLegacyKey = prefs.contains(LEGACY_KEY_DARK),
            legacyDark = prefs.getBoolean(LEGACY_KEY_DARK, true),
        )
        // Persist the migrated/fresh value so later reads do not consult the legacy key.
        if (themeModeFromStored(storedTheme) == null) {
            prefs.edit().putString(KEY_THEME_MODE, mode.storedValue()).apply()
        }
        themeMode = mode
        iconStyle = iconStyleFromStored(prefs.getString(KEY_ICON_STYLE, null))
    }

    fun setThemeMode(context: Context, mode: ThemeMode) {
        themeMode = mode
        prefs(context).edit().putString(KEY_THEME_MODE, mode.storedValue()).apply()
    }

    fun setIconStyle(context: Context, style: IconStyle) {
        iconStyle = style
        prefs(context).edit().putString(KEY_ICON_STYLE, style.name.lowercase()).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

private fun ThemeMode.storedValue(): String = name.lowercase()

/** Parses a stored theme string; null when missing or unrecognised. */
internal fun themeModeFromStored(raw: String?): ThemeMode? =
    when (raw?.trim()?.lowercase()) {
        "light" -> ThemeMode.Light
        "dark" -> ThemeMode.Dark
        "amoled" -> ThemeMode.Amoled
        else -> null
    }

/**
 * The theme to use, preferring a valid stored string, then the legacy boolean,
 * then the fresh-install default of [ThemeMode.Dark].
 */
internal fun migratedThemeMode(
    stored: String?,
    hasLegacyKey: Boolean,
    legacyDark: Boolean,
): ThemeMode = themeModeFromStored(stored)
    ?: when {
        hasLegacyKey -> if (legacyDark) ThemeMode.Dark else ThemeMode.Light
        else -> ThemeMode.Dark
    }

/** Parses a stored icon style; unknown or missing values fall back to Material. */
internal fun iconStyleFromStored(raw: String?): IconStyle =
    when (raw?.trim()?.lowercase()) {
        "lucide" -> IconStyle.Lucide
        else -> IconStyle.Material
    }
