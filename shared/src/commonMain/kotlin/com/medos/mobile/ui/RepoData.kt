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
 */
@Stable
class RepoData(private val repo: MedRepository) {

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

    /** True once the first snapshot has landed; screens can tell "empty" from "still loading". */
    var loaded by mutableStateOf(false)
        private set

    /** Bumped after every reload, so one-shot work (the startup log line) runs once per snapshot. */
    var revision by mutableStateOf(0)
        private set

    suspend fun reload() = withContext(Dispatchers.IO) {
        // Assigned one at a time so the first card appears as soon as its list is ready instead of
        // waiting for the slowest one (the drug reference is the big one).
        status = repo.dataStatus()
        loaded = true
        documents = repo.allDocuments()
        quizSubjects = repo.quizSubjects()
        glossaryCount = repo.glossaryCount()
        drugs = repo.realDrugs()
        revision += 1
    }
}

private val EmptyRepoData = RepoData(EmptyMedRepository)

/** The current snapshot. Always provided by `MedApp`; the empty default keeps previews working. */
val LocalRepoData = staticCompositionLocalOf { EmptyRepoData }
