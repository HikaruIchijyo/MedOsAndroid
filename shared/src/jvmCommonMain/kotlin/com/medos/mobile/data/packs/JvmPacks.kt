package com.medos.mobile.data.packs

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.pdfNotesKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Read any manifest the builders emit into the single view the app consumes. A v3 resource uses an
 * object `source` and `files`/`dbs` arrays, which do NOT decode into the legacy `PackManifest`
 * (`source` is a String there): without this branch [JvmPackInstaller.readManifest] silently
 * returns null for every real built pack and the importer misroutes it to compat import. Shared by
 * the store and the installer so discovery, pending and install agree on what a pack is.
 */
internal fun parsePackManifest(text: String): PackManifest? {
    // Both JSON formats are lenient and ignore unknown keys, so a *staging* manifest (schema
    // "medos.telegram-staging.v3", top-level `qbanks`, no id) used to decode into a blank-id
    // PackManifest. The importer then logged "Invalid pack id in modules:" every 45 seconds.
    // Reject anything that is not a real pack BEFORE that error path, so discovery, pending and
    // folder adoption all skip scratch manifests silently. Real v3 packs and valid legacy ids pass.
    val obj = runCatching { PackJson.format.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
    val schema = runCatching { obj["schema"]?.jsonPrimitive?.contentOrNull }.getOrNull().orEmpty()
    if (schema.isNotBlank() && schema.startsWith("medos.") && schema != ResourceV3Json.SCHEMA) return null
    if (obj.containsKey("qbanks") && obj["id"] == null) return null

    val v3 = if (schema == ResourceV3Json.SCHEMA ||
        runCatching { obj["schemaVersion"]?.jsonPrimitive?.contentOrNull }.getOrNull() == "3"
    ) {
        runCatching { ResourceV3Json.format.decodeFromString<ResourceManifestV3>(text) }.getOrNull()?.toPackManifest()
    } else null
    val manifest = v3 ?: runCatching { PackJson.format.decodeFromString<PackManifest>(text) }.getOrNull()
        ?: return null
    return manifest.takeIf { JvmPackStore.validId(it.id) }
}

/** One safe path segment for an install folder: no separators, dot segments or control characters. */
internal fun safeFolderName(raw: String, fallback: String): String {
    val cleaned = raw.trim().replace('\\', '/').substringAfterLast('/')
        .replace(Regex("[\\u0000-\\u001f:*?\"<>|]"), " ")
        .replace(Regex("\\s+"), " ").trim()
        .trim('.').take(76).trim().trim('.')
    return if (cleaned.isBlank() || cleaned == "." || cleaned == "..") fallback else cleaned
}

/** Unique folder for a new/replaced pack; a pack already installed under [id] keeps its folder. */
internal fun uniqueFolderName(root: File, base: String, id: String): String {
    var candidate = base
    var suffix = 2
    while (true) {
        val dir = File(root, candidate)
        if (!dir.exists()) return candidate
        val same = runCatching {
            File(dir, PackJson.MANIFEST).takeIf { it.isFile }?.let { parsePackManifest(it.readText())?.id }
        }.getOrNull() == id
        if (same) return candidate
        candidate = "$base-$suffix"
        suffix++
    }
}

/**
 * Spans of a JSON object's top-level values, plus the two insertion points needed to add a field
 * without reformatting anything. See [patchJsonFields] for why migration works on text, not objects.
 */
private data class JsonFieldSpans(
    val values: Map<String, Pair<Int, Int>>,
    val rootEnd: Int,
    val lastValueEnd: Int,
)

/** Locate the top-level fields of a JSON object without decoding or rewriting its contents. */
private fun jsonFieldSpans(text: String): JsonFieldSpans {
    val values = LinkedHashMap<String, Pair<Int, Int>>()
    val open = text.indexOf('{')
    if (open < 0) return JsonFieldSpans(values, -1, -1)
    val n = text.length
    var i = open + 1
    var depth = 1
    var key: String? = null
    var valueStart = -1
    var rootEnd = -1
    var lastEnd = -1

    fun stringEnd(from: Int): Int {
        var j = from + 1
        var escaped = false
        while (j < n) {
            val c = text[j]
            if (escaped) escaped = false
            else if (c == '\\') escaped = true
            else if (c == '"') return j + 1
            j++
        }
        return n
    }

    fun finish(at: Int) {
        val k = key ?: return
        if (valueStart < 0) return
        var end = at
        while (end > valueStart && text[end - 1].isWhitespace()) end--
        values[k] = valueStart to end
        lastEnd = end
        key = null
        valueStart = -1
    }

    while (i < n) {
        when (text[i]) {
            '"' -> {
                val end = stringEnd(i)
                // Only a string at the root's property position is a key; strings inside values
                // and inside nested objects/arrays are skipped with their enclosing token.
                if (depth == 1 && key == null) {
                    key = runCatching {
                        PackJson.format.parseToJsonElement(text.substring(i, end)).jsonPrimitive.content
                    }.getOrNull()
                }
                i = end
            }
            ':' -> { if (valueStart < 0) valueStart = i + 1; i++ }
            '{', '[' -> { depth++; i++ }
            '}', ']' -> {
                depth--
                if (depth == 0) { rootEnd = i; finish(i); break }
                i++
            }
            ',' -> { if (depth == 1) finish(i); i++ }
            else -> i++
        }
    }
    return JsonFieldSpans(values, rootEnd, lastEnd)
}

private fun jsonString(value: String): String = PackJson.format.encodeToString(serializer<String>(), value)

/**
 * Replace/insert only the named top-level fields, leaving every other byte of [text] untouched.
 * A migration must not round-trip a manifest through [PackManifest]: doing so turns a v3 resource
 * into a legacy v2 one and permanently drops `schema`, `files`, `dbs`, `source` and `health`.
 */
private fun patchJsonFields(text: String, patches: Map<String, String>): String {
    if (patches.isEmpty()) return text
    val spans = jsonFieldSpans(text)
    if (spans.rootEnd < 0) return text
    val edits = ArrayList<Triple<Int, Int, String>>()
    patches.forEach { (key, encoded) ->
        val range = spans.values[key]
        if (range != null && text.substring(range.first, range.second) != encoded) {
            edits += Triple(range.first, range.second, encoded)
        }
    }
    val missing = patches.filterKeys { it !in spans.values }
    if (missing.isNotEmpty()) {
        val at = if (spans.lastValueEnd >= 0) spans.lastValueEnd else spans.rootEnd
        val addition = (if (spans.lastValueEnd >= 0) "," else "") +
            missing.entries.joinToString(",") { (key, encoded) -> "${jsonString(key)}:$encoded" }
        edits += Triple(at, at, addition)
    }
    var out = text
    edits.sortedByDescending { it.first }.forEach { (start, end, replacement) ->
        out = out.substring(0, start) + replacement + out.substring(end)
    }
    return out
}

/** Backfill identity fields in place; returns [original] untouched when neither needs changing. */
internal fun patchManifestIdentity(original: String, origin: String, folderName: String): String {
    val obj = runCatching { PackJson.format.parseToJsonElement(original).jsonObject }.getOrNull()
        ?: return original
    fun current(key: String) = runCatching { obj[key]?.jsonPrimitive?.contentOrNull }.getOrNull().orEmpty()
    val patches = LinkedHashMap<String, String>()
    if (origin.isNotBlank() && origin != current("origin")) patches["origin"] = jsonString(origin)
    if (folderName.isNotBlank() && folderName != current("folderName")) patches["folderName"] = jsonString(folderName)
    return patchJsonFields(original, patches)
}

/** Append a migration warning to a pack's own health, in whichever format its manifest uses. */
private fun appendManifestWarning(original: String, line: String): String {
    val obj = runCatching { PackJson.format.parseToJsonElement(original).jsonObject }.getOrNull()
        ?: return original
    val v3 = runCatching { obj["schema"]?.jsonPrimitive?.contentOrNull }.getOrNull() == ResourceV3Json.SCHEMA ||
        runCatching { obj["schemaVersion"]?.jsonPrimitive?.contentOrNull }.getOrNull() == "3"
    // PackManifest serializes this field as "health_warnings"; the v3 health object is unchanged.
    val healthKey = if (v3) "health" else "health_warnings"
    val range = jsonFieldSpans(original).values[healthKey]
    if (v3) {
        val health = if (range != null) runCatching {
            ResourceV3Json.format.decodeFromString<ResourceHealthV3>(original.substring(range.first, range.second))
        }.getOrNull() ?: ResourceHealthV3() else ResourceHealthV3()
        val updated = health.copy(warnings = health.warnings + ResourceWarningV3(kind = "folder-migration", reason = line))
        val encoded = ResourceV3Json.format.encodeToString(ResourceHealthV3.serializer(), updated)
        return patchJsonFields(original, mapOf("health" to encoded))
    }
    val warnings = if (range != null) runCatching {
        PackJson.format.decodeFromString<List<String>>(original.substring(range.first, range.second))
    }.getOrDefault(emptyList()) else emptyList()
    val encoded = PackJson.format.encodeToString(serializer<List<String>>(), warnings + line)
    return patchJsonFields(original, mapOf(healthKey to encoded))
}

/**
 * Packs on disk, one directory per pack:
 *
 *     <root>/<id>/manifest.json
 *     <root>/<id>/data/...            verbatim files from the archive
 *
 * Nothing here writes to the app's private storage: the packs are ordinary files the user can
 * copy, inspect and delete, on the phone's shared storage or in the desktop home directory.
 */
class JvmPackStore(override val root: String) : PackStore {

    private fun rootDir() = File(root)

    private val lock = Any()

    /** One manifest read per folder, kept until the manifest file itself changes. */
    private class Cached(val mtime: Long, val length: Long, val pack: InstalledPack)

    private val byDir = HashMap<String, Cached>()
    private var all: List<InstalledPack>? = null
    /** Nested manifest folders found under installed packs, keyed by their stable path id. */
    private val nested = HashMap<String, File>()
    /** Cached manifests for nested DBs that had no manifest of their own. */
    private val nestedSynthetic = HashMap<String, InstalledPack>()

    /** Published family whose sibling installs are really one database set. */
    private val medicalGroupFolder = "Medical database"
    private val folderGroupMarker = ".folder-group-v2"

    override fun installed(): List<InstalledPack> = installedSnapshot()

    /**
     * Cache key for a pack folder. Top-level packs keep their plain name; packs grouped under the
     * Medical database parent use their root-relative path so two families cannot collide.
     */
    private fun nestedCacheKey(dir: File): String {
        val root = rootDir().canonicalFile
        return runCatching { root.toPath().relativize(dir.canonicalFile.toPath()).toString() }
            .getOrDefault(dir.name).replace('\\', '/')
    }

    /** A pack is "top level" when it sits at the root or directly inside the grouped family. */
    private fun isTopLevelEquivalent(dir: File): Boolean {
        val parent = dir.parentFile?.canonicalFile ?: return false
        val root = rootDir().canonicalFile
        if (parent == root) return true
        return parent.name.equals(medicalGroupFolder, true) && parent.parentFile?.canonicalFile == root
    }

    /**
     * Reads every top-level-equivalent pack: the root folders plus the children of the one grouped
     * family. Called only under [lock]. A group folder without a manifest is not itself a pack.
     */
    private fun topLevelPacks(): List<InstalledPack> {
        val root = rootDir()
        val dirs = root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
        val grouped = dirs.filter { it.name.equals(medicalGroupFolder, true) }
            .flatMap { parent -> parent.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") } }
        return (dirs.mapNotNull(::read) + grouped.mapNotNull(::read))
            .distinctBy { it.id }.sortedBy { it.title.lowercase() }
    }

    /**
     * Top-level packs only (including the grouped family): manifest reads under a short lock,
     * never the DB-opening nested walk. immutable and shared by composition and fingerprint.
     */
    override fun installedSnapshot(): List<InstalledPack> = synchronized(lock) {
        all?.let { return it }
        val list = topLevelPacks()
        all = list
        list
    }

    /**
     * DB-index phase only: walk installed packs for nested manifests and loose SQLite files. The
     * merged list replaces the cached snapshot in one assignment, so a reader of [installed] always
     * sees a complete list. When called with an empty snapshot, first discovers all top-level packs
     * from the directory structure so the cached list is complete.
     */
    override fun discoverNestedOnIo() {
        var merged: List<InstalledPack> = emptyList()
        synchronized(lock) {
            val snapshot = all
            // If all is still empty, discover top-level packs from the directory structure first.
            if (snapshot == null || snapshot.isEmpty()) {
                val tops = topLevelPacks()
                nested.clear()
                nestedSynthetic.clear()
                val discovered = tops.flatMap { pack -> discoverNested(pack) }
                merged = (tops + discovered).distinctBy { it.id }.sortedBy { it.title.lowercase() }
                all = merged
                return
            }
            val base = snapshot
            nested.clear()
            nestedSynthetic.clear()
            val tops = base.filter { isTopLevelEquivalent(File(it.directory)) }
            val discovered = tops.flatMap { pack -> discoverNested(pack) }
            merged = (base + discovered).distinctBy { it.id }.sortedBy { it.title.lowercase() }
            all = merged
        }
    }

    override fun find(id: String): InstalledPack? {
        if (!validId(id)) return null
        return installed().firstOrNull { it.id == id }
    }

    /** Canonical directory of a registered pack, top-level or nested — never guessed from the id. */
    private fun packDir(id: String): File? {
        val registered = find(id)?.directory?.let { File(it) }
        if (registered != null && registered.isDirectory && isTopLevelEquivalent(registered)) return registered.canonicalFile
        nested[id]?.canonicalFile?.let { if (it.isDirectory) return it }
        return null
    }

    /** Exposed to the installer so metadata always follows a renamed folder. */
    internal fun directoryFor(id: String): File? = packDir(id)

    override fun file(id: String, relPath: String): String? {
        if (!validId(id)) return null
        val base = packDir(id) ?: return null
        val target = File(base, relPath)
        val canonicalBase = base.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (!canonicalTarget.path.startsWith(canonicalBase.path + File.separator)) return null
        if (canonicalTarget.isFile) return canonicalTarget.absolutePath
        // Lazy media: the file was never copied at import time. Extract it from the source ZIP on
        // first access and leave it in the pack so later reads are plain file lookups.
        if (materialise(id, canonicalTarget, relPath)) return canonicalTarget.takeIf { it.isFile }?.absolutePath
        return null
    }

    /**
     * Extract one lazy media entry from the source ZIP into the pack. Encrypted entries are never
     * lazy (the secret is held in memory for the import only, never written to a manifest), so a
     * missing source ZIP or an unreadable entry simply returns false and the caller shows no image.
     * The CRC check lives in [ZipCrypto.open]; the size check here catches a truncated extraction.
     */
    private fun materialise(id: String, target: File, relPath: String): Boolean {
        val pack = find(id) ?: return false
        val sourcePath = pack.manifest.sourcePath
        if (sourcePath.isBlank()) return false
        val info = pack.manifest.entries.firstOrNull { it.path == relPath } ?: return false
        if (!info.isLazy) return false
        val source = File(sourcePath)
        if (!source.isFile) return false
        return synchronized(lock) {
            if (target.isFile) return@synchronized true
            val tmp = File(target.parentFile, "${target.name}.partial-${System.nanoTime()}")
            try {
                val entry = ZipCrypto.Entry(
                    name = info.zipName.ifBlank { relPath },
                    method = info.zipMethod,
                    flags = info.zipFlags,
                    crc = info.zipCrc,
                    compressedSize = info.zipCompressed,
                    uncompressedSize = info.zipUncompressed,
                    localOffset = info.zipOffset,
                    dosTime = 0, // only used for the encryption header, which lazy media never has
                )
                target.parentFile?.mkdirs()
                ZipCrypto.open(sourcePath, entry, ZipCrypto.Keys(0, 0, 0)).use { input ->
                    FileOutputStream(tmp).use { output -> input.copyTo(output, 1 shl 16) }
                }
                if (info.bytes > 0 && tmp.length() != info.bytes) {
                    runCatching { tmp.delete() }
                    return@synchronized false
                }
                if (!tmp.renameTo(target)) {
                    runCatching { tmp.delete() }
                    return@synchronized false
                }
                true
            } catch (e: Exception) {
                runCatching { tmp.delete() }
                false
            }
        }
    }

    override fun verifyAndRepair(): PackVerification {
        var checked = 0
        var present = 0
        var repaired = 0
        var missing = 0
        var wrongSize = 0
        var unrepairable = 0
        for (pack in installed()) {
            val base = packDir(pack.id) ?: continue
            for (info in pack.manifest.entries) {
                checked++
                val target = File(base, info.path)
                val canonical = target.canonicalFile
                if (!canonical.path.startsWith(base.path + File.separator)) {
                    unrepairable++
                    continue
                }
                if (canonical.isFile) {
                    if (info.bytes > 0 && canonical.length() != info.bytes) wrongSize++ else present++
                    continue
                }
                // Old packs kept their media inside the source ZIP. Pull it out now so readers
                // never have to do a lazy extraction during a question review.
                if (info.isLazy && materialise(pack.id, canonical, info.path)) repaired++
                else if (info.isLazy) unrepairable++ else missing++
            }
        }
        return PackVerification(checked, present, repaired, missing, wrongSize, unrepairable)
    }

    override fun remove(id: String): Boolean {
        if (!validId(id)) return false
        val pack = find(id) ?: return false
        // A discovered nested DB lives inside another pack: deleting it would silently destroy that
        // pack's data. Only a top-level-equivalent pack folder may be removed; its readable name and
        // its place under the grouped family are both cosmetic.
        val dir = File(pack.directory).canonicalFile
        if (!isTopLevelEquivalent(dir) || nested.containsKey(id)) return false
        val ok = dir.isDirectory && dir.deleteRecursively()
        invalidate()
        return ok
    }

    override fun isNested(id: String): Boolean {
        if (nested.containsKey(id)) return true
        val pack = find(id) ?: return false
        return !isTopLevelEquivalent(File(pack.directory).canonicalFile)
    }

    override fun invalidate() = synchronized(lock) {
        byDir.clear()
        nested.clear()
        nestedSynthetic.clear()
        all = null
    }

    /**
     * Find SQLite resources below one installed pack that its own manifest does not already cover.
     * Nested manifests are read in place with the normal parser; a loose DB gets a minimal manifest
     * generated from the file itself (its name and its own table names — never invented content).
     * Bounded to a few thousand files so a media-heavy pack cannot stall the Modules screen.
     */
    private fun discoverNested(pack: InstalledPack): List<InstalledPack> {
        val packDir = File(pack.directory)
        val files = runCatching { packDir.walkTopDown().maxDepth(5).take(6000).toList() }
            .getOrDefault(emptyList())
        val root = rootDir().canonicalFile
        // A migration records pre-rename ids here, so a readable folder cannot change a nested
        // bank's identity (and the recents/deep links built from it).
        val rememberedIds = readNestedIds(pack)
        fun stableId(file: File, relInOwner: String): String {
            relInOwner.takeIf { it.isNotBlank() }?.let { rememberedIds[it] }?.let { return it }
            val rel = runCatching { root.toPath().relativize(file.canonicalFile.toPath()).toString() }
                .getOrDefault(file.name).replace('\\', '/')
            val slug = rel.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
                .replace(Regex("-+"), "-").take(54).trim('-')
            return "nested-" + slug.ifEmpty { "db" }
        }
        fun ownerRel(file: File): String = runCatching { packDir.toPath().relativize(file.toPath()).toString() }
            .getOrDefault(file.name).replace('\\', '/')
        val covered = HashSet<String>()
        for (entry in pack.manifest.entries) covered += File(packDir, entry.path).canonicalFile.path
        val out = ArrayList<InstalledPack>()

        // 1) Nested manifests — e.g. data/micromedex-pediatrics-2024/manifest.json — registered in place.
        for (mf in files.filter { it.name == PackJson.MANIFEST && it.parentFile != packDir }) {
            val dir = mf.parentFile ?: continue
            if (nested.values.any { it.canonicalFile.path == dir.canonicalFile.path }) continue
            val text = runCatching { mf.readText() }.getOrNull() ?: continue
            val manifest = parseManifest(text) ?: continue
            val id = stableId(dir, ownerRel(dir))
            if (!validId(id)) continue
            nested[id] = dir
            val m = manifest.copy(
                id = id,
                title = manifest.title.ifBlank { titleForLocal(dir.name) },
                sourcePath = manifest.sourcePath.ifBlank { pack.manifest.sourcePath },
                origin = manifest.origin.ifBlank { pack.manifest.origin },
            )
            val bytes = if (m.installBytes > 0) m.installBytes
            else runCatching { dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)
            out += InstalledPack(m, dir.absolutePath, bytes)
            for (entry in m.entries) covered += File(dir, entry.path).canonicalFile.path
        }

        // 2) Loose SQLite files no manifest declares. Unreadable databases get no screen.
        for (db in files.filter { it.isFile && isDbName(it.name) }) {
            if (db.canonicalFile.path in covered) continue
            val rel = ownerRel(db)
            val id = stableId(db, rel)
            if (!validId(id) || out.any { it.id == id }) continue
            val installer = JvmPackInstaller(this)
            val tables = runCatching { installer.tableNames(db) }.getOrDefault(emptyList())
            if (tables.isEmpty()) continue
            val sourceSha = runCatching { installer.sha256(db) }.getOrDefault("")
            val sourceTitle = displaySourceTitle(db.name)
            // Record the path-derived family/subject once, here, so a loose DB carries the same
            // metadata as a compat-imported one (no live reparsing, no second source of truth).
            // Blank when the path has no usable family/subject token — nothing is invented.
            val tokens = ModuleFamily.subjectTokens(rel)
            val manifest = PackManifest(
                schemaVersion = PackJson.SCHEMA_VERSION,
                id = id, title = titleForLocal(db.name.substringBeforeLast('.')),
                summary = "SQLite database found inside ${pack.title}",
                source = pack.manifest.source, installBytes = db.length(),
                entries = listOf(PackEntryInfo(rel, db.length(), "", "stored")),
                tables = mapOf(rel to tables),
                family = tokens?.first.orEmpty(),
                subject = tokens?.second.orEmpty(),
                origin = pack.manifest.origin,
                dbMeta = mapOf(rel to PackContentMeta(
                    tokens?.first.orEmpty(), tokens?.second.orEmpty(), sourceSha, sourceTitle,
                )),
            )
            // The manifest's `rel` is relative to the owner pack root, so resolve `file()` there.
            nested[id] = packDir
            val item = InstalledPack(manifest, db.parentFile?.absolutePath ?: pack.directory, db.length())
            nestedSynthetic[id] = item
            out += item
        }
        return out
    }

    private fun isDbName(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3")
    }

    private fun titleForLocal(name: String): String = name
        .replace('_', ' ').replace('-', ' ')
        .split(Regex("\\s+")).filter { it.isNotBlank() }
        .joinToString(" ") { it.replaceFirstChar { c -> c.uppercaseChar() } }
        .ifBlank { name }

    private fun read(dir: File): InstalledPack? {
        val manifestFile = File(dir, PackJson.MANIFEST)
        if (!manifestFile.isFile) return null
        val mtime = manifestFile.lastModified()
        val length = manifestFile.length()
        val cacheKey = nestedCacheKey(dir)
        byDir[cacheKey]?.let { if (it.mtime == mtime && it.length == length) return it.pack }
        val text = runCatching { manifestFile.readText() }.getOrNull() ?: return null
        val manifest0 = parseManifest(text) ?: return null
        if (manifest0.id.isBlank()) return null
        val installFile = File(dir, ".install.json")
        val manifest = if (installFile.isFile) {
            runCatching {
                val obj = Json { ignoreUnknownKeys = true }.parseToJsonElement(installFile.readText()).jsonObject
                manifest0.copy(
                    origin = manifest0.origin.ifBlank { obj["origin"]?.jsonPrimitive?.contentOrNull.orEmpty() },
                    folderName = manifest0.folderName.ifBlank { obj["folderName"]?.jsonPrimitive?.contentOrNull.orEmpty() },
                    zipSha256 = manifest0.zipSha256.ifBlank { obj["zipSha256"]?.jsonPrimitive?.contentOrNull.orEmpty() },
                    rawSourceSha256 = manifest0.rawSourceSha256.ifBlank {
                        obj["raw_source_sha256"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    },
                    rawSourceName = manifest0.rawSourceName.ifBlank {
                        obj["raw_source_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    },
                    installedFrom = manifest0.installedFrom.ifBlank { obj["sourceName"]?.jsonPrimitive?.contentOrNull.orEmpty() },
                    installedAt = manifest0.installedAt.ifBlank { obj["installedAt"]?.jsonPrimitive?.contentOrNull.orEmpty() },
                )
            }.getOrDefault(manifest0)
        } else manifest0
        // The manifest already records the installed size: walking tens of thousands of files on
        // every list would make the Modules screen crawl. Only a manifest without it is measured.
        val bytes = if (manifest.installBytes > 0) manifest.installBytes
        else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val pack = InstalledPack(manifest, dir.absolutePath, bytes)
        byDir[cacheKey] = Cached(mtime, length, pack)
        return pack
    }

    // ───────────── one-time readable-folder migration ─────────────

    /**
     * One-shot repair for installs the first folder migration mis-stamped. With no catalog file on
     * the device that migration wrote origin="imported" into every manifest, so all family packs
     * landed in External. Only manifests explicitly marked imported and carrying a published id are
     * changed; a v3 manifest is patched as text, never round-tripped through the legacy serializer.
     */
    internal fun backfillOrigins() {
        val marker = File(rootDir(), ".origin-backfill-v1")
        synchronized(lock) {
            if (marker.isFile) return
            val root = rootDir()
            root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.forEach { dir ->
                val manifestFile = File(dir, PackJson.MANIFEST)
                if (!manifestFile.isFile) return@forEach
                val original = runCatching { manifestFile.readText() }.getOrNull() ?: return@forEach
                val manifest = parseManifest(original) ?: return@forEach
                if (!manifest.origin.equals("imported", true)) return@forEach
                if (!FirstPartyCatalog.isPublishedId(manifest.id)) return@forEach
                val patched = patchManifestIdentity(original, "first_party", "")
                if (patched != original) runCatching { manifestFile.writeText(patched) }
            }
            runCatching { marker.writeText(java.time.Instant.now().toString()) }
            invalidate()
        }
    }

    /** Old installs used `<root>/<id>`; rewrite them to readable names without changing any id. */
    internal fun migrateFolderNames() {
        // Separate marker: a device that already ran the folder migration still needs this repair.
        backfillOrigins()
        val marker = File(rootDir(), ".folder-migration-v1")
        synchronized(lock) {
            if (marker.isFile) return
            val root = rootDir()
            val warnings = ArrayList<String>()
            val used = HashSet<String>()
            root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.forEach { used += it.name }
            val dirs = root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
            for (dir in dirs) {
                val manifestFile = File(dir, PackJson.MANIFEST)
                if (!manifestFile.isFile) continue
                val original = runCatching { manifestFile.readText() }.getOrNull() ?: continue
                val manifest = parseManifest(original) ?: continue

                // Keep nested bank ids from the old root-relative path before the folder changes.
                val nestedIds = legacyNestedIds(dir, root)
                if (nestedIds.isNotEmpty()) writeNestedIds(dir, nestedIds)

                val installMeta = readMetaMap(dir)
                val zipSha = manifest.zipSha256.ifBlank { installMeta["zipSha256"].orEmpty() }
                val catalog = if (manifest.origin.isBlank()) {
                    FirstPartyCatalog.classifyInstalled(zipSha, manifest.id, dir.name, root.absolutePath)
                } else null
                // A missing catalog file is not evidence of a user import. Stay blank and let the
                // repository's id fallback decide, instead of pinning a wrong origin permanently.
                val origin = if (manifest.origin.isBlank() && catalog != null) "first_party" else manifest.origin
                val preferred = manifest.folderName.ifBlank { manifest.title }
                val base = FirstPartyCatalog.folderTitle(catalog, preferred, manifest.id)
                val desired = uniqueReadableFolder(root, base, manifest.id, dir.name, used)
                // Patch the manifest text: a v3 pack survives with schema/files/dbs/source/health
                // intact, and an already-correct manifest is not rewritten at all.
                val newText = patchManifestIdentity(original, origin, desired)
                if (desired == dir.name) {
                    if (newText != original) runCatching { manifestFile.writeText(newText) }
                    used += desired
                    continue
                }
                val target = File(root, desired)
                if (target.exists()) {
                    recordMigrationWarning(dir, desired, warnings, "target already exists")
                    continue
                }
                // Move the folder aside first: a failed second rename can always put it back, so
                // no failure path ever deletes the old pack.
                val staged = File(root, ".old-${manifest.id}-${System.nanoTime()}")
                if (!dir.renameTo(staged)) {
                    recordMigrationWarning(dir, desired, warnings, "rename failed")
                    continue
                }
                if (!runCatching { File(staged, PackJson.MANIFEST).writeText(newText) }.isSuccess) {
                    staged.renameTo(dir)
                    recordMigrationWarning(dir, desired, warnings, "manifest rewrite failed")
                    continue
                }
                if (!staged.renameTo(target)) {
                    runCatching { File(staged, PackJson.MANIFEST).writeText(original) }
                    if (!staged.renameTo(dir)) {
                        warnings += "${dir.name} → $desired: rollback failed; pack is at ${staged.name}"
                    }
                    recordMigrationWarning(dir, desired, warnings, "rename failed")
                    continue
                }
                used -= dir.name
                used += desired
            }
            if (warnings.isNotEmpty()) {
                runCatching {
                    File(root, ".folder-migration-warnings.log").appendText(
                        warnings.joinToString("\n", postfix = "\n"),
                    )
                }
            }
            runCatching { marker.writeText(java.time.Instant.now().toString()) }
            invalidate()
        }
    }

    /**
     * One-shot grouping for the published Medical database family. Shipped installs can arrive as
     * sibling folders (`Medical database -2`, `-3`, …) even though they are one database set. Each
     * folder is MOVED intact under a single `Medical database` parent: no manifest merge, no delete,
     * no re-id, no rewriting of stored names or bank ids. Only the cosmetic `folderName` field and
     * the directory path change. A failed move rolls back, and the marker is written only after the
     * whole pass, so an interrupted grouping finishes on the next launch. [pdfNotesDir] is the
     * platform's PDF-note folder: notes are keyed by a document's absolute path, so a moved pack's
     * PDF highlights are re-keyed to the new location after a successful move.
     */
    internal fun groupMedicalFolders(pdfNotesDir: File? = null) {
        val marker = File(rootDir(), folderGroupMarker)
        synchronized(lock) {
            if (marker.isFile) return
            val root = rootDir()
            val group = File(root, medicalGroupFolder)
            val used = HashSet<String>()
            val children = root.listFiles()?.filter {
                it.isDirectory && !it.name.startsWith(".") && !it.name.equals(medicalGroupFolder, true)
            }.orEmpty()
            children.forEach { used += it.name.lowercase() }
            val warnings = ArrayList<String>()
            for (dir in children) {
                val manifestFile = File(dir, PackJson.MANIFEST)
                if (!manifestFile.isFile) continue
                val original = runCatching { manifestFile.readText() }.getOrNull() ?: continue
                val manifest = parseManifest(original) ?: continue
                if (!isMedicalGroupMember(manifest, dir)) continue

                // Remember pre-group nested ids before the root-relative path changes. An existing
                // map already carries its own ids and is left alone.
                if (!File(dir, ".nested-ids.json").isFile) {
                    val nestedIds = legacyNestedIds(dir, root)
                    if (nestedIds.isNotEmpty()) writeNestedIds(dir, nestedIds)
                }
                // Note keys are derived from absolute paths, so capture the PDF relatives before
                // the folder moves; they are re-keyed only once the move has actually succeeded.
                val pdfRels = if (pdfNotesDir == null) emptyList() else pdfRelativePaths(dir)
                val desired = uniqueReadableFolder(root, medicalGroupFolder, manifest.id, medicalGroupFolder, used)
                val target = File(group, desired)
                if (target.exists()) {
                    groupRenameWarning(dir, warnings, "target already exists")
                    continue
                }
                if (!group.isDirectory && !group.mkdirs()) {
                    groupRenameWarning(dir, warnings, "group folder could not be created")
                    continue
                }
                // Stage first: a failed second rename can always put the pack back where it was.
                val staged = File(root, ".old-${manifest.id}-${System.nanoTime()}")
                if (!dir.renameTo(staged)) {
                    groupRenameWarning(dir, warnings, "rename failed")
                    continue
                }
                val patched = patchManifestIdentity(original, manifest.origin, medicalGroupFolder)
                if (patched != original &&
                    !runCatching { File(staged, PackJson.MANIFEST).writeText(patched) }.isSuccess
                ) {
                    staged.renameTo(dir)
                    groupRenameWarning(dir, warnings, "manifest patch failed")
                    continue
                }
                if (!staged.renameTo(target)) {
                    runCatching { File(staged, PackJson.MANIFEST).writeText(original) }
                    if (!staged.renameTo(dir)) {
                        warnings += "${dir.name} → ${medicalGroupFolder}/$desired: rollback failed; pack is at ${staged.name}"
                    }
                    groupRenameWarning(dir, warnings, "rename failed")
                    continue
                }
                if (pdfNotesDir != null) remapMovedPdfNotes(pdfNotesDir, dir, target, pdfRels)
                used += desired.lowercase()
            }
            if (warnings.isNotEmpty()) {
                runCatching {
                    File(root, ".folder-group-warnings.log").appendText(
                        warnings.joinToString("\n", postfix = "\n"),
                    )
                }
            }
            runCatching { marker.writeText(java.time.Instant.now().toString()) }
            invalidate()
        }
    }

    /** PDF documents inside a pack, as paths relative to its root — captured before a folder move. */
    private fun pdfRelativePaths(dir: File): List<String> = runCatching {
        dir.walkTopDown().maxDepth(8).filter { it.isFile && it.name.endsWith(".pdf", true) }
            .map { pdf ->
                runCatching { dir.toPath().relativize(pdf.toPath()).toString() }
                    .getOrDefault(pdf.name).replace('\\', '/')
            }.toList()
    }.getOrDefault(emptyList())

    /**
     * Move highlight notes that were keyed by a moved PDF's old absolute path to its new key. Notes
     * live outside the pack (the platform's MedOs/pdf-notes folder), so a directory rename alone
     * would orphan every annotation. A missing note is harmless and a colliding destination is left
     * untouched rather than overwriting a user's newer highlight set.
     */
    private fun remapMovedPdfNotes(notesDir: File, oldDir: File, newDir: File, rels: List<String>) {
        if (!notesDir.isDirectory || rels.isEmpty()) return
        for (rel in rels) {
            val oldKey = pdfNotesKey(File(oldDir, rel).absolutePath)
            val newKey = pdfNotesKey(File(newDir, rel).absolutePath)
            if (oldKey == newKey) continue
            val from = File(notesDir, "$oldKey.json")
            if (!from.isFile) continue
            val to = File(notesDir, "$newKey.json")
            runCatching { if (!to.exists()) from.renameTo(to) }
        }
    }

    /** Only the published Medical database family, never a user import that happens to share the title. */
    private fun isMedicalGroupMember(manifest: PackManifest, dir: File): Boolean {
        val title = manifest.title.trim()
        val familyTitle = title.equals(medicalGroupFolder, true) ||
            title.startsWith("$medicalGroupFolder -", true) ||
            title.startsWith("$medicalGroupFolder (", true)
        if (!familyTitle) return false
        if (manifest.origin.equals("first_party", true) || FirstPartyCatalog.isPublishedId(manifest.id)) return true
        val sha = manifest.zipSha256.ifBlank { readMetaMap(dir)["zipSha256"].orEmpty() }
        return sha.isNotBlank() &&
            FirstPartyCatalog.classifyInstalled(sha, manifest.id, "", rootDir().absolutePath) != null
    }

    private fun groupRenameWarning(dir: File, warnings: MutableList<String>, reason: String) {
        val line = "${dir.name} → $medicalGroupFolder: $reason; kept the old folder"
        warnings += line
        val manifestFile = File(dir, PackJson.MANIFEST)
        runCatching { manifestFile.writeText(appendManifestWarning(manifestFile.readText(), line)) }
    }

    /** Report a skipped rename both in the pack's own health and in the migration log. */
    private fun recordMigrationWarning(
        dir: File, desired: String, warnings: MutableList<String>, reason: String,
    ) {
        val line = "${dir.name} → $desired: $reason; kept the old folder"
        warnings += line
        val manifestFile = File(dir, PackJson.MANIFEST)
        runCatching {
            // Append to the original text. Encoding a parsed PackManifest here would downgrade a
            // v3 pack to v2 when a rename is blocked — the old folder must keep its real manifest.
            manifestFile.writeText(appendManifestWarning(manifestFile.readText(), line))
        }
    }

    private fun readMetaMap(dir: File): Map<String, String> {
        val f = File(dir, ".install.json")
        if (!f.isFile) return emptyMap()
        val obj = runCatching { Json.parseToJsonElement(f.readText()) }.getOrNull() as? JsonObject ?: return emptyMap()
        return obj.mapValues { (_, v) -> runCatching { v.jsonPrimitive.content }.getOrDefault("") }
    }

    private fun legacyNestedIds(dir: File, root: File): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val files = runCatching { dir.walkTopDown().maxDepth(5).take(6000).toList() }.getOrDefault(emptyList())
        for (file in files) {
            val isNestedManifest = file.name == PackJson.MANIFEST && file.parentFile != dir
            if (!isNestedManifest && !isDbName(file.name)) continue
            // A nested manifest is identified by its DIRECTORY; a loose DB by the file itself.
            val subject = if (isNestedManifest) file.parentFile ?: file else file
            val relOwner = runCatching { dir.toPath().relativize(subject.canonicalFile.toPath()).toString() }
                .getOrDefault(subject.name).replace('\\', '/')
            val relRoot = runCatching { root.toPath().relativize(subject.canonicalFile.toPath()).toString() }
                .getOrDefault(subject.name).replace('\\', '/')
            out[relOwner] = stableNestedId(relRoot)
        }
        return out
    }

    private fun stableNestedId(rel: String): String {
        val slug = rel.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            .replace(Regex("-+"), "-").take(54).trim('-')
        return "nested-" + slug.ifEmpty { "db" }
    }

    private fun writeNestedIds(dir: File, ids: Map<String, String>) {
        val text = runCatching {
            PackJson.format.encodeToString(serializer<Map<String, String>>(), ids)
        }.getOrNull() ?: return
        runCatching { File(dir, ".nested-ids.json").writeText(text) }
    }

    private fun readNestedIds(pack: InstalledPack): Map<String, String> {
        val f = File(pack.directory, ".nested-ids.json")
        if (!f.isFile) return emptyMap()
        return runCatching {
            PackJson.format.decodeFromString(serializer<Map<String, String>>(), f.readText())
        }.getOrDefault(emptyMap())
    }

    private fun uniqueReadableFolder(
        root: File, raw: String, id: String, oldName: String, used: Set<String>,
    ): String {
        val cleaned = safeFolderName(raw, id)
        if (cleaned.equals(oldName, true)) return oldName
        var candidate = cleaned
        var suffix = 2
        while (used.any { it.equals(candidate, true) }) {
            candidate = "$cleaned-$suffix"
            suffix++
        }
        return candidate
    }

    private fun parseManifest(text: String): PackManifest? = parsePackManifest(text)

    companion object {
        // Matches the documented v3 id rule in PACK-SPEC.md. Dots and underscores are safe in a
        // directory name; traversal (`..`) cannot match because the first character is alnum.
        private val ID_RE = Regex("[a-z0-9][a-z0-9._-]{0,63}")
        fun validId(id: String) = ID_RE.matches(id)
    }
}

/**
 * Verifies a pack zip against its own manifest and installs it under [store]'s root.
 *
 * Every file is hashed while it is unpacked and compared with the manifest; a mismatch, a missing
 * file or an extra file aborts the import and leaves the previously installed pack untouched. The
 * pack is unpacked into a sibling temp directory and only moved into place once it verifies, so an
 * interrupted import never leaves a half-installed pack behind.
 */
class JvmPackInstaller(private val store: JvmPackStore) : PackInstaller {

    companion object {
        /** Process-wide so a converter's private installer reaches the same UI sink. */
        private var liveLog: ((String) -> Unit)? = null
        private const val MAX_LOG_BYTES = 512 * 1024
    }

    // ───────────── consumed-archive ledger ─────────────

    /**
     * One ledger entry for a source archive we have already decided about. The key is derived from
     * the hashed stem name, byte size and mtime — never an absolute path — so it survives the app
     * moving its data folder and a copy of the same archive landing in a different scan folder.
     * [sha] caches the expensive full hash; [consumed] is the decision; [reconciled] is the one-time
     * structural-reconciliation marker for a historic false-pending entry.
     */
    @Serializable
    private data class ConsumedEntry(
        val sha: String = "", val consumed: Boolean = false, val reconciled: Boolean = false,
    )

    @Serializable
    private data class ArchiveLedger(
        val version: Int = 1, val reconciled: Boolean = false,
        val entries: Map<String, ConsumedEntry> = emptyMap(),
    )

    /** Lives beside the packs so it is dropped with the content it describes. */
    private val ledgerFile: File = File(File(store.root), ".consumed-archives.json")
    private val ledgerLock = Any()
    @Volatile private var ledger: ArchiveLedger = readLedger()

    /** Bounded so a long-lived install cannot grow the ledger without limit. */
    private val ledgerMaxEntries = 256

    private fun readLedger(): ArchiveLedger = runCatching {
        if (!ledgerFile.isFile) return ArchiveLedger()
        PackJson.format.decodeFromString(ArchiveLedger.serializer(), ledgerFile.readText())
    }.getOrDefault(ArchiveLedger())

    /** Atomic write-then-rename: a kill mid-write leaves the previous ledger intact. */
    private fun persistLedger() {
        runCatching {
            ledgerFile.parentFile?.mkdirs()
            val tmp = File(ledgerFile.parentFile, ".consumed-archives.json.tmp")
            tmp.writeText(PackJson.format.encodeToString(ArchiveLedger.serializer(), ledger))
            if (!tmp.renameTo(ledgerFile)) {
                ledgerFile.delete()
                tmp.renameTo(ledgerFile)
            }
        }
    }

    /** Stable, path-free identity for an archive: hashed stem name + size + mtime. */
    private fun ledgerKey(file: File): String = listOf(
        shaHex(file.name.substringBeforeLast('.').lowercase().toByteArray(Charsets.UTF_8)),
        file.length().toString(), file.lastModified().toString(),
    ).joinToString(":")

    private fun ledgerEntry(file: File): ConsumedEntry? = synchronized(ledgerLock) {
        ledger.entries[ledgerKey(file)]
    }

    private fun isConsumed(file: File): Boolean = ledgerEntry(file)?.consumed == true

    /** Full hash, cached on disk per ledger key; computed only when the archive changes. */
    private fun cachedSha(file: File): String {
        val key = ledgerKey(file)
        synchronized(ledgerLock) {
            ledger.entries[key]?.sha?.takeIf { it.isNotBlank() }?.let { return it }
        }
        val sha = runCatching { zipSha256(file) }.getOrDefault("")
        synchronized(ledgerLock) {
            ledger.entries[key]?.sha?.takeIf { it.isNotBlank() }?.let { return it }
            putEntryLocked(key) { it.copy(sha = sha) }
        }
        return sha
    }

    private fun markConsumed(file: File, sha: String) {
        synchronized(ledgerLock) {
            putEntryLocked(ledgerKey(file)) {
                it.copy(sha = sha.ifBlank { it.sha }, consumed = true, reconciled = true)
            }
        }
    }

    private fun markReconciled(file: File) {
        synchronized(ledgerLock) {
            putEntryLocked(ledgerKey(file)) { it.copy(reconciled = true) }
        }
    }

    /** Mutation under [ledgerLock] with LRU-style eviction of the oldest entries. */
    private fun putEntryLocked(key: String, update: (ConsumedEntry) -> ConsumedEntry) {
        val next = LinkedHashMap(ledger.entries)
        val entry = update(next[key] ?: ConsumedEntry())
        next.remove(key)
        next[key] = entry
        while (next.size > ledgerMaxEntries) next.remove(next.keys.first())
        ledger = ledger.copy(entries = next)
        persistLedger()
    }

    /** One-time global pass marker for historic false-pending entries. */
    private fun markGlobalReconciled() {
        synchronized(ledgerLock) {
            if (!ledger.reconciled) {
                ledger = ledger.copy(reconciled = true)
                persistLedger()
            }
        }
    }

    override fun setLogSink(sink: ((String) -> Unit)?) {
        liveLog = sink
    }

    override fun findPacks(folder: String): List<PackFile> {
        val dir = File(folder)
        if (!dir.isDirectory) return emptyList()
        val out = ArrayList<PackFile>()
        collectPackFiles(dir, 0, out)
        return out.sortedByDescending { it.path }
    }

    /**
     * Published module sets keep independent zips in group folders (qbanks/, refs/, library/...).
     * Look a few levels down so copying a whole module folder to MedOs "just works", but never walk
     * the installed store or user data: those hold thousands of small files, not new packs.
     */
    private fun collectPackFiles(dir: File, depth: Int, out: MutableList<PackFile>) {
        if (depth > 3 || out.size >= 500) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (f in children) {
            if (out.size >= 500) return
            if (f.isDirectory) {
                if (depth == 0 && (f.name == "packs" || f.name == "userdata" || f.name == "inbox")) continue
                if (f.name.startsWith(".") || f.name.equals("coverage", true) || f.name.equals("_cache", true)) continue
                collectPackFiles(f, depth + 1, out)
            } else if (f.isFile) {
                val kind = kindOf(f.name) ?: continue
                out += PackFile(f.absolutePath, f.name, f.length(), kind)
            }
        }
    }

    /**
     * The pending filters are unchanged: only the return value now carries the reason a file
     * survived them. REJECTED_SCRATCH, an already-imported container and identical bytes still
     * return null here, so they never become a PENDING_* reason or a waiting row.
     */
    override fun pendingDetailed(folder: String): List<PendingPackDetail> {
        val files = findPacks(folder)
        reconcileHistoric(files)
        return files.mapNotNull { file ->
            when (file.kind) {
                PackFileKind.Zip -> {
                    val text = readManifestText(file.path)
                    when (manifestState(file.path, text)) {
                        // A rejected staging manifest is not a pack and not a container: never offer it
                        // for import, and never let it reach the "Invalid pack id" error path.
                        ManifestState.REJECTED_SCRATCH -> return@mapNotNull null
                        ManifestState.NONE -> {
                            // Ledger gate first: a decided archive skips the expensive full hash.
                            // Only a source-string mismatch (repack/rename/legacy metadata) is retired;
                            // every other decision still follows the table below unchanged.
                            if (isConsumed(File(file.path))) return@mapNotNull null
                            // A raw PC-data zip that was already converted records its own source SHA on
                            // every module it produced. Never offer the same archive again as pending.
                            if (rawSourceImported(File(file.path))) return@mapNotNull null
                            // A genuinely manifest-less zip is either a container or an unknown zip.
                            // Only a container (flat, safe top-level .zip members — structural detection,
                            // no marker) is hidden once a member records this outer zip's SHA.
                            if (!isContainerZip(file.path)) return@mapNotNull PendingPackDetail(file, PackPendingReason.UNKNOWN_ZIP)
                            val containerSha = cachedSha(File(file.path))
                            if (containerAlreadyImported(containerSha)) return@mapNotNull null
                            PendingPackDetail(file, PackPendingReason.CONTAINER_NEW)
                        }
                        ManifestState.PACK -> {
                            val m = parsePackManifest(text!!)
                                ?: return@mapNotNull PendingPackDetail(file, PackPendingReason.UNPARSEABLE_MANIFEST)
                            val installed = store.find(m.id) ?: return@mapNotNull PendingPackDetail(file, PackPendingReason.NEW_PACK)
                            if (installed.manifest.version != m.version) {
                                return@mapNotNull PendingPackDetail(file, PackPendingReason.VERSION_CHANGED)
                            }
                            // Same id AND version: only skip when the bytes match what we installed (B2).
                            // A same-version zip with different content must stay "waiting" so a rescan
                            // can notice it and re-import it atomically. Hash comes from the ledger, so
                            // an unchanged archive is never hashed twice across scans or restarts.
                            val incomingSha = cachedSha(File(file.path))
                            if (incomingSha == readInstallMeta(m.id)?.zipSha256) return@mapNotNull null
                            PendingPackDetail(file, PackPendingReason.BYTES_CHANGED)
                        }
                    }
                }
                PackFileKind.Database -> {
                    val db = File(file.path)
                    // Ledger gate before any full hash for a loose database too.
                    if (isConsumed(db)) return@mapNotNull null
                    // A loose database already converted on device carries its source identity too.
                    if (rawSourceImported(db)) return@mapNotNull null
                    val id = databaseId(db.name)
                    val installed = store.find(id) ?: return@mapNotNull PendingPackDetail(file, PackPendingReason.NEW_DATABASE)
                    if (installed.manifest.version != databaseVersion(db)) {
                        PendingPackDetail(file, PackPendingReason.VERSION_CHANGED)
                    } else {
                        null
                    }
                }
            }
        }
    }

    /**
     * One-time, idempotent structural pass for archives an older build left falsely pending. It runs
     * the same [rawSourceImported] decision used by a normal scan (so legacy blank source metadata is
     * still stamped, never overwritten), then records a persisted marker. Later scans always use the
     * inline fallback, so an archive in a folder visited after this pass is still reconciled.
     */
    private fun reconcileHistoric(files: List<PackFile>) {
        synchronized(ledgerLock) { if (ledger.reconciled) return }
        files.forEach { file -> runCatching { rawSourceImported(File(file.path)) } }
        markGlobalReconciled()
    }

    override fun pending(folder: String): List<PackFile> = pendingDetailed(folder).map { it.file }

    /** True once any installed member carries this outer container SHA in its install metadata. */
    private fun containerAlreadyImported(containerSha: String): Boolean {
        if (containerSha.isBlank()) return false
        return store.installed().any { readInstallMeta(it.id)?.containerSha == containerSha }
    }

    /**
     * Record the source artifact a converted pack came from. Only metadata is written: no manifest
     * entry, row or media file is changed, and nothing is invented when the SHA is unknown.
     */
    internal fun rememberRawSource(id: String, sourceName: String, sourceSha: String) {
        val dir = store.directoryFor(id)
        if (dir == null || !dir.isDirectory || (sourceSha.isBlank() && sourceName.isBlank())) return
        val old = readInstallMeta(id) ?: InstallMeta()
        writeInstallMeta(
            dir, old.copy(
                zipSha256 = old.zipSha256.ifBlank { sourceSha },
                rawSourceSha256 = old.rawSourceSha256.ifBlank { sourceSha },
                rawSourceName = old.rawSourceName.ifBlank { sourceName },
                sourceName = old.sourceName.ifBlank { sourceName },
                installedAt = old.installedAt.ifBlank { java.time.Instant.now().toString() },
            ),
        )
    }

    /**
     * Id a raw archive installs under. The family id remains the first archive's identity, so an
     * unchanged reimport stays a no-op. Only when another archive already holds that id does the
     * new archive get its own token from its own source hash. Install metadata written by
     * [rememberRawSource] is the authority; an older manifest without it is the fallback, and an
     * occupied id with no recorded source is treated as a different archive rather than overwritten.
     */
    internal fun resolveRawFamilyId(familyId: String, sourceSha: String): String {
        if (!JvmPackStore.validId(familyId)) return familyId
        val sha = sourceSha.trim().lowercase()
        if (sha.isBlank() || store.find(familyId) == null) return familyId
        // The archive that is already there is the same one: keep the id stable across reimports.
        if (rawSourceShaFor(familyId)?.equals(sha, ignoreCase = true) == true) return familyId

        // Reserve room for the separator in the v3 id rule (max 64 characters).
        val tokenLength = (64 - familyId.length - 1).coerceAtLeast(0)
        if (tokenLength == 0) return familyId
        val prefix = "$familyId-${sha.take(minOf(16, tokenLength))}"
        var candidate = prefix
        var suffix = 2
        while (true) {
            // A truncated prefix can collide; the suffix makes the fallback stable too.
            if (!JvmPackStore.validId(candidate)) return familyId
            if (store.find(candidate) == null) return candidate
            if (rawSourceShaFor(candidate)?.equals(sha, ignoreCase = true) == true) return candidate
            candidate = "$prefix-$suffix"
            suffix++
        }
    }

    /** Source artifact recorded for [id], metadata first and legacy manifest second. */
    private fun rawSourceShaFor(id: String): String? {
        val fromMeta = readInstallMeta(id)?.rawSourceSha256?.trim()
        if (!fromMeta.isNullOrBlank()) return fromMeta
        return store.find(id)?.manifest?.rawSourceSha256?.trim()?.takeIf { it.isNotBlank() }
    }

    /** Manifest-relative path of an archive entry, exactly as the on-device converter writes it. */
    private fun archiveRelPath(entryName: String): String {
        var p = entryName.replace('\\', '/').trimStart('/')
        if (p.startsWith("MedOS/", ignoreCase = true)) p = p.substring(6)
        if (p.startsWith("data/", ignoreCase = true)) p = p.substring(5)
        val parts = p.split('/').filter { it.isNotBlank() && it != "." && it != ".." }
            .map { it.replace(Regex("[^A-Za-z0-9._() -]"), "_") }
        return "data/" + parts.joinToString("/")
    }

    private fun isDatabasePath(path: String): Boolean {
        val n = path.lowercase()
        return n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3")
    }

    /**
     * Structural source match for a pre-metadata converter install. The legacy manifest records
     * the converted files (installBytes are the unpacked sizes, so they cannot equal the ZIP), and
     * its source archive is no longer addressable. Read the scanned ZIP's central directory only —
     * no payload is decompressed — and require:
     *   - the ZIP's file name is the manifest's own `source` (name alone is never enough);
     *   - the union of the legacy packs' database paths equals every database path in the ZIP,
     *     so an archive with an added, removed or renamed database stays pending;
     *   - every manifest entry path the packs installed exists in the ZIP.
     * Only then is the real ZIP SHA recorded; no hash is ever invented.
     */
    private fun migrateLegacyRawSource(file: File, sha: String): Boolean {
        if (!file.name.endsWith(".zip", ignoreCase = true)) return false
        val entries = runCatching {
            ZipCrypto.entries(file.absolutePath) { name -> !name.endsWith("/") }
        }.getOrNull().orEmpty()
        if (entries.isEmpty()) return false
        val zipPaths = entries.map { archiveRelPath(it.name) }.toSet()
        // Empty database stubs are skipped by the converter and never appear in a manifest, so
        // they must not block a structural match either.
        val zipDbs = entries.filter { it.uncompressedSize > 0 }
            .map { archiveRelPath(it.name) }
            .filter(::isDatabasePath)
            .toSet()
        if (zipDbs.isEmpty()) return false
        val candidates = store.installed().filter { pack ->
            if (store.isNested(pack.id)) return@filter false
            val m = pack.manifest
            m.sourcePath.isBlank() && m.rawSourceSha256.isBlank() &&
                readInstallMeta(pack.id)?.rawSourceSha256.isNullOrBlank() &&
                m.source.substringAfterLast('/').substringAfterLast('\\').equals(file.name, ignoreCase = true) &&
                m.databasePaths.isNotEmpty()
        }
        if (candidates.isEmpty()) return false
        val packDbs = candidates.flatMap { pack -> pack.manifest.databasePaths.map(::archiveRelPath) }.toSet()
        if (packDbs != zipDbs) return false
        if (!candidates.all { pack ->
                pack.manifest.entries.all { entry -> entry.path.isNotBlank() && archiveRelPath(entry.path) in zipPaths }
            }
        ) return false
        candidates.forEach { rememberRawSource(it.id, file.name, sha) }
        return true
    }

    /**
     * True when [file] is the raw source of an installed converter pack. A legacy install has no
     * source metadata yet: only a strong match may be migrated (exact sourcePath, name plus a
     * recorded source size, or a central-directory structural match). Name alone is never enough,
     * so a same-name changed zip stays pending.
     */
    private fun rawSourceImported(file: File): Boolean {
        // Ledger gate: a decided archive never pays the full hash again.
        if (isConsumed(file)) return true
        val sha = cachedSha(file)
        if (sha.isBlank()) return false
        val installed = store.installed()
        val stamped = installed.filter { pack ->
            pack.manifest.rawSourceSha256.equals(sha, true) ||
                readInstallMeta(pack.id)?.rawSourceSha256?.equals(sha, true) == true
        }
        // "Consumed" is not "some pack came from this archive": every database the archive ships
        // must exist in one of those packs. A media-only module, or an archive whose database
        // failed, therefore stays pending and is offered again instead of being silently dropped —
        // which also self-heals an install an older build left with media and no database.
        if (stamped.isNotEmpty()) {
            val consumed = archiveConsumed(file, stamped)
            if (consumed) markConsumed(file, sha)
            return consumed
        }
        var migrated = false
        val filePath = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        val fileLen = file.length()
        installed.forEach { pack ->
            if (store.isNested(pack.id)) return@forEach
            val meta = readInstallMeta(pack.id)
            if (!meta?.rawSourceSha256.isNullOrBlank() || pack.manifest.rawSourceSha256.isNotBlank()) return@forEach
            val manifest = pack.manifest
            val sourcePath = manifest.sourcePath
            val pathMatch = sourcePath.isNotBlank() &&
                runCatching { File(sourcePath).canonicalPath }.getOrDefault(sourcePath) == filePath
            val nameMatch = manifest.source == file.name ||
                manifest.installedFrom == file.name || meta?.sourceName == file.name
            val recordedSize = manifest.provenance.firstOrNull { it.source == file.name }?.bytes?.takeIf { it > 0L }
                ?: manifest.provenance.firstOrNull()?.bytes?.takeIf { it > 0L && manifest.provenance.size == 1 }
                ?: manifest.installBytes.takeIf { it > 0L }
            val strongMatch = pathMatch || (nameMatch && recordedSize != null && recordedSize == fileLen)
            if (!strongMatch) return@forEach
            rememberRawSource(pack.id, file.name, sha)
            if (archiveConsumed(file, listOf(pack))) markConsumed(file, sha)
            migrated = true
        }
        // Legacy v0.1.x packs had neither sourcePath nor source metadata, so name+size above can
        // never match a ZIP whose installBytes are unpacked sizes. A structural central-directory
        // match is the migration that lets the same archive leave "waiting" without re-importing.
        if (migrateLegacyRawSource(file, sha)) {
            markConsumed(file, sha)
            migrated = true
        }
        // Ghost source-string mismatch: the source is recorded, but the archive was repacked,
        // renamed, or came from a legacy build with missing metadata — so no SHA/path/name match
        // exists even though every database it ships is already installed. Structural reconciliation
        // is a FALLBACK only: it never rewrites a stored name or rule, just retires the ghost pending
        // row in the ledger. A missing database still leaves the archive pending.
        if (structurallyConsumed(file, installed)) {
            markConsumed(file, sha)
            migrated = true
        }
        if (!migrated) markReconciled(file)
        return migrated
    }

    /**
     * True when every database [file] ships already exists in one of the modules stamped with its
     * SHA. The check is deliberately database-only: media, unsupported formats (Anki), 0-byte stubs,
     * duplicate paths and the converter's own exclusions are either installed with a database or
     * never installed at all, so none of them may keep an archive waiting. Duplicate relative paths
     * fold by path (the manifest lists that path once), never by entry.
     *
     * Only the central directory is read — no payload is decompressed. An archive we cannot list
     * keeps its previous behaviour (treated as imported) rather than being offered for ever.
     */
    private fun archiveConsumed(file: File, stamped: List<InstalledPack>): Boolean {
        // A loose database is one file: its own pack is the whole archive.
        if (!file.name.endsWith(".zip", true)) return true
        val shipped = shippedDatabases(file) ?: return true
        // Nothing installable (an archive of only nested packs, media or unsupported files): the
        // previous outcome is kept, there is no database that could be missing.
        if (shipped.isEmpty()) return true
        // manifest.entries (not databasePaths, which is case-sensitive) so a differently-cased
        // database name matches the path the converter actually wrote.
        val have = stamped.flatMap { pack -> pack.manifest.entries.map { archiveRelPath(it.path) } }.toSet()
        return shipped.all { it in have }
    }

    /** Installable database paths an archive ships, from the central directory only (no payload). */
    private fun shippedDatabases(file: File): Set<String>? = runCatching {
        ZipCrypto.entries(file.absolutePath) { name ->
            !DeviceConverter.isExcludedName(name) && !ModuleFamily.unsupported(name)
        }.filter { it.uncompressedSize > 0 && isDatabasePath(it.name) }
            .map { archiveRelPath(it.name) }
            .toSet()
    }.getOrNull()

    /**
     * Ghost-only structural reconciliation fallback. Unlike [archiveConsumed] this does not require
     * a source-string (SHA/path/name) match — it is used solely when that metadata is stale because
     * the archive was repacked, renamed or came from a legacy build missing source metadata. A path
     * match alone is NOT enough: each shipped database must also carry payload evidence (a matching
     * SHA, or size/locator evidence) against the installed entry. Encrypted entries whose payload
     * cannot be checked and have no size/locator evidence stay pending. Nothing is rewritten here;
     * an archive with a missing or mismatched database stays pending so it can be re-imported.
     */
    private fun structurallyConsumed(file: File, installed: List<InstalledPack>): Boolean {
        if (!file.name.endsWith(".zip", true)) return false
        val shipped = runCatching {
            ZipCrypto.entries(file.absolutePath) { name ->
                !DeviceConverter.isExcludedName(name) && !ModuleFamily.unsupported(name)
            }.filter { it.uncompressedSize > 0 && isDatabasePath(it.name) }
        }.getOrNull() ?: return false
        if (shipped.isEmpty()) return false
        val have = HashMap<String, MutableList<PackEntryInfo>>()
        installed.forEach { pack ->
            pack.manifest.entries.forEach { entry ->
                have.getOrPut(archiveRelPath(entry.path)) { ArrayList() }.add(entry)
            }
        }
        return shipped.all { source ->
            have[archiveRelPath(source.name)].orEmpty().any { target ->
                payloadEvidenceMatches(file, source, target)
            }
        }
    }

    /**
     * One source/installed entry pair. A usable stored SHA is decisive: when the source is readable
     * we hash its payload and require equality. Encrypted sources have no key here, so they fall
     * back to the recorded size or lazy locator. A path match by itself never qualifies.
     */
    private fun payloadEvidenceMatches(
        file: File, source: ZipCrypto.Entry, target: PackEntryInfo,
    ): Boolean {
        val sha = target.sha256.trim().lowercase()
        val usable = sha.length == 64 && sha.all { it in '0'..'9' || it in 'a'..'f' }
        if (usable && source.flags and 1 == 0) {
            val actual = runCatching {
                val digest = MessageDigest.getInstance("SHA-256")
                ZipCrypto.open(file.absolutePath, source, ZipCrypto.Keys(0, 0, 0)).use { input ->
                    val buf = ByteArray(1 shl 20)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }.getOrNull() ?: return false
            return actual == sha
        }
        val locator = target.zipOffset >= 0 &&
            archiveRelPath(target.zipName) == archiveRelPath(source.name) &&
            target.zipUncompressed == source.uncompressedSize &&
            target.zipCrc == source.crc &&
            target.zipMethod == source.method &&
            target.zipFlags == source.flags
        val size = (target.bytes > 0 && target.bytes == source.uncompressedSize) ||
            (target.zipUncompressed > 0 && target.zipUncompressed == source.uncompressedSize)
        return locator || size
    }

    /** The raw manifest text inside [zipPath], read from the central directory only. */
    private fun readManifestText(zipPath: String): String? = runCatching {
        java.util.zip.ZipFile(File(zipPath)).use { zip ->
            // Try to find manifest.json at root, then with a single folder prefix.
            // Normalise backslash → forward slash so Windows-style paths (FCPS, etc.) work.
            val entryRoot = zip.getEntry(PackJson.MANIFEST)
            if (entryRoot != null) {
                zip.getInputStream(entryRoot).readBytes().decodeToString().takeIf { it.isNotBlank() }
            } else {
                // Try entries that have a single folder prefix, e.g. "FCPS_Ethics/manifest.json"
                val normalized = ZipCrypto.entries(zipPath) { true }
                    .firstOrNull { it.name.replace('\\', '/') == "manifest.json" }
                    ?.name
                    ?.replace('\\', '/')
                val entryName = if (normalized != null) {
                    val parts = normalized.split("/")
                    if (parts.size == 2) parts[1] else normalized
                } else null
                if (entryName != null) {
                    val entry = zip.getEntry(entryName)
                    if (entry != null) {
                        zip.getInputStream(entry).readBytes().decodeToString().takeIf { it.isNotBlank() }
                    } else null
                } else null
            }
        }
    }.getOrNull() ?: readManifestTextViaCentralDirectory(zipPath)

    /** ZIP64 archives can defeat ZipFile; read just the manifest entry through our own reader. */
    private fun readManifestTextViaCentralDirectory(zipPath: String): String? = runCatching {
        val entry = ZipCrypto.entries(zipPath) { it == PackJson.MANIFEST }.firstOrNull() ?: return@runCatching null
        ZipCrypto.open(zipPath, entry, ZipCrypto.Keys(0, 0, 0)).use { input ->
            input.readBytes().decodeToString()
        }
    }.getOrNull()

    /** The manifest inside [zipPath] without unpacking anything, or null when it is not a pack. */
    fun readManifest(zipPath: String): PackManifest? = readManifestText(zipPath)?.let(::parsePackManifest)

    /**
     * Tri-state view of a ZIP's manifest:
     *  - [PACK]: a real, valid MedOS pack manifest;
     *  - [REJECTED_SCRATCH]: a manifest file exists but it is a scratch/staging document (the same
     *    rule as [parsePackManifest]); such a ZIP is NOT a pack, NOT a container and must not stay
     *    in the pending list forever;
     *  - [NONE]: no manifest at all — an unknown zip, which may still be a container or raw PC data.
     */
    private enum class ManifestState { PACK, REJECTED_SCRATCH, NONE }

    private fun manifestState(zipPath: String, text: String? = readManifestText(zipPath)): ManifestState {
        if (text == null) return ManifestState.NONE
        val obj = runCatching { PackJson.format.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: return ManifestState.NONE
        val schema = runCatching { obj["schema"]?.jsonPrimitive?.contentOrNull }.getOrNull().orEmpty()
        if (schema.isNotBlank() && schema.startsWith("medos.") && schema != ResourceV3Json.SCHEMA) {
            return ManifestState.REJECTED_SCRATCH
        }
        if (obj.containsKey("qbanks") && obj["id"] == null) return ManifestState.REJECTED_SCRATCH
        return if (parsePackManifest(text) != null) ManifestState.PACK else ManifestState.NONE
    }

    /**
     * Structural detection of a category container. A MedOS pack always carries a root manifest,
     * so a zip with no root manifest is not installable as a pack; if it also holds at least one
     * flat, safe top-level `.zip` member it is a container. Reads the central directory only — no
     * payload is decompressed, and no marker file or filename convention is involved. Unsafe or
     * non-zip top-level entries are ignored here and rejected per member in [importContainerZip].
     */
    private fun isContainerZip(path: String): Boolean {
        if (readManifest(path) != null) return false
        return containerShape(path).members.isNotEmpty()
    }

    /** A container member must be a plain top-level file name: no separators, traversal or dot prefix. */
    private fun safeContainerMember(name: String): String? {
        if (name.isBlank() || name.contains('/') || name.contains('\\') || name.contains("..") ||
            name.startsWith('.') || !name.endsWith(".zip", ignoreCase = true)
        ) return null
        return name
    }

    /** Safe flat `.zip` members (name to byte size) plus rejected top-level entries. */
    private class ContainerShape(val members: List<Pair<String, Long>>, val rejected: List<String>)

    private fun containerShape(path: String): ContainerShape = runCatching {
        val members = ArrayList<Pair<String, Long>>()
        val rejected = ArrayList<String>()
        ZipCrypto.entries(path) { true }
            .filter { !it.name.endsWith("/") }
            .forEach { e ->
                val safe = safeContainerMember(e.name)
                if (safe != null) members += safe to e.uncompressedSize else rejected += e.name
            }
        ContainerShape(members, rejected)
    }.getOrDefault(ContainerShape(emptyList(), emptyList()))

    override fun importFile(
        path: String, progress: (ImportProgress) -> Unit, secret: String?,
    ): PackImportResult = importOne(path, progress, secret, "")

    /** Single shared import path. [containerSha] is the outer container for nested members, else "". */
    private fun importOne(
        path: String, progress: (ImportProgress) -> Unit, secret: String?, containerSha: String,
    ): PackImportResult {
        val file = File(path)
        if (!file.isFile) return PackImportResult("", false, "File not found: ${file.name}")
        return when (kindOf(file.name)) {
            // A zip with a MedOS manifest is already a finished pack. A container holds whole packs
            // as flat members and is imported member-by-member. A raw PC-data zip and a bare .db go
            // through the on-device converter: compacts them, keeps FTS3/FTS4/FTS5, strips the one
            // unsupported spellfix1 index, hashes the result and installs it.
            PackFileKind.Zip -> when {
                readManifest(path) != null -> importZip(file, progress, containerSha)
                isContainerZip(path) -> importContainerZip(file, progress, secret, containerSha)
                // The universal PC-data archive is ZipCrypto encrypted. Ask for its password before
                // touching the payload; the central directory alone tells us it needs one.
                runCatching { ZipCrypto.hasEncryptedEntry(path) }.getOrDefault(false) && secret.isNullOrBlank() ->
                    PackImportResult(
                        "", false,
                        "${file.name} is password-protected. Enter its password, or the three archive keys, to import it.",
                        failure = PackImportFailure.Encrypted,
                    )
                else -> convertOnDevice(file, progress, secret)
            }
            PackFileKind.Database -> convertOnDevice(file, progress, secret)
            null -> PackImportResult(
                "", false,
                "${file.name} is not a pack: import a .zip pack or a SQLite .db file",
            )
        }
    }

    /**
     * Import a category container: each flat `.zip` member goes through the identical single-member
     * path ([importOne]) as if the user had dropped that member zip directly — readManifest →
     * importZip → v3/compat/converter. Nothing is reimplemented, and one bad member cannot abort
     * its siblings. Each installed member records the outer SHA so the container leaves "waiting".
     */
    private fun importContainerZip(
        container: File, progress: (ImportProgress) -> Unit, secret: String?,
        outerContainerSha: String,
    ): PackImportResult {
        val outerSha = outerContainerSha.ifBlank { runCatching { zipSha256(container) }.getOrDefault("") }
        val shape = containerShape(container.absolutePath)
        val members = shape.members
        if (members.isEmpty()) return PackImportResult("", false, "${container.name} has no importable member packs")

        val totalBytes = members.sumOf { it.second }
        val memberCount = members.size
        val scratch = File(File(store.root).apply { mkdirs() }, ".container-${System.nanoTime()}")
        var doneBytes = 0L
        var doneMembers = 0
        var installed = 0
        var skipped = 0
        var failed = shape.rejected.size
        shape.rejected.forEach { appendLog("${container.name}: rejected unsafe/non-zip top-level entry $it") }
        try {
            scratch.mkdirs()
            java.util.zip.ZipFile(container).use { zip ->
                members.forEachIndexed { index, (name, size) ->
                    val entry = zip.getEntry(name)
                    if (entry == null) {
                        failed++
                        appendLog("${container.name}: member $name is missing from the container")
                        progress(ImportProgress("${container.name}: $name", "failed", index + 1, memberCount, doneBytes, totalBytes))
                        return@forEachIndexed
                    }
                    val memberFile = File(scratch, safeContainerMember(name) ?: name)
                    progress(ImportProgress("${container.name}: $name", "extracting", index, memberCount, doneBytes, totalBytes))
                    val extracted = runCatching {
                        zip.getInputStream(entry).use { input ->
                            FileOutputStream(memberFile).use { output -> input.copyTo(output) }
                        }
                        memberFile.isFile
                    }.getOrDefault(false)
                    if (!extracted) {
                        failed++
                        appendLog("${container.name}: could not extract member $name")
                        progress(ImportProgress("${container.name}: $name", "failed", index + 1, memberCount, doneBytes, totalBytes))
                        return@forEachIndexed
                    }
                    // Wrap the member's own progress so the foreground notification names the member
                    // and the byte counts are offset by the members already handled in this batch.
                    val wrapped: (ImportProgress) -> Unit = { p ->
                        progress(ImportProgress(
                            "${container.name}: $name", p.stage, index, memberCount,
                            doneBytes + p.doneBytes, totalBytes,
                        ))
                    }
                    val result = try {
                        importOne(memberFile.absolutePath, wrapped, secret, outerSha)
                    } catch (t: Throwable) {
                        PackImportResult("", false, "Failed to import $name: ${t.message ?: t::class.simpleName}")
                    }
                    doneBytes += size
                    doneMembers = index + 1
                    when {
                        result.ok && result.message.contains("skipped", ignoreCase = true) -> {
                            skipped++
                            appendLog("${container.name}: $name — ${result.message}")
                        }
                        result.ok -> {
                            installed++
                            appendLog("${container.name}: $name — ${result.message}")
                        }
                        else -> {
                            failed++
                            appendLog("${container.name}: $name FAILED — ${result.message}")
                        }
                    }
                    progress(ImportProgress("${container.name}: $name", "done", doneMembers, memberCount, doneBytes, totalBytes))
                }
            }
            val rejectedNote = if (shape.rejected.isEmpty()) "" else " (${shape.rejected.size} rejected)"
            val summary = "$installed installed, $skipped skipped, $failed failed$rejectedNote"
            return PackImportResult("", failed == 0, "$summary (${container.name})", doneBytes, doneMembers)
        } finally {
            if (scratch.exists()) scratch.deleteRecursively()
        }
    }

    // ───────────── pathway 2: already-extracted folders ─────────────

    /**
     * The user may unzip a module by hand instead of using the importer. Such a folder already has
     * a manifest, so there is nothing to convert: verify its files against the manifest and adopt
     * it as an installed pack. Scanning is automatic — only folders with a readable manifest are
     * considered, and anything inside the installed store or user data is never touched.
     */
    override fun importUncompressedFolders(
        folder: String,
        progress: (ImportProgress) -> Unit,
    ): List<PackImportResult> {
        val results = mutableListOf<PackImportResult>()
        val dirs = findPackFolders(folder)
        if (dirs.isEmpty()) return results
        // Build the source map once per scan, not per folder. It links an extracted folder back to
        // the real zip (or container member) it came from by matching the manifest and payload
        // signature, so adoption can record the source SHA instead of a folder-only fingerprint.
        val sources = sourceRefs(folder)
        for (dir in dirs) {
            importUncompressedFolder(dir, progress, sources)?.let { results += it }
        }
        return results
    }

    /** A real source zip (or a container member) matched to an extracted folder. */
    private data class SourceRef(val zipSha: String, val containerSha: String, val payload: Map<String, Pair<Long, Long>>)

    /** Manifest identity shared by a zip and the folder extracted from it. */
    private fun manifestKey(text: String, id: String, version: String): String =
        listOf(id, version, shaHex(text.toByteArray(Charsets.UTF_8))).joinToString("|")

    /** v3 archives keep a top-level `files/` prefix that adoption strips. */
    private fun sourcePath(name: String) = name.removePrefix("files/")

    /** Payload signature from a zip's central directory: relative path → (size, CRC32). No decompression. */
    private fun zipPayload(path: String): Map<String, Pair<Long, Long>> = runCatching {
        ZipCrypto.entries(path) { true }
            .filter { !it.name.endsWith("/") && it.name != PackJson.MANIFEST }
            .associate { sourcePath(it.name) to (it.uncompressedSize to it.crc) }
    }.getOrDefault(emptyMap())

    /**
     * Map every installed-ready zip under [folder] (including flat members of category containers)
     * to its real SHA and, for a container member, the outer container SHA. Matching is by manifest
     * identity AND payload signature, so a same-id/same-version zip with different bytes is never
     * mistaken for the adopted copy (B2 stays pending for re-import).
     */
    private fun sourceRefs(folder: String): Map<String, List<SourceRef>> {
        val out = HashMap<String, MutableList<SourceRef>>()
        val scratch = File(File(store.root).apply { mkdirs() }, ".source-refs-${System.nanoTime()}")
        try {
            scratch.mkdirs()
            for (file in findPacks(folder)) {
                if (file.kind != PackFileKind.Zip) continue
                val text = readManifestText(file.path)
                when (manifestState(file.path, text)) {
                    ManifestState.PACK -> {
                        val m = parsePackManifest(text!!) ?: continue
                        val ref = SourceRef(zipSha256(File(file.path)), "", zipPayload(file.path))
                        out.getOrPut(manifestKey(text, m.id, m.version)) { ArrayList() } += ref
                    }
                    ManifestState.NONE -> {
                        if (!isContainerZip(file.path)) continue
                        val containerSha = zipSha256(File(file.path))
                        val members = containerShape(file.path).members.take(100)
                        runCatching {
                            java.util.zip.ZipFile(file.path).use { zip ->
                                members.forEachIndexed { index, (name, _) ->
                                    val entry = zip.getEntry(name) ?: return@forEachIndexed
                                    val safe = safeContainerMember(name) ?: return@forEachIndexed
                                    val member = File(scratch, "$index-$safe")
                                    runCatching {
                                        zip.getInputStream(entry).use { input ->
                                            member.outputStream().use { output -> input.copyTo(output) }
                                        }
                                        val memberText = readManifestText(member.absolutePath)
                                        if (memberText != null && manifestState(member.absolutePath, memberText) == ManifestState.PACK) {
                                            val mm = parsePackManifest(memberText) ?: return@runCatching
                                            val ref = SourceRef(zipSha256(member), containerSha, zipPayload(member.absolutePath))
                                            out.getOrPut(manifestKey(memberText, mm.id, mm.version)) { ArrayList() } += ref
                                        }
                                    }
                                }
                            }
                        }
                    }
                    ManifestState.REJECTED_SCRATCH -> Unit
                }
            }
        } finally {
            scratch.deleteRecursively()
        }
        return out
    }

    /** Files hashed while adopting a folder; CRC32 lets us compare a folder to a zip without unpacking it. */
    private data class FileHash(val size: Long, val sha: String, val crc: Long)

    /** Pack-shaped directories under [folder], shallow first; the installed store is excluded. */
    private fun findPackFolders(folder: String): List<File> {
        val root = File(folder)
        if (!root.isDirectory) return emptyList()
        val storeRoot = runCatching { File(store.root).canonicalFile }.getOrNull()
        val skipAtTop = setOf("packs", "userdata", "inbox")
        val out = ArrayList<File>()
        fun walk(dir: File, depth: Int) {
            if (depth > 3 || out.size >= 100) return
            val children = runCatching { dir.listFiles() }.getOrNull() ?: return
            for (f in children.sortedBy { it.name }) {
                if (out.size >= 100) return
                if (!f.isDirectory || f.name.startsWith(".")) continue
                if (depth == 0 && f.name.lowercase() in skipAtTop) continue
                val canonical = runCatching { f.canonicalFile }.getOrNull() ?: continue
                if (storeRoot != null && (canonical.path == storeRoot.path || canonical.path.startsWith(storeRoot.path + File.separator))) continue
                if (File(f, PackJson.MANIFEST).isFile) out += f else walk(f, depth + 1)
            }
        }
        walk(root, 0)
        return out
    }

    private fun importUncompressedFolder(
        dir: File, progress: (ImportProgress) -> Unit, sources: Map<String, List<SourceRef>> = emptyMap(),
    ): PackImportResult? {
        val manifestFile = File(dir, PackJson.MANIFEST)
        if (!manifestFile.isFile) return null
        val text = runCatching { manifestFile.readText() }.getOrNull() ?: return null
        val manifest = parsePackManifest(text) ?: return null
        val id = manifest.id
        if (id.isBlank() || !JvmPackStore.validId(id)) {
            return PackImportResult(id, false, "Invalid pack id in ${dir.name}: $id")
        }
        val title = manifest.title.ifBlank { id }
        val version = manifest.version
        // A manually extracted v3 zip keeps the archive's top-level files/ folder; the store keeps
        // files at their stripped paths (data/...). Flatten that one level while adopting it.
        val filesDir = File(dir, "files")
        val contentRoot = if (filesDir.isDirectory) filesDir else dir
        val expected = manifest.entries.associateBy { it.path }
        if (expected.isEmpty()) return PackImportResult(id, false, "${dir.name} declares no files")

        progress(ImportProgress(dir.name, "verifying extracted pack", 0, expected.size, 0, 0))
        val actual = HashMap<String, FileHash>()
        contentRoot.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = contentRoot.toPath().relativize(f.toPath()).toString().replace(File.separatorChar, '/')
            if (rel == PackJson.MANIFEST || rel.startsWith(".")) return@forEach
            actual[rel] = hashFile(f)
        }
        val bad = expected.values.firstOrNull { info ->
            if (info.isLazy) false else {
                val got = actual[info.path]
                got == null || got.size != info.bytes || !got.sha.equals(info.sha256, true)
            }
        }
        if (bad != null) {
            return PackImportResult(id, false, "${dir.name} does not match its manifest (${bad.path})")
        }

        // The manifest bytes identify this extracted copy. Reusing the install-meta hash field means
        // a later automatic scan skips it instead of recopying gigabytes every 45 seconds.
        val fingerprint = shaHex(text.toByteArray(Charsets.UTF_8)) + ":" + expected.size
        // Link the adopted folder back to the real source zip (or container member) by matching the
        // manifest AND the payload signature (size + CRC32 per file). This is computed BEFORE the skip
        // check because adoption records the real source SHA: a repeat folder scan must recognise that
        // SHA too, or it would re-copy the pack every 45 seconds (moveIntoPlace replaces the live
        // folder and invalidates the store). A same-id/same-version zip with DIFFERENT bytes cannot
        // match the signature, so B2 re-import is preserved.
        val signature = actual.mapValues { it.value.size to it.value.crc }
        val ref = sources[manifestKey(text, id, version)]?.firstOrNull { it.payload == signature }
        skipIfSame(id, version, fingerprint, dir.name)?.let { return it }
        if (ref != null) skipIfSame(id, version, ref.zipSha, dir.name)?.let { return it }
        val catalog = FirstPartyCatalog.classify(
            dir, ref?.zipSha ?: fingerprint, id, store.root,
        )
        // No catalog on the device proves nothing about where the pack came from. Leave the field
        // blank so the repository's id fallback decides, rather than stamping a lasting "imported".
        val origin = if (catalog != null) "first_party" else ""
        val folder = resolveFolderName(
            id, FirstPartyCatalog.folderTitle(catalog, title, id), title,
        )

        val root = File(store.root).apply { mkdirs() }
        val needed = manifest.installBytes + (manifest.installBytes / 10)
        if (root.usableSpace in 1 until needed) {
            return PackImportResult(id, false, "Not enough space: ${gb(needed)} needed, ${gb(root.usableSpace)} free")
        }
        val tmp = File(root, ".import-$id-${System.nanoTime()}")
        var copied = 0
        var bytes = 0L
        try {
            val totalBytes = if (manifest.installBytes > 0) manifest.installBytes else expected.values.sumOf { it.bytes }
            progress(ImportProgress(dir.name, "adopting extracted pack", 0, expected.size, 0, totalBytes))
            for ((rel, info) in expected) {
                val src = File(contentRoot, rel)
                if (!src.isFile) continue // lazy media is fetched on first access
                val out = File(tmp, rel)
                out.parentFile?.mkdirs()
                src.copyTo(out, overwrite = true)
                copied++
                bytes += info.bytes
                if (copied % 32 == 0 || copied == expected.size) {
                    progress(ImportProgress(dir.name, "adopting extracted pack", copied, expected.size, bytes, totalBytes))
                }
            }
            // Keep the original manifest for forward compatibility, exactly like a zip import.
            File(tmp, PackJson.MANIFEST).writeText(text)
            val prev = store.find(id)
            // [ref] was resolved above from the manifest key + payload signature. Recording its real
            // source SHA (and container SHA) is what makes the original category-part zip and its
            // container leave "waiting"; the fingerprint is only the fallback for a folder with no
            // matching source zip.
            writeInstallMeta(
                tmp, InstallMeta(
                    zipSha256 = ref?.zipSha ?: fingerprint,
                    version = version, id = id, sourceName = dir.name,
                    installedAt = java.time.Instant.now().toString(),
                    containerSha = ref?.containerSha.orEmpty(),
                    origin = origin, folderName = folder,
                ),
            )
            val moved = moveIntoPlace(tmp, id, folder)
            if (moved != null) return moved
            val verb = if (prev != null) "Updated" else "Installed"
            return PackImportResult(id, true, "$verb $title (uncompressed folder)", bytes, copied)
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
        }
    }

    private fun hashFile(file: File): FileHash {
        val digest = MessageDigest.getInstance("SHA-256")
        val crc = java.util.zip.CRC32()
        var size = 0L
        java.io.FileInputStream(file).use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
                crc.update(buf, 0, n)
                size += n
            }
        }
        return FileHash(
            size,
            digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) },
            crc.value,
        )
    }

    private fun shaHex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }

    /** Route raw user data through the converter so no desktop step is ever required. */
    private fun convertOnDevice(file: File, progress: (ImportProgress) -> Unit, secret: String?): PackImportResult {
        val outcome = DeviceConverter(store).convert(file.absolutePath, { p ->
            progress(ImportProgress(p.file, p.stage, p.index, p.count, p.bytes, p.totalBytes))
        }, { false }, secret = secret)
        val id = if (kindOf(file.name) == PackFileKind.Database) databaseId(file.name) else ""
        return PackImportResult(id, outcome.ok, outcome.message, outcome.bytes, outcome.files, outcome.failure)
    }

    override fun appendLog(line: String) {
        // Live first: the Logs sheet shows each bad entry while the import is still running.
        liveLog?.invoke(line)
        runCatching {
            val packs = File(store.root)
            val folder = packs.parentFile ?: packs
            folder.mkdirs()
            val log = File(folder, "import.log")
            // A 10 GB import with thousands of bad entries must not grow without bound.
            if (log.length() > MAX_LOG_BYTES) log.writeBytes(log.readBytes().takeLast(MAX_LOG_BYTES.toInt() / 2).toByteArray())
            log.appendText(line + "\n")
        }
    }

    private fun kindOf(name: String): PackFileKind? {
        val n = name.lowercase()
        return when {
            n.endsWith(".zip") -> PackFileKind.Zip
            n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3") -> PackFileKind.Database
            else -> null
        }
    }

    fun importZip(
        zipFile: File, progress: (ImportProgress) -> Unit = {}, containerSha: String = "",
    ): PackImportResult {
        java.util.zip.ZipFile(zipFile).use { zip ->
            val manifestEntry = zip.getEntry(PackJson.MANIFEST)
                ?: return PackImportResult("", false, "${zipFile.name} has no ${PackJson.MANIFEST}; not a MedOS pack")
            val manifestText = runCatching { zip.getInputStream(manifestEntry).readBytes().decodeToString() }
                .getOrNull() ?: return PackImportResult("", false, "The manifest in ${zipFile.name} could not be read")
            // v3 detection
            if (manifestText.contains("\"schema\"") && manifestText.contains("medos.resource.v3")) {
                return importV3Zip(zip, zipFile, manifestText, progress, containerSha)
            }
            var manifest = runCatching {
                PackJson.format.decodeFromString<PackManifest>(manifestText)
            }.getOrNull() ?: return PackImportResult("", false, "The manifest in ${zipFile.name} could not be read")
            // The id scheme is defined as lowercase ASCII; normalise mixed-case ids (e.g. from FCPS zip).
            manifest = manifest.copy(id = manifest.id.toLowerCase())
            if (manifest.schemaVersion == 3) {
                return importV3Zip(zip, zipFile, manifestText, progress, containerSha)
            }
            if (manifest.schemaVersion != PackJson.SCHEMA_VERSION) {
                return importCompatZip(zip, zipFile, manifestText, progress, containerSha)
            }
            if (!JvmPackStore.validId(manifest.id)) {
                return PackImportResult(manifest.id, false, "The pack id ${manifest.id} is not valid")
            }
            progress(ImportProgress(zipFile.name, "checking", 0, manifest.entries.size, 0, manifest.installBytes))
            val incomingSha = runCatching { zipSha256(zipFile) }.getOrDefault("")
            skipIfSame(manifest.id, manifest.version, incomingSha, zipFile.name)?.let { return it }
            val catalog = FirstPartyCatalog.classify(zipFile, incomingSha, manifest.id, store.root)
            // No catalog on the device proves nothing about where the pack came from. Leave the field
            // blank so the repository's id fallback decides, rather than stamping a lasting "imported".
            val origin = if (catalog != null) "first_party" else ""
            val folder = resolveFolderName(
                manifest.id, FirstPartyCatalog.folderTitle(catalog, manifest.title, manifest.id), manifest.title,
            )
            manifest = withDbIdentity(manifest.copy(origin = origin, folderName = folder))

            val expected = manifest.entries.associateBy { it.path }
            if (expected.size != manifest.entries.size) {
                return PackImportResult(manifest.id, false, "The manifest lists the same file twice")
            }

            val root = File(store.root).apply { mkdirs() }
            val needed = manifest.installBytes + (manifest.installBytes / 10)
            if (root.usableSpace in 1 until needed) {
                return PackImportResult(
                    manifest.id, false,
                    "Not enough space: ${gb(needed)} needed, ${gb(root.usableSpace)} free",
                )
            }

            val totalFiles = expected.size
            val totalBytes = if (manifest.installBytes > 0) manifest.installBytes else expected.values.sumOf { it.bytes }
            progress(ImportProgress(zipFile.name, "unpacking", 0, totalFiles, 0, totalBytes))

            val tmp = File(root, ".import-${manifest.id}-${System.nanoTime()}")
            var files = 0
            var bytes = 0L
            try {
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (e.isDirectory || e.name == PackJson.MANIFEST) continue
                    val safe = safeRelative(e.name)
                        ?: return PackImportResult(manifest.id, false, "Unsafe path in the pack: ${e.name}")
                    val want = expected[safe]
                        ?: return PackImportResult(manifest.id, false, "The pack contains ${safe}, which its manifest does not list")
                    val out = File(tmp, safe)
                    out.parentFile?.mkdirs()
                    val digest = MessageDigest.getInstance("SHA-256")
                    var size = 0L
                    zip.getInputStream(e).use { input ->
                        FileOutputStream(out).use { output ->
                            val buf = ByteArray(1 shl 20)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                digest.update(buf, 0, n)
                                output.write(buf, 0, n)
                                size += n
                            }
                        }
                    }
                    if (size != want.bytes) {
                        return PackImportResult(manifest.id, false, "${safe} is $size bytes, the manifest says ${want.bytes}")
                    }
                    val got = digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
                    if (!got.equals(want.sha256, ignoreCase = true)) {
                        return PackImportResult(manifest.id, false, "$safe does not match its SHA-256 in the manifest")
                    }
                    files++
                    bytes += size
                    // Every 32 files is often enough to look live without flooding the UI thread.
                    if (files % 32 == 0 || files == totalFiles) {
                        progress(ImportProgress(zipFile.name, "verifying", files, totalFiles, bytes, totalBytes))
                    }
                }
                val missing = expected.keys.filter { !File(tmp, it).isFile }
                if (missing.isNotEmpty()) {
                    return PackImportResult(manifest.id, false, "The pack is missing ${missing.size} file(s), e.g. ${missing.first()}")
                }
                File(tmp, PackJson.MANIFEST).writeText(
                    PackJson.format.encodeToString(PackManifest.serializer(), manifest),
                )

                val prev = store.find(manifest.id)
                writeInstallMeta(
                    tmp, InstallMeta(
                        zipSha256 = incomingSha, version = manifest.version, id = manifest.id,
                        sourceName = zipFile.name, installedAt = java.time.Instant.now().toString(),
                        containerSha = containerSha, origin = origin, folderName = folder,
                    ),
                )
                val moved = moveIntoPlace(tmp, manifest.id, folder)
                if (moved != null) return moved
                val verb = if (prev != null) "Updated" else "Installed"
                val detail = if (prev != null && prev.manifest.version.isNotBlank() && prev.manifest.version != manifest.version) " (${prev.manifest.version} → ${manifest.version})" else ""
                return PackImportResult(manifest.id, true, "$verb ${manifest.title.ifBlank { manifest.id }}$detail", bytes, files)
            } finally {
                if (tmp.exists()) tmp.deleteRecursively()
            }
        }
    }

    @kotlinx.serialization.Serializable
    private data class InstallMeta(
        val zipSha256: String = "", val version: String = "", val id: String = "",
        val sourceName: String = "", val installedAt: String = "",
        /** Outer container SHA for a member imported from a category container; "" for a standalone zip. */
        val containerSha: String = "",
        /** SHA-256 of the raw source artifact, for a manifest-less ZIP or loose database import. */
        @kotlinx.serialization.SerialName("raw_source_sha256") val rawSourceSha256: String = "",
        @kotlinx.serialization.SerialName("raw_source_name") val rawSourceName: String = "",
        /** Published or imported origin; kept in metadata so an old manifest still decodes right. */
        val origin: String = "",
        /** Readable install folder; ids and routes never depend on this value. */
        val folderName: String = "",
    )

    private fun zipSha256(file: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) { val n = input.read(buf); if (n <= 0) break; d.update(buf, 0, n) }
        }
        return d.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
    }

    private fun readInstallMeta(id: String): InstallMeta? {
        val dir = store.directoryFor(id) ?: return null
        val f = File(dir, ".install.json")
        if (!f.isFile) return null
        return runCatching { PackJson.format.decodeFromString(InstallMeta.serializer(), f.readText()) }.getOrNull()
    }

    private fun writeInstallMeta(dir: File, meta: InstallMeta) {
        runCatching { File(dir, ".install.json").writeText(PackJson.format.encodeToString(InstallMeta.serializer(), meta)) }
    }

    /**
     * Pick a stable, readable folder. Reinstalls keep the folder already recorded for this id; a
     * collision gets a numeric suffix so no pack can overwrite another one's files.
     */
    private fun resolveFolderName(id: String, preferred: String, fallbackTitle: String): String {
        val existing = store.find(id)
        if (existing != null) {
            val current = File(existing.directory).name.takeIf { it.isNotBlank() && !it.startsWith(".") }
                ?: existing.manifest.folderName
            if (current.isNotBlank()) return safeFolderName(current, id)
        }
        val cleaned = safeFolderName(preferred.ifBlank { fallbackTitle }.ifBlank { id }, id)
        val used = HashSet<String>()
        File(store.root).listFiles()?.forEach { if (it.isDirectory) used += it.name }
        if (store.find(cleaned) != null) used += cleaned
        var candidate = cleaned
        var suffix = 2
        while (used.any { it.equals(candidate, true) }) {
            candidate = "$cleaned-$suffix"
            suffix++
        }
        return candidate
    }

    /** Fill per-DB source identity from the pack's own entries and metadata; never from a ZIP name. */
    private fun withDbIdentity(manifest: PackManifest): PackManifest {
        val paths = manifest.databasePaths
        val meta = LinkedHashMap(manifest.dbMeta)
        paths.forEach { rel ->
            val old = meta[rel] ?: PackContentMeta()
            val sourceSha = old.sourceSha.ifBlank {
                manifest.entries.firstOrNull { it.path == rel }?.sha256.orEmpty()
            }
            val own = listOf(old.family, old.subject).filter { it.isNotBlank() }.joinToString(" ")
            val sourceTitle = old.sourceTitle.ifBlank { own }
                .ifBlank { if (paths.size == 1) manifest.title else "" }
                .ifBlank { displaySourceTitle(rel) }
            meta[rel] = old.copy(sourceSha = sourceSha, sourceTitle = sourceTitle)
        }
        return manifest.copy(dbMeta = meta)
    }

    private fun findInstalledByZipSha(zipSha: String): InstalledPack? {
        if (zipSha.isBlank()) return null
        for (p in store.installed()) {
            val meta = readInstallMeta(p.id)
            if (meta?.zipSha256 == zipSha) return p
        }
        return null
    }

    private fun skipIfSame(id: String, version: String, incomingZipSha: String, zipName: String): PackImportResult? {
        if (incomingZipSha.isNotBlank()) {
            val sameContent = findInstalledByZipSha(incomingZipSha)
            if (sameContent != null) {
                return PackImportResult(sameContent.id, true, "Already installed ${sameContent.title} (same zip content, skipped)", 0, 0)
            }
        }
        val existing = store.find(id) ?: return null
        val meta = readInstallMeta(id)
        if (incomingZipSha.isNotBlank() && meta?.zipSha256 == incomingZipSha) {
            return PackImportResult(id, true, "Already installed ${existing.title} (same content, skipped)", 0, 0)
        }
        if (version.isNotBlank() && existing.manifest.version == version && meta?.version == version && incomingZipSha.isNotBlank() && meta.zipSha256 == incomingZipSha) {
            return PackImportResult(id, true, "Already installed ${existing.title} $version (skipped)", 0, 0)
        }
        return null
    }

    private fun importCompatZip(
        zip: java.util.zip.ZipFile, zipFile: File, manifestText: String,
        progress: (ImportProgress) -> Unit, containerSha: String = "",
    ): PackImportResult {
        // External/third-party pack format: normalize to MedOS v3 installed resource.
        val json = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(manifestText).jsonObject }.getOrNull()
            ?: return PackImportResult("", false, "Unsupported pack manifest in ${zipFile.name}")
        fun jstr(key: String): String = json[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val incomingSha = runCatching { zipSha256(zipFile) }.getOrDefault("")
        val hints = inferFromFilename(zipFile.nameWithoutExtension)
        // The zip name is often generic ("qbank.zip"); the real family/subject live on the paths of
        // the databases inside it. Read those tokens once, up front, so identity and labels use them.
        val dbPaths = zip.entries().asSequence().map { it.name }.filter { n ->
            !n.endsWith("/") && run {
                val l = n.lowercase()
                l.endsWith(".db") || l.endsWith(".sqlite") || l.endsWith(".sqlite3")
            }
        }.toList()
        val pathMeta = dbPaths.mapNotNull { ModuleFamily.subjectTokens(it) }
        val primaryFamily = pathMeta.firstOrNull()?.first?.ifBlank { hints.family } ?: hints.family
        val primarySubject = pathMeta.firstOrNull()?.second?.ifBlank { hints.subject } ?: hints.subject
        val genericIds = setOf(
            "qbank", "qbanks", "pack", "data", "import", "db", "deck", "flashcard", "cards",
            "articles", "docs", "content", "medos", "external", "ext", "resource", "resources",
            "bank", "questions", "library", "sqlite", "export",
        )
        val type = jstr("type").ifBlank { jstr("packType") }.ifBlank { jstr("adapter") }.lowercase()
        val manifestId = jstr("id").ifBlank { jstr("name") }
        // A subject zip ("amboss step 1 physiology") often carries a generic manifest id such as
        // "qbank". Reusing it verbatim would make every subject overwrite the same installed pack,
        // so derive identity from the filename whenever the declared id is generic or missing.
        val derivedHint = if (primaryFamily.isNotBlank() && primarySubject.isNotBlank())
            slugId("$primaryFamily-$primarySubject") else ""
        val idRaw = if (manifestId.isBlank() || manifestId.lowercase() in genericIds) {
            if (hints.idHint.isBlank() || hints.idHint.lowercase() in genericIds) derivedHint else hints.idHint
        } else manifestId
        var id = slugId(idRaw)
        if (id.isBlank() || id in genericIds) id = slugId("$idRaw-${incomingSha.take(8)}")
        if (!JvmPackStore.validId(id)) return PackImportResult(id, false, "The pack id $id is not valid")
        val genericTitles = setOf(
            "qbank", "q banks", "bank", "generic bank", "questions", "data", "pack", "import",
            "untitled", "database", "sqlite", "export", "content",
        )
        val manifestTitle = jstr("title").ifBlank { jstr("name") }
        // A subject zip often names every manifest "Generic Bank". When the manifest title is that
        // vague but the filename says exactly what it is, prefer the specific filename title.
        val pathTitle = listOf(primaryFamily, primarySubject).filter { it.isNotBlank() }.joinToString(" ")
        val resolvedTitle = if (manifestTitle.isBlank() ||
            (manifestTitle.lowercase() in genericTitles && hints.title.isNotBlank())
        ) hints.title else manifestTitle
        val titled = resolvedTitle.ifBlank { pathTitle.ifBlank { id } }
        val title = if (titled.lowercase() in genericTitles && pathTitle.isNotBlank()) pathTitle else titled
        val version = jstr("version").ifBlank { databaseVersion(zipFile) }
        val vendor = jstr("vendor").ifBlank { jstr("publisher") }.ifBlank { jstr("source") }
            .ifBlank { hints.vendor }.ifBlank { primaryFamily }
        val desc = jstr("description").ifBlank { jstr("summary") }.ifBlank { hints.description }
        progress(ImportProgress(zipFile.name, "checking", 0, 0, 0, 0))
        skipIfSame(id, version, incomingSha, zipFile.name)?.let { return it }
        val catalog = FirstPartyCatalog.classify(zipFile, incomingSha, id, store.root)
        // No catalog on the device proves nothing about where the pack came from. Leave the field
        // blank so the repository's id fallback decides, rather than stamping a lasting "imported".
        val origin = if (catalog != null) "first_party" else ""
        val folder = resolveFolderName(
            id, FirstPartyCatalog.folderTitle(catalog, title, id), title,
        )

        val root = File(store.root).apply { mkdirs() }
        val tmp = File(root, ".import-$id-${System.nanoTime()}")
        var files = 0
        var bytes = 0L
        val v3Files = mutableListOf<ResourceFileV3>()
        val v3Dbs = mutableListOf<ResourceDbV3>()
        try {
            val entries = zip.entries().asSequence().filter { !it.isDirectory && it.name != PackJson.MANIFEST }.toList()
            val totalFiles = entries.size
            progress(ImportProgress(zipFile.name, "importing external pack", 0, totalFiles, 0, 0))
            for (e in entries) {
                val safe = safeRelative(e.name) ?: return PackImportResult(id, false, "Unsafe path in the pack: ${e.name}")
                val out = File(tmp, safe)
                out.parentFile?.mkdirs()
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                zip.getInputStream(e).use { input ->
                    FileOutputStream(out).use { output ->
                        val buf = ByteArray(1 shl 20)
                        while (true) { val n = input.read(buf); if (n <= 0) break; digest.update(buf,0,n); output.write(buf,0,n); size += n }
                    }
                }
                val sha = digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
                val role = when {
                    safe.lowercase().endsWith(".db") || safe.lowercase().endsWith(".sqlite") || safe.lowercase().endsWith(".sqlite3") -> "db"
                    safe.lowercase().matches(Regex(".*\\.(jpg|jpeg|png|webp|gif|avif|bmp)$")) -> "media"
                    else -> "file"
                }
                v3Files += ResourceFileV3(path = "files/$safe", bytes = size, sha256 = sha, method = "deflate", role = role)
                if (role == "db") {
                    val tables = runCatching { inspectDbTables(out) }.getOrDefault(emptyMap())
                    // A subject zip may hold several databases of different shapes (questions,
                    // flashcards, drugs…). Each is classified on its own tables; the declared type
                    // is only a hint, so "all types" in one archive are all reported.
                    val schemaKind = detectSchemaKind(tables, safe, type)
                    val meta = ModuleFamily.subjectTokens(safe)
                    v3Dbs += ResourceDbV3(
                        path = "files/$safe", role = schemaKind.first, schemaKind = schemaKind.second,
                        tables = tables, family = meta?.first.orEmpty(), subject = meta?.second.orEmpty(),
                    )
                }
                files++; bytes += size
                if (files % 32 == 0 || files == totalFiles) progress(ImportProgress(zipFile.name, "verifying", files, totalFiles, bytes, 0))
            }
            if (v3Files.isEmpty()) return PackImportResult(id, false, "No files found in ${zipFile.name}")
            // Include the declared type AND every detected database role, so a subject zip with a
            // mixed set of tables advertises all of its capabilities rather than just one label.
            val dbRoles = v3Dbs.map { it.role }.distinct().filter { it.isNotBlank() }
            val cap = (listOf(type).filter { it.isNotBlank() } + dbRoles).distinct().ifEmpty { listOf("unknown") }
            val manifest = ResourceManifestV3(
                schema = ResourceV3Json.SCHEMA, schemaVersion = ResourceV3Json.SCHEMA_VERSION,
                id = id, type = type.ifBlank { cap.firstOrNull().orEmpty().ifBlank { "unknown" } },
                title = title, vendor = vendor, family = primaryFamily, subject = primarySubject,
                version = version, description = desc,
                license = jstr("license"), icon = "", capabilities = cap,
                files = v3Files, dbs = v3Dbs,
                source = ResourceSourceV3(archive = zipFile.name, builtAt = java.time.LocalDate.now().toString(), builder = "medos-compat-import"),
                installBytes = bytes, health = ResourceHealthV3(warnings = listOf(ResourceWarningV3(kind="compat-import", reason="Imported from external pack format; normalized to MedOS v3"))),
                origin = origin, folderName = folder,
            )
            val manifestTextOut = ResourceV3Json.format.encodeToString(ResourceManifestV3.serializer(), manifest)
            File(tmp, PackJson.MANIFEST).writeText(manifestTextOut)
            val prev = store.find(id)
            writeInstallMeta(
                tmp, InstallMeta(
                    zipSha256 = incomingSha, version = version, id = id,
                    sourceName = zipFile.name, installedAt = java.time.Instant.now().toString(),
                    containerSha = containerSha, origin = origin, folderName = folder,
                ),
            )
            val moved = moveIntoPlace(tmp, id, folder)
            if (moved != null) return moved
            val verb = if (prev != null) "Updated" else "Installed"
            return PackImportResult(id, true, "$verb $title (external format normalized)", bytes, files)
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
        }
    }

    private fun slugId(raw: String): String {
        val slug = raw.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').replace(Regex("-+"), "-").take(56).trim('-')
        return if (slug.isNotBlank() && JvmPackStore.validId(slug)) slug else "ext-" + slug.take(40).ifEmpty { "pack" }
    }

    /** Metadata guessed from a filename such as "amboss step 1 physiology" — a hint, never content. */
    private data class FilenameHints(
        val idHint: String, val title: String, val vendor: String, val description: String,
        /** Path-derived family/subject when the fixed keyword lists have no match. */
        val family: String = "", val subject: String = "",
    )

    /**
     * Read vendor, exam and subject out of an external zip's name. This is only ever used to fill
     * blanks left by the manifest: the manifest stays the source of truth. It gives subject-based
     * packs ("amboss step 1 physiology", "uworld step 2 ck pharmacology") distinct ids and readable
     * titles instead of a wall of identical "qbank" modules.
     */
    private fun inferFromFilename(name: String): FilenameHints {
        val words = name.replace('_', ' ').replace('-', ' ').replace('.', ' ')
            .split(Regex("\\s+")).filter { it.isNotBlank() }
        fun has(vararg options: String) = options.any { o -> words.any { it.equals(o, true) } }
        fun hasAll(vararg options: String) = options.all { o -> words.any { it.equals(o, true) } }
        fun titleCase(s: String) = s.replaceFirstChar { it.uppercase() }

        val vendor = when {
            has("amboss") -> "AMBOSS"
            has("uworld") || (has("u") && has("world")) -> "UWorld"
            has("uptodate", "utd") -> "UpToDate"
            has("visualdx") -> "VisualDX"
            has("kaplan") -> "Kaplan"
            has("nbme") -> "NBME"
            has("pathoma") -> "Pathoma"
            has("sketchy") -> "Sketchy"
            has("anki") -> "Anki"
            else -> ""
        }
        val exam = when {
            hasAll("step", "1") || has("step1") -> "Step 1"
            hasAll("step", "2") && has("ck") -> "Step 2 CK"
            has("step2ck") -> "Step 2 CK"
            hasAll("step", "2") -> "Step 2"
            hasAll("step", "3") || has("step3") -> "Step 3"
            has("abim") -> "ABIM"
            has("usmle") -> "USMLE"
            else -> ""
        }
        val subjects = listOf(
            "physiology", "anatomy", "biochemistry", "pharmacology", "pathology", "microbiology",
            "immunology", "genetics", "histology", "embryology", "behavioral", "epidemiology",
            "biostatistics", "ethics", "cardiovascular", "renal", "respiratory", "gastroenterology",
            "hematology", "endocrinology", "neurology", "musculoskeletal", "dermatology", "psychiatry",
            "pediatrics", "obstetrics", "gynecology", "surgery", "medicine", "radiology", "nutrition",
        )
        val keywordSubject = words.firstOrNull { w -> subjects.any { it.equals(w, true) } }
            ?.let { titleCase(it) }.orEmpty()
        // subjectTokens() reads a full archive path (folder + file); `name` here is a bare zip
        // filename, so it can never yield tokens. Vendor and the keyword list above already fill
        // these fields — for an unknown vendor they stay blank rather than guessing a label from
        // the filename (which would invent a family/subject the source never declared).
        val family = vendor
        val subject = keywordSubject

        val parts = listOf(family, exam, subject).filter { it.isNotBlank() }
        val title = parts.joinToString(" ").ifBlank {
            words.joinToString(" ") { titleCase(it) }.ifBlank { name }
        }
        val description = if (parts.size >= 2) "External study pack · $title" else ""
        val idHint = (listOf(family, exam.replace(" ", ""), subject).filter { it.isNotBlank() })
            .joinToString("-").lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            .ifBlank { slugId(name) }
        return FilenameHints(idHint, title, vendor, description, family, subject)
    }

    private fun inspectDbTables(file: File): Map<String, Int> {
        if (!file.isFile) return emptyMap()
        return runCatching {
            val conn = BundledSQLiteDriver().open(file.absolutePath)
            try {
                val names = mutableListOf<Pair<String,String>>()
                conn.prepare("SELECT name, type FROM sqlite_master WHERE type IN ('table','view') AND name NOT LIKE 'sqlite_%'").use { st ->
                    while (st.step()) names += st.getText(0) to st.getText(1)
                }
                val out = linkedMapOf<String, Int>()
                for ((n, t) in names) {
                    if (t == "view") { out[n] = -1; continue }
                    val escaped = n.replace("\"", "\"\"")
                    out[n] = runCatching {
                        conn.prepare("SELECT count(*) FROM \"$escaped\"").use { c -> if (c.step()) c.getLong(0).toInt() else -1 }
                    }.getOrDefault(-1)
                }
                out
            } finally {
                conn.close()
            }
        }.getOrDefault(emptyMap())
    }

    /** Import-time roles come from the same ordered registry as runtime recognition and grouping. */
    private fun detectSchemaKind(tables: Map<String, Int>, path: String, typeHint: String = ""): Pair<String, String> {
        val sig = com.medos.mobile.data.detectSchema(tables.keys, path, typeHint)
        return sig?.let { it.role to it.version } ?: ("sqlite" to "sqlite.generic")
    }

    private fun importV3Zip(
        zip: java.util.zip.ZipFile, zipFile: File, manifestText: String,
        progress: (ImportProgress) -> Unit, containerSha: String = "",
    ): PackImportResult {
        var v3 = runCatching { ResourceV3Json.format.decodeFromString<ResourceManifestV3>(manifestText) }
            .getOrNull() ?: return PackImportResult("", false, "The v3 manifest in ${zipFile.name} could not be read")
        if (v3.schemaVersion != ResourceV3Json.SCHEMA_VERSION && v3.schema != ResourceV3Json.SCHEMA) {
            return PackImportResult(v3.id, false, "Unsupported v3 schema: ${v3.schema} ${v3.schemaVersion}")
        }
        if (!JvmPackStore.validId(v3.id)) {
            return PackImportResult(v3.id, false, "The pack id ${v3.id} is not valid")
        }
        progress(ImportProgress(zipFile.name, "checking", 0, v3.files.size, 0, v3.installBytes))
        val incomingSha = runCatching { zipSha256(zipFile) }.getOrDefault("")
        skipIfSame(v3.id, v3.version, incomingSha, zipFile.name)?.let { return it }
        val catalog = FirstPartyCatalog.classify(zipFile, incomingSha, v3.id, store.root)
        // No catalog on the device proves nothing about where the pack came from. Leave the field
        // blank so the repository's id fallback decides, rather than stamping a lasting "imported".
        val origin = if (catalog != null) "first_party" else ""
        val folder = resolveFolderName(
            v3.id, FirstPartyCatalog.folderTitle(catalog, v3.title, v3.id), v3.title,
        )
        val shaByPath = v3.files.associate { it.path.removePrefix("files/") to it.sha256 }
        v3 = v3.copy(
            origin = origin, folderName = folder,
            dbs = v3.dbs.map { db ->
                val rel = db.path.removePrefix("files/")
                val own = listOf(db.family, db.subject).filter { it.isNotBlank() }.joinToString(" ")
                db.copy(
                    sourceSha = db.sourceSha.ifBlank { shaByPath[rel].orEmpty() },
                    sourceTitle = db.sourceTitle.ifBlank { own }.ifBlank { v3.title }.ifBlank { displaySourceTitle(rel) },
                )
            },
        )
        val expected = v3.files.associateBy { it.path }
        if (expected.size != v3.files.size) {
            return PackImportResult(v3.id, false, "The manifest lists the same file twice")
        }
        val root = File(store.root).apply { mkdirs() }
        val needed = v3.installBytes + (v3.installBytes / 10)
        if (root.usableSpace in 1 until needed) {
            return PackImportResult(v3.id, false, "Not enough space: ${gb(needed)} needed, ${gb(root.usableSpace)} free")
        }
        val totalFiles = expected.size
        val totalBytes = if (v3.installBytes > 0) v3.installBytes else expected.values.sumOf { it.bytes }
        progress(ImportProgress(zipFile.name, "unpacking", 0, totalFiles, 0, totalBytes))
        val tmp = File(root, ".import-${v3.id}-${System.nanoTime()}")
        var files = 0
        var bytes = 0L
        try {
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (e.isDirectory || e.name == PackJson.MANIFEST) continue
                val safe = safeRelative(e.name)
                    ?: return PackImportResult(v3.id, false, "Unsafe path in the pack: ${e.name}")
                val want = expected[safe]
                    ?: return PackImportResult(v3.id, false, "The pack contains ${safe}, which its manifest does not list")
                val diskRel = safe.removePrefix("files/")
                val out = File(tmp, diskRel)
                out.parentFile?.mkdirs()
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                zip.getInputStream(e).use { input ->
                    FileOutputStream(out).use { output ->
                        val buf = ByteArray(1 shl 20)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            digest.update(buf, 0, n)
                            output.write(buf, 0, n)
                            size += n
                        }
                    }
                }
                if (size != want.bytes) {
                    return PackImportResult(v3.id, false, "$safe is $size bytes, the manifest says ${want.bytes}")
                }
                val got = digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
                if (!got.equals(want.sha256, ignoreCase = true)) {
                    return PackImportResult(v3.id, false, "$safe does not match its SHA-256 in the manifest")
                }
                files++
                bytes += size
                if (files % 32 == 0 || files == totalFiles) {
                    progress(ImportProgress(zipFile.name, "verifying", files, totalFiles, bytes, totalBytes))
                }
            }
            val missing = expected.keys.filter { !File(tmp, it.removePrefix("files/")).isFile }
            if (missing.isNotEmpty()) {
                return PackImportResult(v3.id, false, "The pack is missing ${missing.size} file(s), e.g. ${missing.first()}")
            }
            // Keep the v3 format for forward compatibility; origin and source identity ride along.
            File(tmp, PackJson.MANIFEST).writeText(
                ResourceV3Json.format.encodeToString(ResourceManifestV3.serializer(), v3),
            )
            val prev = store.find(v3.id)
            writeInstallMeta(
                tmp, InstallMeta(
                    zipSha256 = incomingSha, version = v3.version, id = v3.id,
                    sourceName = zipFile.name, installedAt = java.time.Instant.now().toString(),
                    containerSha = containerSha, origin = origin, folderName = folder,
                ),
            )
            val moved = moveIntoPlace(tmp, v3.id, folder)
            if (moved != null) return moved
            val verb = if (prev != null) "Updated" else "Installed"
            val detail = if (prev != null && prev.manifest.version.isNotBlank() && prev.manifest.version != v3.version) " (${prev.manifest.version} → ${v3.version})" else ""
            return PackImportResult(v3.id, true, "$verb ${v3.title.ifBlank { v3.id }}$detail", bytes, files)
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
        }
    }

    /**
     * A single SQLite file the user dropped in the import folder.
     *
     * It is wrapped in a pack on the spot: the file is copied verbatim (WAL and SHM sidecars
     * included, so nothing uncommitted is lost), hashed, and its table list and row counts are read
     * from the file itself. The manifest is therefore a true record of what the file contains —
     * nothing about it is guessed.
     *
     * A raw database keeps its own full-text tables as they are; only packs we build convert FTS4
     * to FTS5. Rows are always readable through the pack browser, whatever index it carries.
     */
    private fun importDatabase(source: File, progress: (ImportProgress) -> Unit = {}): PackImportResult {
        val id = databaseId(source.name)
        val root = File(store.root).apply { mkdirs() }
        val needed = source.length() + (source.length() / 10)
        if (root.usableSpace in 1 until needed) {
            return PackImportResult(id, false, "Not enough space: ${gb(needed)} needed, ${gb(root.usableSpace)} free")
        }

        val tmp = File(root, ".import-$id-${System.nanoTime()}")
        val rel = "data/${source.name}"
        progress(ImportProgress(source.name, "copying", 0, 1, 0, source.length()))
        try {
            val out = File(tmp, rel)
            out.parentFile?.mkdirs()
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            var lastReport = 0L
            source.inputStream().use { input ->
                FileOutputStream(out).use { output ->
                    val buf = ByteArray(1 shl 20)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        digest.update(buf, 0, n)
                        output.write(buf, 0, n)
                        bytes += n
                        // A bare .db can be gigabytes; report per 32 MB so the bar moves.
                        if (bytes - lastReport >= 32L shl 20) {
                            lastReport = bytes
                            progress(ImportProgress(source.name, "copying", 0, 1, bytes, source.length()))
                        }
                    }
                }
            }
            if (bytes != source.length()) {
                return PackImportResult(id, false, "${source.name} changed while it was being copied; try again")
            }
            val sha = digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }

            // SQLite keeps recent writes in -wal/-shm next to the database. Copying only the main
            // file would silently drop them, so they travel with it and are listed in the manifest.
            val entries = ArrayList<PackEntryInfo>()
            entries += PackEntryInfo(rel, bytes, sha, "stored")
            for (suffix in listOf("-wal", "-shm")) {
                val side = File(source.parentFile, source.name + suffix)
                if (!side.isFile) continue
                val sideRel = "data/${side.name}"
                val sideOut = File(tmp, sideRel)
                side.copyTo(sideOut, overwrite = true)
                entries += PackEntryInfo(sideRel, sideOut.length(), sha256(sideOut), "stored")
            }

            progress(ImportProgress(source.name, "reading tables", 0, 1, bytes, source.length()))
            val tables = tableCounts(out)
            if (tables.isEmpty()) {
                return PackImportResult(id, false, "${source.name} has no tables; it is not a SQLite database")
            }

            val title = titleFor(source.name.substringBeforeLast('.'))
            val folder = resolveFolderName(id, title, title)
            val manifest = PackManifest(
                schemaVersion = PackJson.SCHEMA_VERSION,
                id = id,
                title = title,
                summary = "SQLite database imported from ${source.name}",
                source = source.name,
                licence = "imported by the user",
                version = databaseVersion(source),
                generated = java.time.LocalDate.now().toString(),
                installBytes = entries.sumOf { it.bytes },
                entries = entries,
                tables = mapOf(rel to tables),
                provenance = listOf(PackProvenance(source.name, entries.size, entries.sumOf { it.bytes })),
                origin = "imported",
                folderName = folder,
                dbMeta = mapOf(rel to PackContentMeta(sourceSha = sha, sourceTitle = title)),
            )
            File(tmp, PackJson.MANIFEST).writeText(
                PackJson.format.encodeToString(PackManifest.serializer(), manifest),
            )
            writeInstallMeta(
                tmp, InstallMeta(
                    zipSha256 = sha, sourceName = source.name, rawSourceSha256 = sha,
                    rawSourceName = source.name, id = id,
                    installedAt = java.time.Instant.now().toString(),
                    origin = "imported", folderName = folder,
                ),
            )
            moveIntoPlace(tmp, id, folder)?.let { return it }
            return PackImportResult(
                id, true, "Imported ${manifest.title}", manifest.installBytes, entries.size,
            )
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
        }
    }

    /**
     * Install a pack a converter already built in [tmp] (manifest written, files hashed). Reuses the
     * same atomic swap as a normal import, so a failure leaves the previously installed pack intact.
     */
    internal fun commitPack(
        tmp: File, id: String, bytes: Long, files: Int, title: String,
        rawSourceSha256: String = "", rawSourceName: String = "",
        origin: String = "imported", folderName: String = "",
    ): PackImportResult {
        val safeFolder = safeFolderName(folderName.ifBlank { id }, id)
        if (rawSourceSha256.isNotBlank() || rawSourceName.isNotBlank() || folderName.isNotBlank()) {
            writeInstallMeta(
                tmp, InstallMeta(
                    id = id,
                    zipSha256 = rawSourceSha256,
                    sourceName = rawSourceName,
                    rawSourceSha256 = rawSourceSha256,
                    rawSourceName = rawSourceName,
                    origin = origin,
                    folderName = safeFolder,
                    installedAt = java.time.Instant.now().toString(),
                ),
            )
        }
        val failure = moveIntoPlace(tmp, id, safeFolder)
        if (failure != null) return failure
        return PackImportResult(id, true, "Converted and installed $title", bytes, files)
    }

    /**
     * Bounded read connection: a small page cache and disk-backed temp storage. Left at SQLite's
     * defaults, count(*) over a multi-billion-row FTS table can ask for more native memory than
     * Android grants one app, and the allocator aborts the process instead of throwing.
     */
    private fun openReadDb(path: String) = BundledSQLiteDriver().open(path).apply {
        runCatching { prepare("PRAGMA cache_size=-32768").use { it.step() } }
        runCatching { prepare("PRAGMA temp_store=FILE").use { it.step() } }
        runCatching { prepare("PRAGMA mmap_size=0").use { it.step() } }
    }

    /** Table names and row counts read from the file itself. Empty when it is not a database. */
    internal fun tableCounts(db: File): List<PackTableInfo> = runCatching {
        val connection = openReadDb(db.absolutePath)
        try {
            val out = ArrayList<PackTableInfo>()
            connection.prepare(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
            ).use { st ->
                val names = ArrayList<String>()
                while (st.step()) names += st.getText(0)
                for (name in names) {
                    val escaped = name.replace("\"", "\"\"")
                    val rows = runCatching {
                        connection.prepare("SELECT count(*) FROM \"$escaped\"").use { c ->
                            if (c.step()) c.getLong(0) else null
                        }
                    }.getOrNull()
                    out += PackTableInfo(name, rows)
                }
            }
            out
        } finally {
            runCatching { connection.close() }
        }
    }.getOrDefault(emptyList())

    /** Table names without row counts — the safe choice for a database too large to count. */
    internal fun tableNames(db: File): List<PackTableInfo> = runCatching {
        val connection = openReadDb(db.absolutePath)
        try {
            val out = ArrayList<PackTableInfo>()
            connection.prepare(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
            ).use { st ->
                while (st.step()) out += PackTableInfo(st.getText(0), null)
            }
            out
        } finally {
            runCatching { connection.close() }
        }
    }.getOrDefault(emptyList())

    internal fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
    }

    /** A folder-safe id from a file name: "Drug Reference (2026).db" → "drug-reference-2026". */
    internal fun databaseId(fileName: String): String {
        val slug = fileName.lowercase()
            .map { if (it.isLetterOrDigit()) it else '-' }
            .joinToString("")
            .trim('-')
            .replace(Regex("-+"), "-")
            .take(56)
            .trim('-')
        return if (slug.isNotEmpty() && JvmPackStore.validId(slug)) slug else "db-" + slug.take(40).ifEmpty { "import" }
    }

    /** Changes whenever the file changes, so a newer copy of the same database imports again. */
    internal fun databaseVersion(db: File): String = "${db.length()}-${db.lastModified()}"

    internal fun titleFor(fileName: String): String = fileName
        .replace('_', ' ')
        .replace('-', ' ')
        .split(' ')
        .filter { it.isNotBlank() }
        .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        .ifBlank { fileName }

    /** Swaps the temp folder into place, keeping the old pack if anything fails. */
    private fun moveIntoPlace(tmp: File, id: String, folderName: String = id): PackImportResult? {
        val root = tmp.parentFile ?: return PackImportResult(id, false, "Could not install the pack")
        val safe = safeFolderName(folderName.ifBlank { id }, id)
        val target = File(root, uniqueFolderName(root, safe, id))
        val old = File(root, ".old-$id-${System.nanoTime()}")
        if (target.exists() && !target.renameTo(old)) {
            return PackImportResult(id, false, "Could not replace the installed $id pack")
        }
        if (!tmp.renameTo(target)) {
            if (old.exists()) old.renameTo(target)
            return PackImportResult(id, false, "Could not move the pack into place")
        }
        // Deleting a replaced multi-GB pack can take seconds and would otherwise hold up the
        // import thread after the new pack is already live. Do it on a daemon thread: the new
        // pack is fully in place, so nothing depends on the old folder any more.
        if (old.exists()) {
            Thread {
                runCatching { old.deleteRecursively() }
            }.apply { isDaemon = true; name = "medos-old-pack-cleanup"; start() }
        }
        // The folder list and manifest cache are now stale; the next read must see this pack.
        store.invalidate()
        return null
    }

    /** Rejects absolute paths, `..` and empty segments: a pack may only write inside its own folder. */
    private fun safeRelative(name: String): String? {
        // Normalise backslash → forward slash so Windows-style paths (FCPS, etc.) work.
        val n = name.replace('\\', '/')
        if (n.isBlank() || n.startsWith("/")) return null
        // Allow a single folder prefix like "FCPS_Ethics/manifest.json" → strip the folder
        // and return just the relative path "manifest.json".
        val parts = n.split("/")
        if (parts.size == 2) return parts[1]  // "FCPS_Ethics/manifest.json" → "manifest.json"
        if (parts.size == 1 && parts[0].isNotBlank()) return parts[0]
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        return parts.joinToString("/")
    }

    private fun gb(n: Long) = "%.1f GB".format(n / 1e9)
}
