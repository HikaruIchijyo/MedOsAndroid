package com.example.myapplication.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import com.example.myapplication.crypto.UWorldCrypto
import java.io.File

object DatabaseManager {
    private const val TAG = "DatabaseManager"

    private var ambossDb: SQLiteDatabase? = null
    private var utdDb: SQLiteDatabase? = null
    private var utdAssetDb: SQLiteDatabase? = null
    private var utdIndexDb: SQLiteDatabase? = null
    private var utdTocDb: SQLiteDatabase? = null
    private var drugsDb: SQLiteDatabase? = null
    private var glossaryDb: SQLiteDatabase? = null
    private var conceptLinksDb: SQLiteDatabase? = null
    private val qbankDbs: MutableMap<String, SQLiteDatabase> = mutableMapOf()
    private var globalSearchDb: SQLiteDatabase? = null
    private var firstAidDb: SQLiteDatabase? = null
    private var utdGraphicsDb: SQLiteDatabase? = null
    private var bookChapterDb: SQLiteDatabase? = null
    private var lexiCalcDb: SQLiteDatabase? = null
    private var referenceLookupDb: SQLiteDatabase? = null
    private var contentConceptsDb: SQLiteDatabase? = null
    private var paragraphConceptsDb: SQLiteDatabase? = null
    private var umlsDb: SQLiteDatabase? = null
    private var uworldLibraryDb: SQLiteDatabase? = null
    private var diseaseRefDb: SQLiteDatabase? = null

    // Get the base directory containing all databases
    fun getDataDir(context: Context): File {
        val directories = dataDirs(context)
        return directories.firstOrNull(File::isDirectory) ?: directories.first()
    }

    private fun dataDirs(context: Context): List<File> {
        val externalDir = context.getExternalFilesDir(null)
        // Respect Android's supplied app directory (and isolated test contexts). The two
        // legacy aliases name the same pack; probing them as extra roots repeats scans
        // and escapes an explicitly overridden Context into the user's real data.
        return buildList {
            if (externalDir != null) add(File(externalDir, "data"))
            else {
                add(File("/sdcard/Android/data/com.example.myapplication/files/data"))
                add(File("/storage/emulated/0/Android/data/com.example.myapplication/files/data"))
            }
            add(File(context.filesDir, "data"))
        }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
    }

    /** Candidate app-data roots shared by read-only artifact discovery and database opening. */
    fun dataDirectories(context: Context): List<File> = dataDirs(context)

    /** Presence check for setup; call on a worker thread, as with all artifact discovery. */
    fun hasInstalledContent(context: Context): Boolean =
        InstalledContentDiscovery.hasContent(dataDirs(context))

    private fun findExisting(context: Context, relativePaths: List<String>): File? {
        for (dir in dataDirs(context)) {
            for (relativePath in relativePaths) {
                val file = File(dir, relativePath)
                if (file.exists()) return file
            }
        }
        return null
    }

    fun getSourceDir(context: Context, sourceFolder: String): File {
        return dataDirs(context)
            .map { File(it, sourceFolder) }
            .filter { it.exists() }
            .maxByOrNull { dir ->
                (dir.listFiles()?.size ?: 0) +
                    if (File(dir, "images").exists()) 10_000 else 0 +
                    if (File(dir, "Images").exists()) 10_000 else 0 +
                    if (File(dir, "static").exists()) 5_000 else 0 +
                    if (File(dir, "base").exists()) 2_000 else 0
            }
            ?: File(getDataDir(context), sourceFolder)
    }

    private fun openReadOnly(file: File): SQLiteDatabase? {
        return if (file.exists()) {
            try {
                SQLiteDatabase.openDatabase(
                    file.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to open database: ${file.name}", e)
                null
            }
        } else {
            Log.w(TAG, "Database file does not exist: ${file.absolutePath}")
            null
        }
    }

    @Synchronized
    fun getAmbossDb(context: Context): SQLiteDatabase? {
        if (ambossDb?.isOpen == true) return ambossDb
        val file = findExisting(context, listOf("amboss/amboss.db", "amboss/amboss-2025.db"))
            ?: File(getDataDir(context), "amboss/amboss.db")
        ambossDb = openReadOnly(file)
        return ambossDb
    }

    @Synchronized
    fun getUtdDb(context: Context): SQLiteDatabase? {
        if (utdDb?.isOpen == true) return utdDb
        val file = findExisting(context, listOf("uptodate/utd_content.db", "uptodate/utdasset_decrypted.sqlite"))
            ?: File(getDataDir(context), "uptodate/utd_content.db")
        utdDb = openReadOnly(file)
        return utdDb
    }

    /**
     * The encrypted UTD bundle (`utdasset.sqlite`): `topic_asset` / `graphic_asset` /
     * `other_asset`. Read on demand and decrypted via [com.example.myapplication.crypto.UtdCrypto]
     * so we ship the 3 GB encrypted DB instead of the 7.7 GB pre-decrypted one.
     */
    @Synchronized
    fun getUtdAssetDb(context: Context): SQLiteDatabase? {
        if (utdAssetDb?.isOpen == true) return utdAssetDb
        val file = findExisting(context, listOf("uptodate/utdasset.sqlite"))
            ?: File(getDataDir(context), "uptodate/utdasset.sqlite")
        utdAssetDb = openReadOnly(file)
        return utdAssetDb
    }

    @Synchronized
    fun getUtdIndexDb(context: Context): SQLiteDatabase? {
        if (utdIndexDb?.isOpen == true) return utdIndexDb
        val file = findExisting(context, listOf("uptodate/unidex.en.sqlite"))
            ?: File(getDataDir(context), "uptodate/unidex.en.sqlite")
        utdIndexDb = openReadOnly(file)
        return utdIndexDb
    }

    /** UpToDate hierarchical table of contents (specialty → topic tree). */
    @Synchronized
    fun getUtdTocDb(context: Context): SQLiteDatabase? {
        if (utdTocDb?.isOpen == true) return utdTocDb
        val file = findExisting(context, listOf("uptodate/utdtoc.db")) ?: return null
        utdTocDb = openReadOnly(file)
        return utdTocDb
    }

    @Synchronized
    fun getDrugsDb(context: Context): SQLiteDatabase? {
        if (drugsDb?.isOpen == true) return drugsDb
        val file = findExisting(context, listOf("drugs/drug_reference.sqlite", "drug_reference.sqlite"))
            ?: File(getDataDir(context), "drugs/drug_reference.sqlite")
        drugsDb = openReadOnly(file)
        return drugsDb
    }

    @Synchronized
    fun getGlossaryDb(context: Context): SQLiteDatabase? {
        if (glossaryDb?.isOpen == true) return glossaryDb
        val file = findExisting(context, listOf("glossary/glossary.db", "glossary.db"))
            ?: File(getDataDir(context), "glossary/glossary.db")
        glossaryDb = openReadOnly(file)
        return glossaryDb
    }

    @Synchronized
    fun getConceptLinksDb(context: Context): SQLiteDatabase? {
        if (conceptLinksDb?.isOpen == true) return conceptLinksDb
        val file = findExisting(context, listOf("glossary/concept_links.sqlite", "concept_links.sqlite"))
            ?: File(getDataDir(context), "glossary/concept_links.sqlite")
        conceptLinksDb = openReadOnly(file)
        return conceptLinksDb
    }

    fun qbankRelativePaths(bank: String): List<String> {
        return when (bank.lowercase()) {
            "step1" -> listOf(
                "qbank/step1/uworldSTEP1-2026-march.db",
                "uworld/STEP-1-2026-march/uworldSTEP1-2026-march.db"
            )
            "step3" -> listOf(
                "qbank/step3/uworldSTEP3-2026-march.db",
                "uworld/STEP3-2026-march/uworldSTEP3-2026-march.db"
            )
            "step2" -> listOf(
                "qbank/step2/uworldSTEP2-2026-march.db",
                "uworld/STEP2-2026-march/uworldSTEP2-2026-march.db",
                "qbank/uworld.db"
            )
            else -> emptyList()
        }
    }

    fun getQbankFile(context: Context, bank: String): File? {
        val key = bank.lowercase()
        // Dynamic: the single *.db inside qbank/<key>/ — handles UWorld, the AMBOSS
        // qbanks (filenames with spaces), and any newer bank dropped in by folder name.
        for (dir in dataDirs(context)) {
            val bankDir = File(dir, "qbank/$key")
            if (bankDir.isDirectory) {
                bankDir.listFiles()
                    ?.firstOrNull { it.isFile && it.extension.equals("db", ignoreCase = true) }
                    ?.let { return it }
            }
        }
        return findExisting(context, qbankRelativePaths(key))
    }

    /** Every qbank bank present on device (a `qbank/<key>/` folder holding a `.db`). */
    fun discoverQbankKeys(context: Context): List<String> {
        val keys = LinkedHashSet<String>()
        for (dir in dataDirs(context)) {
            File(dir, "qbank").listFiles()?.forEach { sub ->
                if (sub.isDirectory &&
                    sub.listFiles()?.any { it.isFile && it.extension.equals("db", ignoreCase = true) } == true
                ) keys.add(sub.name.lowercase())
            }
        }
        // Friendly, stable order: UWorld steps, then AMBOSS, then anything else.
        return keys.sortedWith(
            compareBy({ if (it.startsWith("step")) 0 else if (it.startsWith("amboss")) 1 else 2 }, { it })
        )
    }

    fun getQbankMediaDir(context: Context, bank: String): File {
        val dbFile = getQbankFile(context, bank)
        val bankDir = dbFile?.parentFile
        val candidates = listOfNotNull(
            bankDir?.let { File(it, "media") },
            bankDir?.let { File(it, "media-E") },
            File(getDataDir(context), "qbank/${bank.lowercase()}/media"),
            File(getDataDir(context), "qbank/${bank.lowercase()}/media-E")
        )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    private fun qbankMediaDirectories(context: Context, bank: String): List<File> {
        val key = bank.lowercase()
        val directories = LinkedHashSet<File>()
        getQbankFile(context, key)?.parentFile?.let { parent ->
            directories += File(parent, "media")
            directories += File(parent, "media-E")
        }
        for (root in dataDirs(context)) {
            directories += File(root, "qbank/$key/media")
            directories += File(root, "qbank/$key/media-E")
            if (key.startsWith("amboss")) {
                File(root, "qbank").listFiles()?.forEach { sibling ->
                    if (sibling.isDirectory && sibling.name.startsWith("amboss", ignoreCase = true)) {
                        directories += File(sibling, "media")
                        directories += File(sibling, "media-E")
                    }
                }
            }
        }
        return directories.toList()
    }

    /** Resolve one exact shipped asset to a WebView-safe local URL. */
    fun resolveQbankMediaUrl(context: Context, bank: String, name: String): String? {
        if (!QbankMediaPathResolver.isSafeName(name) ||
            !bank.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}"))) return null
        fun locate(): File? {
            val primary = qbankMediaDirectories(context, bank)
            val shared = if (bank.startsWith("amboss", ignoreCase = true)) {
                dataDirs(context).flatMap { listOf(File(it, "amboss/Images"), File(it, "amboss/images")) }
            } else emptyList()
            for (directories in listOf(primary, shared)) {
                for (candidate in listOf(name, "highresdefault_$name")) {
                    for (directory in directories) {
                        QbankMediaPathResolver.resolve(candidate, listOf(directory), emptyList())?.let { return it }
                    }
                }
            }
            return null
        }
        return try {
            val lease = (context as? MediaReadContext)?.reader
            val file = if (lease != null) lease.resolve(bank, name, ::locate) else locate()?.also {
                if (!QbankMediaAssetCache.recognizedHeader(it)) throw com.example.myapplication.crypto.ContentFailure(
                    com.example.myapplication.crypto.ContentCode.REQUIRED, com.example.myapplication.crypto.ContentNeed.QBANK)
            }
            file?.let { Uri.fromFile(it).toString() }
        } catch (_: java.io.IOException) { throw com.example.myapplication.crypto.ContentFailure(com.example.myapplication.crypto.ContentCode.IO) }
        catch (_: SecurityException) { throw com.example.myapplication.crypto.ContentFailure(com.example.myapplication.crypto.ContentCode.IO) }
    }

    @Synchronized
    fun getQbankDb(context: Context, bank: String = "step2"): SQLiteDatabase? {
        val key = bank.lowercase()
        qbankDbs[key]?.let { if (it.isOpen) return it }
        val file = getQbankFile(context, key) ?: return null
        val db = openReadOnly(file)
        if (db != null) qbankDbs[key] = db
        return db
    }

    @Synchronized
    fun getGlobalSearchDb(context: Context): SQLiteDatabase? {
        if (globalSearchDb?.isOpen == true) return globalSearchDb
        val file = findExisting(context, listOf("search/global_search.sqlite", "global_search.sqlite"))
            ?: File(getDataDir(context), "search/global_search.sqlite")
        globalSearchDb = openReadOnly(file)
        return globalSearchDb
    }

    @Synchronized
    fun getFirstAidDb(context: Context): SQLiteDatabase? {
        if (firstAidDb?.isOpen == true) return firstAidDb
        val file = findExisting(context, listOf("firstaid/firstaid_index.sqlite", "firstaid_index.sqlite"))
            ?: File(getDataDir(context), "firstaid/firstaid_index.sqlite")
        firstAidDb = openReadOnly(file)
        return firstAidDb
    }

    @Synchronized
    fun getUtdGraphicsDb(context: Context): SQLiteDatabase? {
        if (utdGraphicsDb?.isOpen == true) return utdGraphicsDb
        val file = findExisting(context, listOf("uptodate/utd_graphic_index.sqlite", "uptodate/utd_graphics.db", "utd_graphic_index.sqlite"))
            ?: File(getDataDir(context), "uptodate/utd_graphic_index.sqlite")
        utdGraphicsDb = openReadOnly(file)
        return utdGraphicsDb
    }

    @Synchronized
    fun getBookChapterDb(context: Context): SQLiteDatabase? {
        if (bookChapterDb?.isOpen == true) return bookChapterDb
        val file = findExisting(context, listOf("library/book_chapter_index.sqlite", "book_chapter_index.sqlite"))
            ?: File(getDataDir(context), "library/book_chapter_index.sqlite")
        bookChapterDb = openReadOnly(file)
        return bookChapterDb
    }

    fun getLibraryBooksDir(context: Context): File {
        val candidates = dataDirs(context)
            .flatMap { listOf(File(it, "library/books"), File(it, "books"), File(it, "library")) }
            .distinctBy { it.absolutePath }

        return candidates
            .filter { it.exists() }
            .maxByOrNull { dir ->
                val pdfCount = runCatching {
                    dir.walkTopDown()
                        .maxDepth(4)
                        .count { it.isFile && it.extension.equals("pdf", ignoreCase = true) }
                }.getOrDefault(0)
                (pdfCount * 100) +
                    if (dir.name.equals("books", ignoreCase = true)) 20 else 0 +
                    if (dir.absolutePath.contains("/library/books") || dir.absolutePath.contains("\\library\\books")) 10 else 0
            }
            ?: File(getDataDir(context), "library/books")
    }

    @Synchronized
    fun getLexiCalcDb(context: Context): SQLiteDatabase? {
        if (lexiCalcDb?.isOpen == true) return lexiCalcDb
        val file = findExisting(context, listOf("lexi/calc/calc.sqlite", "Lexi/calc/calc.sqlite"))
            ?: File(getDataDir(context), "lexi/calc/calc.sqlite")
        lexiCalcDb = openReadOnly(file)
        return lexiCalcDb
    }

    fun getMdCalcCatalogFile(context: Context): File? {
        return findExisting(
            context,
            listOf(
                "WSA/mdcalc-live/catalog/mdcalc-live-catalog.compact.json",
                "wsa/mdcalc-live/catalog/mdcalc-live-catalog.compact.json",
                "calculators/mdcalc-live-catalog.compact.json"
            )
        )
    }

    @Synchronized
    fun getReferenceLookupDb(context: Context): SQLiteDatabase? {
        if (referenceLookupDb?.isOpen == true) return referenceLookupDb
        val file = findExisting(context, listOf("reference/reference_lookup.sqlite", "reference_lookup.sqlite"))
            ?: File(getDataDir(context), "reference/reference_lookup.sqlite")
        referenceLookupDb = openReadOnly(file)
        return referenceLookupDb
    }

    /** Title-level UMLS concept tags per doc (source, source_id, cui) — drives Related content. */
    @Synchronized
    fun getContentConceptsDb(context: Context): SQLiteDatabase? {
        if (contentConceptsDb?.isOpen == true) return contentConceptsDb
        val file = findExisting(context, listOf("concepts/content_concepts.sqlite", "content_concepts.sqlite"))
            ?: File(getDataDir(context), "concepts/content_concepts.sqlite")
        contentConceptsDb = openReadOnly(file)
        return contentConceptsDb
    }

    /** Body-text UMLS concept tags (broader coverage) — Related-content fallback. */
    @Synchronized
    fun getParagraphConceptsDb(context: Context): SQLiteDatabase? {
        if (paragraphConceptsDb?.isOpen == true) return paragraphConceptsDb
        val file = findExisting(context, listOf("concepts/paragraph_concepts.sqlite", "paragraph_concepts.sqlite"))
            ?: File(getDataDir(context), "concepts/paragraph_concepts.sqlite")
        paragraphConceptsDb = openReadOnly(file)
        return paragraphConceptsDb
    }

    /** Trimmed UMLS (concepts, terms+FTS, ICD/SNOMED codes, definitions, scan vocab). */
    @Synchronized
    fun getUmlsDb(context: Context): SQLiteDatabase? {
        if (umlsDb?.isOpen == true) return umlsDb
        val file = findExisting(context, listOf("umls/umls_lite.sqlite", "umls_lite.sqlite"))
            ?: File(getDataDir(context), "umls/umls_lite.sqlite")
        umlsDb = openReadOnly(file)
        return umlsDb
    }

    /** UWorld reference library (Docs/TOC/Images), v2-crypto. Globs the single .db
     *  inside uworld-library/ so the bundle's dated filename doesn't need hardcoding. */
    @Synchronized
    fun getUworldLibraryDb(context: Context): SQLiteDatabase? {
        if (uworldLibraryDb?.isOpen == true) return uworldLibraryDb
        val file = dataDirs(context).asSequence()
            .map { File(it, "uworld-library") }
            .filter { it.isDirectory }
            .mapNotNull { dir -> dir.listFiles()?.firstOrNull { it.isFile && it.extension.equals("db", true) } }
            .firstOrNull()
            ?: findExisting(context, listOf("uworld-library/uworldstep1library-March-2026.db"))
            ?: File(getDataDir(context), "uworld-library/uworldstep1library-March-2026.db")
        uworldLibraryDb = openReadOnly(file)
        return uworldLibraryDb
    }

    /** Clinic Consult disease reference (diseases / algorithms / images_json), source "diseases". */
    @Synchronized
    fun getDiseaseRefDb(context: Context): SQLiteDatabase? {
        if (diseaseRefDb?.isOpen == true) return diseaseRefDb
        val file = findExisting(context, listOf(
            "cliniccons/cliniccons_disease_reference.sqlite",
            "diseases/cliniccons_disease_reference.sqlite",
            "cliniccons_disease_reference.sqlite"
        )) ?: File(getDataDir(context), "cliniccons/cliniccons_disease_reference.sqlite")
        diseaseRefDb = openReadOnly(file)
        return diseaseRefDb
    }

    /** Directory holding the Clinic Consult algorithm JPGs (cliniccons/img/<file>.jpg). */
    fun getCliniconsImageDir(context: Context): File {
        return dataDirs(context)
            .map { File(it, "cliniccons/img") }
            .firstOrNull { it.isDirectory }
            ?: File(getDataDir(context), "cliniccons/img")
    }

    /** Resolve a single Clinic Consult image file by its index filename. */
    fun getCliniconsImageFile(context: Context, filename: String): File? {
        val name = File(filename).name
        if (name.isBlank()) return null
        val direct = File(getCliniconsImageDir(context), name)
        if (direct.exists()) return direct
        // Tolerate the dir living at cliniccons/ (no img/) on older bundles.
        for (dir in dataDirs(context)) {
            val alt = File(dir, "cliniccons/$name")
            if (alt.exists()) return alt
        }
        return null
    }

    /** Directory holding the ACLS algorithm poster images (acls/img/<algo-id>.jpg). */
    fun getAclsImageDir(context: Context): File {
        return dataDirs(context)
            .map { File(it, "acls/img") }
            .firstOrNull { it.isDirectory }
            ?: File(getDataDir(context), "acls/img")
    }

    /** Resolve the poster image for an algorithm id (e.g. "cardiac-arrest"), if bundled. */
    fun getAclsImageFile(context: Context, algoId: String): File? {
        val name = File(algoId).name
        if (name.isBlank()) return null
        val dir = getAclsImageDir(context)
        for (ext in listOf(".jpg", ".jpeg", ".png")) {
            val f = File(dir, "$name$ext")
            if (f.exists()) return f
        }
        return null
    }

    /** The bundled AHA provider manuals (PDFs) shipped alongside the ACLS module. */
    fun getAclsManuals(context: Context): List<File> {
        val dir = dataDirs(context).map { File(it, "acls") }.firstOrNull { it.isDirectory }
            ?: File(getDataDir(context), "acls")
        return dir.listFiles { f -> f.isFile && f.name.lowercase().endsWith(".pdf") }
            ?.sortedBy { it.name } ?: emptyList()
    }

    /**
     * Releases SQLite inodes and data-derived catalogs around an import, download, or offload.
     * Calling this both before and after a mutation is intentional and idempotent.
     */
    fun invalidateArtifactState() {
        closeAll()
        QbankMediaPathResolver.invalidate()
        SearchService.invalidateCaches()
    }

    @Synchronized
    fun closeAll() {
        try {
            ambossDb?.close()
            utdDb?.close()
            utdAssetDb?.close()
            utdIndexDb?.close()
            utdTocDb?.close()
            drugsDb?.close()
            glossaryDb?.close()
            conceptLinksDb?.close()
            qbankDbs.values.forEach { it.close() }
            globalSearchDb?.close()
            firstAidDb?.close()
            utdGraphicsDb?.close()
            bookChapterDb?.close()
            lexiCalcDb?.close()
            referenceLookupDb?.close()
            contentConceptsDb?.close()
            paragraphConceptsDb?.close()
            umlsDb?.close()
            uworldLibraryDb?.close()
            diseaseRefDb?.close()
        } catch (e: Exception) {
            Log.e(TAG, "Error closing databases", e)
        } finally {
            ambossDb = null
            utdDb = null
            utdAssetDb = null
            utdIndexDb = null
            utdTocDb = null
            drugsDb = null
            glossaryDb = null
            conceptLinksDb = null
            qbankDbs.clear()
            globalSearchDb = null
            firstAidDb = null
            utdGraphicsDb = null
            bookChapterDb = null
            lexiCalcDb = null
            referenceLookupDb = null
            contentConceptsDb = null
            paragraphConceptsDb = null
            umlsDb = null
            uworldLibraryDb = null
            diseaseRefDb = null
        }
    }
}

/** Fetch a pack text cell without placing a large value in a single Android CursorWindow. */
internal fun SQLiteDatabase.contentCell(table: String, column: String, idColumn: String, id: String): String? = try {
    boundedContentCell(table, column, idColumn, id)
} catch (_: android.database.sqlite.SQLiteException) {
    throw com.example.myapplication.crypto.ContentFailure(com.example.myapplication.crypto.ContentCode.IO)
}

private fun SQLiteDatabase.boundedContentCell(table: String, column: String, idColumn: String, id: String): String? {
    require(table in setOf("Docs", "topic_content", "topic_asset", "graphic_asset", "Questions", "Answers"))
    require(column in setOf("doc", "content", "payload", "question", "question_html", "explanation", "explanation_html", "answerText", "answer_html"))
    require(idColumn == "id")
    val source = "CAST($column AS BLOB)"
    val where = " FROM $table WHERE $idColumn = ?"
    val size = rawQuery("SELECT length($source)$where", arrayOf(id)).use {
        if (!it.moveToFirst() || it.isNull(0)) return null
        it.getLong(0)
    }
    if (size !in 0..(46L * 1024 * 1024)) throw com.example.myapplication.crypto.ContentFailure(com.example.myapplication.crypto.ContentCode.FORMAT)
    if (size == 0L) return ""
    val output = ByteArray(size.toInt())
    var offset = 0
    while (offset < output.size) {
        val requested = minOf(256 * 1024, output.size - offset)
        val part = rawQuery("SELECT substr($source, ?, ?)$where", arrayOf((offset + 1).toString(), requested.toString(), id)).use {
            if (!it.moveToFirst()) throw com.example.myapplication.crypto.ContentFailure(com.example.myapplication.crypto.ContentCode.IO)
            it.getBlob(0)
        }
        if (part.size != requested) throw com.example.myapplication.crypto.ContentFailure(com.example.myapplication.crypto.ContentCode.IO)
        part.copyInto(output, offset)
        offset += requested
    }
    return try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(output)).toString() }
    catch (_: java.nio.charset.CharacterCodingException) { throw com.example.myapplication.crypto.ContentFailure(com.example.myapplication.crypto.ContentCode.FORMAT) }
    finally { output.fill(0) }
}
