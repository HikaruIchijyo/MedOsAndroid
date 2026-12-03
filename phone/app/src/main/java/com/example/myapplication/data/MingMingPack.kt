package com.example.myapplication.data

import java.io.File
import java.util.Locale

/**
 * One MingMing resource pack, read the way MedOS reads its own content folders: a directory with
 * an optional `manifest.json` and one primary SQLite database.
 *
 * MingMing publishes its packs as `local-databases/<resourceId>/` with a manifest and a
 * `.db` / `.sqlite` / `.sqlite3` / `.bin` database (see `phone/docs/PHASE2-MINGMING-PREP.md`).
 * MedOS stores content as `<app data>/qbank/<key>/`, so both shapes are accepted; the folder name
 * is the MedOS key either way, exactly as `qbank/<key>` already works.
 *
 * Deliberately Android-free: all discovery rules are unit-tested on the JVM with synthetic
 * folders. Table-level schema validation stays with the readers (`QbankRepository`).
 */
data class MingMingPack(
    val directory: File,
    val manifest: MingMingManifest?,
    val database: File,
    val mediaDirectory: File?,
    val icon: File?,
    val warnings: List<String>,
) {
    /** MedOS bank key: the folder name lower-cased, matching `qbank/<key>` behaviour. */
    val key: String get() = directory.name.lowercase(Locale.ROOT)

    /** Manifest id when it validated, else the folder name. */
    val resourceId: String get() = manifest?.resourceId ?: directory.name

    val displayName: String? get() = manifest?.displayName

    /** A qbank, or a legacy folder MedOS treats as one (the reader still checks the tables). */
    val isQbank: Boolean get() = manifest == null || manifest.type == MingMingManifest.TYPE_QBANK

    /** True when no usable manifest was found and name sniffing picked the database. */
    val legacy: Boolean get() = manifest == null
}

/** The validated subset of `manifest.json`. Unknown keys are ignored. */
data class MingMingManifest(
    val resourceId: String,
    val displayName: String?,
    val description: String?,
    val type: String,
    val adapter: String,
    val publisher: String?,
    val version: String?,
    val tags: List<String>,
    val primaryDb: String,
    val icon: String?,
    val files: List<String>,
    val searchDb: String?,
) {
    companion object {
        const val TYPE_QBANK = "qbank"
        const val TYPE_LIBRARY = "library"
        const val TYPE_FLASHCARD = "flashcard"

        private val ADAPTERS_BY_TYPE: Map<String, Set<String>> = mapOf(
            TYPE_QBANK to setOf("qbank"),
            TYPE_LIBRARY to setOf("article", "uptodate", "lexi-drugs", "visualdx", "access-medicine"),
            TYPE_FLASHCARD to setOf("flashcard"),
        )

        /** Valid adapters for a resource type, or null when the type is unknown. */
        fun adaptersFor(type: String): Set<String>? = ADAPTERS_BY_TYPE[type.lowercase(Locale.ROOT)]
    }
}

/** Discovers and validates MingMing packs. Never throws and never opens the database. */
object MingMingPacks {
    const val MANIFEST_FILE = "manifest.json"
    const val MANIFEST_VERSION = 1

    /** The extensions MingMing accepts for a primary database, plus MedOS's own `.db`. */
    val DATABASE_EXTENSIONS = setOf("db", "sqlite", "sqlite3", "bin")

    /** MingMing excludes these name patterns when picking a primary file without a manifest. */
    private val NON_PRIMARY_MARKERS = listOf("search", "fts", "index")

    private const val MAX_MANIFEST_BYTES = 512L * 1024
    private const val MENU_DIR = "qbank"
    private const val PACK_ROOT = "local-databases"

    /**
     * Every qbank pack under the supplied data roots, one entry per key.
     * `qbank/` wins over a same-key `local-databases/` folder, matching MedOS precedence.
     */
    fun discoverQbankPacks(roots: List<File>): List<MingMingPack> {
        val packs = LinkedHashMap<String, MingMingPack>()
        for (relative in listOf(MENU_DIR, PACK_ROOT)) {
            for (root in roots) {
                val parent = File(root, relative)
                parent.listFiles()
                    ?.filter { it.isDirectory }
                    ?.sortedBy { it.name.lowercase(Locale.ROOT) }
                    ?.forEach { directory ->
                        val pack = scan(directory) ?: return@forEach
                        if (pack.isQbank) packs.putIfAbsent(pack.key, pack)
                    }
            }
        }
        return packs.values.toList()
    }

    /** One qbank pack by bank key, or null when the key is not a usable pack. */
    fun findQbankPack(roots: List<File>, key: String): MingMingPack? {
        val normalized = key.lowercase(Locale.ROOT)
        for (relative in listOf(MENU_DIR, PACK_ROOT)) {
            for (root in roots) {
                val directory = childNamed(File(root, relative), normalized) ?: continue
                val pack = scan(directory) ?: continue
                if (pack.isQbank) return pack
            }
        }
        return null
    }

    /**
     * Reads one folder. Returns null when it holds no usable database, so a plain folder is never
     * mistaken for content. A missing or malformed manifest degrades to name sniffing, never fails.
     */
    fun scan(directory: File): MingMingPack? {
        if (!directory.isDirectory) return null
        val warnings = mutableListOf<String>()
        val manifest = readManifest(directory, warnings)
        val database = manifest?.let { primaryDatabase(directory, it.primaryDb, warnings) }
            ?: legacyDatabase(directory, warnings)
            ?: return null
        val media = File(directory, "media").takeIf { it.isDirectory }
        val icon = manifest?.icon?.let { contained(directory, it) }?.takeIf { it.isFile }
            ?: File(directory, "icon.png").takeIf { it.isFile }
        return MingMingPack(
            directory = directory,
            manifest = manifest,
            database = database,
            mediaDirectory = media,
            icon = icon,
            warnings = warnings.toList(),
        )
    }

    /** True for a path that stays inside the pack: relative, no drive letter, no `..` segment. */
    fun isSafeRelativePath(path: String): Boolean {
        if (path.isBlank()) return false
        if (path.startsWith("/") || path.contains('\\') || path.contains('\u0000')) return false
        if (path.length >= 2 && path[0].isLetter() && path[1] == ':') return false
        // A trailing slash marks a directory entry in `files`; it is still a relative path.
        val segments = path.trimEnd('/')
        if (segments.isEmpty()) return false
        return segments.split('/').none { it.isBlank() || it == "." || it == ".." }
    }

    /** `resourceId` vs folder-name comparison from the manifest rules. */
    fun canonicalId(value: String): String =
        value.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun childNamed(parent: File, name: String): File? =
        File(parent, name).takeIf { it.isDirectory }
            ?: parent.listFiles()?.firstOrNull { it.isDirectory && it.name.equals(name, true) }

    private fun readManifest(directory: File, warnings: MutableList<String>): MingMingManifest? {
        val file = File(directory, MANIFEST_FILE)
        if (!file.isFile) return null
        if (file.length() <= 0L || file.length() > MAX_MANIFEST_BYTES) {
            warnings += "manifest.json is empty or too large; using the folder name"
            return null
        }
        val root = runCatching { JsonDecoder(file.readText()).parse() }
            .getOrElse {
                warnings += "manifest.json is not valid JSON; using the folder name"
                return null
            }
        val json = root as? JsonValue.Object
        if (json == null) {
            warnings += "manifest.json is not a JSON object; using the folder name"
            return null
        }
        if (json.scalar("manifestVersion") != MANIFEST_VERSION.toString()) {
            warnings += "unsupported manifestVersion; using the folder name"
            return null
        }
        val resourceId = json.scalar("resourceId")
        if (resourceId == null || canonicalId(resourceId) != canonicalId(directory.name)) {
            warnings += "resourceId does not match the folder name; using the folder name"
            return null
        }
        val type = json.scalar("type")?.lowercase(Locale.ROOT)
        val adapter = json.scalar("adapter")?.lowercase(Locale.ROOT)
        val adapters = type?.let { MingMingManifest.adaptersFor(it) }
        if (type == null || adapter == null || adapters == null || adapter !in adapters) {
            warnings += "unknown type/adapter pairing; using the folder name"
            return null
        }
        val primaryDb = json.scalar("primaryDb")
        if (primaryDb == null || !isSafeRelativePath(primaryDb)) {
            warnings += "primaryDb is missing or unsafe; using name sniffing"
            return null
        }
        return MingMingManifest(
            resourceId = resourceId,
            displayName = json.scalar("displayName"),
            description = json.scalar("description"),
            type = type,
            adapter = adapter,
            publisher = json.scalar("publisher"),
            version = json.scalar("version"),
            tags = json.strings("tags"),
            primaryDb = primaryDb,
            icon = json.scalar("icon")?.takeIf(::isSafeRelativePath),
            files = json.strings("files").filter(::isSafeRelativePath),
            searchDb = json.scalar("searchDb")?.takeIf(::isSafeRelativePath),
        )
    }

    private fun primaryDatabase(directory: File, declared: String, warnings: MutableList<String>): File? {
        val file = contained(directory, declared) ?: run {
            warnings += "primaryDb leaves the pack folder; using name sniffing"
            return null
        }
        if (!isUsableDatabase(file)) {
            warnings += "primaryDb ${file.name} is missing or not a SQLite file; using name sniffing"
            return null
        }
        return file
    }

    private fun legacyDatabase(directory: File, warnings: MutableList<String>): File? {
        val candidates = directory.listFiles()
            ?.filter { it.isFile && isUsableDatabase(it) && !isNonPrimary(it.name) }
            ?.sortedBy { it.name.lowercase(Locale.ROOT) }
            .orEmpty()
        val chosen = candidates.maxByOrNull { it.length() } ?: return null
        if (candidates.size > 1) {
            warnings += "no manifest; picked ${chosen.name} from ${candidates.size} databases"
        }
        return chosen
    }

    private fun isUsableDatabase(file: File): Boolean =
        file.isFile &&
            file.length() > 0L &&
            file.extension.lowercase(Locale.ROOT) in DATABASE_EXTENSIONS

    private fun isNonPrimary(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return NON_PRIMARY_MARKERS.any(lower::contains) ||
            lower.endsWith("-wal") ||
            lower.endsWith("-shm")
    }

    private fun contained(directory: File, relative: String): File? {
        if (!isSafeRelativePath(relative)) return null
        return runCatching {
            val base = directory.canonicalPath + File.separator
            File(directory, relative).takeIf { it.canonicalPath.startsWith(base) }
        }.getOrNull()
    }

    private fun JsonValue.Object.scalar(key: String): String? =
        (values[key] as? JsonValue.Scalar)?.value?.trim()?.takeIf { it.isNotBlank() }

    private fun JsonValue.Object.strings(key: String): List<String> =
        (values[key] as? JsonValue.Array)?.values.orEmpty()
            .mapNotNull { (it as? JsonValue.Scalar)?.value?.trim()?.takeIf(String::isNotBlank) }
}
