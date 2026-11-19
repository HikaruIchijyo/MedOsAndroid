package com.medos.mobile.data

import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The portable document produced by "Backup & restore". It holds only user state — never a topic,
 * drug, question or any medical content — so it can be copied off the device or shared freely.
 */
@Serializable
data class UserDataBackup(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val exportedAt: String = "",
    val entries: Map<String, String> = emptyMap(),
) {
    companion object {
        const val FORMAT = "medos-user-data"
        const val VERSION = 1

        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

        /** Build a readable backup document from a store snapshot, stamped with the local time. */
        fun encode(entries: Map<String, String>): String {
            val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
            val stamp = "${now.year}-${pad(now.monthNumber)}-${pad(now.dayOfMonth)} " +
                "${pad(now.hour)}:${pad(now.minute)}"
            return json.encodeToString(UserDataBackup(exportedAt = stamp, entries = entries))
        }

        /** Parse and validate a backup; null means it is not one of ours (or is damaged). */
        fun decode(text: String): UserDataBackup? {
            if (text.isBlank()) return null
            val parsed = runCatching { json.decodeFromString<UserDataBackup>(text) }.getOrNull() ?: return null
            if (parsed.format != FORMAT || parsed.version != VERSION) return null
            return parsed
        }

        private fun pad(v: Int) = v.toString().padStart(2, '0')
    }
}
