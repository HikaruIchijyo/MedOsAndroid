package com.medos.mobile.ui

import com.medos.mobile.data.MedRepository
import com.medos.mobile.data.QuizBank
import com.medos.mobile.data.QuizQuestion
import com.medos.mobile.data.QuizRecent
import com.medos.mobile.data.QuizSubject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Stable identity of one question block. A provisional snapshot and the confirmed read must map to
 * the same key, or the player would throw away answers when the real rows land. The path-derived
 * recent key keeps the identity across re-imports; the remaining fields separate blocks inside one
 * bank. Ids are sorted so two selections of the same subjects never collide or duplicate.
 */
internal data class QuestionSnapshotKey(
    val recentKey: String,
    val sourceId: String,
    val sourceTitle: String,
    val systemId: Int?,
    val subjectIds: List<Int>,
    val redo: Boolean,
    val redoIds: List<Int>,
    val blockSize: Int,
) {
    fun value(): String = listOf(
        recentKey, sourceId, sourceTitle, systemId?.toString().orEmpty(),
        subjectIds.sorted().joinToString(","),
        if (redo) "redo" else "block", redoIds.sorted().joinToString(","), blockSize.toString(),
    ).joinToString("|")
}

internal fun questionSnapshotKey(
    bank: QuizBank?, subject: QuizSubject?, family: String,
    systemId: Int?, subjectIds: Set<Int>, redoIds: List<Int>?, blockSize: Int,
): QuestionSnapshotKey = QuestionSnapshotKey(
    recentKey = bank?.let { QuizRecent.key(it, subject, family) }.orEmpty(),
    sourceId = bank?.sourceId.orEmpty(),
    sourceTitle = bank?.sourceTitle.orEmpty(),
    systemId = systemId,
    subjectIds = subjectIds.sorted(),
    redo = redoIds != null,
    redoIds = redoIds.orEmpty(),
    blockSize = blockSize,
)

/**
 * Bounded question reads shared by the Q-Bank player, redo/flashcard views and export.
 *
 * No UI caller asks for `Int.MAX_VALUE` questions: a block reads at most its configured size, an
 * explicit-id view reads only those ids, and a full-bank read walks fixed pages. [onPage] lets the
 * player publish the first page immediately instead of holding an empty frame until the last page.
 */
internal object QuizQuestionLoads {
    private const val PAGE_SIZE = 200

    /** One configured block. [blockSize] <= 0 means every question in the filtered slice. */
    suspend fun block(
        repo: MedRepository,
        bankId: Int,
        subjectId: Int? = null,
        systemId: Int? = null,
        subjectIds: Set<Int>? = null,
        blockSize: Int,
        onPage: (List<QuizQuestion>) -> Unit = {},
    ): List<QuizQuestion> = withContext(Dispatchers.IO) {
        if (blockSize <= 0) {
            pages(repo, bankId, subjectId, systemId, subjectIds, null, Int.MAX_VALUE, onPage)
        } else {
            pages(repo, bankId, subjectId, systemId, subjectIds, null, blockSize, onPage)
        }
    }

    /** Exactly these question ids, in the bank's own id order. An empty set reads nothing. */
    suspend fun ids(
        repo: MedRepository,
        bankId: Int,
        ids: Set<Int>,
        onPage: (List<QuizQuestion>) -> Unit = {},
    ): List<QuizQuestion> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) emptyList()
        else pages(repo, bankId, null, null, null, ids, ids.size, onPage)
    }

    /** Every question of a bank, for export only. Never used to paint a screen's first frame. */
    suspend fun all(
        repo: MedRepository,
        bankId: Int,
    ): List<QuizQuestion> = withContext(Dispatchers.IO) {
        pages(repo, bankId, null, null, null, null, Int.MAX_VALUE) {}
    }

    /**
     * [max] is either the configured block length, the explicit-id count, or [Int.MAX_VALUE] for
     * export. Each repository call stays at PAGE_SIZE; a short page ends the walk.
     */
    private suspend fun pages(
        repo: MedRepository,
        bankId: Int,
        subjectId: Int?,
        systemId: Int?,
        subjectIds: Set<Int>?,
        questionIds: Set<Int>?,
        max: Int,
        onPage: (List<QuizQuestion>) -> Unit,
    ): List<QuizQuestion> {
        val out = ArrayList<QuizQuestion>()
        var offset = 0
        while (offset < max) {
            val take = minOf(PAGE_SIZE, max - offset)
            val page = repo.quizQuestions(
                bankId, subjectId, systemId, take, subjectIds, offset, questionIds,
            )
            if (page.isEmpty()) break
            out += page
            onPage(page)
            offset += page.size
            if (page.size < take) break
        }
        return out
    }
}
