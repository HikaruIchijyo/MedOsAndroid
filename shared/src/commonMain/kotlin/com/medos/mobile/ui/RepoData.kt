package com.medos.mobile.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.medos.mobile.data.ClinicalArticle
import com.medos.mobile.data.DataStatus
import com.medos.mobile.data.Diagnostics
import com.medos.mobile.data.EmptyMedRepository
import com.medos.mobile.data.GenericDbRef
import com.medos.mobile.data.MedRepository
import com.medos.mobile.data.RepoDiagnostic
import com.medos.mobile.data.QuizBank
import com.medos.mobile.data.QuizSubject
import com.medos.mobile.data.QuizSystem
import com.medos.mobile.data.ReaderDocument
import com.medos.mobile.data.RealDrug
import com.medos.mobile.data.SearchHit
import com.medos.mobile.data.Source
import com.medos.mobile.data.calculatorCatalog
import com.medos.mobile.data.rowCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One snapshot of the heavy lists every screen needs: documents, drugs, question banks, the
 * glossary count and the integrity status.
 *
 * Those reads open SQLite files and parse tens of thousands of rows, so they used to run inside
 * composition and froze the screen while a tab was opening. Now they are loaded once on the IO
 * dispatcher and every screen reads the snapshot; an import bumps [MedRepository.changes] and the
 * snapshot reloads, so new content appears without restarting the app.
 *
 * Startup order matters and is deliberate:
 *  1. the last [RepoSnapshot] on disk is painted first (titles and counts, milliseconds);
 *  2. the live lists replace it;
 *  3. the integrity scan ([DataStatus]) runs last, because it walks every installed pack's
 *     manifest — that scan used to hold the first screen empty for seconds.
 */
@Stable
class RepoData(private val repo: MedRepository, private val cache: RepoSnapshotCache? = null) {

    var documents by mutableStateOf<List<ReaderDocument>>(emptyList())
        private set
    var clinicalArticles by mutableStateOf<List<ClinicalArticle>>(emptyList())
        private set
    var quizBanks by mutableStateOf<List<QuizBank>>(emptyList())
        private set
    var drugs by mutableStateOf<List<RealDrug>>(emptyList())
        private set
    /** Metadata for every installed SQLite file, including unknown-schema ones (see [GenericDbRef]). */
    var genericDbIndex by mutableStateOf<List<GenericDbRef>>(emptyList())
        private set
    var glossaryCount by mutableStateOf(0)
        private set
    var status by mutableStateOf(DataStatus())
        private set

    /** True once the content lists are readable (from the cache or from the packs). */
    var loaded by mutableStateOf(false)
        private set

    /**
     * True once the metadata scan of every SQLite file has landed. It opens each DB (sqlite_master
     * plus a bounded count), which costs seconds on a big install, so it runs in a LATER phase than
     * [loaded]: the pinned toolbar and browse screens paint as soon as the fast lists are ready.
     */
    var dbIndexLoaded by mutableStateOf(false)
        private set

    /** True once the integrity scan has finished; until then "no content" is not a safe answer. */
    var statusLoaded by mutableStateOf(false)
        private set

    /** Bumped after every reload, so one-shot work (the startup log line) runs once per snapshot. */
    var revision by mutableStateOf(0)
        private set

    /** Every subject across all banks, for totals in Library and Home. */
    val quizSubjectCount: Int get() = quizBanks.sumOf { it.subjects.size }
    val quizQuestionCount: Int get() = quizBanks.sumOf { it.questionCount }

    private var primed = false

    /** Paint the previous session's lists before the packs are opened. */
    private suspend fun prime() {
        if (primed) return
        primed = true
        val mark = Diagnostics.mark()
        val snapshot = withContext(Dispatchers.IO) { runCatching { cache?.read() }.getOrNull() }
        if (snapshot == null || snapshot.version != RepoSnapshot.VERSION) {
            repo.diagnostic(
                RepoDiagnostic(
                    "cache_prime", target = "snapshot",
                    kv = Diagnostics.sanitizeKv("hit" to false),
                    durMs = Diagnostics.elapsedMs(mark), out = Diagnostics.Out.SKIP,
                    reason = if (snapshot == null) Diagnostics.Reason.NO_PACK else Diagnostics.Reason.NONE,
                ),
            )
            return
        }
        if (snapshot.documents.isNotEmpty()) {
            documents = snapshot.documents.map { ReaderDocument(it.id, it.title, it.subtitle, emptyList()) }
        }
        if (snapshot.banks.isNotEmpty()) {
            quizBanks = snapshot.banks.map { b ->
                QuizBank(
                    id = b.id, name = b.name, packId = b.packId, questionCount = b.questionCount,
                    subjects = b.subjects.map { QuizSubject(it.id, it.name, it.sourceCount, it.questionCount, it.bankId) },
                    systems = b.systems.map { QuizSystem(it.id, it.name, it.questionCount) },
                    // Old snapshot files have no family; derive one from the name so a cached
                    // list is still grouped until the live read replaces it a moment later.
                    family = b.family.ifBlank { b.name.trim().split(Regex("\\s+")).firstOrNull().orEmpty() },
                    iconPath = b.iconPath,
                )
            }
        }
        glossaryCount = snapshot.glossaryCount
        if (documents.isNotEmpty() || quizBanks.isNotEmpty()) loaded = true
        repo.diagnostic(
            RepoDiagnostic(
                "cache_prime", target = "snapshot",
                kv = Diagnostics.sanitizeKv("hit" to true, "docs" to documents.size, "banks" to quizBanks.size),
                durMs = Diagnostics.elapsedMs(mark),
            ),
        )
    }

    suspend fun reload() {
        val reloadMark = Diagnostics.mark()
        repo.diagnostic(RepoDiagnostic("reload_begin", target = "repo"))
        prime()
        // Fast lists first: these are what Home, Library, Clinical and Q-Bank show. genericDbIndex()
        // is deliberately NOT in this batch — it opens every installed DB and held the toolbar and
        // browse screens empty for seconds (BUGFIX: startup phase split).
        val fastMark = Diagnostics.mark()
        withContext(Dispatchers.IO) {
            documents = repo.allDocuments()
            clinicalArticles = repo.clinicalArticles()
            quizBanks = repo.quizBanks()
            drugs = repo.realDrugs()
            glossaryCount = repo.glossaryCount()
        }
        loaded = true
        revision += 1
        repo.diagnostic(
            RepoDiagnostic(
                "load_fast", target = "snapshot",
                kv = Diagnostics.sanitizeKv(
                    "docs" to documents.size, "articles" to clinicalArticles.size,
                    "banks" to quizBanks.size, "drugs" to drugs.size, "glossary" to glossaryCount,
                ),
                durMs = Diagnostics.elapsedMs(fastMark),
            ),
        )
        val fastDone = Diagnostics.mark()
        withContext(Dispatchers.IO) { runCatching { cache?.write(currentSnapshot()) } }
        val gapMs = Diagnostics.elapsedMs(fastDone)
        repo.diagnostic(
            RepoDiagnostic(
                "load_gap", target = "snapshot",
                kv = Diagnostics.sanitizeKv("since_fast_ms" to gapMs), durMs = gapMs,
            ),
        )
        // Later phase: the DB metadata index. An empty list is safe until it lands — DB-dependent
        // gating (Tools, Sanford, DDx/Pathways evidence) simply appears a moment later. The bumped
        // revision refreshes composition with the real snapshot.
        val indexMark = Diagnostics.mark()
        genericDbIndex = withContext(Dispatchers.IO) { repo.genericDbIndex() }
        dbIndexLoaded = true
        revision += 1
        repo.diagnostic(
            RepoDiagnostic(
                "load_db_index", target = "snapshot",
                kv = Diagnostics.sanitizeKv("dbs" to genericDbIndex.size),
                durMs = Diagnostics.elapsedMs(indexMark),
            ),
        )
        // Integrity scan last: it reads every installed pack's manifest and must not delay the UI.
        val statusMark = Diagnostics.mark()
        status = withContext(Dispatchers.IO) { repo.dataStatus() }
        statusLoaded = true
        revision += 1
        repo.diagnostic(
            RepoDiagnostic(
                "load_status", target = "snapshot",
                kv = Diagnostics.sanitizeKv(
                    "installed" to status.installed, "rows" to status.rowCount,
                    "tests" to status.tests.size,
                ),
                durMs = Diagnostics.elapsedMs(statusMark),
                out = if (status.installed) Diagnostics.Out.OK else Diagnostics.Out.WARN,
                reason = if (status.installed) Diagnostics.Reason.NONE else Diagnostics.Reason.NO_PACK,
            ),
        )
        repo.diagnostic(
            RepoDiagnostic(
                "reload_done", target = "repo", durMs = Diagnostics.elapsedMs(reloadMark),
            ),
        )
    }

    private fun currentSnapshot() = RepoSnapshot(
        documents = documents.map { SnapshotDocument(it.id, it.title, it.subtitle) },
        banks = quizBanks.map { b ->
            SnapshotBank(
                id = b.id, name = b.name, packId = b.packId, questionCount = b.questionCount,
                subjects = b.subjects.map { SnapshotSubject(it.id, it.name, it.sourceCount, it.questionCount, it.bankId) },
                systems = b.systems.map { SnapshotSystem(it.id, it.name, it.questionCount) },
                family = b.family,
                iconPath = b.iconPath,
            )
        },
        glossaryCount = glossaryCount,
    )
}

private val EmptyRepoData = RepoData(EmptyMedRepository)

/** The current snapshot. Always provided by `MedApp`; the empty default keeps previews working. */
val LocalRepoData = staticCompositionLocalOf { EmptyRepoData }

/**
 * Hits for content the app already holds in memory rather than in the global search index:
 * calculators and the Q-Bank's own banks and subjects. The index only covers reader topics, drugs
 * and the glossary, so searching "qSOFA" or "Step 2 CK" used to find nothing even though both are
 * one tap away.
 */
fun RepoData.localSearchHits(query: String): List<SearchHit> {
    val terms = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (terms.isEmpty()) return emptyList()
    fun matches(vararg fields: String) = terms.all { t -> fields.any { it.contains(t, true) } }
    val out = ArrayList<SearchHit>()
    calculatorCatalog().forEach { c ->
        if (matches(c.title, c.subtitle)) out += SearchHit(
            title = c.title,
            kind = "Calculator · ${c.category.label}",
            summary = c.subtitle,
            source = Source.Calculators,
            route = if (c.title.startsWith("eGFR")) "egfr" else "calc:${c.title}",
        )
    }
    quizBanks.forEach { b ->
        if (matches(b.name)) out += SearchHit(
            title = b.name,
            kind = "Q-Bank · bank",
            summary = "${b.questionCount} questions · ${b.usableSubjects.size} subjects",
            source = Source.QBank,
            route = "qbank:${b.id}",
        )
        b.usableSubjects.forEach { s ->
            if (matches(s.name)) out += SearchHit(
                title = s.name,
                kind = "Q-Bank · ${b.name}",
                summary = "${s.questionCount} questions in this subject",
                source = Source.QBank,
                route = "qbank:${b.id}:${s.id}",
            )
        }
    }
    // Conditions and library articles live in the document list, not the cross-source index. Without
    // these hits "unified search" silently missed two whole installed capabilities. UpToDate is
    // already indexed globally, so it is deliberately not repeated here.
    out += documentSearchHits(documents, query)
    return out.take(40)
}

/** Searchable hits for installed content that has no row in the cross-source index. */
internal fun documentSearchHits(documents: List<ReaderDocument>, query: String): List<SearchHit> {
    val terms = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (terms.isEmpty()) return emptyList()
    fun matches(vararg fields: String) = terms.all { t -> fields.any { it.contains(t, true) } }
    val out = ArrayList<SearchHit>()
    documents.forEach { d ->
        val disease = d.id.startsWith("disease:")
        if (!disease && !d.id.startsWith("lib:")) return@forEach
        if (matches(d.title, d.subtitle)) out += SearchHit(
            title = d.title,
            kind = if (disease) "Condition · disease reference" else "Library topic",
            summary = d.subtitle,
            source = Source.Library,
            route = "reader:${d.id}",
        )
    }
    return out
}
