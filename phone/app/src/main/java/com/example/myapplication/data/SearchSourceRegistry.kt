package com.example.myapplication.data

import android.content.Context
import java.io.File
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * Read-only view of files stored below one of MedOS' app data roots.
 *
 * Search uses this boundary instead of opening databases merely to decide whether a source is
 * installed. Tests can therefore describe an installation using paths, while Android uses the
 * same relative paths as [DatabaseManager].
 */
interface ArtifactProbe {
    fun exists(relativePath: String): Boolean

    fun anyFile(
        relativeDirectory: String,
        maxDepth: Int = 2,
        predicate: (fileName: String) -> Boolean,
    ): Boolean
}

data class ArtifactGroup(
    val label: String,
    val alternatives: Set<String>,
)

enum class SearchRoute {
    CLINICAL,
    UWORLD_LIBRARY,
    QBANK,
    CALCULATORS,
    FIRST_AID,
    DISEASES,
    LIBRARY,
}

enum class SearchPriorityClass {
    HIGH_YIELD,
    CLINICAL_REFERENCE,
    MEDICATION,
    STUDY,
    TOOL,
    LIBRARY,
    UNSUPPORTED,
}

data class SearchSourceEntry(
    val indexKeys: Set<String>,
    val displayName: String,
    val source: SearchSource?,
    val route: SearchRoute?,
    val priorityClass: SearchPriorityClass,
    val builtIntoApp: Boolean = false,
    val requiredArtifacts: List<ArtifactGroup> = emptyList(),
    val additionalArtifactLabel: String? = null,
    val additionalArtifactPredicate: ((ArtifactProbe) -> Boolean)? = null,
)

sealed interface SourceResolution {
    data class Routable(val entry: SearchSourceEntry) : SourceResolution
    data class Unroutable(val entry: SearchSourceEntry) : SourceResolution
    data class Unknown(val indexKey: String) : SourceResolution
}

/**
 * Canonical contract between global-search rows and Android destinations.
 *
 * `global_search.sqlite` is only an index. Its presence never proves that the article, question,
 * PDF, or calculator data behind a row is installed. Every routable entry below checks the actual
 * reader artifact, and known desktop-only keys remain explicit [SourceResolution.Unroutable]
 * entries instead of leaking into the Library route.
 */
class SearchSourceRegistry(private val probe: ArtifactProbe) {
    fun isAvailable(source: SearchSource): Boolean = availability(source)?.available == true

    fun availableSources(): Set<SearchSource> = entries.asSequence()
        .filter { it.source != null && availability(it).available }
        .mapNotNull { it.source }
        .toCollection(linkedSetOf())

    fun availability(source: SearchSource): SourceAvailability? =
        entries.firstOrNull { it.source == source }?.let(::availability)

    fun availability(indexKey: String): SourceAvailability = when (val resolution = resolveIndexKey(indexKey)) {
        is SourceResolution.Routable -> availability(resolution.entry)
        is SourceResolution.Unroutable -> availability(resolution.entry)
        is SourceResolution.Unknown -> SourceAvailability(
            indexKeys = setOf(resolution.indexKey),
            source = null,
            displayName = "Unknown source",
            state = SearchAvailabilityState.UNROUTABLE,
        )
    }

    fun isBookAvailable(indexedPath: String): Boolean {
        val path = safeBookPath(indexedPath) ?: return false
        return BOOK_ROOTS.any { root -> probe.exists("$root/$path") }
    }

    /** Checks the precise artifact selected by source rows that multiplex local data packs. */
    fun resultCapability(
        indexKey: String,
        externalId: String,
        kind: String? = null,
        href: String? = null,
    ): ResultArtifactCapability {
        return when (normalizeIndexKey(indexKey)) {
            "books" -> {
                val indexedPath = bookPath(externalId, href)
                capability(isBookAvailable(indexedPath), "The indexed PDF is not installed.")
            }
            "firstaid" -> capability(
                isAvailable(SearchSource.FIRSTAID),
                "The First Aid index and matching PDF are both required.",
            )
            "qbank" -> {
                val bank = qbankName(externalId)
                capability(
                    bank == null && isAvailable(SearchSource.QBANK) ||
                        bank != null && isQbankAvailable(bank),
                    "The question bank for this result is not installed.",
                )
            }
            "calc" -> calculatorCapability(externalId, kind)
            "diseases" -> diseaseCapability(externalId, kind, href)
            else -> {
                val source = sourceFromIndexKey(indexKey)
                capability(source != null && isAvailable(source), "This source is not available on this device.")
            }
        }
    }

    private fun availability(entry: SearchSourceEntry): SourceAvailability {
        if (entry.source == null || entry.route == null) {
            return SourceAvailability(
                indexKeys = entry.indexKeys,
                source = null,
                displayName = entry.displayName,
                state = SearchAvailabilityState.UNROUTABLE,
            )
        }

        val missing = linkedSetOf<String>()
        if (!entry.builtIntoApp &&
            entry.requiredArtifacts.isEmpty() &&
            entry.additionalArtifactPredicate == null
        ) {
            missing += "local content contract"
        }
        entry.requiredArtifacts.forEach { group ->
            if (group.alternatives.none(probe::exists)) missing += group.label
        }
        entry.additionalArtifactPredicate?.let { predicate ->
            if (!predicate(probe)) missing += entry.additionalArtifactLabel ?: "local content"
        }
        return SourceAvailability(
            indexKeys = entry.indexKeys,
            source = entry.source,
            displayName = entry.displayName,
            state = if (missing.isEmpty()) SearchAvailabilityState.AVAILABLE
                else SearchAvailabilityState.MISSING_ARTIFACTS,
            missingArtifacts = missing,
        )
    }

    private fun calculatorCapability(externalId: String, kind: String?): ResultArtifactCapability {
        val id = CalculatorCatalogIds.normalize(externalId)
        return when {
            id.startsWith("mdcalc_") || kind.equals("mdcalc", ignoreCase = true) -> capability(
                MDCALC_CATALOG_PATHS.any(probe::exists),
                "The imported MDCalc catalog is not installed.",
            )
            id.startsWith("lexi_") -> capability(
                LEXI_CALC_PATHS.any(probe::exists),
                "The Lexicomp calculator database is not installed.",
            )
            else -> capability(
                CalculatorRegistry.calculatorForId(id) != null,
                "This calculator is not available in the Android calculator registry.",
            )
        }
    }

    private fun diseaseCapability(
        externalId: String,
        kind: String?,
        href: String?,
    ): ResultArtifactCapability {
        if (!kind.equals("clinic_image", ignoreCase = true)) {
            return capability(
                isAvailable(SearchSource.DISEASES),
                "The disease reference database is not installed.",
            )
        }
        val fileName = clinicImageFileName(externalId, href)
        val imageAvailable = fileName != null && CLINIC_IMAGE_ROOTS.any { root ->
            probe.exists("$root/$fileName")
        }
        return capability(
            isAvailable(SearchSource.DISEASES) && imageAvailable,
            "The indexed Clinic Consult image is not installed.",
        )
    }

    private fun clinicImageFileName(externalId: String, href: String?): String? {
        val fromId = externalId.takeIf { it.startsWith("clinic-image:", ignoreCase = true) }
            ?.substringAfter(':')
        val fromHref = href?.let {
            Regex("(?:/cliniccons/image/)([^?#]+)", RegexOption.IGNORE_CASE)
                .find(it)?.groupValues?.getOrNull(1)
        }
        val decoded = runCatching { URLDecoder.decode(fromId ?: fromHref ?: return null, "UTF-8") }
            .getOrNull()
            ?.trim()
            ?: return null
        if (decoded.isBlank() || decoded == "." || decoded == "..") return null
        if ('/' in decoded || '\\' in decoded || '\u0000' in decoded) return null
        return decoded.takeIf { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9._ ()-]{0,254}")) }
    }

    private fun isQbankAvailable(bank: String): Boolean {
        val normalized = safeSegment(bank) ?: return false
        if (probe.anyFile("qbank/$normalized", maxDepth = 2, predicate = ::isReaderDatabaseFile)) return true
        return normalized in LEGACY_UWORLD_BANKS &&
            DatabaseManager.qbankRelativePaths(normalized).any(probe::exists)
    }

    private fun bookPath(externalId: String, href: String?): String {
        val hrefPath = href?.let {
            Regex("(?:[?&]path=)([^&#]+)", RegexOption.IGNORE_CASE)
                .find(it)?.groupValues?.getOrNull(1)
        }
        return hrefPath ?: externalId.removePrefix("chapter:").substringBefore('?').substringBefore('#')
    }

    private fun safeBookPath(rawPath: String): String? {
        val decoded = runCatching { URLDecoder.decode(rawPath, "UTF-8") }.getOrDefault(rawPath)
        val normalized = decoded.replace('\\', '/').trim().trimStart('/')
        if (normalized.isBlank() || File(normalized).isAbsolute) return null
        val segments = normalized.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty() || segments.any { it == "." || it == ".." }) return null
        return segments.joinToString("/")
    }

    private fun qbankName(externalId: String): String? {
        val normalized = externalId.removePrefix("uworld-table:").removePrefix("exhibit:")
        return normalized.substringBefore(':').takeIf { ':' in normalized }
    }

    private fun safeSegment(value: String): String? = value.lowercase()
        .takeIf { it.matches(Regex("[a-z0-9][a-z0-9_-]*")) }

    private fun capability(available: Boolean, unavailableReason: String): ResultArtifactCapability =
        ResultArtifactCapability(available, if (available) null else unavailableReason)

    companion object {
        private val BOOK_ROOTS = listOf("library/books", "books", "library")
        private val CLINIC_IMAGE_ROOTS = listOf("cliniccons/img", "cliniccons")
        private val LEGACY_UWORLD_BANKS = setOf("step1", "step2", "step3")
        private val LEXI_CALC_PATHS = setOf("lexi/calc/calc.sqlite", "Lexi/calc/calc.sqlite")
        private val MDCALC_CATALOG_PATHS = setOf(
            "WSA/mdcalc-live/catalog/mdcalc-live-catalog.compact.json",
            "wsa/mdcalc-live/catalog/mdcalc-live-catalog.compact.json",
            "calculators/mdcalc-live-catalog.compact.json",
        )

        val entries: List<SearchSourceEntry> = listOf(
            SearchSourceEntry(
                indexKeys = setOf("firstaid"),
                displayName = "First Aid",
                source = SearchSource.FIRSTAID,
                route = SearchRoute.FIRST_AID,
                priorityClass = SearchPriorityClass.HIGH_YIELD,
                requiredArtifacts = listOf(
                    ArtifactGroup(
                        "First Aid heading index",
                        setOf("firstaid/firstaid_index.sqlite", "firstaid_index.sqlite"),
                    ),
                ),
                additionalArtifactLabel = "First Aid PDF",
                additionalArtifactPredicate = ::hasFirstAidPdf,
            ),
            SearchSourceEntry(
                indexKeys = setOf("amboss"),
                displayName = "AMBOSS",
                source = SearchSource.AMBOSS,
                route = SearchRoute.CLINICAL,
                priorityClass = SearchPriorityClass.CLINICAL_REFERENCE,
                requiredArtifacts = listOf(
                    ArtifactGroup("AMBOSS article database", setOf("amboss/amboss.db", "amboss/amboss-2025.db")),
                ),
            ),
            SearchSourceEntry(
                indexKeys = setOf("uworld"),
                displayName = "UWorld Library",
                source = SearchSource.UWORLD_LIB,
                route = SearchRoute.UWORLD_LIBRARY,
                priorityClass = SearchPriorityClass.CLINICAL_REFERENCE,
                additionalArtifactLabel = "UWorld Library database",
                additionalArtifactPredicate = { artifactProbe ->
                    artifactProbe.anyFile("uworld-library", maxDepth = 1, predicate = ::isReaderDatabaseFile)
                },
            ),
            SearchSourceEntry(
                indexKeys = setOf("utd"),
                displayName = "UpToDate",
                source = SearchSource.UTD,
                route = SearchRoute.CLINICAL,
                priorityClass = SearchPriorityClass.CLINICAL_REFERENCE,
                requiredArtifacts = listOf(
                    ArtifactGroup("UpToDate topic index", setOf("uptodate/unidex.en.sqlite")),
                    ArtifactGroup(
                        "UpToDate article content",
                        setOf(
                            "uptodate/utdasset.sqlite",
                            "uptodate/utdasset_decrypted.sqlite",
                            "uptodate/utd_content.db",
                        ),
                    ),
                ),
            ),
            unsupported(
                indexKey = "sanford",
                label = "Sanford Guide",
                requiredArtifacts = listOf(
                    ArtifactGroup(
                        "Sanford topic database",
                        setOf("sanfordguide/sanford.sqlite", "sanford/sanford.sqlite"),
                    ),
                ),
            ),
            unsupported(
                indexKey = "utdddx",
                label = "UpToDate DDx",
                requiredArtifacts = listOf(
                    ArtifactGroup(
                        "UpToDate DDx database",
                        setOf("uptodate ddx/utdddx.sqlite", "utdddx/utdddx.sqlite"),
                    ),
                ),
            ),
            SearchSourceEntry(
                indexKeys = setOf("drugs"),
                displayName = "Drugs",
                source = SearchSource.DRUGS,
                route = SearchRoute.CLINICAL,
                priorityClass = SearchPriorityClass.MEDICATION,
                requiredArtifacts = listOf(
                    ArtifactGroup(
                        "drug reference database",
                        setOf("drugs/drug_reference.sqlite", "drug_reference.sqlite"),
                    ),
                ),
            ),
            SearchSourceEntry(
                indexKeys = setOf("qbank"),
                displayName = "QBank",
                source = SearchSource.QBANK,
                route = SearchRoute.QBANK,
                priorityClass = SearchPriorityClass.STUDY,
                additionalArtifactLabel = "question bank database",
                additionalArtifactPredicate = ::hasAnyQbank,
            ),
            SearchSourceEntry(
                indexKeys = setOf("calc"),
                displayName = "Calculators",
                source = SearchSource.CALC,
                route = SearchRoute.CALCULATORS,
                priorityClass = SearchPriorityClass.TOOL,
                builtIntoApp = true,
            ),
            SearchSourceEntry(
                indexKeys = setOf("lexi"),
                displayName = "Lexicomp",
                source = null,
                route = null,
                priorityClass = SearchPriorityClass.UNSUPPORTED,
                additionalArtifactLabel = "Lexicomp content database",
                additionalArtifactPredicate = { artifactProbe ->
                    artifactProbe.anyFile("Lexi", maxDepth = 3, predicate = ::isSqliteDatabaseFile) ||
                        artifactProbe.anyFile("lexi", maxDepth = 3, predicate = ::isSqliteDatabaseFile)
                },
            ),
            SearchSourceEntry(
                indexKeys = setOf("books"),
                displayName = "Library",
                source = SearchSource.BOOKS,
                route = SearchRoute.LIBRARY,
                priorityClass = SearchPriorityClass.LIBRARY,
                additionalArtifactLabel = "at least one local PDF",
                additionalArtifactPredicate = ::hasAnyBook,
            ),
            SearchSourceEntry(
                indexKeys = setOf("anatomy"),
                displayName = "Anatomy",
                source = null,
                route = null,
                priorityClass = SearchPriorityClass.UNSUPPORTED,
                additionalArtifactLabel = "anatomy definitions",
                additionalArtifactPredicate = { artifactProbe ->
                    artifactProbe.anyFile("anatomy", maxDepth = 2) {
                        it.endsWith(".txt", ignoreCase = true)
                    }
                },
            ),
            SearchSourceEntry(
                indexKeys = setOf("diseases"),
                displayName = "Diseases",
                source = SearchSource.DISEASES,
                route = SearchRoute.DISEASES,
                priorityClass = SearchPriorityClass.CLINICAL_REFERENCE,
                requiredArtifacts = listOf(
                    ArtifactGroup(
                        "disease reference database",
                        setOf(
                            "cliniccons/cliniccons_disease_reference.sqlite",
                            "diseases/cliniccons_disease_reference.sqlite",
                            "cliniccons_disease_reference.sqlite",
                        ),
                    ),
                ),
            ),
        )

        fun sourceFromIndexKey(indexKey: String): SearchSource? =
            (resolveIndexKey(indexKey) as? SourceResolution.Routable)?.entry?.source

        /**
         * Resolves only explicit phone routes used by related-content links. Known desktop-only
         * and future keys stay null, so they can never fall through to the Library reader.
         */
        fun sourceForRouteKey(sourceKey: String): SearchSource? {
            val canonical = when (normalizeIndexKey(sourceKey)) {
                "uptodate", "up_to_date" -> "utd"
                "drug" -> "drugs"
                "first_aid", "fa" -> "firstaid"
                "book", "library", "pdf" -> "books"
                "calculator", "calculators" -> "calc"
                else -> normalizeIndexKey(sourceKey)
            }
            return sourceFromIndexKey(canonical)
        }

        fun indexKeysFor(source: SearchSource): Set<String> = entries.asSequence()
            .filter { it.source == source && it.route != null }
            .flatMap { it.indexKeys.asSequence() }
            .toCollection(linkedSetOf())

        fun rowMapsTo(indexKey: String, requestedSource: SearchSource): Boolean =
            (resolveIndexKey(indexKey) as? SourceResolution.Routable)?.entry?.source == requestedSource

        fun resolveIndexKey(indexKey: String): SourceResolution {
            val key = normalizeIndexKey(indexKey)
            val entry = entries.firstOrNull { key in it.indexKeys }
                ?: return SourceResolution.Unknown(indexKey.trim())
            return if (entry.source != null && entry.route != null) SourceResolution.Routable(entry)
                else SourceResolution.Unroutable(entry)
        }

        fun availableSources(context: Context): Set<SearchSource> =
            SearchSourceRegistry(DeviceArtifactProbe(context)).availableSources()

        private fun unsupported(
            indexKey: String,
            label: String,
            requiredArtifacts: List<ArtifactGroup>,
        ) = SearchSourceEntry(
            indexKeys = setOf(indexKey),
            displayName = label,
            source = null,
            route = null,
            priorityClass = SearchPriorityClass.UNSUPPORTED,
            requiredArtifacts = requiredArtifacts,
        )

        private fun normalizeIndexKey(indexKey: String): String = indexKey.trim().lowercase()

        private fun isReaderDatabaseFile(fileName: String): Boolean =
            fileName.endsWith(".db", ignoreCase = true)

        private fun isSqliteDatabaseFile(fileName: String): Boolean =
            isReaderDatabaseFile(fileName) || fileName.endsWith(".sqlite", ignoreCase = true)

        private fun hasFirstAidPdf(artifactProbe: ArtifactProbe): Boolean = BOOK_ROOTS.any { root ->
            artifactProbe.anyFile(root, maxDepth = 4) { fileName ->
                fileName.endsWith(".pdf", ignoreCase = true) &&
                    fileName.replace(Regex("[^a-z0-9]+", RegexOption.IGNORE_CASE), " ")
                        .contains(Regex("\\bfirst aid\\b", RegexOption.IGNORE_CASE))
            }
        }

        private fun hasAnyBook(artifactProbe: ArtifactProbe): Boolean = BOOK_ROOTS.any { root ->
            artifactProbe.anyFile(root, maxDepth = 4) { it.endsWith(".pdf", ignoreCase = true) }
        }

        private fun hasAnyQbank(artifactProbe: ArtifactProbe): Boolean =
            artifactProbe.anyFile("qbank", maxDepth = 3, predicate = ::isReaderDatabaseFile) ||
                artifactProbe.anyFile("uworld", maxDepth = 3, predicate = ::isReaderDatabaseFile)
    }
}

internal class DeviceArtifactProbe internal constructor(
    private val roots: List<File>,
    private val fingerprintNodeLimit: Int = MAX_FINGERPRINT_VISITED_NODES_PER_SOURCE,
) : ArtifactProbe {
    constructor(context: Context) : this(DatabaseManager.dataDirectories(context))

    override fun exists(relativePath: String): Boolean {
        val safePath = safeRelativePath(relativePath) ?: return false
        return roots.any { root -> File(root, safePath).isFile }
    }

    override fun anyFile(
        relativeDirectory: String,
        maxDepth: Int,
        predicate: (String) -> Boolean,
    ): Boolean {
        val safeDirectory = safeRelativePath(relativeDirectory) ?: return false
        return roots.any { root ->
            val directory = File(root, safeDirectory)
            directory.isDirectory && directory.walkTopDown()
                .maxDepth(maxDepth.coerceAtLeast(1))
                .any { file -> file.isFile && predicate(file.name) }
        }
    }

    /**
     * Bounded generation for search sources whose rows can point at independent local packs.
     * File path, size, and mtime are streamed into a digest; traversal is capped per source.
     */
    internal fun searchPackGeneration(sources: Set<SearchSource>): ArtifactGeneration {
        val multiplexed = sources.intersect(MULTIPLEXED_SEARCH_SOURCES)
        if (multiplexed.isEmpty()) return ArtifactGeneration("", cacheable = true)
        val digest = MessageDigest.getInstance("SHA-256")
        var cacheable = true
        for (source in multiplexed.sortedBy { it.ordinal }) {
            digest.updateField("source:${source.name}")
            exactPaths(source).forEach { relativePath ->
                roots.forEachIndexed { rootIndex, root ->
                    digest.updateArtifact(rootIndex, root, relativePath)
                }
            }
            var remainingNodes = fingerprintNodeLimit.coerceIn(
                minimumValue = 1,
                maximumValue = MAX_FINGERPRINT_VISITED_NODES_PER_SOURCE,
            )
            sourceScan@ for (spec in directorySpecs(source)) {
                for ((rootIndex, root) in roots.withIndex()) {
                    val safeDirectory = safeRelativePath(spec.relativeDirectory)
                        ?: continue
                    val directory = File(root, safeDirectory)
                    digest.updateArtifact(rootIndex, root, spec.relativeDirectory)
                    if (!directory.isDirectory) continue
                    val iterator = directory.walkTopDown()
                        .maxDepth(spec.maxDepth.coerceAtLeast(1))
                        .drop(1)
                        .iterator()
                    while (remainingNodes > 0 && iterator.hasNext()) {
                        val artifact = iterator.next()
                        remainingNodes -= 1
                        if (artifact.isDirectory || spec.accepts(artifact.name)) {
                            val relativePath = artifact.relativeTo(root).invariantSeparatorsPath
                            digest.updateArtifact(rootIndex, root, relativePath)
                        }
                    }
                    if (iterator.hasNext()) {
                        cacheable = false
                        digest.updateField("${source.name}:incomplete")
                        break@sourceScan
                    }
                }
            }
            if (!cacheable) break
        }
        val value = digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        return ArtifactGeneration(value, cacheable)
    }

    private fun safeRelativePath(path: String): String? {
        val normalized = path.replace('\\', '/').trim().trim('/')
        if (normalized.isBlank()) return null
        val segments = normalized.split('/')
        if (segments.any { it.isBlank() || it == "." || it == ".." }) return null
        return segments.joinToString(File.separator)
    }

    private fun MessageDigest.updateArtifact(
        rootIndex: Int,
        root: File,
        relativePath: String,
    ) {
        val safePath = safeRelativePath(relativePath)
        val artifact = safePath?.let { File(root, it) }
        updateField(rootIndex.toString())
        updateField(relativePath.replace('\\', '/'))
        updateField(
            when {
                artifact == null || !artifact.exists() -> "missing"
                artifact.isDirectory -> "directory"
                artifact.isFile -> "file:${artifact.length()}:${artifact.lastModified()}"
                else -> "other:${artifact.lastModified()}"
            },
        )
    }

    private fun MessageDigest.updateField(value: String) {
        update(value.toByteArray(Charsets.UTF_8))
        update(0.toByte())
    }

    private data class DirectoryFingerprintSpec(
        val relativeDirectory: String,
        val maxDepth: Int,
        val accepts: (String) -> Boolean,
    )

    private companion object {
        private const val MAX_FINGERPRINT_VISITED_NODES_PER_SOURCE = 4_096
        private val MULTIPLEXED_SEARCH_SOURCES = setOf(
            SearchSource.BOOKS,
            SearchSource.QBANK,
            SearchSource.CALC,
            SearchSource.DISEASES,
        )
        private val CALCULATOR_ARTIFACT_PATHS = listOf(
            "WSA/mdcalc-live/catalog/mdcalc-live-catalog.compact.json",
            "wsa/mdcalc-live/catalog/mdcalc-live-catalog.compact.json",
            "calculators/mdcalc-live-catalog.compact.json",
            "Lexi/calc/calc.sqlite",
            "lexi/calc/calc.sqlite",
        )
        private val DISEASE_ARTIFACT_PATHS = listOf(
            "cliniccons/cliniccons_disease_reference.sqlite",
            "diseases/cliniccons_disease_reference.sqlite",
            "cliniccons_disease_reference.sqlite",
        )
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif")

        private fun exactPaths(source: SearchSource): List<String> = when (source) {
            SearchSource.CALC -> CALCULATOR_ARTIFACT_PATHS
            SearchSource.DISEASES -> DISEASE_ARTIFACT_PATHS
            else -> emptyList()
        }

        private fun directorySpecs(source: SearchSource): List<DirectoryFingerprintSpec> = when (source) {
            SearchSource.BOOKS -> listOf("library/books", "books", "library").map { directory ->
                DirectoryFingerprintSpec(directory, maxDepth = 4) { fileName ->
                    fileName.endsWith(".pdf", ignoreCase = true)
                }
            }
            SearchSource.QBANK -> listOf("qbank", "uworld").map { directory ->
                DirectoryFingerprintSpec(directory, maxDepth = 3) { fileName ->
                    fileName.endsWith(".db", ignoreCase = true)
                }
            }
            SearchSource.DISEASES -> listOf(
                DirectoryFingerprintSpec("cliniccons/img", maxDepth = 2, accepts = ::isImage),
                DirectoryFingerprintSpec("cliniccons", maxDepth = 1, accepts = ::isImage),
            )
            else -> emptyList()
        }

        private fun isImage(fileName: String): Boolean =
            fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase() in IMAGE_EXTENSIONS
    }
}
