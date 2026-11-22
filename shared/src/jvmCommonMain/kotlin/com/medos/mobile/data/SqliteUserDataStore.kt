package com.medos.mobile.data

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File

/**
 * Local SQLite store for everything the user creates: settings, open tabs and reading positions,
 * Q-Bank answers, bookmarks, notes, recents and calculator history.
 *
 * It implements the same tiny [SettingsStorage] contract the app already used for
 * SharedPreferences / java.util.prefs, so no screen knows the backing store changed. One row per
 * key is deliberate: each value is already a JSON (or short scalar) string, and a full backup is
 * then a plain snapshot while a restore is a plain replace. No medical content is ever stored here.
 *
 * On first run the values written by the old key/value store are copied in, once, behind a marker
 * row. The marker also survives a restore, so an imported empty set can never re-trigger migration.
 */
class SqliteUserDataStore(
    root: String,
    private val legacy: SettingsStorage? = null,
) : SettingsStorage, UserDataStore {

    private val dbFile = File(root, "userdata/medos-userdata.db")
    private val connection = runCatching {
        dbFile.parentFile?.mkdirs()
        BundledSQLiteDriver().open(dbFile.absolutePath).also { conn ->
            conn.prepare(
                "CREATE TABLE IF NOT EXISTS user_data (" +
                    "key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)",
            ).use { it.step() }
        }
    }.getOrNull()

    init {
        // One-time upgrade from SharedPreferences / java.util.prefs. The marker makes this run
        // exactly once, including after a restore empties and refills the table.
        if (raw(MIGRATED_KEY) == null) {
            legacyKeys.forEach { key -> legacy?.read(key)?.let { write(key, it) } }
            write(MIGRATED_KEY, "1")
        }
    }

    override fun read(key: String): String? = raw(key)

    override fun write(key: String, value: String) {
        runCatching {
            connection?.prepare(
                "INSERT INTO user_data(key, value) VALUES(?, ?) " +
                    "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            )?.use { st ->
                st.bindText(1, key)
                st.bindText(2, value)
                st.step()
            }
        }
    }

    /** Used by "Delete all data": keep the open database valid, but drop every stored value. */
    override fun clear() {
        runCatching { connection?.prepare("DELETE FROM user_data")?.use { it.step() } }
        // Do not re-import the old SharedPreferences values into a freshly wiped store.
        write(MIGRATED_KEY, "1")
    }

    private fun raw(key: String): String? = runCatching {
        connection?.prepare("SELECT value FROM user_data WHERE key = ?")?.use { st ->
            st.bindText(1, key)
            if (st.step()) st.getText(0) else null
        }
    }.getOrNull()

    override fun snapshot(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        runCatching {
            connection?.prepare("SELECT key, value FROM user_data WHERE key <> ? ORDER BY key")?.use { st ->
                st.bindText(1, MIGRATED_KEY)
                while (st.step()) out[st.getText(0)] = st.getText(1)
            }
        }
        return out
    }

    override fun restore(values: Map<String, String>): Int {
        runCatching { connection?.prepare("DELETE FROM user_data")?.use { it.step() } }
        var written = 0
        for ((key, value) in values) {
            runCatching {
                connection?.prepare("INSERT INTO user_data(key, value) VALUES(?, ?)")?.use { st ->
                    st.bindText(1, key)
                    st.bindText(2, value)
                    st.step()
                    written++
                }
            }
        }
        write(MIGRATED_KEY, "1")
        return written
    }

    private companion object {
        const val MIGRATED_KEY = "__userdata_migrated_v1"

        /** Every key the previous key/value build could write, so an upgrade loses nothing. */
        val legacyKeys = listOf(
            "theme", "accent", "dynamic_color", "reader_scale", "reader_font", "app_icon",
            "haptics", "show_recents", "tab_open_mode", "pinned", "sidebar_labels", "top_tabs",
            "dock", "open_tabs", "active_tab", "calc_history", "recent_searches", "recent_items",
            "bookmarks", "notes", "qbank_progress",
        )
    }
}
