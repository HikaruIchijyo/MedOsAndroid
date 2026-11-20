package com.medos.mobile.data.packs

import com.medos.mobile.data.LibraryFile
import com.medos.mobile.data.packEntryKind
import java.io.File

/**
 * Shared (Android + desktop) scan of a folder for book files. Reads only names and sizes — never
 * file contents — so a large EPUB/PDF costs nothing until the user opens it. Depth and count are
 * bounded so an accidentally selected huge tree cannot stall the Library screen.
 */
object JvmLibraryScanner {

    private val BOOK_EXT = setOf("pdf", "epub", "mobi", "azw3", "txt", "md", "rtf")
    /** Raw source files the app cannot index but can still list and hand to another app. */
    private val DATA_EXT = setOf("db", "sqlite", "sqlite3", "zip", "gz", "tar", "7z", "json", "csv", "glb", "gltf")
    private const val MAX_DEPTH = 4
    private const val MAX_FILES = 600

    fun scan(folder: String, source: String = "On this device"): List<LibraryFile> =
        scanWith(folder, source, BOOK_EXT)

    /**
     * Databases and archives in the MedOs folder. We show them honestly instead of silently
     * skipping them; tapping one hands it to an app that can read it, or the converter can import
     * an old PC-data zip directly (FTS3/FTS4/FTS5 all work; only spellfix1 needs a desktop step).
     * Installed packs are excluded (they are already represented by the pack rows), so this is
     * only the loose files the user copied in.
     */
    fun scanDataFiles(folder: String, source: String = "On this device"): List<LibraryFile> =
        scanWith(folder, source, DATA_EXT)

    /** GLB / glTF models, for the Anatomy 3D module. Only names and sizes are read. */
    private val MODEL_EXT = setOf("glb", "gltf")

    fun scanModels(folder: String, source: String = "On this device"): List<LibraryFile> =
        scanWith(folder, source, MODEL_EXT)

    private fun scanWith(folder: String, source: String, exts: Set<String>): List<LibraryFile> {
        val root = File(folder)
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<LibraryFile>()
        walk(root, 0, source, exts, out)
        return out.sortedWith(compareBy({ it.name.lowercase() }, { it.path }))
    }

    private fun walk(dir: File, depth: Int, source: String, exts: Set<String>, out: MutableList<LibraryFile>) {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (f in children) {
            if (out.size >= MAX_FILES) return
            if (f.isDirectory) {
                // Skip cache/thumbnail folders that packs create; they hold no books.
                if (f.name.startsWith(".") || f.name.equals("_cache", true) || f.name.equals("img", true)) continue
                walk(f, depth + 1, source, exts, out)
            } else if (f.isFile && f.extension.lowercase() in exts) {
                out += LibraryFile(f.absolutePath, f.name, f.length(), packEntryKind(f.name), source)
            }
        }
    }
}
