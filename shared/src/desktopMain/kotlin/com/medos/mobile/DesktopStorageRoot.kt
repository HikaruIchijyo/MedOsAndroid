package com.medos.mobile

import java.io.File
import java.util.prefs.Preferences

/**
 * Desktop-only storage-root setting, kept in its own preferences node rather than the user-data
 * store: the store lives *inside* the root, so a rejected path must never take the setting (or the
 * DB holding it) down with it.
 *
 * Saving a path only changes what the next launch reads. No data is moved or copied — the user
 * backs up and copies the folder themselves, then restarts.
 */
object DesktopStorageRoot {
    private const val Node = "com/medos/mobile/paths"
    private const val Key = "storage_root"
    private val prefs = Preferences.userRoot().node(Node)

    fun default(): String = File(System.getProperty("user.home"), "MedOs").absolutePath

    /** Absent, blank or unreadable preference means the long-standing default. */
    fun current(): String {
        val raw = runCatching { prefs.get(Key, null) }.getOrNull()?.trim().orEmpty()
        return if (raw.isEmpty()) default() else raw
    }

    /** Null = saved; otherwise a short, user-facing reason the path was rejected. */
    fun set(path: String): String? {
        val typed = path.trim()
        if (typed.isEmpty()) return "Enter a folder path."
        if (typed == "~" || typed.startsWith("~/") || typed.startsWith("~\\")) {
            return "Use a full path (for example C:\\MedOs). ~ is not expanded."
        }

        val candidate = runCatching { File(typed).canonicalFile }.getOrElse { return "That path is not valid." }
        if (!candidate.isAbsolute) return "Use a full path, not a relative one."
        if (candidate.exists() && !candidate.isDirectory) return "That path is a file, not a folder."
        if (!candidate.exists() && !candidate.mkdirs()) return "Could not create that folder."

        val old = runCatching { File(current()).canonicalFile }.getOrDefault(File(default()))
        if (candidate.canonicalPath.equals(old.canonicalPath, ignoreCase = true)) {
            return "That is already the storage folder."
        }
        if (sameOrNested(candidate, old) || sameOrNested(old, candidate)) {
            return "Pick a folder outside the current MedOs folder, not the folder itself or its parent."
        }

        // canWrite() is only a permission hint; prove it with a real create/delete.
        val probe = File(candidate, ".medos-write-test-${System.nanoTime()}")
        val created = runCatching { probe.createNewFile() }.getOrDefault(false)
        val writable = created && runCatching { probe.delete() }.getOrDefault(false)
        if (!writable) return "That folder is not writable."

        return runCatching {
            prefs.put(Key, candidate.absolutePath)
            prefs.flush()
            null
        }.getOrElse { "Could not save the setting: ${it.message ?: "unknown error"}" }
    }

    private fun sameOrNested(a: File, b: File): Boolean {
        val aPath = a.canonicalPath
        val bPath = b.canonicalPath
        return aPath.equals(bPath, ignoreCase = true) ||
            aPath.startsWith(bPath + File.separator, ignoreCase = true)
    }
}
