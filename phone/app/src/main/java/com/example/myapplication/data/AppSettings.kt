package com.example.myapplication.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeMode { Light, Dark, Amoled }

enum class IconStyle { Material, Lucide }

/**
 * App-wide appearance and navigation preferences, backed by `medos_prefs`.
 *
 * Follows the [ReaderPrefs] pattern: a single object with Compose state so the
 * whole tree recomposes as soon as a setter runs.
 */
object AppSettings {
    private const val PREFS = "medos_prefs"

    const val KEY_THEME_MODE = "theme_mode"               // String: light|dark|amoled
    const val KEY_ICON_STYLE = "icon_style"               // String: material|lucide
    const val KEY_FLOATING_NAV = "floating_nav"           // Boolean
    const val KEY_FLOATING_CONTROLS = "floating_controls" // Boolean
    const val KEY_QBANK_AUTO_SAVE_LEAVE = "qbank_auto_save_leave" // Boolean, default ON
    const val KEY_BOTTOM_NAV = "bottom_nav"               // Comma-separated Screen names
    private const val LEGACY_KEY_DARK = "dark_theme"      // Boolean, read once

    /** The five tabs a fresh install starts with. */
    val DEFAULT_BOTTOM_NAV: List<String> = listOf("Home", "Search", "Qbank", "Clinical", "More")

    var themeMode by mutableStateOf(ThemeMode.Dark); private set
    var iconStyle by mutableStateOf(IconStyle.Material); private set
    var floatingNav by mutableStateOf(true); private set
    var floatingControls by mutableStateOf(true); private set
    var qbankAutoSaveOnLeave by mutableStateOf(true); private set

    /** Screen names in the order they appear in the primary navigation. */
    var bottomNavScreens by mutableStateOf(DEFAULT_BOTTOM_NAV); private set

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
        floatingNav = prefs.getBoolean(KEY_FLOATING_NAV, true)
        floatingControls = prefs.getBoolean(KEY_FLOATING_CONTROLS, true)
        qbankAutoSaveOnLeave = prefs.getBoolean(KEY_QBANK_AUTO_SAVE_LEAVE, true)
        bottomNavScreens = bottomNavFromStored(prefs.getString(KEY_BOTTOM_NAV, null))
    }

    fun setThemeMode(context: Context, mode: ThemeMode) {
        themeMode = mode
        prefs(context).edit().putString(KEY_THEME_MODE, mode.storedValue()).apply()
    }

    fun setIconStyle(context: Context, style: IconStyle) {
        iconStyle = style
        prefs(context).edit().putString(KEY_ICON_STYLE, style.name.lowercase()).apply()
    }

    fun setFloatingNav(context: Context, enabled: Boolean) {
        floatingNav = enabled
        prefs(context).edit().putBoolean(KEY_FLOATING_NAV, enabled).apply()
    }

    fun setFloatingControls(context: Context, enabled: Boolean) {
        floatingControls = enabled
        prefs(context).edit().putBoolean(KEY_FLOATING_CONTROLS, enabled).apply()
    }

    fun setQbankAutoSaveOnLeave(context: Context, enabled: Boolean) {
        qbankAutoSaveOnLeave = enabled
        prefs(context).edit().putBoolean(KEY_QBANK_AUTO_SAVE_LEAVE, enabled).apply()
    }

    /** Replaces the primary navigation with [screens] (Screen names); an empty list resets it. */
    fun setBottomNavScreens(context: Context, screens: List<String>) {
        val cleaned = normalizeBottomNav(screens)
        bottomNavScreens = if (cleaned.isEmpty()) DEFAULT_BOTTOM_NAV else cleaned
        prefs(context).edit().putString(KEY_BOTTOM_NAV, bottomNavScreens.joinToString(",")).apply()
    }

    /** Puts every screen back into the fresh-install order. */
    fun resetBottomNavScreens(context: Context) = setBottomNavScreens(context, DEFAULT_BOTTOM_NAV)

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

/** Floating bottom controls are only meaningful while floating navigation is on. */
internal fun effectiveFloatingControls(floatingNav: Boolean, floatingControls: Boolean): Boolean =
    floatingNav && floatingControls

/** Trims, drops blanks, and keeps the first occurrence of each screen name. */
internal fun normalizeBottomNav(raw: List<String>): List<String> =
    raw.map(String::trim).filter(String::isNotEmpty).distinct()

/** Parses the stored navigation list, falling back to the shipped tabs when absent. */
internal fun bottomNavFromStored(raw: String?): List<String> {
    val parsed = raw?.split(',')?.let(::normalizeBottomNav).orEmpty()
    return parsed.ifEmpty { AppSettings.DEFAULT_BOTTOM_NAV }
}
