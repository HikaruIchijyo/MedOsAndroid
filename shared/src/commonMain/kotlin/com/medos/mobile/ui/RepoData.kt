package com.medos.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.medos.mobile.data.ClinicalArticle
import com.medos.mobile.data.ClinicalSource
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
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.PackTableInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Cheap identity of the installed packs: sorted id + manifest version + zipSha256. Never a
 * `dataStatus()` scan — that opens every manifest/database and is exactly what the fast path avoids.
 */
fun installedPackFingerprint(packs: List<InstalledPack>): String = packs
    .map { p ->
        // Legacy packs have no zip SHA: fall back to their manifest's per-file content digests so a
        // changed payload still changes the one canonical fingerprint. Callers compute this on IO.
        val content = p.manifest.zipSha256.ifBlank {
            p.manifest.entries.sortedBy { it.path }
                .joinToString("|") { "${it.path.length}:${it.path}:${it.bytes}:${it.sha256}" }
                .let(::contentDigest)
        }
        listOf(p.id, p.manifest.version, content)
            .joinToString(":") { value -> "${value.length}:$value" }
    }
    .sorted()
    .joinToString(";")

/** Bounded deterministic digest of a content identity string; never itself a log payload. */
private fun contentDigest(value: String): String {
    var h1 = 0x811c9dc5u
    var h2 = 0x9e3779b9u
    for (c in value) {
        h1 = (h1 xor c.code.toUInt()) * 16777619u
        h2 = (h2 xor c.code.toUInt().rotateRight(7)) * 2246822519u
    }
    return "${h1.toString(16).padStart(8, '0')}${h2.toString(16).padStart(8, '0')}"
}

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
 *  1. a **complete, matching** v3 [RepoSnapshot] is painted from disk and the five heavy reads are
 *     skipped entirely (identity lists only — no bodies, no drug rules);
 *  2. otherwise the live lists run, and dosing stays gated until they land;
 *  3. the integrity scan ([DataStatus]) runs last, because it walks every installed pack's
 *     manifest — that scan used to hold the first screen empty for seconds.
 */
@Stable
class RepoData(
    private val repo: MedRepository,
    private val cache: RepoSnapshotCache? = null,
    /** DB-index phase hook; opens nested databases, so it is never called during first paint. */
    private val nestedDiscovery: () -> Unit = {},
    /** Published, IO-computed canonical fingerprint; empty by default for previews. */
    private val fingerprintProvider: () -> String = { "" },
) {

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

    /** True once the content lists are readable (from a complete cache or from the packs). */
    var loaded by mutableStateOf(false)
        private set

    /**
     * True when the painted identities came from a cache whose fingerprint does not match the packs
     * installed now (or from a torn/migrated file). Identities still paint instantly; a live refresh
     * is running in the background. Clinical identities may be shown, but dosing stays gated on
     * [liveListsLoaded], never on this flag.
     */
    var stale by mutableStateOf(false)
        private set

    /**
     * True ONLY after the live repository read for the current installed-pack fingerprint. Cached
     * drugs carry no rules; dosing screens must gate on this flag, never on [loaded].
     */
    var liveListsLoaded by mutableStateOf(false)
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

    private val liveMutex = Mutex()
    private var primed = false
    private var primedSnapshot: RepoSnapshot? = null
    /** Fingerprint the cheap startup lists were read for; a pack change invalidates them. */
    private var fastFingerprint: String? = null
    /** Fingerprint the live dosing-rule read was made for; never reused across a pack change. */
    private var liveFingerprint: String? = null
    /** Per-drug detail reads, keyed by fingerprint + id. Dropped whenever the packs change. */
    private val detailCache = HashMap<Pair<String, Int>, RealDrug>()

    /**
     * Paint the previous session's display identities before the packs are opened.
     * Returns true only for a complete v3 file whose fingerprint matches the packs installed now —
     * that is the sole condition under which [reload] may skip the five heavy reads.
     */
    internal suspend fun prime(): Boolean {
        val fp = fingerprintProvider()
        if (!primed) {
            primed = true
            val mark = Diagnostics.mark()
            val snapshot = withContext(Dispatchers.IO) { runCatching { cache?.read() }.getOrNull() }
            primedSnapshot = snapshot
            val complete = snapshot != null && snapshot.version == RepoSnapshot.VERSION && snapshot.complete
            val match = snapshot != null && snapshot.packFingerprint == fp
            if (snapshot == null || snapshot.version != RepoSnapshot.VERSION) {
                repo.diagnostic(
                    RepoDiagnostic(
                        "cache_prime", target = "snapshot",
                        kv = Diagnostics.sanitizeKv("hit" to false, "fp" to shortHash(fp)),
                        durMs = Diagnostics.elapsedMs(mark), out = Diagnostics.Out.SKIP,
                        reason = if (snapshot == null) Diagnostics.Reason.NO_PACK else Diagnostics.Reason.NONE,
                    ),
                )
                return false
            }
            // Paint-only: documents keep empty sections; drugs keep no rules; nothing is invented.
            documents = snapshot.documents.map { ReaderDocument(it.id, it.title, it.subtitle, emptyList()) }
            quizBanks = snapshot.banks.map { b ->
                QuizBank(
                    id = b.id, name = b.name, packId = b.packId, questionCount = b.questionCount,
                    subjects = b.subjects.map { QuizSubject(it.id, it.name, it.sourceCount, it.questionCount, it.bankId) },
                    systems = b.systems.map { QuizSystem(it.id, it.name, it.questionCount) },
                    // Old snapshot files have no family; derive one from the name so the cached
                    // list is still grouped until a live read replaces it.
                    family = b.family.ifBlank { b.name.trim().split(Regex("\\s+")).firstOrNull().orEmpty() },
                    iconPath = b.iconPath, rel = b.rel, subjectToken = b.subjectToken,
                )
            }
            clinicalArticles = snapshot.articles.map { a ->
                ClinicalArticle(
                    id = a.id,
                    source = ClinicalSource(a.sourceKey, a.sourceLabel, a.sourceShortLabel, a.sourceVisibleTab),
                    system = a.system, title = a.title, subtitle = a.subtitle, route = a.route,
                )
            }
            drugs = snapshot.drugs.map {
                RealDrug(it.drugId, it.name, it.drugClass, emptyList(), emptyList(), emptyList(), it.source)
            }
            glossaryCount = snapshot.glossaryCount
            // Paint cached DB evidence too, so DDx/Pathways/Tools/Sanford tiles are derived from the
            // same instant snapshot instead of waiting for the later index phase.
            genericDbIndex = snapshot.genericDbs.map { db ->
                GenericDbRef(
                    packId = db.packId, packTitle = db.packTitle, relPath = db.relPath, bytes = db.bytes,
                    tables = db.tables.map { name -> PackTableInfo(name) },
                    knownSchema = db.knownSchema, schemaKind = db.schemaKind,
                )
            }
            val usable = complete && match
            repo.diagnostic(
                RepoDiagnostic(
                    "cache_prime", target = "snapshot",
                    kv = Diagnostics.sanitizeKv(
                        "hit" to usable, "complete" to complete, "match" to match,
                        "docs" to documents.size, "articles" to clinicalArticles.size,
                        "banks" to quizBanks.size, "drugs" to drugs.size, "glossary" to glossaryCount,
                        "fp" to shortHash(fp),
                    ),
                    durMs = Diagnostics.elapsedMs(mark),
                    out = if (usable) Diagnostics.Out.OK else Diagnostics.Out.SKIP,
                    reason = if (match) Diagnostics.Reason.NONE else Diagnostics.Reason.PACK_LIST_CHANGED,
                ),
            )
        }
        val snapshot = primedSnapshot ?: return false
        val currentFp = fingerprintProvider()
        val usable = snapshot.version == RepoSnapshot.VERSION && snapshot.complete &&
            snapshot.packFingerprint == currentFp
        // Flash first paint: any current-version cache paints its identities immediately. A
        // mismatched/torn cache is marked stale and the caller still runs a background live refresh.
        if (snapshot.version == RepoSnapshot.VERSION) loaded = true
        stale = !usable
        return usable
    }

    /**
     * Startup reads: identity lists only. Drug rules, renal data and interactions are deliberately
     * NOT read here — [ensureLiveLists] loads them on the first dosing screen. One-shot per installed
     * fingerprint; concurrent callers share one run.
     */
    suspend fun ensureFastLists() {
        val fp = fingerprintProvider()
        if (fastFingerprint == fp && loaded) return
        withContext(Dispatchers.IO) {
            liveMutex.withLock {
                val current = fingerprintProvider()
                if (fastFingerprint == current && loaded) return@withLock
                val fastMark = Diagnostics.mark()
                documents = repo.allDocuments()
                clinicalArticles = repo.clinicalArticles()
                quizBanks = repo.quizBanks()
                drugs = repo.drugIdentities()
                glossaryCount = repo.glossaryCount()
                loaded = true
                stale = false
                fastFingerprint = current
                // Any pack change invalidates previously read dosing rules and per-drug detail.
                if (liveFingerprint != current) {
                    liveListsLoaded = false
                    detailCache.clear()
                }
                val snapshot = currentSnapshot(current)
                primedSnapshot = snapshot
                runCatching { cache?.write(snapshot) }
                revision += 1
                repo.diagnostic(
                    RepoDiagnostic(
                        "load_fast", target = "snapshot",
                        kv = Diagnostics.sanitizeKv(
                            "docs" to documents.size, "articles" to clinicalArticles.size,
                            "banks" to quizBanks.size, "drugs" to drugs.size, "glossary" to glossaryCount,
                            "fp" to shortHash(current),
                        ),
                        durMs = Diagnostics.elapsedMs(fastMark),
                    ),
                )
            }
        }
    }

    /**
     * Dose-time read: loads the live rules/renal/interactions for the installed fingerprint. Called
     * from [rememberLiveDosing], never from startup. No dose value or rule snippet is ever cached
     * from a prior fingerprint.
     */
    suspend fun ensureLiveLists() {
        val fp = fingerprintProvider()
        if (liveListsLoaded && liveFingerprint == fp) return
        withContext(Dispatchers.IO) {
            liveMutex.withLock {
                val current = fingerprintProvider()
                if (liveListsLoaded && liveFingerprint == current) return@withLock
                liveListsLoaded = false
                drugs = repo.realDrugs()
                liveListsLoaded = true
                liveFingerprint = current
                revision += 1
                repo.diagnostic(
                    RepoDiagnostic(
                        "load_dose_rules", target = "repo",
                        kv = Diagnostics.sanitizeKv("drugs" to drugs.size, "fp" to shortHash(current)),
                    ),
                )
            }
        }
    }

    /**
     * Targeted monograph read used by detail screens. Never calls [MedRepository.realDrugs]: one id
     * is read on IO, cached for this fingerprint, and reused while the user flips tabs.
     */
    suspend fun drugDetail(id: Int): RealDrug? {
        val fp = fingerprintProvider()
        val key = fp to id
        detailCache[key]?.let { return it }
        val detail = withContext(Dispatchers.IO) { repo.drugDetail(id) }
        if (detail != null) detailCache[key] = detail
        return detail
    }

    suspend fun reload() {
        val reloadMark = Diagnostics.mark()
        repo.diagnostic(RepoDiagnostic("reload_begin", target = "repo"))
        val usableCache = prime()
        val fp = fingerprintProvider()
        if (fastFingerprint == fp && loaded) {
            // Cheap identity lists already match these packs (e.g. a second changes emission).
        } else if (!usableCache) {
            // Absent, old, incomplete or fingerprint-mismatched: refresh the cheap identity lists.
            ensureFastLists()
        }
        val fastDone = Diagnostics.mark()
        val gapMs = Diagnostics.elapsedMs(fastDone)
        repo.diagnostic(
            RepoDiagnostic(
                "load_gap", target = "snapshot",
                kv = Diagnostics.sanitizeKv("since_fast_ms" to gapMs), durMs = gapMs,
            ),
        )
        // Later phase: the DB metadata index. An empty list is safe until it lands — DB-dependent
        // gating (Tools, Sanford, DDx/Pathways evidence) simply appears a moment later. Nested
        // discovery opens SQLite files, so it belongs here, never in the fingerprint or first paint.
        // A complete, matching snapshot already painted this evidence on first paint. The fingerprint
        // includes each pack's zip SHA, so no database can have changed without invalidating that
        // cache: reopening every SQLite file here (seconds on a large install) is pure waste.
        val indexMark = Diagnostics.mark()
        if (usableCache) {
            dbIndexLoaded = true
            revision += 1
            repo.diagnostic(
                RepoDiagnostic(
                    "load_db_index", target = "snapshot",
                    kv = Diagnostics.sanitizeKv("dbs" to genericDbIndex.size, "cached" to true),
                    durMs = Diagnostics.elapsedMs(indexMark),
                    out = Diagnostics.Out.SKIP, reason = Diagnostics.Reason.PACK_READY,
                ),
            )
        } else {
            genericDbIndex = withContext(Dispatchers.IO) {
                nestedDiscovery()
                repo.genericDbIndex()
            }
            dbIndexLoaded = true
            revision += 1
            repo.diagnostic(
                RepoDiagnostic(
                    "load_db_index", target = "snapshot",
                    kv = Diagnostics.sanitizeKv("dbs" to genericDbIndex.size, "cached" to false),
                    durMs = Diagnostics.elapsedMs(indexMark),
                ),
            )
        }
        // The fast-phase snapshot was written before DB evidence existed. Once the index lands,
        // rewrite it so the next cold start can derive every tile from identities alone.
        if (fastFingerprint == fingerprintProvider() && loaded) {
            val withIndex = currentSnapshot(fastFingerprint.orEmpty())
            primedSnapshot = withIndex
            runCatching { cache?.write(withIndex) }
        }
        // Integrity scan last: it reads every installed pack's manifest and must not delay the UI.
        val statusMark = Diagnostics.mark()
        status = withContext(Dispatchers.IO) { repo.dataStatus(fp) }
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

    private fun currentSnapshot(fp: String) = RepoSnapshot(
        version = RepoSnapshot.VERSION,
        complete = true,
        packFingerprint = fp,
        documents = documents.map { SnapshotDocument(it.id, it.title, it.subtitle) },
        banks = quizBanks.map { b ->
            SnapshotBank(
                id = b.id, name = b.name, packId = b.packId, questionCount = b.questionCount,
                subjects = b.subjects.map { SnapshotSubject(it.id, it.name, it.sourceCount, it.questionCount, it.bankId) },
                systems = b.systems.map { SnapshotSystem(it.id, it.name, it.questionCount) },
                family = b.family, iconPath = b.iconPath, rel = b.rel, subjectToken = b.subjectToken,
            )
        },
        articles = clinicalArticles.map { a ->
            SnapshotArticle(
                id = a.id, sourceKey = a.source.key, sourceLabel = a.source.label,
                sourceShortLabel = a.source.shortLabel, sourceVisibleTab = a.source.visibleTab,
                system = a.system, title = a.title, subtitle = a.subtitle, route = a.route,
            )
        },
        drugs = drugs.map { SnapshotDrug(it.drugId, it.name, it.drugClass, it.source) },
        glossaryCount = glossaryCount,
        genericDbs = genericDbIndex.map { db ->
            SnapshotGenericDb(
                packId = db.packId, packTitle = db.packTitle, relPath = db.relPath, bytes = db.bytes,
                tables = db.tables.map { it.name }, knownSchema = db.knownSchema, schemaKind = db.schemaKind,
            )
        },
    )

    /** Bounded, deterministic 8-hex digest — the raw fingerprint never reaches a log line. */
    private fun shortHash(value: String): String {
        var h = 0x811c9dc5u
        for (c in value) h = (h xor c.code.toUInt()) * 16777619u
        return h.toString(16).padStart(8, '0').take(8)
    }
}

/**
 * Dosing entry points call this: it asks for the live drug rules on demand without blocking startup,
 * and reports whether those rules are final. False means "Refreshing dosing data" and no engine run.
 */
@Composable
fun rememberLiveDosing(rd: RepoData = LocalRepoData.current): Boolean {
    val live = rd.liveListsLoaded
    LaunchedEffect(rd, live) { if (!live) rd.ensureLiveLists() }
    return live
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
