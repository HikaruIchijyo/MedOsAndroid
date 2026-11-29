package com.medos.mobile.ui

import java.util.concurrent.ConcurrentHashMap

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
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
import com.medos.mobile.data.QuizQuestion
import com.medos.mobile.data.QuizSubject
import com.medos.mobile.data.QuizSystem
import com.medos.mobile.data.ReaderDocument
import com.medos.mobile.data.RealDrug
import com.medos.mobile.data.SearchHit
import com.medos.mobile.data.Source
import com.medos.mobile.data.calculatorCatalog
import com.medos.mobile.data.rowCount
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.displayBankTitle
import com.medos.mobile.data.packs.ModuleFamily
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

/** The independently reloadable slices of the identity snapshot. */
internal object RepoCacheSections {
    const val DOCUMENTS = "documents"
    const val ARTICLES = "articles"
    const val BANKS = "banks"
    const val DRUGS = "drugs"
    const val GLOSSARY = "glossary"
    /** Metadata for every SQLite file; a change to any pack invalidates it. */
    const val INDEX = "index"
    val FAST: Set<String> = setOf(DOCUMENTS, ARTICLES, BANKS, DRUGS, GLOSSARY)
    /**
     * Sections whose identities `prime()` deliberately withholds from an untrusted cache. They must
     * be re-read whenever the cache cannot be used, even if their own section fingerprint still
     * matches — otherwise the lists stay empty and a "complete" cache is written over them.
     */
    val CLINICAL: Set<String> = setOf(DOCUMENTS, ARTICLES, DRUGS)
}

/**
 * Per-section fingerprints, computed from the installed packs' own manifests only — no database is
 * opened. A section is re-read from disk only when the packs that can feed it actually changed; an
 * edit to a single question bank no longer forces documents, articles, drugs and the glossary to be
 * parsed again. Filtered packs are chosen by the family/table evidence the installer already stored.
 */
internal fun repoSectionFingerprints(packs: List<InstalledPack>): Map<String, String> {
    fun tables(p: InstalledPack): Set<String> = p.manifest.tables.values.asSequence()
        .flatMap { it.asSequence() }.map { it.name.lowercase() }.toSet()
    fun family(p: InstalledPack) = ModuleFamily.ofPack(p.id, p.title, p.manifest.source)

    val isQbank = { p: InstalledPack ->
        family(p) == ModuleFamily.QBANK || p.id.startsWith("qbank-", true) ||
            tables(p).let { "questions" in it && "answers" in it }
    }
    val isDrug = { p: InstalledPack ->
        family(p) == ModuleFamily.DRUGS || tables(p).any { it == "drugs" || it == "drug_reference" }
    }
    val isGlossary = { p: InstalledPack -> tables(p).any { "glossary" in it } }
    val isReading = { p: InstalledPack ->
        val f = family(p)
        val t = tables(p)
        f == ModuleFamily.UPTODATE || f == ModuleFamily.LIBRARY ||
            f == ModuleFamily.UWORLD || f == ModuleFamily.AMBOSS ||
            "topics" in t || ("toc" in t && "docs" in t) || "diseases" in t || "aliases" in t
    }
    return mapOf(
        RepoCacheSections.DOCUMENTS to installedPackFingerprint(packs.filter(isReading)),
        RepoCacheSections.ARTICLES to installedPackFingerprint(packs.filter { isReading(it) || isDrug(it) }),
        RepoCacheSections.BANKS to installedPackFingerprint(packs.filter(isQbank)),
        RepoCacheSections.DRUGS to installedPackFingerprint(packs.filter(isDrug)),
        RepoCacheSections.GLOSSARY to installedPackFingerprint(packs.filter(isGlossary)),
        RepoCacheSections.INDEX to installedPackFingerprint(packs),
    )
}

/**
 * A snapshot that claims to be complete but carries no article or drug identities although its own
 * section fingerprints say clinical packs are installed cannot be trusted. That state is produced by
 * a torn split cache, or by a reload that skipped clinical sections after `prime()` withheld them;
 * writing it back as "complete" poisons every later cold start. Such a cache may still paint banks
 * and titles, but it must always force a live clinical read.
 */
internal fun repoCacheClinicalHole(snapshot: RepoSnapshot): Boolean {
    val hasClinicalPacks = RepoCacheSections.CLINICAL.any {
        snapshot.sectionFingerprints[it].orEmpty().isNotBlank()
    }
    return hasClinicalPacks && snapshot.articles.isEmpty() && snapshot.drugs.isEmpty()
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
    /** Published installed packs; used to fingerprint each section without opening any database. */
    private val packsProvider: () -> List<InstalledPack> = { emptyList() },
    /**
     * Monotonic import signal. Only a completed import that actually published question banks bumps
     * it, so a cache hit after such an import must re-read BANKS even when the pack fingerprint is
     * unchanged. Defaults to zero for previews and tests. Ordered before [fingerprintProvider] so
     * existing trailing-lambda call sites keep compiling unchanged.
     */
    private val epochProvider: () -> Long = { 0L },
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
    /** Import epoch the current identity snapshot was built for; seeded on the first cache read. */
    private var lastImportEpoch = 0L
    /** One BANKS re-read owed to an import epoch change, not to a pack fingerprint change. */
    private var epochBanksPending = false
    /** Fingerprint the live dosing-rule read was made for; never reused across a pack change. */
    private var liveFingerprint: String? = null
    /** Per-drug detail reads, keyed by fingerprint + id. Dropped whenever the packs change. */
    private val detailCache = ConcurrentHashMap<Pair<String, Int>, RealDrug>()
    /**
     * Last confirmed question blocks, at most two and at most 200 rows in total. Display-provisional
     * only: they let a repeat block paint a prompt instantly while the real read runs, and they are
     * dropped on any pack change so no stale question survives an import.
     */
    private val questionSnapshots = LinkedHashMap<String, List<QuizQuestion>>()
    private var questionSnapshotRows = 0
    /** One lock for the map and its row count: reads run on Main, clears on IO. */
    private val questionSnapshotLock = Any()

    fun questionSnapshot(key: String): List<QuizQuestion>? = synchronized(questionSnapshotLock) {
        val hit = questionSnapshots.remove(key) ?: return null
        questionSnapshots[key] = hit // most recently used last
        hit
    }

    fun rememberQuestionSnapshot(key: String, questions: List<QuizQuestion>) = synchronized(questionSnapshotLock) {
        if (key.isBlank() || questions.isEmpty() || questionSnapshots.containsKey(key)) return
        questionSnapshots[key] = questions
        questionSnapshotRows += questions.size
        while (questionSnapshots.size > MaxQuestionSnapshots || questionSnapshotRows > MaxQuestionSnapshotRows) {
            val oldest = questionSnapshots.keys.first()
            questionSnapshotRows -= questionSnapshots.remove(oldest)?.size ?: 0
        }
    }

    fun clearQuestionSnapshots() = synchronized(questionSnapshotLock) {
        questionSnapshots.clear()
        questionSnapshotRows = 0
    }

    /**
     * Paint the previous session's display identities before the packs are opened.
     * Returns true only for a complete v3 file whose fingerprint matches the packs installed now —
     * that is the sole condition under which [reload] may skip the five heavy reads.
     */
    internal suspend fun prime(): Boolean {
        if (!primed) {
            primed = true
            // The first read establishes the baseline: a valid cached cold start must not re-read
            // BANKS merely because the controller published a nonzero epoch before this read.
            lastImportEpoch = epochProvider()
            val mark = Diagnostics.mark()
            val snapshot = withContext(Dispatchers.IO) { runCatching { cache?.read() }.getOrNull() }
            primedSnapshot = snapshot
            // The IO read can take a second on a cold start; the installed-pack fingerprint may
            // have landed while it ran. Read it NOW, not before the read, or a matching snapshot is
            // written off against the empty seed fingerprint and all five lists reload for nothing.
            val fp = fingerprintProvider()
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
            val clinicalHole = repoCacheClinicalHole(snapshot)
            // A complete, matching file with clinical packs but no clinical identities is a poisoned
            // cache. Never let it skip the live read — that is how "nothing at all" became permanent.
            val usable = complete && match && !clinicalHole
            // Paint-only: documents keep empty sections; drugs keep no rules; nothing is invented.
            // One snapshot commit for all five lists: five separate state writes here made the
            // first More scroll recompose every tile while the diagnostic trail was being filled.
            Snapshot.withMutableSnapshot {
                // A mismatched cache is not trusted for clinical identities — stale topic/article
                // bodies would be shown until the live read lands. Banks and titles still paint so
                // Q-Bank recents and deep links keep working through the refresh.
                if (usable) {
                    documents = snapshot.documents.map { ReaderDocument(it.id, it.title, it.subtitle, emptyList()) }
                    clinicalArticles = snapshot.articles.map { a ->
                        ClinicalArticle(
                            id = a.id,
                            source = ClinicalSource(a.sourceKey, a.sourceLabel, a.sourceShortLabel, a.sourceVisibleTab),
                            system = a.system, title = a.title, subtitle = a.subtitle, route = a.route,
                        )
                    }
                }
                quizBanks = snapshot.banks.map { b ->
                    QuizBank(
                        id = b.id, name = b.name, packId = b.packId, questionCount = b.questionCount,
                        subjects = b.subjects.map { QuizSubject(it.id, it.name, it.sourceCount, it.questionCount, it.bankId) },
                        systems = b.systems.map { QuizSystem(it.id, it.name, it.questionCount) },
                        // Old snapshot files have no family; derive one from the name so the cached
                        // list is still grouped until a live read replaces it.
                        family = b.family.ifBlank { b.name.trim().split(Regex("\\s+")).firstOrNull().orEmpty() },
                        iconPath = b.iconPath, rel = b.rel, subjectToken = b.subjectToken,
                        origin = b.origin,
                        external = b.external, sourceId = b.sourceId, sourceTitle = b.sourceTitle,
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
            }
            repo.diagnostic(
                RepoDiagnostic(
                    "cache_prime", target = "snapshot",
                    kv = Diagnostics.sanitizeKv(
                        "hit" to usable, "complete" to complete, "match" to match,
                        "hole" to clinicalHole,
                        "docs" to documents.size, "articles" to clinicalArticles.size,
                        "banks" to quizBanks.size, "drugs" to drugs.size, "glossary" to glossaryCount,
                        "fp" to shortHash(fp),
                    ),
                    durMs = Diagnostics.elapsedMs(mark),
                    out = if (usable) Diagnostics.Out.OK else Diagnostics.Out.SKIP,
                    reason = when {
                        clinicalHole -> Diagnostics.Reason.CACHE_INCOMPLETE
                        !match -> Diagnostics.Reason.PACK_LIST_CHANGED
                        else -> Diagnostics.Reason.NONE
                    },
                ),
            )
        }
        val snapshot = primedSnapshot ?: return false
        val currentFp = fingerprintProvider()
        val usable = snapshot.version == RepoSnapshot.VERSION && snapshot.complete &&
            snapshot.packFingerprint == currentFp && !repoCacheClinicalHole(snapshot)
        // Flash first paint: any current-version cache paints its identities immediately. A
        // mismatched/torn cache is marked stale and the caller still runs a background live refresh.
        if (snapshot.version == RepoSnapshot.VERSION) loaded = true
        stale = !usable
        return usable
    }

    /** Notice a completed import's bank signal before any fast-path early return can hide it. */
    private fun observeImportEpoch() {
        val epoch = epochProvider()
        if (epoch == lastImportEpoch) return
        lastImportEpoch = epoch
        epochBanksPending = true
    }

    /**
     * Identity reads only. Drug rules, renal data and interactions are deliberately NOT read here —
     * [ensureLiveLists] loads them on the first dosing screen. One-shot per installed fingerprint;
     * concurrent callers share one run. [sections] names the slices whose source packs changed; the
     * rest are reused from the cache that [prime] just painted. An empty set still updates the
     * fingerprint and snapshot bookkeeping without reopening any database.
     */
    suspend fun ensureFastLists(sections: Set<String>? = null) {
        observeImportEpoch()
        val fp = fingerprintProvider()
        val baseTodo = sections ?: RepoCacheSections.FAST
        val todo = if (epochBanksPending) baseTodo + RepoCacheSections.BANKS else baseTodo
        if (fastFingerprint == fp && loaded && todo.isEmpty()) return
        withContext(Dispatchers.IO) {
            liveMutex.withLock {
                observeImportEpoch()
                val current = fingerprintProvider()
                val currentTodo = if (epochBanksPending) baseTodo + RepoCacheSections.BANKS else baseTodo
                if (fastFingerprint == current && loaded && currentTodo.isEmpty()) return@withLock
                val owedEpoch = if (epochBanksPending) lastImportEpoch else null
                val fastMark = Diagnostics.mark()
                val reads = ArrayList<String>()
                if (RepoCacheSections.DOCUMENTS in currentTodo) {
                    documents = repo.allDocuments()
                    reads += "docs"
                }
                if (RepoCacheSections.ARTICLES in currentTodo) {
                    clinicalArticles = repo.clinicalArticles()
                    reads += "articles"
                }
                if (RepoCacheSections.BANKS in currentTodo) {
                    quizBanks = repo.quizBanks()
                    reads += if (owedEpoch != null) "banks:import" else "banks"
                    // Clear only after the read: an epoch that landed mid-read is noticed next time.
                    if (owedEpoch != null && lastImportEpoch == owedEpoch) epochBanksPending = false
                }
                if (RepoCacheSections.DRUGS in currentTodo) {
                    drugs = repo.drugIdentities()
                    reads += "drugs"
                }
                if (RepoCacheSections.GLOSSARY in currentTodo) {
                    glossaryCount = repo.glossaryCount()
                    reads += "glossary"
                }
                loaded = true
                stale = false
                fastFingerprint = current
                // Any pack change invalidates previously read dosing rules and per-drug detail.
                if (liveFingerprint != current) {
                    liveListsLoaded = false
                    detailCache.clear()
                    clearQuestionSnapshots()
                }
                val snapshot = currentSnapshot(current)
                primedSnapshot = snapshot
                // With no published installed list (previews, a first run still reading packs) the
                // seed fingerprint is the empty value. Writing that as a "complete" snapshot would
                // poison the next cold start with a cache tied to no packs at all.
                if (current.isNotBlank()) runCatching { cache?.write(snapshot) }
                revision += 1
                repo.diagnostic(
                    RepoDiagnostic(
                        "load_fast", target = "snapshot",
                        kv = Diagnostics.sanitizeKv(
                            "reads" to reads.joinToString(","),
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

    /**
     * Full identity refresh, always off the caller's dispatcher. An import's invalidate() must not
     * make the next Q-Bank tap wait while the cached identities are repainted on the UI thread;
     * the screen composes from the published banks and this refresh updates them as phases land.
     */
    suspend fun reload() = withContext(Dispatchers.IO) {
        val reloadMark = Diagnostics.mark()
        clearQuestionSnapshots()
        repo.diagnostic(RepoDiagnostic("reload_begin", target = "repo"))
        val usableCache = prime()
        observeImportEpoch()
        val fp = fingerprintProvider()
        val currentSections = repoSectionFingerprints(packsProvider())
        val cachedSections = primedSnapshot?.sectionFingerprints.orEmpty()
        // A complete, matching snapshot skips every read. Otherwise only the slices whose source
        // packs actually changed are re-read; everything else stays as painted from the cache.
        // Clinical slices are the exception: `prime()` withholds them from every untrusted cache, so
        // an unchanged section fingerprint must not leave them empty. Re-read them unconditionally
        // here, then persist a snapshot that is genuinely complete.
        val dirty = when {
            usableCache && !epochBanksPending -> emptySet()
            else -> RepoCacheSections.FAST.filterTo(LinkedHashSet()) {
                it in RepoCacheSections.CLINICAL || cachedSections[it] != currentSections[it] ||
                    (it == RepoCacheSections.BANKS && epochBanksPending)
            }
        }
        ensureFastLists(dirty)
        val fastDone = Diagnostics.mark()
        val gapMs = Diagnostics.elapsedMs(fastDone)
        repo.diagnostic(
            RepoDiagnostic(
                "load_gap", target = "snapshot",
                kv = Diagnostics.sanitizeKv("since_fast_ms" to gapMs, "reads" to dirty.joinToString(",")),
                durMs = gapMs,
            ),
        )
        // Later phase: the DB metadata index. An empty list is safe until it lands — DB-dependent
        // gating (Tools, Sanford, DDx/Pathways evidence) simply appears a moment later. Nested
        // discovery opens SQLite files, so it belongs here, never in the fingerprint or first paint.
        // The index fingerprint covers every installed pack, so no database can have changed without
        // invalidating it: reopening every SQLite file here (seconds on a large install) is waste.
        val indexMark = Diagnostics.mark()
        val indexFresh = usableCache ||
            (primedSnapshot != null &&
                cachedSections[RepoCacheSections.INDEX] == currentSections[RepoCacheSections.INDEX])
        if (indexFresh) {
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
        // rewrite it so the next cold start can derive every tile from identities alone. Same rule
        // as the fast write: never publish a "complete" cache for the empty seed fingerprint.
        fastFingerprint?.takeIf { it.isNotBlank() }?.let { identity ->
            if (identity == fingerprintProvider() && loaded) {
                val withIndex = currentSnapshot(identity)
                primedSnapshot = withIndex
                runCatching { cache?.write(withIndex) }
            }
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
        sectionFingerprints = repoSectionFingerprints(packsProvider()),
        documents = documents.map { SnapshotDocument(it.id, it.title, it.subtitle) },
        banks = quizBanks.map { b ->
            SnapshotBank(
                id = b.id, name = b.name, packId = b.packId, questionCount = b.questionCount,
                subjects = b.subjects.map { SnapshotSubject(it.id, it.name, it.sourceCount, it.questionCount, it.bankId) },
                systems = b.systems.map { SnapshotSystem(it.id, it.name, it.questionCount) },
                family = b.family, iconPath = b.iconPath, rel = b.rel, subjectToken = b.subjectToken,
                origin = b.origin, external = b.external,
                sourceId = b.sourceId, sourceTitle = b.sourceTitle,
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

    private companion object {
        const val MaxQuestionSnapshots = 2
        const val MaxQuestionSnapshotRows = 200
    }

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
        val title = displayBankTitle(b)
        if (matches(title, b.name)) out += SearchHit(
            title = title,
            kind = "Q-Bank · bank",
            summary = "${b.questionCount} questions · ${b.usableSubjects.size} subjects",
            source = Source.QBank,
            route = "qbank:${b.id}",
        )
        b.usableSubjects.forEach { s ->
            if (matches(s.name)) out += SearchHit(
                title = s.name,
                kind = "Q-Bank · $title",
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
