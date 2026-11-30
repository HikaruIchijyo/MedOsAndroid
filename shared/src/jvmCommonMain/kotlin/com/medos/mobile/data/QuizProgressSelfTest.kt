package com.medos.mobile.data

import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Clock

/**
 * Offline coverage for [QuizProgress] (H1): record/due/legacy decode/cap eviction/clearWrong/
 * reset/export-import and persistence over the same in-memory storage. Synthetic ids only.
 */
object QuizProgressSelfTest {

    private class MemoryStorage : SettingsStorage {
        val values = LinkedHashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) { values[key] = value }
    }

    fun run(): String {
        val checks = ArrayList<Pair<String, Boolean>>()
        fun check(name: String, ok: Boolean) { checks += name to ok }
        val store = MemoryStorage()
        val p = QuizProgress(store)

        // record: counts, choice and the spaced-repetition schedule all come from real answers.
        p.record(7, 1, true, choiceId = 2)
        p.record(7, 2, false, choiceId = 3)
        p.record(8, 5, true)
        check("result", p.result(7, 1) == true && p.result(7, 2) == false)
        check("choice", p.choice(7, 2) == 3)
        check("counts", p.answered(7) == 2 && p.correct(7) == 1 && p.wrongCount(7) == 1)
        check("bank stats", p.bankStats().firstOrNull()?.first == 7)
        check("wrong ids", p.wrongIds(7) == listOf(2))

        // due ordering: a wrong answer is due immediately, a correct one no sooner than a day.
        val wrongSrs = p.schedule(7, 2)!!
        val rightSrs = p.schedule(7, 1)!!
        check("schedule", wrongSrs.intervalDays == 0 && rightSrs.intervalDays >= 1 && wrongSrs.dueAt < rightSrs.dueAt)
        val now = Clock.System.now().toEpochMilliseconds()
        check("wrong due now", p.dueIds(7, now).contains(2) && p.allDueIds(now).contains(7 to 2))
        check("correct not due yet", !p.dueIds(7, now).contains(1))
        check("due later", p.dueIds(7, now + 10 * Srs.Day).containsAll(listOf(1, 2)))
        check("all due", p.allDueIds(now + 10 * Srs.Day).size == 3)

        // Flashcards "Got it" waits for the interval; "Again" requeues the card right away.
        val review = QuizProgress(MemoryStorage())
        review.record(11, 1, false)
        val freshNow = Clock.System.now().toEpochMilliseconds()
        check("player wrong due", review.allDueIds(freshNow).contains(11 to 1))
        review.record(11, 1, true) // "Got it"
        val gotIt = review.schedule(11, 1)!!
        check("got it waits", gotIt.intervalDays >= 1 && gotIt.dueAt > freshNow &&
            !review.allDueIds(freshNow).contains(11 to 1))
        review.record(11, 2, false)
        review.record(11, 2, false) // "Again"
        val again = review.schedule(11, 2)!!
        check("again requeued", again.attempts == 2 && again.intervalDays == 0 &&
            review.allDueIds(Clock.System.now().toEpochMilliseconds()).contains(11 to 2))

        // persistence: a fresh instance over the same storage sees results and schedules. Drain the
        // ordered writer first — the answers above were queued, not written inline on this thread.
        runBlocking { SaveWriter.flush() }
        val reopened = QuizProgress(store)
        check("persist result", reopened.result(7, 1) == true && reopened.result(7, 2) == false)
        check("persist schedule", reopened.schedule(7, 2)?.dueAt == wrongSrs.dueAt)

        // export / import round-trip across two independent instances.
        val exported = reopened.exportText()
        val imported = QuizProgress(MemoryStorage())
        check("import", imported.importText(exported))
        check("round-trip", imported.result(7, 2) == false && imported.choice(7, 2) == 3 &&
            imported.schedule(7, 1)?.intervalDays == rightSrs.intervalDays)

        // legacy three-part rows still load, with no invented choice or schedule (due now).
        val legacyStore = MemoryStorage()
        legacyStore.write("qbank_progress", "9:11:1;9:12:0")
        val legacy = QuizProgress(legacyStore)
        check("legacy rows", legacy.result(9, 11) == true && legacy.result(9, 12) == false)
        check("legacy no srs", legacy.choice(9, 11) == null && legacy.schedule(9, 11) == null)
        check("legacy due now", legacy.dueIds(9, now).containsAll(listOf(11, 12)))

        // clearWrong keeps only correct answers and recounts.
        val cw = QuizProgress(MemoryStorage())
        cw.record(1, 1, true)
        cw.record(1, 2, false, choiceId = 4)
        cw.clearWrong()
        check("clearWrong", cw.result(1, 1) == true && cw.result(1, 2) == null &&
            cw.wrongIds(1).isEmpty() && cw.answered(1) == 1)

        // reset wipes all progress.
        cw.reset()
        check("reset", cw.totalAnswered == 0 && cw.answered(1) == 0 && cw.exportText().isEmpty())

        // cap eviction: the compact store never grows past its cap, and exactly the overflow drops.
        // (Which keys drop is an implementation detail of the snapshot map's iteration order.)
        val cap = QuizProgress(MemoryStorage())
        repeat(5002) { i -> cap.record(3, i, true) }
        val survivors = (0 until 5002).count { cap.result(3, it) != null }
        check("cap eviction", cap.totalAnswered == 5000 && survivors == 5000 && cap.correct(3) == 5000)

        val failed = checks.filter { !it.second }.map { it.first }
        return if (failed.isEmpty()) {
            "quiz progress self-test OK · ${checks.size} checks · record/due/legacy/cap/clear/reset/export+persist"
        } else {
            "quiz progress self-test FAILED · ${failed.joinToString(", ")}"
        }
    }
}
