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
    private const val MAX_DEPTH = 4
    private const val MAX_FILES = 600

    fun scan(folder: String, source: String = "On this device"): List<LibraryFile> {
        val root = File(folder)
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<LibraryFile>()
        walk(root, 0, source, out)
        return out.sortedWith(compareBy({ it.name.lowercase() }, { it.path }))
    }

    private fun walk(dir: File, depth: Int, source: String, out: MutableList<LibraryFile>) {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (f in children) {
            if (out.size >= MAX_FILES) return
            if (f.isDirectory) {
                // Skip cache/thumbnail folders that packs create; they hold no books.
                if (f.name.startsWith(".") || f.name.equals("_cache", true) || f.name.equals("img", true)) continue
                walk(f, depth + 1, source, out)
            } else if (f.isFile && f.extension.lowercase() in BOOK_EXT) {
                out += LibraryFile(f.absolutePath, f.name, f.length(), packEntryKind(f.name), source)
            }
        }
    }
}
