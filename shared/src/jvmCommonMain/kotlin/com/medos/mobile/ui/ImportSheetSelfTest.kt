package com.medos.mobile.ui

import com.medos.mobile.data.AppData
import com.medos.mobile.data.ClinicalArticle
import com.medos.mobile.data.ClinicalSource
import com.medos.mobile.data.EmptyMedRepository
import com.medos.mobile.data.MedRepository
import com.medos.mobile.data.QuizBank
import com.medos.mobile.data.ReaderDocument
import com.medos.mobile.data.RealDrug
import com.medos.mobile.data.packs.ImportReport
import com.medos.mobile.data.packs.PackImportFailure
import com.medos.mobile.data.packs.PackImportResult
import kotlinx.coroutines.runBlocking

/**
 * Pure checks of the import sheet's one-shot open request and of the bank-refresh signal that
 * follows a completed import. No device, no repository I/O, no Compose window: the controller is
 * built with an empty repository and the snapshot cache is in memory.
 */
object ImportSheetSelfTest {
    fun run(): String {
        val out = StringBuilder()
        var checks = 0
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            checks++
            out.appendLine("${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}")
            if (!ok) failures++
        }

        // ── one-shot sheet token ────────────────────────────────────────────────────────────────
        runBlocking {
            val import = ImportController(EmptyMedRepository, null, AppData(), this)
            val unseenAtStart = import.sheetRequest == 0L && import.takeSheetRequest() == null
            check("sheet · no pending request at start", unseenAtStart)

            import.requestSheet()
            val first = import.sheetRequest
            val singleTake = import.takeSheetRequest() == first && import.takeSheetRequest() == null
            check("sheet · token is taken exactly once", singleTake, "first=$first")

            // A second intent while the sheet is already open must still land: a plain true->true
            // flag swallowed it.
            import.requestSheet()
            val second = import.sheetRequest
            check("sheet · fresh token reopens while open", second > first && import.takeSheetRequest() == second)

            // A user navigation consumes a queued request so it cannot steal the page a moment later.
            import.requestSheet()
            val cancelled = import.sheetRequest
            import.consumeSheetRequest()
            check("sheet · direct navigation cancels queued request",
                import.takeSheetRequest() == null && import.sheetRequest == cancelled)

            import.requestSheet()
            val afterCancel = import.sheetRequest
            check("sheet · requests still monotonic after cancel", afterCancel > cancelled)

            // An error report is itself a sheet request, so a rejected intent-opened file is visible.
            import.consumeSheetRequest()
            import.reportVisibleError("Not a pack")
            check("sheet · visible error raises a request",
                import.visibleError == "Not a pack" && import.takeSheetRequest() != null)
        }

        // ── banks-visible predicate ─────────────────────────────────────────────────────────────
        val report = ImportReport("Live bank", listOf("Live bank"), questionCount = 12)
        fun result(ok: Boolean, files: Int, reportValue: ImportReport? = null, failure: PackImportFailure = PackImportFailure.None) =
            PackImportResult("p", ok, "done", files = files, failure = failure, report = reportValue)

        check("banks · empty batch is not visible", !banksVisibleIn(emptyList()))
        check("banks · ok + report + files is visible", banksVisibleIn(listOf(result(true, 3, report))))
        check("banks · mixed failure is not visible",
            !banksVisibleIn(listOf(result(true, 3, report), result(false, 0))))
        check("banks · zero-file no-op is not visible", !banksVisibleIn(listOf(result(true, 0, report))))
        check("banks · files without a report is not visible", !banksVisibleIn(listOf(result(true, 3))))
        check("banks · password skip is not visible",
            !banksVisibleIn(listOf(result(false, 0, failure = PackImportFailure.Encrypted))))
        check("banks · one visible result among several is enough",
            banksVisibleIn(listOf(result(true, 0), result(true, 4, report), result(true, 0, report))))

        // ── RepoData re-reads BANKS on an import epoch bump even on a valid cache hit ────────────
        check("epoch · BANKS re-read on bump, stable otherwise", epochRefreshOk())

        val header = if (failures == 0) "ImportSheet OK · $checks checks"
        else "ImportSheet FAILED · $failures of $checks checks"
        return "$header\n$out"
    }

    private class MemoryCache(initial: RepoSnapshot?) : RepoSnapshotCache {
        var snapshot: RepoSnapshot? = initial
        override fun read(): RepoSnapshot? = snapshot
        override fun write(snapshot: RepoSnapshot) { this.snapshot = snapshot }
    }

    /** Counts each identity read separately so a bank-only refresh can be distinguished. */
    private class EpochRepo : MedRepository by EmptyMedRepository {
        var docs = 0
            private set
        var articles = 0
            private set
        var banks = 0
            private set
        var drugs = 0
            private set
        var glossary = 0
            private set

        override fun allDocuments(): List<ReaderDocument> {
            docs++
            return listOf(ReaderDocument("live:d", "Live doc", "sub", emptyList()))
        }

        override fun clinicalArticles(): List<ClinicalArticle> {
            articles++
            return listOf(ClinicalArticle("a1", ClinicalSource.UpToDate, "System", "Live article", "sub", "reader:utd:1"))
        }

        override fun quizBanks(): List<QuizBank> {
            banks++
            return listOf(QuizBank(1, "Live bank", "p", 3))
        }

        override fun drugIdentities(): List<RealDrug> {
            drugs++
            return listOf(RealDrug(7, "Live drug", "Class", emptyList(), emptyList(), emptyList(), "src"))
        }

        override fun glossaryCount(): Int {
            glossary++
            return 9
        }
    }

    private fun epochRefreshOk(): Boolean {
        val sections = repoSectionFingerprints(emptyList())
        val cached = RepoSnapshot(
            complete = true,
            packFingerprint = "fp",
            sectionFingerprints = sections,
            documents = listOf(SnapshotDocument("d1", "Cached doc", "sub")),
            banks = listOf(SnapshotBank(1, "Cached bank", "p", 2)),
            articles = listOf(
                SnapshotArticle(
                    id = "a1", sourceKey = "utd", sourceLabel = "UpToDate", sourceShortLabel = "UTD",
                    system = "System", title = "Cached article", subtitle = "sub", route = "reader:utd:1",
                ),
            ),
            drugs = listOf(SnapshotDrug(7, "Cached drug", "Class", "src")),
            glossaryCount = 5,
        )
        var epoch = 0L
        val repo = EpochRepo()
        val rd = RepoData(
            repo, MemoryCache(cached),
            epochProvider = { epoch }, fingerprintProvider = { "fp" },
        )

        runBlocking { rd.reload() }
        val coldHit = repo.banks == 0 && rd.quizBanks.single().name == "Cached bank" && rd.loaded && !rd.stale

        // No bump: another reload with the same fingerprint keeps the cache fast path.
        runBlocking { rd.reload() }
        val stable = repo.banks == 0 && rd.quizBanks.single().name == "Cached bank"

        // The controller bumps after banks land; prime() has already established its baseline, so
        // this bump must force BANKS back into the dirty set despite an unchanged pack fingerprint.
        epoch = 1L
        runBlocking { rd.reload() }
        val refreshed = repo.banks == 1 && rd.quizBanks.single().name == "Live bank"

        // The same epoch must not re-read again; a fresh bump must.
        runBlocking { rd.reload() }
        val once = repo.banks == 1
        epoch = 2L
        runBlocking { rd.reload() }
        val twice = repo.banks == 2
        return coldHit && stable && refreshed && once && twice
    }
}
