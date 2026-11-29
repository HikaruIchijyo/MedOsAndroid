package com.medos.mobile.ui

import com.medos.mobile.data.EmptyMedRepository
import com.medos.mobile.data.QuizAnswer
import com.medos.mobile.data.QuizBank
import com.medos.mobile.data.QuizQuestion
import com.medos.mobile.data.QuizRef
import com.medos.mobile.data.QuizSubject

/**
 * Pure checks of the display-provisional question snapshot. The key must be stable for one block,
 * must separate sources/families/selections, and the store must stay bounded so a snapshot can
 * never grow into a second copy of the bank. No device, no repository rows, no real data.
 */
object QuestionSnapshotSelfTest {
    private fun question(id: Int) = QuizQuestion(
        id = id, subjectId = 1, sourceId = "src", sourceKind = null,
        prompt = "Q$id", explanation = "", correctAnswerId = 1,
        answers = listOf(QuizAnswer(1, "A", null)), refs = emptyList<QuizRef>(),
    )

    fun run(): String {
        val out = StringBuilder()
        var checks = 0
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            checks++
            out.appendLine("${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}")
            if (!ok) failures++
        }

        val bank = QuizBank(7, "Form 1", "pack-a", 1, family = "NBME", rel = "data/f1/Form1.db",
            sourceId = "src-a", sourceTitle = "Medical Database")
        val subject = QuizSubject(1, "Ethics", 1, 1, bankId = 7)
        fun key(
            b: QuizBank = bank, s: QuizSubject? = subject, family: String = "NBME",
            system: Int? = null, ids: Set<Int> = emptySet(), redo: List<Int>? = null, size: Int = 40,
        ) = questionSnapshotKey(b, s, family, system, ids, redo, size).value()

        check("key is stable for the same block", key() == key())
        check("a re-import that re-ids the bank keeps the same key",
            key(b = bank.copy(id = 99, subjects = bank.subjects)) == key())
        check("subject ids are canonical regardless of selection order",
            key(ids = setOf(3, 1, 2)) == key(ids = setOf(2, 3, 1)))
        check("redo ids are canonical regardless of answer order",
            key(redo = listOf(9, 4)) == key(redo = listOf(4, 9)))
        check("a redo block is distinct from a normal block",
            key(redo = listOf(4, 9)) != key(redo = null))
        check("different redo id sets do not collide",
            key(redo = listOf(4, 9)) != key(redo = listOf(4, 8)))
        check("a different source stays a different block",
            key(b = bank.copy(sourceId = "src-b")) != key() &&
                key(b = bank.copy(sourceTitle = "Other Database")) != key())
        check("a different family stays a different block", key(family = "UWorld") != key())
        check("a different system or block size stays a different block",
            key(system = 2) != key() && key(size = 20) != key())
        check("a re-imported bank with a fresh subject object keeps the key",
            key(s = subject.copy(name = "Ethics")) == key())

        val rd = RepoData(EmptyMedRepository)
        check("an unknown key has no snapshot", rd.questionSnapshot("missing") == null)
        rd.rememberQuestionSnapshot("", listOf(question(1)))
        rd.rememberQuestionSnapshot("empty", emptyList())
        check("blank keys and empty rows are never stored",
            rd.questionSnapshot("") == null && rd.questionSnapshot("empty") == null)
        val first = listOf(question(1), question(2))
        rd.rememberQuestionSnapshot("a", first)
        check("a confirmed block paints from the snapshot", rd.questionSnapshot("a") == first)

        val capped = RepoData(EmptyMedRepository)
        repeat(3) { k -> capped.rememberQuestionSnapshot("k$k", listOf(question(k))) }
        check("at most two blocks are kept; the oldest drops",
            capped.questionSnapshot("k0") == null &&
                capped.questionSnapshot("k1") != null && capped.questionSnapshot("k2") != null)
        capped.questionSnapshot("k1") // promote before the next write
        capped.rememberQuestionSnapshot("k3", listOf(question(3)))
        check("reading a snapshot promotes it before eviction",
            capped.questionSnapshot("k1") != null && capped.questionSnapshot("k2") == null)

        val rows = RepoData(EmptyMedRepository)
        rows.rememberQuestionSnapshot("big", (1..120).map(::question))
        rows.rememberQuestionSnapshot("other", (121..240).map(::question))
        check("total rows stay capped at 200 across blocks",
            rows.questionSnapshot("big") == null && rows.questionSnapshot("other")?.size == 120)

        val header = if (failures == 0) "QuestionSnapshot OK · $checks checks"
        else "QuestionSnapshot FAILED · $failures of $checks checks"
        return "$header\n$out"
    }
}
