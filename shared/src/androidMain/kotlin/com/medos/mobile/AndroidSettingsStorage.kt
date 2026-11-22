package com.medos.mobile.data

import android.content.Context

/** SharedPreferences-backed storage. Swap for DataStore if you prefer; the interface is tiny. */
class AndroidSettingsStorage(context: Context) : SettingsStorage {
    private val prefs = context.getSharedPreferences("medos_settings", Context.MODE_PRIVATE)
    override fun read(key: String): String? = prefs.getString(key, null)
    override fun write(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    override fun clear() { prefs.edit().clear().apply() }
}
