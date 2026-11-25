package com.medos.mobile.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.medos.mobile.ui.theme.Accent
import com.medos.mobile.ui.theme.ThemeMode

/** Tiny key/value contract. Android = SharedPreferences, Desktop = java.util.prefs. */
interface SettingsStorage {
    fun read(key: String): String?
    fun write(key: String, value: String)
    /** Wipe all persisted user state. Default is a no-op for lightweight test stores. */
    fun clear() {}
}

enum class ReaderFont(val label: String) { Sans("Sans"), Serif("Serif"), Mono("Mono") }

/** When a new topic / drug / question block is opened, does it get its own tab? */
enum class TabOpenMode(val label: String, val blurb: String) {
    Off("Off — no tabs", "Opening something replaces the current screen."),
    OnLongPress("Long-press for a new tab", "A tap opens in place; long-press to keep the item as a tab."),
    Always("Always in a new tab", "Every item you open gets its own tab."),
}

/** Launcher icon choice. [id] matches the mipmap (`icon_a`…) and the desktop `icon-a.png`. */
enum class AppIcon(val id: String, val label: String, val blurb: String) {
    Shield("a", "Shield Pulse", "Dark, glowing shield"),
    Cross("b", "Cross", "Gradient cross"),
    Monogram("c", "Monogram", "Light, M with pulse"),
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val accent: Accent = Accent.Teal,
    val dynamicColor: Boolean = false,
    val readerScale: Float = 1.0f,
    val readerFont: ReaderFont = ReaderFont.Sans,
    /** PDF pages flow into one scrollable strip; turn off for one-page-at-a-time reading. */
    val continuousReading: Boolean = true,
    val appIcon: AppIcon = AppIcon.Shield,
    val haptics: Boolean = true,
    /** UI sounds (tab switch, answer feedback). Off is silent; no audio permission is needed. */
    val sound: Boolean = true,
    /** Low-level structured diagnostic events in Logs. Off leaves the readable event log only. */
    val debugLogs: Boolean = false,
    val showRecents: Boolean = true,
    /** No tabs at all until tabs are explicitly enabled in Developer options. */
    val tabOpenMode: TabOpenMode = TabOpenMode.Off,
    /** Resume the last open tab on launch; when off, every launch starts at Home. */
    val continueOnLaunch: Boolean = true,
    /** Browser-style multi-tab content switching. Off = one screen opens in place. */
    val browserTabs: Boolean = false,
    /** Each screen resumes where it was left (reader scroll, last question, etc.). */
    val resumeScreens: Boolean = true,
    val pinnedRoutes: List<String> = DefaultPinned,
    /** Local display name from first-run onboarding; never sent anywhere. */
    val profileName: String = "",
    val onboardingDone: Boolean = false,
    /** Require the device lock / biometrics to open the app. */
    val appLock: Boolean = false,
    // Desktop / wide-window shell
    val sidebarLabels: Boolean = false,
    /** No visible tab bar until someone enables it in Developer options. */
    val showTopTabs: Boolean = false,
    val showDock: Boolean = true,
)

const val MaxPinned = 4
val DefaultPinned = listOf("home", "search", "calculators", "library")

/** Keep Calculator in the bottom bar even for installs saved before it was added there. */
private fun withCalculatorPinned(routes: List<String>): List<String> {
    if ("calculators" in routes) return routes
    val out = routes.toMutableList()
    if (out.size >= MaxPinned) {
        val removable = out.indexOfLast { it != "home" }
        if (removable >= 0) out.removeAt(removable)
    }
    out.add(if (out.isEmpty()) 0 else 1.coerceAtMost(out.size), "calculators")
    return out
}

/** Plain state holder (no Android ViewModel, so it works on desktop too). */
class AppViewModel(private val storage: SettingsStorage) {
    var settings by mutableStateOf(load())
        private set

    private fun load() = AppSettings(
        themeMode = storage.read("theme")?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.System,
        accent = storage.read("accent")?.let { runCatching { Accent.valueOf(it) }.getOrNull() } ?: Accent.Teal,
        dynamicColor = storage.read("dynamic_color")?.toBooleanStrictOrNull() ?: false,
        readerScale = storage.read("reader_scale")?.toFloatOrNull() ?: 1f,
        readerFont = storage.read("reader_font")?.let { runCatching { ReaderFont.valueOf(it) }.getOrNull() } ?: ReaderFont.Sans,
        continuousReading = storage.read("continuous_reading")?.toBooleanStrictOrNull() ?: true,
        appIcon = storage.read("app_icon")?.let { id -> AppIcon.entries.firstOrNull { it.id == id } } ?: AppIcon.Shield,
        haptics = storage.read("haptics")?.toBooleanStrictOrNull() ?: true,
        sound = storage.read("sound")?.toBooleanStrictOrNull() ?: true,
        debugLogs = storage.read("debug_logs")?.toBooleanStrictOrNull() ?: false,
        showRecents = storage.read("show_recents")?.toBooleanStrictOrNull() ?: true,
        // A stored mode is honoured only when browserTabs is on; the gate at every use site keeps
        // old installs tab-free until someone deliberately enables tabs in Developer options.
        tabOpenMode = storage.read("tab_open_mode")?.let { runCatching { TabOpenMode.valueOf(it) }.getOrNull() } ?: TabOpenMode.Off,
        continueOnLaunch = storage.read("continue_on_launch")?.toBooleanStrictOrNull() ?: true,
        browserTabs = storage.read("browser_tabs")?.toBooleanStrictOrNull() ?: false,
        resumeScreens = storage.read("resume_screens")?.toBooleanStrictOrNull() ?: true,
        pinnedRoutes = storage.read("pinned")?.split(",")?.filter { it.isNotBlank() }
            ?.let(::withCalculatorPinned) ?: DefaultPinned,
        profileName = storage.read("profile_name").orEmpty(),
        onboardingDone = storage.read("onboarding_done")?.toBooleanStrictOrNull() ?: false,
        appLock = storage.read("app_lock")?.toBooleanStrictOrNull() ?: false,
        sidebarLabels = storage.read("sidebar_labels")?.toBooleanStrictOrNull() ?: false,
        showTopTabs = storage.read("top_tabs")?.toBooleanStrictOrNull() ?: false,
        showDock = storage.read("dock")?.toBooleanStrictOrNull() ?: true,
    )

    private fun save(key: String, value: String, update: AppSettings.() -> AppSettings) { storage.write(key, value); settings = settings.update() }

    fun setTheme(m: ThemeMode) = save("theme", m.name) { copy(themeMode = m) }
    fun setAccent(a: Accent) = save("accent", a.name) { copy(accent = a) }
    fun setDynamicColor(v: Boolean) = save("dynamic_color", v.toString()) { copy(dynamicColor = v) }
    fun cycleTheme() = setTheme(ThemeMode.entries[(settings.themeMode.ordinal + 1) % ThemeMode.entries.size])
    fun setScale(v: Float) { val c = v.coerceIn(0.8f, 1.4f); save("reader_scale", c.toString()) { copy(readerScale = c) } }
    fun setFont(f: ReaderFont) = save("reader_font", f.name) { copy(readerFont = f) }
    fun setContinuousReading(v: Boolean) = save("continuous_reading", v.toString()) { copy(continuousReading = v) }
    fun setAppIcon(i: AppIcon) = save("app_icon", i.id) { copy(appIcon = i) }
    fun setHaptics(v: Boolean) = save("haptics", v.toString()) { copy(haptics = v) }
    fun setSound(v: Boolean) = save("sound", v.toString()) { copy(sound = v) }
    fun setDebugLogs(v: Boolean) = save("debug_logs", v.toString()) { copy(debugLogs = v) }
    fun setRecents(v: Boolean) = save("show_recents", v.toString()) { copy(showRecents = v) }
    /** Tabs must be on before any non-Off mode can be selected. */
    fun setTabOpenMode(m: TabOpenMode) {
        if (m != TabOpenMode.Off && !settings.browserTabs) return
        save("tab_open_mode", m.name) { copy(tabOpenMode = m) }
    }
    fun setContinueOnLaunch(v: Boolean) = save("continue_on_launch", v.toString()) { copy(continueOnLaunch = v) }
    /** Turning tabs off also snaps the mode back to Off, so a later enable starts clean. */
    fun setBrowserTabs(v: Boolean) {
        if (!v) {
            storage.write("tab_open_mode", TabOpenMode.Off.name)
            settings = settings.copy(browserTabs = false, tabOpenMode = TabOpenMode.Off)
        } else save("browser_tabs", "true") { copy(browserTabs = true) }
    }
    /** The desktop top bar is meaningless without browser tabs. */
    fun setTopTabs(v: Boolean) = save("top_tabs", v.toString()) { copy(showTopTabs = v && settings.browserTabs) }
    fun setResumeScreens(v: Boolean) = save("resume_screens", v.toString()) { copy(resumeScreens = v) }
    fun setProfileName(v: String) = save("profile_name", v.take(60)) { copy(profileName = v.take(60)) }
    fun finishOnboarding() = save("onboarding_done", "true") { copy(onboardingDone = true) }
    fun setAppLock(v: Boolean) = save("app_lock", v.toString()) { copy(appLock = v) }
    fun setSidebarLabels(v: Boolean) = save("sidebar_labels", v.toString()) { copy(sidebarLabels = v) }
    fun setDock(v: Boolean) = save("dock", v.toString()) { copy(showDock = v) }

    private fun setPinned(v: List<String>) = save("pinned", v.joinToString(",")) { copy(pinnedRoutes = v) }

    /** Home is locked in. Others toggle while there is room (MaxPinned). */
    fun togglePin(route: String) {
        val cur = settings.pinnedRoutes
        setPinned(when {
            route == "home" -> cur
            route in cur -> cur - route
            cur.size < MaxPinned -> cur + route
            else -> cur
        })
    }
    fun movePin(route: String, delta: Int) {
        val cur = settings.pinnedRoutes.toMutableList()
        val i = cur.indexOf(route); val j = i + delta
        if (i < 0 || j !in cur.indices) return
        cur.add(j, cur.removeAt(i)); setPinned(cur)
    }
}
