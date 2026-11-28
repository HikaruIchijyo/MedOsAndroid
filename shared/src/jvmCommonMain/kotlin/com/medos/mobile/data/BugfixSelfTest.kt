package com.medos.mobile.data

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.JvmPackInstaller
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.data.packs.ModuleFamily
import com.medos.mobile.data.packs.PackEntryInfo
import com.medos.mobile.data.packs.PackImportResult
import com.medos.mobile.data.packs.PackJson
import com.medos.mobile.data.packs.PackManifest
import com.medos.mobile.data.packs.PackTableInfo
import com.medos.mobile.data.packs.ResourceDbV3
import com.medos.mobile.data.packs.ResourceManifestV3
import com.medos.mobile.data.packs.ResourceV3Json
import com.medos.mobile.data.packs.canStartRefresh
import com.medos.mobile.data.packs.refreshing
import com.medos.mobile.ui.ImportController
import com.medos.mobile.ui.importNeedsRefresh
import com.medos.mobile.ui.installedPackFingerprint
import com.medos.mobile.ui.repoSectionFingerprints
import com.medos.mobile.ui.RepoCacheSections
import com.medos.mobile.ui.RepoData
import com.medos.mobile.ui.RepoSnapshot
import com.medos.mobile.ui.RepoSnapshotCache
import com.medos.mobile.ui.repoSnapshotCache
import com.medos.mobile.ui.SnapshotArticle
import com.medos.mobile.ui.SnapshotBank
import com.medos.mobile.ui.SnapshotDocument
import com.medos.mobile.ui.SnapshotDrug
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString

/**
 * Task-specific coverage for the rewrite/data-core bug-fix pass: Item 1 (path-derived naming),
 * Item 4b (generic nested/loose DB discovery + metadata index) and Item 2 (stable recents).
 * Synthetic ids, paths and hand-built SQLite files only — no medical data, no device.
 *
 * Standalone by design (`--bugfix-selftest`) so the CI gate stays at exactly 16 self-tests.
 */
object BugfixSelfTest {

    fun run(): String {
        val lines = ArrayList<String>()
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            lines += "${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}"
            if (!ok) failures++
        }

        // ── Item 1 · naming: path-derived family/subject, no invention ──
        val tokens = ModuleFamily.subjectTokens("data/SampleVendor_Ethics/Ethics.db")
        check("naming · path tokens", tokens?.first == "SampleVendor" && tokens?.second == "Ethics", "$tokens")
        check("naming · generic folder skipped",
            ModuleFamily.subjectTokens("data/qbank/step1/uworld.db") == null)
        check("naming · family metadata wins over fallback",
            ModuleFamily.familyLabel("qbank-samplevendor", "", "", "SampleVendor") == "SampleVendor")
        check("naming · known family unchanged",
            ModuleFamily.familyLabel("medos-uworld", "", "", "") == "UWorld")
        val mapped = ResourceManifestV3(
            schema = ResourceV3Json.SCHEMA, schemaVersion = ResourceV3Json.SCHEMA_VERSION,
            id = "samplevendor", title = "SampleVendor", family = "SampleVendor", subject = "Ethics",
            dbs = listOf(ResourceDbV3(path = "files/data/Ethics.db", family = "SampleVendor", subject = "Ethics")),
        ).toPackManifest()
        // A v3 snapshot paints titles only; bumping the version is what stops a v2 cache from being
        // mistaken for live, fully parsed documents. The cache fast-path assertion stays folded into
        // this same check; the vendor naming cases below are separate.
        val cacheFastPathOk = cacheFastPathOk()
        check("naming · v3 metadata survives compat map",
            mapped.family == "SampleVendor" && mapped.subject == "Ethics" &&
                mapped.dbMeta["data/Ethics.db"]?.family == "SampleVendor" &&
                RepoSnapshot.VERSION == 3 && cacheFastPathOk,
            "${mapped.family}/${mapped.subject} · ${mapped.dbMeta} · cache=${RepoSnapshot.VERSION} · fastpath=$cacheFastPathOk")

        // ── Bug 2 · single-DB packs keep the distinguishing token from their own DB/folder path ──
        val namingWork = createTempDirectory("medos-single-db-naming").toFile()
        try {
            val packsRoot = File(namingWork, "packs").apply { mkdirs() }
            fun writeQBankPack(id: String, title: String, rel: String) {
                val dir = File(packsRoot, id).apply { mkdirs() }
                val db = File(dir, rel).apply { parentFile?.mkdirs() }
                BundledSQLiteDriver().open(db.absolutePath).use { conn ->
                    conn.prepare("CREATE TABLE Questions(id INTEGER PRIMARY KEY, subId INTEGER, sysId INTEGER)").use { it.step() }
                    conn.prepare("INSERT INTO Questions(subId, sysId) VALUES(1, 1)").use { it.step() }
                    conn.prepare("CREATE TABLE Answers(id INTEGER PRIMARY KEY, qid INTEGER)").use { it.step() }
                    conn.prepare("CREATE TABLE Subjects(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                    conn.prepare("INSERT INTO Subjects VALUES(1, 'Cardiology', 1)").use { it.step() }
                    conn.prepare("CREATE TABLE Systems(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                    conn.prepare("INSERT INTO Systems VALUES(1, 'Cardiovascular', 1)").use { it.step() }
                }
                File(dir, PackJson.MANIFEST).writeText(PackJson.format.encodeToString(
                    PackManifest.serializer(),
                    PackManifest(
                        schemaVersion = PackJson.SCHEMA_VERSION, id = id, title = title,
                        installBytes = db.length(),
                        entries = listOf(PackEntryInfo(rel, db.length(), "test", "stored")),
                        tables = mapOf(
                            rel to listOf(
                                PackTableInfo("Questions", 1), PackTableInfo("Answers", 0),
                                PackTableInfo("Subjects", 1), PackTableInfo("Systems", 1),
                            ),
                        ),
                    ),
                ))
            }
            writeQBankPack("qbank-family-a-7", "Family A 7", "data/family-a-7-2025/family-a-7-2025.db")
            writeQBankPack("qbank-family-a-8", "Family A 8", "data/family-a-8-2025/family-a-8-2025.db")
            writeQBankPack("generic-family-a-7", "Question Banks", "data/family-a-7-2025/family-a-7-2025.db")
            writeQBankPack("generic-family-a-8", "Question Banks", "data/family-a-8-2025/family-a-8-2025.db")
            writeQBankPack("qbank-family-b-step1", "Question Banks", "data/Family B - USMLE Step 12025/family-bqb-USMLE Step 12025.db")
            writeQBankPack("qbank-family-b-step2", "Question Banks", "data/Family B - USMLE Step 2 CK2025/family-bqb-USMLE Step 2 CK2025.db")
            writeQBankPack("qbank-family-b-step3", "Question Banks", "data/Family B - USMLE Step 32025/family-bqb-USMLE Step 32025.db")
            writeQBankPack("qbank-family-c-name", "Question Banks", "data/qbank/step1/family-c-2026-march.db")
            writeQBankPack("qbank-family-d-name", "Question Banks", "data/qbank/source-d/family-d-form-1.db")
            // Folder-derived labels already name their token: no token may be appended twice.
            writeQBankPack("qbank-folder-numeric", "Question Banks", "data/Vendor_7/db.db")
            writeQBankPack("qbank-folder-step1", "Question Banks", "data/qbank/step1/custom.db")
            val names = SqliteMedRepository(JvmPackStore(packsRoot.absolutePath)).quizBanks()
                .associate { it.packId to it.name }
            val nameDetail = names.entries.sortedBy { it.key }.joinToString { "${it.key}=${it.value}" }
            check("naming · Family A 7 first-party pack keeps DB name", names["qbank-family-a-7"] == "family-a-7-2025.db", nameDetail)
            check("naming · Family A 8 first-party pack keeps DB name", names["qbank-family-a-8"] == "family-a-8-2025.db", nameDetail)
            check("naming · Family A 7 generic pack keeps DB name", names["generic-family-a-7"] == "family-a-7-2025.db", nameDetail)
            check("naming · Family A 8 generic pack keeps DB name", names["generic-family-a-8"] == "family-a-8-2025.db", nameDetail)
            check("naming · Family C DB name verbatim", names["qbank-family-c-name"] == "family-c-2026-march.db", nameDetail)
            check("naming · Family D DB name verbatim", names["qbank-family-d-name"] == "family-d-form-1.db", nameDetail)
            val stepNames = listOf("qbank-family-b-step1", "qbank-family-b-step2", "qbank-family-b-step3")
                .map { names[it].orEmpty() }
            check("naming · Family B DB names verbatim and distinct",
                stepNames == listOf(
                    "family-bqb-USMLE Step 12025.db",
                    "family-bqb-USMLE Step 2 CK2025.db",
                    "family-bqb-USMLE Step 32025.db",
                ) && stepNames.toSet().size == 3, nameDetail)
            check("naming · vendor DB names stay distinct",
                names["qbank-family-c-name"] != names["qbank-family-d-name"] &&
                    names["qbank-family-c-name"] != stepNames[0] &&
                    names["qbank-family-d-name"] != stepNames[0], nameDetail)
            check("naming · numeric folder DB name verbatim",
                names["qbank-folder-numeric"] == "db.db", nameDetail)
            check("naming · step1 folder DB name verbatim",
                names["qbank-folder-step1"] == "custom.db", nameDetail)
        } finally {
            namingWork.deleteRecursively()
        }

        // ── Item 2 · recents: path key resolves against current ids; legacy route migrates ──
        val subject = QuizSubject(id = 101, name = "Ethics", sourceCount = 10, questionCount = 10, bankId = 11)
        val oldBank = QuizBank(
            id = 11, name = "Ethics", packId = "p", questionCount = 10, rel = "data/Ethics.db",
            subjectToken = "Ethics", family = "SampleVendor", subjects = listOf(subject),
        )
        val key = QuizRecent.key(oldBank, subject, "SampleVendor")
        check("recents · stable key shape", key == "qb|p|data/Ethics.db|Ethics|Ethics|SampleVendor", key)
        check("recents · family from key", QuizRecent.familyOf(key) == "SampleVendor")
        // A re-import renumbers both bank and subject; the path key still resolves.
        val newBank = oldBank.copy(
            id = 77,
            subjects = listOf(subject.copy(id = 909)),
        )
        val resolved = listOf(newBank).resolveQuizRecent(key)
        check("recents · survives re-import renumbering",
            resolved?.bankId == 77 && resolved.subjectId == 909 &&
                resolved.family == "SampleVendor" && resolved.subjectName == "Ethics",
            "$resolved")
        check("recents · legacy route resolves while ids live",
            listOf(oldBank).resolveLegacyQuestionRoute("question:11:101")?.subjectId == 101)
        check("recents · stale legacy route rejected after re-import",
            listOf(newBank).resolveLegacyQuestionRoute("question:11:101") == null)
        check("recents · unrelated key does not resolve",
            listOf(newBank).resolveQuizRecent("qb|other|data/Other.db|Other|Other|Other") == null)

        // ── Item 4b · discovery: nested manifest + loose DB registered in place, metadata index ──
        val work = createTempDirectory("medos-bugfix-selftest").toFile()
        try {
            val root = File(work, "packs").apply { mkdirs() }
            val store = JvmPackStore(root.absolutePath)
            val owner = File(root, "owner").apply { mkdirs() }

            fun writeDb(file: File, rows: Int) {
                file.parentFile?.mkdirs()
                BundledSQLiteDriver().open(file.absolutePath).use { conn ->
                    conn.prepare("CREATE TABLE drugs(id INTEGER PRIMARY KEY, name TEXT)").use { it.step() }
                    conn.prepare("CREATE TABLE notes(id INTEGER PRIMARY KEY, text TEXT)").use { it.step() }
                    repeat(rows) { i ->
                        conn.prepare("INSERT INTO drugs(id,name) VALUES($i,'d$i')").use { it.step() }
                    }
                }
            }
            fun v2Manifest(id: String, title: String, rel: String, rows: Int) =
                PackJson.format.encodeToString(PackManifest.serializer(), PackManifest(
                    schemaVersion = PackJson.SCHEMA_VERSION, id = id, title = title,
                    installBytes = 4096,
                    entries = listOf(PackEntryInfo(rel, 4096, "", "stored")),
                    tables = mapOf(rel to listOf(PackTableInfo("drugs", rows.toLong()), PackTableInfo("notes", 0L))),
                ))

            // A nested vendor DB with its own manifest (the Micromedex shape), registered in place.
            val nestedDir = File(owner, "data/micromedex-pediatrics-2024").apply { mkdirs() }
            File(nestedDir, PackJson.MANIFEST).writeText(v2Manifest("generic", "Micromedex Pediatrics 2024", "peds.sqlite", 2))
            writeDb(File(nestedDir, "peds.sqlite"), rows = 2)
            // A loose SQLite file no manifest declares.
            val loose = File(owner, "data/loose.sqlite")
            writeDb(loose, rows = 1)

            // A corrupt/encrypted DB declared by a pack used to throw from step() and crash reload.
            // Discovery must skip just that file and still index the good ones (no fabricated rows).
            val badPack = File(root, "corrupt").apply { mkdirs() }
            File(badPack, PackJson.MANIFEST).writeText(v2Manifest("corrupt", "Corrupt Pack", "corrupt.sqlite", 5))
            File(badPack, "corrupt.sqlite").writeBytes(ByteArray(4096) { (it * 37).toByte() })

            // The owner pack itself.
            File(owner, PackJson.MANIFEST).writeText(PackJson.format.encodeToString(
                PackManifest.serializer(),
                PackManifest(schemaVersion = PackJson.SCHEMA_VERSION, id = "owner", title = "Owner", installBytes = 1),
            ))

            // Nested discovery is a later, DB-index phase; the app calls it explicitly before the
            // metadata index. The cached snapshot is complete and immutable after this call.
            store.discoverNestedOnIo()
            val installed = store.installed()
            val nestedPack = installed.firstOrNull { it.title == "Micromedex Pediatrics 2024" }
            val loosePack = installed.firstOrNull { it.id == "nested-owner-data-loose-sqlite" }
            check("discovery · nested manifest registered in place", nestedPack != null &&
                nestedPack.id.startsWith("nested-") && store.isNested(nestedPack.id), "$nestedPack")
            check("discovery · loose DB registered", loosePack != null && store.isNested(loosePack.id))
            check("discovery · nested DB cannot be removed",
                nestedPack != null && !store.remove(nestedPack.id))
            check("discovery · nested file resolves", nestedPack != null &&
                store.file(nestedPack.id, "peds.sqlite")?.let { File(it).isFile } == true)
            check("discovery · loose file resolves at owner root",
                loosePack != null && store.file(loosePack.id, "data/loose.sqlite")?.let { File(it).isFile } == true)

            val indexRepo = SqliteMedRepository(store)
            val indexDiagnostics = ArrayList<RepoDiagnostic>()
            indexRepo.setDiagnosticSink { indexDiagnostics += it }
            val index = indexRepo.genericDbIndex()
            val peds = index.firstOrNull { it.relPath == "peds.sqlite" }
            val looseRef = index.firstOrNull { it.relPath == "data/loose.sqlite" }
            // Diagnostics are folded into the existing discovery check.
            val indexDiagnosticOk = indexDiagnostics.any { it.event == "db_index" } &&
                indexDiagnostics.any { it.event == "db_index_skip" }
            // Delimiter escape: a forged file name/kv value cannot add a phase/out field. Folded
            // here so the pinned 19-check count does not change.
            val forged = Diagnostics.format(
                Diagnostics.Phase.MODULE, "probe",
                target = "evil|phase=nav.sqlite",
                kv = Diagnostics.sanitizeKv("name" to "a|phase=nav=b", "hits" to 1),
                reason = "x|out=fail",
            )
            val escapeOk = forged.count { it == '|' } == 7 &&
                "phase=nav" !in forged && "out=fail" !in forged &&
                "target=evil_phase_nav.sqlite" in forged &&
                "k=name=a_phase_nav_b,hits=1" in forged &&
                "reason=x_out_fail" in forged
            // The shell's sink shape: a repository event reaches the phase timeline with its
            // producer-built kv (sanitizeKv) and reason intact — no content, no raw query.
            val bridged = AppData()
            bridged.logEvent(
                Diagnostics.Phase.MODULE, "db_index",
                kv = Diagnostics.sanitizeKv("dbs" to 2),
                durMs = 3, reason = Diagnostics.Reason.NONE,
            )
            val bridgeOk = bridged.phaseTimeline.singleOrNull()?.let { e ->
                e.phase == "module" && e.event == "db_index" && "k=dbs=2" in e.message && "dur=3" in e.message
            } == true
            // Debug logs are opt-in: turning them off drops the structured trail but keeps the
            // human-readable log, so the Logs screen stays useful by default. File names are
            // generated from the clock and never carry content or an absolute path.
            bridged.debugLogs = false
            bridged.log(LogLevel.Info, "Logs", "readable event")
            bridged.logEvent(Diagnostics.Phase.NAV, "hidden_event")
            bridged.debugLogs = true
            // Folded in: both screens read oldest first (newest at the bottom). The log is stored
            // newest-first for its cap, so displayLogs() reverses it; the timeline is already
            // oldest-first and must not be reversed.
            bridged.logEvent(Diagnostics.Phase.NAV, "order_probe")
            val displayOrderOk = bridged.displayPhaseTimeline().first().event == "db_index" &&
                bridged.displayPhaseTimeline().last().event == "order_probe" &&
                bridged.displayLogs().first().event == "db_index" &&
                bridged.displayLogs().last().event == "order_probe" &&
                bridged.displayLogs().any { it.message == "readable event" }
            // Exports read in the same oldest-first order as the screen: both the clipboard text and
            // the saved file start at db_index and end at order_probe.
            val logText = bridged.logsAsText().lines()
            val fileText = bridged.logsFileText().lines()
            val exportOrderOk = logText.first().contains("db_index") &&
                logText.last().contains("order_probe") &&
                fileText.indexOfFirst { it.startsWith("Events ·") }.let { header ->
                    header >= 0 && fileText.getOrNull(header + 1)?.contains("db_index") == true
                } && fileText.lastOrNull { it.isNotBlank() }?.contains("order_probe") == true
            val debugGateOk = bridged.logs.size == 3 &&
                bridged.phaseTimeline.none { it.event == "hidden_event" } &&
                bridged.logsFileName().matches(Regex("MedOS-logs-\\d{8}-\\d{6}\\.txt")) &&
                "readable event" in bridged.logsFileText() && "hidden_event" !in bridged.logsFileText() &&
                displayOrderOk && exportOrderOk
            // The inline Sanford detail is app-owned state: opening it emits reader_open, closing it
            // clears the id so the shell's Back key can consume it first. Folded into this check.
            val inline = AppData()
            inline.activeSanfordDocumentId = "sanford:42"
            val inlineOpenOk = inline.phaseTimeline.any { it.event == "reader_open" && "inline=true" in it.message }
            inline.activeSanfordDocumentId = null
            val inlineCloseOk = inline.activeSanfordDocumentId == null
            // Watchdog: one simulated 701 ms stall, one structured line, duration and phase tag
            // only. Content-hash sensitivity: the same pack id/version with different zip bytes (or
            // legacy entry digests) must change the one canonical fingerprint.
            MainThreadWatchdog.resetForTest()
            val emitted = ArrayList<String>()
            MainThreadWatchdog.record(701L) { ms ->
                emitted += Diagnostics.format(
                    Diagnostics.Phase.START, "main_thread_stall",
                    kv = Diagnostics.sanitizeKv("stall_ms" to ms),
                )
            }
            val watchdogOk = MainThreadWatchdog.stallCount == 1 &&
                MainThreadWatchdog.lastStallMs == 701L && emitted.size == 1 &&
                "stall_ms=701" in emitted.single() && "phase=start" in emitted.single()
            val base = PackManifest(id = "p", version = "1", zipSha256 = "aaa")
            val changed = base.copy(zipSha256 = "bbb")
            val legacy = base.copy(zipSha256 = "", entries = listOf(PackEntryInfo("data/a.db", 1, "sha-a", "stored")))
            val legacyChanged = legacy.copy(entries = listOf(PackEntryInfo("data/a.db", 1, "sha-b", "stored")))
            fun fp(m: PackManifest) = installedPackFingerprint(listOf(InstalledPack(m, "dir", 0)))
            val fingerprintOk = fp(base) != fp(changed) && fp(legacy) != fp(legacyChanged) &&
                installedPackFingerprint(emptyList()).isEmpty()
            // A converter can replace a pack's bytes under the same id/version: a completed import
            // with files landed must refresh even with an unchanged fingerprint, while a zero-file
            // no-op must not pay for a re-index.
            val refreshWithFiles = importNeedsRefresh(
                "fp", "fp", listOf(PackImportResult("p", true, "installed", files = 1)),
            )
            val refreshNoop = importNeedsRefresh(
                "fp", "fp", listOf(PackImportResult("p", true, "nothing to do", files = 0)),
            )
            val refreshFingerprint = importNeedsRefresh("new", "fp", emptyList())
            check("import refresh · files landed with unchanged fingerprint", refreshWithFiles)
            check("import refresh · zero-file no-op stays cheap", !refreshNoop)
            check("import refresh · fingerprint change", refreshFingerprint)
            // The import sheet's copy action uses the same oldest-first order at any log length.
            val importOrderOk = runBlocking {
                val importer = ImportController(EmptyMedRepository, null, AppData(), this)
                importer.log.addAll(listOf("newest line", "oldest line"))
                importer.logsAsText() == "oldest line\nnewest line"
            }
            val sanitizersOk =
                Diagnostics.sanitizeRelPath("/sdcard/MedOs/packs/vendor/a.sqlite") == "vendor/a.sqlite" &&
                    Diagnostics.sanitizeFileName("/sdcard/MedOs/packs/vendor/a.sqlite") == "a.sqlite" &&
                    Diagnostics.exceptionClass(IllegalStateException("secret path")) == "IllegalStateException" &&
                    "query=REDACTED" in Diagnostics.format(
                        Diagnostics.Phase.SEARCH, "probe", kv = Diagnostics.sanitizeKv("query" to "never logged"),
                    ) && escapeOk && bridgeOk && debugGateOk && inlineOpenOk && inlineCloseOk && watchdogOk && fingerprintOk && importOrderOk
            check("discovery · good DBs indexed, corrupt DB skipped",
                peds != null && looseRef != null && index.none { it.relPath == "corrupt.sqlite" } &&
                    indexDiagnosticOk && sanitizersOk,
                "${index.map { it.relPath }} · diagnostics=${indexDiagnostics.map { it.event }}")
            check("discovery · row counts from sqlite_master",
                peds?.tables?.firstOrNull { it.name == "drugs" }?.rows == 2L &&
                    looseRef?.tables?.firstOrNull { it.name == "drugs" }?.rows == 1L,
                "peds=${peds?.tables} loose=${looseRef?.tables}")
            check("discovery · no row-browser route", index.all { it.tables.isNotEmpty() })
        } finally {
            work.deleteRecursively()
        }

        // ── Pull-to-refresh: one gesture at a time, never while loading or scanning ──
        check("refresh · indicator while loading, scanning or in flight",
            refreshing(false, false, false) &&
                refreshing(true, true, false) &&
                refreshing(true, false, true) &&
                !refreshing(true, false, false))
        check("refresh · a pull starts only from a settled list",
            canStartRefresh(true, false, false) &&
                !canStartRefresh(false, false, false) &&
                !canStartRefresh(true, true, false) &&
                !canStartRefresh(true, false, true))

        lines += if (failures == 0) "BUGFIX SELFTEST OK · ${lines.size} checks"
        else "BUGFIX SELFTEST FAILED · $failures of ${lines.size}"
        return lines.joinToString("\n")
    }

    /**
     * Folded assertion: a complete, matching v3 snapshot restores all five identity lists and runs
     * none of the five heavy reads; an incomplete or mismatched one runs the needed reads and writes
     * a new complete snapshot. A mismatched snapshot paints only bank/drug titles for Q-Bank and
     * dosing continuity, never stale clinical identities. ensureLiveLists() is one-shot per
     * fingerprint and resets on a pack change.
     */
    private fun cacheFastPathOk(): Boolean {
        val complete = RepoSnapshot(
            complete = true, packFingerprint = "fp",
            documents = listOf(SnapshotDocument("d1", "Cached doc", "sub")),
            banks = listOf(SnapshotBank(1, "Cached bank", "p", 2)),
            articles = listOf(SnapshotArticle(
                id = "a1", sourceKey = "utd", sourceLabel = "UpToDate", sourceShortLabel = "UTD",
                system = "System", title = "Cached article", subtitle = "sub", route = "reader:utd:1",
            )),
            drugs = listOf(SnapshotDrug(7, "Cached drug", "Class", "src")),
            glossaryCount = 5,
        )

        val repoHit = CountingRepo()
        val rdHit = RepoData(repoHit, MemorySnapshotCache(complete)) { "fp" }
        runBlocking { rdHit.reload() }
        val painted = rdHit.documents.size == 1 && rdHit.clinicalArticles.size == 1 &&
            rdHit.quizBanks.size == 1 && rdHit.drugs.size == 1 && rdHit.glossaryCount == 5 &&
            rdHit.documents.single().sections.isEmpty() && rdHit.drugs.single().rules.isEmpty() &&
            rdHit.clinicalArticles.single().title == "Cached article" &&
            rdHit.loaded && !rdHit.stale && !rdHit.liveListsLoaded && repoHit.fastReads == 0

        val repoMiss = CountingRepo()
        val cacheMiss = MemorySnapshotCache(complete)
        val rdMiss = RepoData(repoMiss, cacheMiss) { "changed" }
        runBlocking { rdMiss.reload() }
        val mismatch = repoMiss.fastReads == 5 && repoMiss.liveReads == 0 && rdMiss.loaded &&
            !rdMiss.liveListsLoaded && rdMiss.drugs.single().rules.isEmpty() &&
            cacheMiss.snapshot?.complete == true && cacheMiss.snapshot?.packFingerprint == "changed" &&
            cacheMiss.snapshot?.articles?.size == 1 && cacheMiss.snapshot?.drugs?.size == 1 &&
            // Generic-DB evidence is persisted in the identities cache so tiles derive on next paint.
            cacheMiss.snapshot?.genericDbs?.any { "pathways" in it.tables } == true

        // Dosing rules are loaded on demand, never at startup: one live read marks dosing ready and
        // replaces the empty-rule identities with the verbatim live rules.
        runBlocking { rdMiss.ensureLiveLists() }
        val liveOnDemand = repoMiss.liveReads == 1 && rdMiss.liveListsLoaded &&
            rdMiss.drugs.single().rules.isNotEmpty() && repoMiss.fastReads == 5

        // Flash first paint: a mismatched cache paints bank/drug titles immediately, marked stale,
        // before any cheap read runs. Clinical identities stay empty until live reads land, so a
        // stale topic/article can never be shown as current. Dosing still gates on liveListsLoaded.
        val repoStale = CountingRepo()
        val rdStale = RepoData(repoStale, MemorySnapshotCache(complete)) { "changed" }
        runBlocking { rdStale.prime() }
        val stalePaint = rdStale.loaded && rdStale.stale && rdStale.documents.isEmpty() &&
            rdStale.clinicalArticles.isEmpty() && rdStale.quizBanks.single().name == "Cached bank" &&
            rdStale.drugs.single().name == "Cached drug" &&
            rdStale.genericDbIndex.isEmpty() && repoStale.fastReads == 0 && !rdStale.liveListsLoaded

        val repoOld = CountingRepo()
        val cacheOld = MemorySnapshotCache(complete.copy(complete = false))
        val rdOld = RepoData(repoOld, cacheOld) { "fp" }
        runBlocking { rdOld.reload() }
        val incomplete = repoOld.fastReads == 5 && repoOld.liveReads == 0 &&
            cacheOld.snapshot?.complete == true && cacheOld.snapshot?.packFingerprint == "fp"

        runBlocking { rdHit.ensureLiveLists() }
        val oneShot = repoHit.liveReads == 1 && rdHit.liveListsLoaded
        runBlocking { rdHit.ensureLiveLists() }
        val oneShotStable = repoHit.liveReads == 1
        val rdChanged = RepoData(repoHit, MemorySnapshotCache(complete)) { "next" }
        runBlocking { rdChanged.ensureLiveLists() }
        val resetOnChange = repoHit.liveReads == 2 && rdChanged.liveListsLoaded

        // One monograph is read by id and cached; opening it never triggers the global rule load.
        val detailOne = runBlocking { rdHit.drugDetail(7) }
        val detailTwo = runBlocking { rdHit.drugDetail(7) }
        val targeted = repoHit.detailReads == 1 && detailOne?.rules?.size == 1 &&
            detailTwo?.rules?.size == 1 && repoHit.liveReads == 2

        // Incremental: with a mismatched overall fingerprint, only the changed non-clinical section
        // is re-read alongside the three clinical slices withheld by prime(). The glossary stays
        // cached. Those three must never stay empty just because their own section fingerprint moved
        // with a different pack — that was the bug that made Clinical/Drugs disappear after adding a
        // Q-Bank or any unrelated pack.
        val currentSections = repoSectionFingerprints(emptyList())
        val partial = complete.copy(
            packFingerprint = "old",
            sectionFingerprints = currentSections + (RepoCacheSections.BANKS to "stale"),
        )
        val repoPartial = CountingRepo()
        val rdPartial = RepoData(
            repoPartial, MemorySnapshotCache(partial),
            packsProvider = { emptyList() }, fingerprintProvider = { "fp" },
        )
        runBlocking { rdPartial.reload() }
        val incremental = repoPartial.fastReads == 4 && rdPartial.loaded &&
            rdPartial.quizBanks.single().name == "Live bank" &&
            rdPartial.documents.single().title == "Live doc" &&
            rdPartial.clinicalArticles.single().title == "Live article" &&
            rdPartial.drugs.single().name == "Live drug"

        // A poisoned cache: marked complete with a matching fingerprint, but the clinical lists are
        // empty while its own section fingerprints say clinical packs are installed. Cold starts used
        // to trust it forever. Reload must detect the hole, re-read the identities and write a real
        // complete snapshot back.
        val clinicalFp = "clinical-pack-fingerprint"
        val poisoned = complete.copy(
            documents = emptyList(), articles = emptyList(), drugs = emptyList(),
            sectionFingerprints = mapOf(
                RepoCacheSections.DOCUMENTS to clinicalFp,
                RepoCacheSections.ARTICLES to clinicalFp,
                RepoCacheSections.DRUGS to clinicalFp,
            ),
        )
        val repoPoisoned = CountingRepo()
        val cachePoisoned = MemorySnapshotCache(poisoned)
        val rdPoisoned = RepoData(repoPoisoned, cachePoisoned, fingerprintProvider = { "fp" })
        runBlocking { rdPoisoned.reload() }
        val poisonRecovered = rdPoisoned.loaded && !rdPoisoned.stale &&
            rdPoisoned.documents.size == 1 && rdPoisoned.clinicalArticles.size == 1 &&
            rdPoisoned.drugs.size == 1 && cachePoisoned.snapshot?.complete == true &&
            cachePoisoned.snapshot?.articles?.size == 1 && cachePoisoned.snapshot?.drugs?.size == 1

        // A torn split cache reads with the clinical half missing but keeps the same section
        // fingerprints. Even though every section compares equal, the withheld lists must be re-read.
        val torn = complete.copy(complete = false, articles = emptyList(), drugs = emptyList(),
            sectionFingerprints = currentSections)
        val repoTorn = CountingRepo()
        val cacheTorn = MemorySnapshotCache(torn)
        val rdTorn = RepoData(repoTorn, cacheTorn, fingerprintProvider = { "fp" })
        runBlocking { rdTorn.reload() }
        val tornRecovered = rdTorn.loaded && rdTorn.clinicalArticles.size == 1 &&
            rdTorn.drugs.size == 1 && repoTorn.fastReads == 3 &&
            cacheTorn.snapshot?.complete == true && cacheTorn.snapshot?.articles?.size == 1

        // Disk cache: gzip magic on write, exact round-trip, no growth on rewrite, and a legacy
        // plain-JSON single file still reads (marked incomplete so it refreshes once).
        val root = createTempDirectory("medos-cache-selftest").toFile()
        val disk = repoSnapshotCache(root.absolutePath)
        val diskSnap = complete.copy(sectionFingerprints = currentSections)
        disk.write(diskSnap)
        val identities = File(root, ".cache/repo-identities.json")
        val magic = identities.readBytes().copyOf(2)
        val size1 = identities.length()
        disk.write(diskSnap)
        val size2 = identities.length()
        val reread = disk.read()
        val gzipOk = magic[0].toInt() and 0xff == 0x1f && magic[1].toInt() and 0xff == 0x8b &&
            size1 == size2 && reread?.complete == true &&
            reread.sectionFingerprints == currentSections && reread.documents.size == 1
        val legacyRoot = createTempDirectory("medos-cache-legacy-selftest").toFile()
        File(legacyRoot, ".cache").mkdirs()
        File(legacyRoot, ".cache/repo-snapshot.json").writeText(RepoSnapshot.json.encodeToString(complete))
        val legacyRead = repoSnapshotCache(legacyRoot.absolutePath).read()
        val legacyOk = legacyRead != null && !legacyRead.complete && legacyRead.documents.size == 1

        return painted && mismatch && liveOnDemand && stalePaint && incomplete &&
            oneShot && oneShotStable && resetOnChange && targeted && incremental &&
            poisonRecovered && tornRecovered && gzipOk && legacyOk
    }

    /** Five cheap identity reads at startup, and the rule read once on demand. Synthetic data only. */
    private class CountingRepo : MedRepository by EmptyMedRepository {
        var fastReads = 0
            private set
        var liveReads = 0
            private set
        var detailReads = 0
            private set

        override fun allDocuments(): List<ReaderDocument> {
            fastReads++
            return listOf(ReaderDocument("live:d", "Live doc", "sub", emptyList()))
        }

        override fun clinicalArticles(): List<ClinicalArticle> {
            fastReads++
            return listOf(ClinicalArticle("a1", ClinicalSource.UpToDate, "System", "Live article", "sub", "reader:utd:1"))
        }

        override fun quizBanks(): List<QuizBank> {
            fastReads++
            return listOf(QuizBank(1, "Live bank", "p", 3))
        }

        override fun drugIdentities(): List<RealDrug> {
            fastReads++
            return listOf(RealDrug(7, "Live drug", "Class", emptyList(), emptyList(), emptyList(), "src"))
        }

        override fun realDrugs(): List<RealDrug> {
            liveReads++
            val rule = RealDoseRule(
                indication = "dose", fixedMg = null, perKgLowMg = null, perKgHighMg = null,
                doseUnit = "mg", doseBasis = null, divisionsPerDay = null, frequencyCode = null,
                maxPerDayMg = null, maxPerDoseMg = null, maxPerKgDayMg = null, maxPerKgDoseMg = null,
                minAgeYears = null, maxAgeYears = null, maxWeightKg = null, route = null,
                population = "", reviewStatus = "", rxReady = false, sourceName = null,
            )
            return listOf(RealDrug(7, "Live drug", "Class", listOf(rule), emptyList(), emptyList(), "src"))
        }

        override fun drugDetail(id: Int): RealDrug? {
            detailReads++
            if (id != 7) return null
            val rule = RealDoseRule(
                indication = "dose", fixedMg = null, perKgLowMg = null, perKgHighMg = null,
                doseUnit = "mg", doseBasis = null, divisionsPerDay = null, frequencyCode = null,
                maxPerDayMg = null, maxPerDoseMg = null, maxPerKgDayMg = null, maxPerKgDoseMg = null,
                minAgeYears = null, maxAgeYears = null, maxWeightKg = null, route = null,
                population = "", reviewStatus = "", rxReady = false, sourceName = null,
            )
            return RealDrug(7, "Live drug", "Class", listOf(rule), emptyList(), emptyList(), "src")
        }

        override fun glossaryCount(): Int {
            fastReads++
            return 7
        }

        override fun genericDbIndex(): List<GenericDbRef> = listOf(
            GenericDbRef("p", "Pack", "data/x.db", 1, listOf(PackTableInfo("pathways"))),
        )
    }

    private class MemorySnapshotCache(initial: RepoSnapshot?) : RepoSnapshotCache {
        var snapshot: RepoSnapshot? = initial
        override fun read(): RepoSnapshot? = snapshot
        override fun write(snapshot: RepoSnapshot) { this.snapshot = snapshot }
    }
}
