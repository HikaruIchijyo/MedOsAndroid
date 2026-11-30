package com.example.myapplication.data

import java.io.File
import java.util.Locale

/** The desktop reader verifies this one stale filename as the same IgG/Fc-region figure. */
internal fun qbankMediaCompatibilityName(bank: String, qid: Int, name: String): String =
    if (bank.equals("amboss-step1", ignoreCase = true) && qid == 948 &&
        name.equals("big_5b55d3f2afa1d.jpg", ignoreCase = true)) {
        "big_5ab901e4b807a.jpg"
    } else name

/** Exact, traversal-safe lookup shared by QBank media and its shipped fallbacks. */
object QbankMediaPathResolver {
    private const val MAX_DIRECTORIES = 24
    private const val MAX_CACHED_NAMES = 100_000
    private const val MAX_AGE_NANOS = 30_000_000_000L
    private data class DirectoryIndex(
        val modified: Long,
        val loadedAt: Long,
        val names: MutableMap<String, String?>,
        val complete: Boolean,
    )
    private val directories = LinkedHashMap<String, DirectoryIndex>(16, 0.75f, true)

    fun resolve(
        name: String,
        primaryDirectories: List<File>,
        fallbackDirectories: List<File>,
    ): File? {
        if (!isSafeName(name)) return null
        return (primaryDirectories + fallbackDirectories).firstNotNullOfOrNull { directory ->
            runCatching {
                if (!directory.isDirectory) return@runCatching null
                // Most shipped links already have the correct case. Never enumerate the
                // entire image library for those requests.
                usableFile(directory, name)
                    ?: actualName(directory, name)?.let { usableFile(directory, it) }
            }.getOrNull()
        }
    }

    internal fun isSafeName(name: String): Boolean = name.isNotBlank() &&
        name != "." && name != ".." && name.none { it == '/' || it == '\\' || it == ':' || it == '\u0000' }

    private fun usableFile(directory: File, name: String): File? {
        val file = File(directory, name)
        if (!file.isFile || file.length() <= 0L) return null
        val canonical = file.canonicalFile
        return canonical.takeIf { it.parentFile == directory.canonicalFile }
    }

    @Synchronized
    private fun actualName(directory: File, name: String): String? {
        val key = directory.canonicalPath
        val normalized = name.lowercase(Locale.ROOT)
        val now = java.lang.System.nanoTime()
        val modified = directory.lastModified()
        val cached = directories[key]?.takeIf {
            it.modified == modified && now - it.loadedAt in 0..MAX_AGE_NANOS
        }
        if (cached != null && (cached.complete || normalized in cached.names)) {
            return cached.names[normalized]
        }
        val listing = directory.list() ?: return null
        val complete = listing.size <= MAX_CACHED_NAMES
        val names = if (complete) linkedMapOf<String, String?>() else cached?.names ?: linkedMapOf()
        if (complete) {
            for (actual in listing) {
                val lower = actual.lowercase(Locale.ROOT)
                // Ambiguous case-only collisions are not interchangeable clinical assets.
                names[lower] = if (lower in names) null else actual
            }
        } else {
            // Unusually large custom directories remain fully searchable without retaining
            // an unbounded index. Cache only the requested exact case-insensitive answer.
            names[normalized] = listing.filter { it.equals(name, ignoreCase = true) }.singleOrNull()
        }
        directories[key] = DirectoryIndex(modified, now, names, complete)
        while (directories.size > MAX_DIRECTORIES || directories.values.sumOf { it.names.size } > MAX_CACHED_NAMES) {
            directories.remove(directories.keys.first())
        }
        return names[normalized]
    }

    @Synchronized
    fun invalidate() = directories.clear()
}
