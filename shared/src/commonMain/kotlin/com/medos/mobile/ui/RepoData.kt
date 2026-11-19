package com.medos.mobile.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.medos.mobile.data.DataStatus
import com.medos.mobile.data.EmptyMedRepository
import com.medos.mobile.data.MedRepository
import com.medos.mobile.data.QuizSubject
import com.medos.mobile.data.ReaderDocument
import com.medos.mobile.data.RealDrug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One snapshot of the heavy lists every screen needs: documents, drugs, Q-Bank subjects, the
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
    var quizSubjects by mutableStateOf<List<QuizSubject>>(emptyList())
        private set
    var drugs by mutableStateOf<List<RealDrug>>(emptyList())
        private set
    var glossaryCount by mutableStateOf(0)
        private set
    var status by mutableStateOf(DataStatus())
        private set

    /** True once the content lists are readable (from the cache or from the packs). */
    var loaded by mutableStateOf(false)
        private set

    /** True once the integrity scan has finished; until then "no content" is not a safe answer. */
    var statusLoaded by mutableStateOf(false)
        private set

    /** Bumped after every reload, so one-shot work (the startup log line) runs once per snapshot. */
    var revision by mutableStateOf(0)
        private set

    private var primed = false

    /** Paint the previous session's lists before the packs are opened. */
    private suspend fun prime() {
        if (primed) return
        primed = true
        val snapshot = withContext(Dispatchers.IO) { runCatching { cache?.read() }.getOrNull() } ?: return
        if (snapshot.version != RepoSnapshot.VERSION) return
        if (snapshot.documents.isNotEmpty()) {
            documents = snapshot.documents.map { ReaderDocument(it.id, it.title, it.subtitle, emptyList()) }
        }
        if (snapshot.subjects.isNotEmpty()) {
            quizSubjects = snapshot.subjects.map { QuizSubject(it.id, it.name, it.sourceCount, it.questionCount) }
        }
        glossaryCount = snapshot.glossaryCount
        if (documents.isNotEmpty() || quizSubjects.isNotEmpty()) loaded = true
    }

    suspend fun reload() {
        prime()
        // Lists first: these are what Home, Library, Clinical and Q-Bank show.
        withContext(Dispatchers.IO) {
            documents = repo.allDocuments()
            quizSubjects = repo.quizSubjects()
            drugs = repo.realDrugs()
            glossaryCount = repo.glossaryCount()
        }
        loaded = true
        revision += 1
        withContext(Dispatchers.IO) { runCatching { cache?.write(currentSnapshot()) } }
        // Integrity scan last: it reads every installed pack's manifest and must not delay the UI.
        status = withContext(Dispatchers.IO) { repo.dataStatus() }
        statusLoaded = true
        revision += 1
    }

    private fun currentSnapshot() = RepoSnapshot(
        documents = documents.map { SnapshotDocument(it.id, it.title, it.subtitle) },
        subjects = quizSubjects.map { SnapshotSubject(it.id, it.name, it.sourceCount, it.questionCount) },
        glossaryCount = glossaryCount,
    )
}

private val EmptyRepoData = RepoData(EmptyMedRepository)

/** The current snapshot. Always provided by `MedApp`; the empty default keeps previews working. */
val LocalRepoData = staticCompositionLocalOf { EmptyRepoData }
