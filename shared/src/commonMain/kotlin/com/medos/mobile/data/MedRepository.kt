package com.medos.mobile.data

import com.medos.mobile.data.packs.PackTableInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Data contract between the UI and whatever backs it.
 *
 * The app ships no medical data. Every row the UI shows comes from a pack the user imported
 * (see docs/PLAN.md, phase 6). Until a pack is installed the repository is empty and the screens
 * say so — no placeholder or demo content is ever fabricated here.
 */

data class GlossaryEntry(val term: String, val definition: String)

/**
 * One section of an article. [images] are absolute paths to sibling media inside the installed
 * pack, resolved when the document is loaded; they are empty when the source HTML has no images or
 * the files are missing. Keeping them on the section means a figure stays next to the text that
 * referenced it instead of being dumped at the end of the article.
 */
data class ReaderSection(val heading: String, val body: String, val images: List<String> = emptyList())

data class ReaderDocument(val id: String, val title: String, val subtitle: String, val sections: List<ReaderSection>)

/** One article on a Clinical shelf, from an installed pack. */
data class ClinicalArticle(
    /** Reader id: `utd:<id>`, `lib:<pack>:<doc>` or `drug:<id>`. */
    val id: String,
    val source: ClinicalSource,
    /** The system/subject folder the source's own TOC puts this article in. */
    val system: String,
    val title: String,
    val subtitle: String,
    /** Route passed to the app shell when the row is tapped. */
    val route: String,
)

/**
 * A clinical shelf. Sources come from the installed packs, so this is a value (not a fixed enum):
 * an unknown vendor pack gets its own shelf with the pack's own title instead of being dropped.
 */
data class ClinicalSource(
    /** Stable id for tabs and selection, derived from the pack that supplied the articles. */
    val key: String,
    val label: String,
    /** Short label for the narrow shelf row. */
    val shortLabel: String = label.take(12),
    /**
     * False for a derived duplicate shelf (e.g. "UpToDate P"). The articles, search hits and deep
     * links still exist; only the visible clinical tab is hidden.
     */
    val visibleTab: Boolean = true,
) {
    companion object {
        val UpToDate = ClinicalSource("utd", "UpToDate", "UTD")
        val Amboss = ClinicalSource("amboss", "AMBOSS", "AMBOSS")
        val UWorld = ClinicalSource("uworld", "UWorld", "UWORLD")
        val Drugs = ClinicalSource("drugs", "Drug Reference", "DRUGS")
    }
}

/**
 * A dose rule extracted verbatim from the drug reference. [reviewStatus] and [rxReady] carry the
 * source's own review flags so the UI can mark unreviewed doses as unconfirmed (safety gate).
 */
data class RealDoseRule(
    val indication: String,
    val fixedMg: Double?,
    val perKgLowMg: Double?,
    val perKgHighMg: Double?,
    val doseUnit: String,
    val doseBasis: String?,
    val divisionsPerDay: Double?,
    val frequencyCode: String?,
    val maxPerDayMg: Double?,
    val maxPerDoseMg: Double?,
    val maxPerKgDayMg: Double?,
    val maxPerKgDoseMg: Double?,
    val minAgeYears: Double?,
    val maxAgeYears: Double?,
    val maxWeightKg: Double?,
    val route: String?,
    val population: String,
    val reviewStatus: String,
    val rxReady: Boolean,
    val sourceName: String?,
    /** Upper bound of a source dose range; [fixedMg] is its lower bound. */
    val fixedHighMg: Double? = null,
    /** The source's own dosing text for this rule, verbatim. */
    val notes: String? = null,
)
data class RealRenalAdjust(val crclMin: Double?, val crclMax: Double?, val factor: Double?, val text: String)
data class RealDrug(
    val drugId: Int, val name: String, val drugClass: String,
    val rules: List<RealDoseRule>, val renal: List<RealRenalAdjust>,
    val interactions: List<String>, val source: String,
)

/** A search result from imported content; [route] is the screen it opens. */
data class SearchHit(
    val title: String, val kind: String, val summary: String,
    val source: Source, val route: String,
)

/** One bounded diagnostic event from a repository load. Defaults keep diagnostics entirely optional. */
data class RepoDiagnostic(
    val event: String,
    val target: String = "-",
    val kv: String = "-",
    val durMs: Long = -1L,
    val out: String = Diagnostics.Out.OK,
    val reason: String = Diagnostics.Reason.NONE,
)

interface MedRepository {
    /**
     * Bumped every time the installed packs change. The UI keeps one snapshot of the heavy lists
     * (documents, drugs, subjects) and reloads it when this changes, so an import is visible
     * immediately instead of after the next app start.
     */
    val changes: StateFlow<Int>

    /** Install an optional sink; repositories without instrumentation simply ignore it. */
    fun setDiagnosticSink(sink: ((RepoDiagnostic) -> Unit)?) {}

    /** Emit one event to the installed sink. No-op for the empty repository and in previews. */
    fun diagnostic(event: RepoDiagnostic) {}

    /** Number of indexed glossary terms, 0 when no pack is installed. */
    fun glossaryCount(): Int

    /**
     * FTS5 MATCH first, single LIKE fallback if FTS is unavailable or returns nothing.
     * Empty query returns every term in alphabetical order.
     */
    fun searchGlossary(query: String): List<GlossaryEntry>

    /** Full document body for the reader, or null if the id is unknown. */
    fun document(id: String): ReaderDocument?

    /**
     * Conditions from the installed disease reference (the `cliniccons_disease_reference` pack),
     * narrowed by disease name or one of its aliases. Empty query returns the whole condition list.
     * A device without that pack gets an empty list — nothing is invented here.
     */
    fun diseaseDocuments(query: String = ""): List<ReaderDocument> = emptyList()

    /**
     * DDx topics from an installed `ddx.v1` pack. Bodies come from the same database, on demand, via
     * [document]. A device without that pack gets an empty list — no differentials are invented.
     */
    fun ddxTopics(query: String = ""): List<ReaderDocument> = emptyList()

    /** UpToDate pathways from an installed `pathways`/`pathway_graph` database. */
    fun pathwayTopics(query: String = ""): List<ReaderDocument> = emptyList()

    /** Sanford topics from an installed drug database that really has a `sanford_topics` table. */
    fun sanfordTopics(query: String = ""): List<ReaderDocument> = emptyList()

    /** Every reader document available from the installed packs. */
    fun allDocuments(): List<ReaderDocument>

    /** Articles for the Clinical shelves, with the source's own system folders. */
    fun clinicalArticles(): List<ClinicalArticle>

    /** A short, verbatim definition from the installed glossary, or null when there is none. */
    fun glossaryDefinition(term: String): String?

    /**
     * Display identities of every drug (id, name, class, source) with NO dosing rules, renal data or
     * interactions. Cheap enough for startup; dosing screens must use [realDrugs] and gate on the
     * live rules read. Never serve a dose from this list.
     */
    fun drugIdentities(): List<RealDrug> = realDrugs()

    /** Drugs with verbatim dosing rules from the installed drug pack. */
    fun realDrugs(): List<RealDrug>

    /**
     * One drug with its verbatim rules, renal adjustments and interactions, read by id alone.
     * Detail screens use this instead of [realDrugs] so opening a monograph never loads the whole
     * pack. The default keeps lightweight implementations working; the SQLite repository overrides
     * it with a targeted, id-filtered query.
     */
    fun drugDetail(id: Int): RealDrug? = realDrugs().firstOrNull { it.drugId == id }

    /**
     * Which search sources are installed AND readable on this device. Search itself hides
     * unopenable sources so it never shows ghost hits; this exposes the same gate to the UI, which
     * can then say *why* a term found nothing instead of leaving the user guessing.
     */
    fun searchSourceHealth(): List<Pair<String, Boolean>> = emptyList()

    /** Cross-content search over imported content. */
    fun search(query: String): List<SearchHit>

    /**
     * Every question bank on this device, each with the source's own subjects and systems and
     * real question counts. A bank is one question database inside a pack.
     */
    fun quizBanks(): List<QuizBank>

    /**
     * Verbatim questions of one bank, narrowed to one subject and/or one system when given, in the
     * bank's own id order. Answers and explanations come with them. [limit]/[offset] page the bank:
     * a 40-question block must not decrypt a 3,659-question bank before it can show its first frame.
     * [questionIds] selects an explicit set (an empty set means none) for redo, wrong-answer and
     * flashcard views; those callers must not read the whole bank to pick a handful of rows.
     */
    fun quizQuestions(
        bankId: Int, subjectId: Int? = null, systemId: Int? = null,
        limit: Int = Int.MAX_VALUE, subjectIds: Set<Int>? = null,
        offset: Int = 0, questionIds: Set<Int>? = null,
    ): List<QuizQuestion>

    /**
     * What is installed: manifest counts, integrity checks, size and the one canonical fingerprint
     * published by the app. Passed in, never recomputed here, so identities, status and caches share
     * a single key. Cached by fingerprint on the repository and invalidated on every install.
     */
    fun dataStatus(fingerprint: String = ""): DataStatus

    /**
     * Every readable table of one installed pack, grouped by the database file it lives in.
     *
     * This is how content whose screens are not written yet stays reachable: nothing a pack
     * contains is unreachable, and every row can be read exactly as the source stored it.
     */
    fun packTables(packId: String): List<PackTableRef>

    /**
     * Every SQLite file discovered in installed packs, with its own table names and row counts.
     * Metadata only: this index is what lets a database whose schema we do not have a reader for
     * still be found and inspected, without any `data:`/`table:`/`file:` row browser.
     */
    fun genericDbIndex(): List<GenericDbRef> = emptyList()

    /** One page of rows from a pack table, read verbatim. Null when the pack or table is gone. */
    fun tablePage(packId: String, relPath: String, table: String, offset: Int, limit: Int): TablePage?

    /**
     * Every file the pack's manifest lists. Packs carry more than SQLite — PDFs, EPUBs, images,
     * audio, 3-D models — and this is how that content stays reachable too.
     */
    fun packFiles(packId: String): List<PackFileRef>

    /**
     * The first [limit] bytes of a text file in a pack, decoded as UTF-8, or null when the file is
     * missing or is not text. Binary content is never decoded into the UI.
     */
    fun packText(packId: String, relPath: String, limit: Int = 400_000): String?

    /**
     * Drop any cached state after packs are installed or removed, so the next query sees the new
     * files. Repositories that hold nothing open do not need to override this.
     */
    fun invalidate() {}

    /**
     * Drop cached state belonging to one installed pack after a fresh install or replacement. The
     * default is a full invalidation; repositories with per-pack connections or media indexes can
     * narrow it. Unlike [invalidate] this does NOT publish a global change: a report read is not an
     * installed-pack change, and the import flow publishes that separately when it is real.
     */
    fun invalidatePack(packId: String) { invalidate() }
}

/** A table inside an installed pack. [rows] comes from the pack's manifest. */
data class PackTableRef(
    val packId: String, val packTitle: String,
    val relPath: String, val table: String, val rows: Int?,
)

/**
 * Metadata for one database found in an installed pack. [tables] and [bytes] come from the pack's
 * own manifest when it has them, otherwise from a bounded read of the file's `sqlite_master`.
 * [knownSchema] is true only when its tables genuinely match a reader we already ship. Search
 * feeds match a schema but are deliberately not readers. [schemaKind] is the registry role matched
 * at import/read time; empty only for an older fixture, never for a newly examined database.
 */
data class GenericDbRef(
    val packId: String, val packTitle: String, val relPath: String,
    val bytes: Long, val tables: List<PackTableInfo>,
    val knownSchema: Boolean = false,
    val schemaKind: String = "",
) {
    val fileName: String get() = relPath.substringAfterLast('/')
}

/** What a file in a pack is, from its extension: enough to pick an icon and an opener. */
enum class PackEntryKind { Database, Image, Pdf, Epub, Audio, Video, Model, Text, Data, Archive, Other }

/** One file of a pack, as its manifest lists it. */
data class PackFileRef(
    val packId: String, val packTitle: String,
    val path: String, val bytes: Long, val kind: PackEntryKind,
) {
    val name: String get() = path.substringAfterLast('/')
    val folder: String get() = path.substringBeforeLast('/', "")
}

/** The kind of file [path] is, judged only by its extension. */
fun packEntryKind(path: String): PackEntryKind {
    val ext = path.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "sqlite", "sqlite3", "db" -> PackEntryKind.Database
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "svg" -> PackEntryKind.Image
        "pdf" -> PackEntryKind.Pdf
        "epub", "mobi", "azw3" -> PackEntryKind.Epub
        "mp3", "m4a", "aac", "ogg", "wav", "opus" -> PackEntryKind.Audio
        "mp4", "mkv", "webm", "mov" -> PackEntryKind.Video
        "glb", "gltf", "obj", "stl" -> PackEntryKind.Model
        "txt", "md" -> PackEntryKind.Text
        "json", "html", "htm", "csv", "tsv", "xml", "yaml", "yml", "log" -> PackEntryKind.Data
        "zip", "gz", "tar", "7z" -> PackEntryKind.Archive
        else -> PackEntryKind.Other
    }
}

/** Rows as text, with the column names the source table declares. */
data class TablePage(
    val columns: List<String>, val rows: List<List<String?>>,
    val offset: Int, val total: Int?,
) {
    val hasMore: Boolean get() = total != null && offset + rows.size < total
}

/**
 * Repository with nothing installed. Used until the user imports a pack; every query returns an
 * empty result so the UI can render its empty state instead of inventing content.
 */
object EmptyMedRepository : MedRepository {
    override val changes: StateFlow<Int> = MutableStateFlow(0)

    override fun glossaryCount(): Int = 0
    override fun searchGlossary(query: String): List<GlossaryEntry> = emptyList()
    override fun document(id: String): ReaderDocument? = null
    override fun allDocuments(): List<ReaderDocument> = emptyList()
    override fun clinicalArticles(): List<ClinicalArticle> = emptyList()
    override fun glossaryDefinition(term: String): String? = null
    override fun drugIdentities(): List<RealDrug> = emptyList()
    override fun realDrugs(): List<RealDrug> = emptyList()
    override fun drugDetail(id: Int): RealDrug? = null
    override fun searchSourceHealth(): List<Pair<String, Boolean>> = emptyList()
    override fun search(query: String): List<SearchHit> = emptyList()
    override fun quizBanks(): List<QuizBank> = emptyList()
    override fun quizQuestions(
        bankId: Int, subjectId: Int?, systemId: Int?, limit: Int, subjectIds: Set<Int>?,
        offset: Int, questionIds: Set<Int>?,
    ): List<QuizQuestion> = emptyList()
    override fun dataStatus(fingerprint: String): DataStatus = DataStatus()
    override fun packTables(packId: String): List<PackTableRef> = emptyList()
    override fun tablePage(packId: String, relPath: String, table: String, offset: Int, limit: Int): TablePage? = null
    override fun packFiles(packId: String): List<PackFileRef> = emptyList()
    override fun packText(packId: String, relPath: String, limit: Int): String? = null
}
