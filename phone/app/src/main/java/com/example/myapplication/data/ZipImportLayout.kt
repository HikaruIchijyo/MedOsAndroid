package com.example.myapplication.data

import java.util.Locale

/** The three zip shapes the importer accepts. B and C share the same install target. */
internal enum class ZipImportLayoutKind {
    MEDOS_GROUPS,
    MINGMING_PACKS,
    MINGMING_ROOT_PACK,
}

/**
 * A cheap, Android-free plan for one import. `mappings` maps the raw zip entry name to the path
 * that should be written under the app data root; only mapped files are extracted.
 */
internal data class ZipImportClassification(
    val kind: ZipImportLayoutKind? = null,
    val mappings: Map<String, String> = emptyMap(),
    val groups: Set<String> = emptySet(),
    val packIds: Set<String> = emptySet(),
    val error: String? = null,
)

private data class PackParts(val rawFolder: String, val remainder: List<String>)

/** A safe file entry plus the raw name it came from, so a wrapper can be stripped for matching. */
private data class ZipEntryView(val name: String, val parts: List<String>, val rawName: String)

/**
 * Classifies a zip before a single byte is written. Deliberately Android-free so every layout,
 * casing, and hostile-path rule is JVM-testable. Path safety is delegated to `MingMingPacks`.
 */
internal object ZipImportLayouts {
    private const val DATA = "data"
    private const val PACK_ROOT = "local-databases"
    private val JUNK_FILES = setOf(".ds_store", "thumbs.db")
    private val NON_PRIMARY_MARKERS = listOf("search", "fts", "index")
    private val RESERVED_TOP_LEVEL = setOf(DATA.lowercase(Locale.ROOT), PACK_ROOT.lowercase(Locale.ROOT))
    private val MANIFEST_KEY = MingMingPacks.MANIFEST_FILE.lowercase(Locale.ROOT)

    /** Backwards-compatible entry point for a single root manifest. */
    fun classify(
        entryNames: Collection<String>,
        manifestJson: String? = null,
    ): ZipImportClassification = classify(
        entryNames,
        manifestJson?.let { mapOf(MingMingPacks.MANIFEST_FILE to it) } ?: emptyMap(),
    )

    /** Reads manifests at their real (possibly wrapped) zip paths. */
    fun classify(
        entryNames: Collection<String>,
        manifestFiles: Map<String, String>,
    ): ZipImportClassification {
        val files = safeEntries(entryNames)
        val manifests = manifestFiles.mapKeys { (key, _) -> normalize(key) }
            .filterKeys(String::isNotEmpty)
        val (working, workingManifests, rawByName) = unwrap(files, manifests)
        return classifyWorking(working, workingManifests, rawByName)
    }

    private fun classifyWorking(
        files: List<ZipEntryView>,
        manifests: Map<String, String>,
        rawByName: Map<String, String>,
    ): ZipImportClassification {
        val groups = LinkedHashMap<String, String>()
        val packs = LinkedHashMap<String, String>()
        val dataPackNames = LinkedHashMap<String, String>()
        val rawPackNames = LinkedHashMap<String, MutableSet<String>>()
        val rootCandidates = LinkedHashMap<String, String>()

        files.forEach { (name, parts, _) ->
            when {
                parts[0].equals(DATA, ignoreCase = true) -> {
                    val pack = packParts(parts)
                    when {
                        pack != null -> {
                            addPack(packs, rawPackNames, name, pack)
                            dataPackNames[name] = pack.rawFolder
                        }
                        parts.getOrNull(1)?.equals(PACK_ROOT, ignoreCase = true) == true -> Unit
                        else -> groups[name] = "$DATA/${parts.drop(1).joinToString("/")}"
                    }
                }
                parts[0].equals(PACK_ROOT, ignoreCase = true) -> {
                    // A bare `local-databases` file has no pack folder. It is root junk, never a
                    // pack, and must not be indexed at parts[1].
                    if (parts.size >= 3) {
                        addPack(packs, rawPackNames, name, PackParts(parts[1], parts.drop(2)))
                    }
                }
                else -> rootCandidates[name] = name
            }
        }

        val packTargets = packs.values.groupBy { it.split('/').getOrNull(2).orEmpty() }
        val ambiguous = rawPackNames.filter { it.value.size > 1 }
        val packWithoutDatabase = packTargets.any { (_, targets) -> targets.none(::databaseLike) }

        // Root junk (README, licence, a bare `local-databases` marker) is ignored beside a real
        // layout, but on its own it still yields the reachable "no database" error below.
        val rootHasDatabase = rootCandidates.keys.any(::databaseLike)
        val rootPack = if (rootHasDatabase || (groups.isEmpty() && packs.isEmpty())) {
            rootCandidates
        } else {
            emptyMap()
        }

        // `data/local-databases/<id>` packs travel with a MedOS data bundle: they join its plan
        // instead of becoming a second layout. A bare `local-databases/<id>` tree does not fold.
        val barePackPresent = packs.keys.any { it !in dataPackNames }
        val separatePackLayout = packs.isNotEmpty() && (groups.isEmpty() || barePackPresent)
        val present = listOf(groups.isNotEmpty(), separatePackLayout, rootPack.isNotEmpty())
            .count { it }
        if (present > 1) {
            return ZipImportClassification(error = "Mixed data layouts are not supported in one zip.")
        }

        if (packs.isNotEmpty()) {
            if (ambiguous.isNotEmpty()) {
                val detail = ambiguous.entries.first()
                return ZipImportClassification(
                    error = "Ambiguous duplicate pack folder names (${detail.value.sorted().joinToString(", ")}) " +
                        "resolve to ${detail.key}.",
                )
            }
            if (packWithoutDatabase) {
                return ZipImportClassification(error = "A MingMing pack folder has no database file.")
            }
        }

        if (groups.isNotEmpty()) {
            val bundlePackMappings = packs.filterKeys { it in dataPackNames }
            return ZipImportClassification(
                kind = ZipImportLayoutKind.MEDOS_GROUPS,
                mappings = rawMappings(groups, rawByName) + rawMappings(bundlePackMappings, rawByName),
                groups = groups.values.map { it.split('/').getOrNull(1).orEmpty() }
                    .filter(String::isNotEmpty).toSet(),
                packIds = packTargets.keys.filter(String::isNotEmpty).toSet(),
            )
        }

        if (packs.isNotEmpty()) {
            return ZipImportClassification(
                kind = ZipImportLayoutKind.MINGMING_PACKS,
                mappings = rawMappings(packs, rawByName),
                packIds = packTargets.keys.filter(String::isNotEmpty).toSet(),
            )
        }

        if (rootPack.isNotEmpty()) {
            val nestingError = rootPackNestingError(files)
            if (nestingError != null) return ZipImportClassification(error = nestingError)
            if (!rootHasDatabase) {
                return ZipImportClassification(
                    error = "That zip doesn't look like a MingMing pack (no database file).",
                )
            }
            val manifestId = manifestResourceId(manifests[MANIFEST_KEY])
            val databaseId = rootPack.keys.mapNotNull(::packIdFromDatabase).firstOrNull()
            val id = manifestId ?: databaseId
            if (id.isNullOrEmpty()) {
                return ZipImportClassification(
                    error = "Could not determine a pack id from manifest.json or the database name.",
                )
            }
            val prefix = "$DATA/$PACK_ROOT/$id/"
            return ZipImportClassification(
                kind = ZipImportLayoutKind.MINGMING_ROOT_PACK,
                mappings = rawMappings(rootPack.keys.associateWith { prefix + it }, rawByName),
                packIds = setOf(id),
            )
        }

        return ZipImportClassification(
            error = "That zip doesn't look like a MedOS data bundle or a MingMing pack.",
        )
    }

    /**
     * The zip entry name with `/` as its only separator, or null when the entry is not a manifest.
     *
     * Windows-written zips store `pack\manifest.json` as a single entry name, so the separator has
     * to be normalised before the file name is compared and before the manifest is looked up again.
     */
    fun manifestKey(name: String): String? {
        val normalized = normalize(name)
        if (!normalized.substringAfterLast('/').equals(MingMingPacks.MANIFEST_FILE, ignoreCase = true)) {
            return null
        }
        return normalized.takeIf(String::isNotEmpty)
    }

    /** `\` and `/` are both separators in a zip entry name; everything else is compared as is. */
    private fun normalize(name: String): String =
        name.replace('\\', '/').trim().lowercase(Locale.ROOT)

    private fun safeEntries(entryNames: Collection<String>): List<ZipEntryView> =
        entryNames.mapNotNull { raw ->
            // Windows zips and some file managers mark directories with a trailing separator and
            // use `\` between folders. Normalise first, then let the shared path rules judge the
            // result: `..\..\evil` and `C:\x` stay unsafe, a plain `pack\file.db` becomes safe.
            val normalized = raw.replace('\\', '/').trim()
            if (normalized.isEmpty() || normalized.endsWith("/")) return@mapNotNull null
            if (!MingMingPacks.isSafeRelativePath(normalized)) return@mapNotNull null
            val parts = normalized.split('/').filter(String::isNotEmpty)
            if (parts.isEmpty() || parts.any { it.equals("__MACOSX", ignoreCase = true) }) {
                return@mapNotNull null
            }
            if (parts.last().lowercase(Locale.ROOT) in JUNK_FILES) return@mapNotNull null
            ZipEntryView(normalized, parts, raw)
        }

    /**
     * One wrapping folder around any supported shape is transparent: strip it before matching and
     * read its manifest at the real path. A root database beside a wrapper is genuine ambiguity,
     * so it stops the unwrap and the normal mixed-layout rule applies.
     */
    private fun unwrap(
        files: List<ZipEntryView>,
        manifests: Map<String, String>,
    ): Triple<List<ZipEntryView>, Map<String, String>, Map<String, String>> {
        val nestedPrefixes = files.groupBy { it.parts.first() }
            .filter { (_, entries) -> entries.any { it.parts.size > 1 } }
            .keys
            .filterNot { it.lowercase(Locale.ROOT) in RESERVED_TOP_LEVEL }
        val rootDatabases = files.filter { it.parts.size == 1 && databaseLike(it.name) }
        if (nestedPrefixes.size != 1 || rootDatabases.isNotEmpty()) {
            return Triple(files, manifests, files.associate { it.name to it.rawName })
        }

        val prefix = nestedPrefixes.single()
        val unwrapped = files.filter { it.parts.first() == prefix }.map { view ->
            val parts = view.parts.drop(1)
            view.copy(name = parts.joinToString("/"), parts = parts)
        }
        val remappedManifests = manifests.mapNotNull { (key, json) ->
            val parts = key.split('/').filter(String::isNotEmpty)
            if (parts.firstOrNull()?.equals(prefix, ignoreCase = true) == true && parts.size > 1) {
                parts.drop(1).joinToString("/").lowercase(Locale.ROOT) to json
            } else {
                null
            }
        }.toMap()
        return Triple(
            unwrapped,
            remappedManifests,
            unwrapped.associate { it.name to it.rawName },
        )
    }

    private fun rawMappings(
        targets: Map<String, String>,
        rawByName: Map<String, String>,
    ): Map<String, String> = targets.mapKeys { (name, _) -> rawByName[name] ?: name }

    private fun addPack(
        mappings: MutableMap<String, String>,
        rawNames: MutableMap<String, MutableSet<String>>,
        name: String,
        pack: PackParts,
    ) {
        val id = MingMingPacks.canonicalId(pack.rawFolder)
        if (id.isEmpty()) return
        rawNames.getOrPut(id) { linkedSetOf() } += pack.rawFolder.lowercase(Locale.ROOT)
        val tail = pack.remainder.joinToString("/")
        mappings[name] = "$DATA/$PACK_ROOT/$id/$tail"
    }

    private fun packParts(parts: List<String>): PackParts? = when {
        parts[0].equals(DATA, ignoreCase = true) &&
            parts.size >= 4 && parts[1].equals(PACK_ROOT, ignoreCase = true) ->
            PackParts(parts[2], parts.drop(3))
        parts.size >= 3 && parts[0].equals(PACK_ROOT, ignoreCase = true) ->
            PackParts(parts[1], parts.drop(2))
        else -> null
    }

    private fun databaseLike(path: String): Boolean {
        val name = path.substringAfterLast('/')
        val lower = name.lowercase(Locale.ROOT)
        if (lower.endsWith("-wal") || lower.endsWith("-shm")) return false
        if (NON_PRIMARY_MARKERS.any(lower::contains)) return false
        return lower.substringAfterLast('.', "") in MingMingPacks.DATABASE_EXTENSIONS
    }

    private fun packIdFromDatabase(path: String): String? {
        if (!databaseLike(path)) return null
        val stem = path.substringAfterLast('/').substringBeforeLast('.')
        return MingMingPacks.canonicalId(stem).takeIf(String::isNotEmpty)
    }

    /**
     * After one wrapper is stripped, a root pack may still contain plain subdirectories such as
     * `media/`. It may not contain another database below the root or another `data/`/
     * `local-databases/` tree: either would be installed inside the real pack target as nested
     * junk and could replace an existing pack with unusable files.
     */
    private fun rootPackNestingError(files: List<ZipEntryView>): String? {
        val nestedDatabase = files.any { it.parts.size > 1 && databaseLike(it.name) }
        val reservedBelowRoot = files.any { view ->
            view.parts.drop(1).any { part ->
                part.equals(DATA, ignoreCase = true) || part.equals(PACK_ROOT, ignoreCase = true)
            }
        }
        return if (nestedDatabase || reservedBelowRoot) NESTED_ROOT_PACK_ERROR else null
    }

    private fun manifestResourceId(json: String?): String? {
        if (json.isNullOrBlank() || json.length > MAX_MANIFEST_JSON_BYTES) return null
        val root = runCatching { JsonDecoder(json).parse() }.getOrNull() as? JsonValue.Object
            ?: return null
        if (root.scalar("manifestVersion") != MingMingPacks.MANIFEST_VERSION.toString()) return null
        val raw = root.scalar("resourceId") ?: return null
        return MingMingPacks.canonicalId(raw).takeIf(String::isNotEmpty)
    }

    private fun JsonValue.Object.scalar(key: String): String? =
        (values[key] as? JsonValue.Scalar)?.value?.trim()?.takeIf(String::isNotEmpty)

    private const val MAX_MANIFEST_JSON_BYTES = 512 * 1024
    private const val NESTED_ROOT_PACK_ERROR =
        "Zip is nested more than one folder deep; unzip so `data/` or `local-databases/` is at the top."
}
