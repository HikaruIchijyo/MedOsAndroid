package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    // ── Icon style ───────────────────────────────────────────────────────────

    @Test
    fun icon_style_parses_lucide_case_insensitively() {
        assertEquals(IconStyle.Lucide, iconStyleFromStored("lucide"))
        assertEquals(IconStyle.Lucide, iconStyleFromStored("  LuCiDe "))
    }

    @Test
    fun unknown_icon_style_defaults_to_material() {
        assertEquals(IconStyle.Material, iconStyleFromStored(null))
        assertEquals(IconStyle.Material, iconStyleFromStored("outline"))
        assertEquals(IconStyle.Material, iconStyleFromStored("material"))
    }

    // ── Floating controls ────────────────────────────────────────────────────

    @Test
    fun floating_controls_require_floating_nav() {
        assertFalse(effectiveFloatingControls(floatingNav = false, floatingControls = true))
        assertTrue(effectiveFloatingControls(floatingNav = true, floatingControls = true))
        assertFalse(effectiveFloatingControls(floatingNav = true, floatingControls = false))
    }

    // ── Bottom navigation ────────────────────────────────────────────────────

    @Test
    fun stored_bottom_nav_parses_cleans_and_deduplicates() {
        assertEquals(
            listOf("Home", "Calculators", "More"),
            bottomNavFromStored(" Home ,Calculators,, More ,Home "),
        )
    }

    @Test
    fun missing_or_blank_bottom_nav_falls_back_to_the_shipped_tabs() {
        assertEquals(AppSettings.DEFAULT_BOTTOM_NAV, bottomNavFromStored(null))
        assertEquals(AppSettings.DEFAULT_BOTTOM_NAV, bottomNavFromStored("  ,  "))
    }

    @Test
    fun normalize_bottom_nav_keeps_the_first_occurrence_in_order() {
        assertEquals(
            listOf("Qbank", "Home"),
            normalizeBottomNav(listOf(" Qbank ", "", "Home", "Qbank")),
        )
    }

    // ── Stored keys are a contract with previous installs ────────────────────

    @Test
    fun pref_key_names_are_stable() {
        assertEquals("theme_mode", AppSettings.KEY_THEME_MODE)
        assertEquals("icon_style", AppSettings.KEY_ICON_STYLE)
        assertEquals("floating_nav", AppSettings.KEY_FLOATING_NAV)
        assertEquals("floating_controls", AppSettings.KEY_FLOATING_CONTROLS)
        assertEquals("qbank_auto_save_leave", AppSettings.KEY_QBANK_AUTO_SAVE_LEAVE)
        assertEquals("bottom_nav", AppSettings.KEY_BOTTOM_NAV)
    }
}
