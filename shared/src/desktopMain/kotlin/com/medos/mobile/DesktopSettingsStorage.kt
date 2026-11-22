package com.medos.mobile.data

import java.util.prefs.Preferences

/** java.util.prefs-backed storage (registry on Windows, plist on macOS, ~/.java on Linux). */
class DesktopSettingsStorage : SettingsStorage {
    private val prefs = Preferences.userRoot().node("com/medos/mobile")
    override fun read(key: String): String? = prefs.get(key, null)
    override fun write(key: String, value: String) { prefs.put(key, value); runCatching { prefs.flush() } }
    override fun clear() { prefs.clear(); runCatching { prefs.flush() } }
}
