package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppSettingsTest {

    // ── Theme migration ──────────────────────────────────────────────────────

    @Test
    fun stored_theme_wins_over_legacy() {
        assertEquals(
            ThemeMode.Amoled,
            migratedThemeMode(stored = "amoled", hasLegacyKey = true, legacyDark = true),
        )
    }

    @Test
    fun legacy_dark_true_migrates_to_dark() {
        assertEquals(
            ThemeMode.Dark,
            migratedThemeMode(stored = null, hasLegacyKey = true, legacyDark = true),
        )
    }

    @Test
    fun legacy_dark_false_migrates_to_light() {
        assertEquals(
            ThemeMode.Light,
            migratedThemeMode(stored = null, hasLegacyKey = true, legacyDark = false),
        )
    }

    @Test
    fun missing_everything_defaults_to_dark() {
        assertEquals(
            ThemeMode.Dark,
            migratedThemeMode(stored = null, hasLegacyKey = false, legacyDark = false),
        )
    }

    @Test
    fun unknown_stored_value_falls_back_to_legacy() {
        assertEquals(
            ThemeMode.Light,
            migratedThemeMode(stored = "sepia", hasLegacyKey = true, legacyDark = false),
        )
        assertEquals(
            ThemeMode.Dark,
            migratedThemeMode(stored = "  ", hasLegacyKey = true, legacyDark = true),
        )
        assertNull(themeModeFromStored("system"))
    }

    // ── Stored keys are a contract with previous installs ────────────────────

    @Test
    fun pref_key_names_are_stable() {
        assertEquals("theme_mode", AppSettings.KEY_THEME_MODE)
    }
}
