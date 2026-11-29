package com.medos.mobile.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.medos.mobile.applicationScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

/** Compact spaced-repetition state for one question. Due times are epoch milliseconds, UTC. */
data class Srs(
    val attempts: Int = 0,
    val lastAt: Long = 0L,
    val dueAt: Long = 0L,
    val intervalDays: Int = 0,
    val ease: Double = 2.5,
) {
    companion object { const val Day = 86_400_000L }
}

/**
 * Per-question Q-Bank results, kept for the next launch as one compact string.
 *
 * A key is `bankId:questionId`; the value is whether the answer was right, plus (for a wrong
 * answer) the option the user actually picked. That choice is what lets the Incorrect-answers
 * screen show "your answer" beside the correct one instead of only a red/green flag. The whole map
 * is small (one short entry per answered question, capped), so it lives in the same key/value
 * storage as the settings instead of another database. Counts per bank are kept alongside so the
 * bank and subject rows can show progress without walking the map on every composition.
 *
 * Stored rows are `bank:question:right:choice` (`right` is 1/0, `choice` -1 when unknown). The old
 * three-part `bank:question:right` rows still load, so an existing install upgrades in place.
 */
class QuizProgress(private val storage: SettingsStorage?) {

    // Snapshot-backed so the Q-Bank counters and the Incorrect-answers list recompose the moment
    // an answer is recorded. A plain map left every count frozen until the screen was left and
    // reopened — the "wrong answer did not get added / counter did not update" report.
    private val results = mutableStateMapOf<String, Boolean>()
    /** bankId:questionId -> the option the user picked (only meaningful for a wrong answer). */
    private val choices = mutableStateMapOf<String, Int>()
    /** bankId:questionId -> spaced-repetition schedule for flashcard review. */
    private val srs = mutableStateMapOf<String, Srs>()

    /** bankId -> [answered, correct]. Wrong is simply answered - correct. */
    private var perBank by mutableStateOf(emptyMap<Int, IntArray>())

    init { load() }

    fun result(bankId: Int, questionId: Int): Boolean? = results["$bankId:$questionId"]

    /** The option the user picked for a question, or null when it was not recorded. */
    fun choice(bankId: Int, questionId: Int): Int? = choices["$bankId:$questionId"]

    fun answered(bankId: Int): Int = perBank[bankId]?.get(0) ?: 0

    fun correct(bankId: Int): Int = perBank[bankId]?.get(1) ?: 0

    fun wrongCount(bankId: Int): Int = answered(bankId) - correct(bankId)

    /** Question ids answered incorrectly in one bank, oldest first. */
    fun wrongIds(bankId: Int): List<Int> = results.entries
        .filter { !it.value && it.key.startsWith("$bankId:") }
        .mapNotNull { it.key.substringAfter(':').toIntOrNull() }

    /** Every wrong answer as (bankId, questionId), across all banks. */
    fun allWrongIds(): List<Pair<Int, Int>> = results.entries.filter { !it.value }.mapNotNull { e ->
        val bank = e.key.substringBefore(':').toIntOrNull() ?: return@mapNotNull null
        val question = e.key.substringAfter(':').toIntOrNull() ?: return@mapNotNull null
        bank to question
    }

    fun record(bankId: Int, questionId: Int, correct: Boolean, choiceId: Int? = null) {
        val key = "$bankId:$questionId"
        val now = Clock.System.now().toEpochMilliseconds()
        val prev = srs[key] ?: Srs()
        // A correct answer doubles the gap (min one day). A wrong answer — whether it came from
        // the Q-Bank player or from the Flashcards "Again" button — is due immediately, so the
        // card shows up in the review list right away instead of seeming never to be created.
        // Nothing is prefilled and no date is guessed — these are only schedules for cards answered.
        srs[key] = if (correct) {
            val days = maxOf(1, if (prev.intervalDays == 0) 1 else prev.intervalDays * 2)
            Srs(prev.attempts + 1, now, now + days * Srs.Day, days, minOf(3.0, prev.ease + 0.1))
        } else {
            Srs(prev.attempts + 1, now, now, 0, maxOf(1.3, prev.ease - 0.2))
        }
        results[key] = correct
        if (choiceId != null) choices[key] = choiceId else choices.remove(key)
        while (results.size > MaxEntries) {
            val oldest = results.keys.firstOrNull() ?: break
            results.remove(oldest)
            choices.remove(oldest)
            srs.remove(oldest)
        }
        recount()
        save()
    }

    /** Question ids due for flashcard review in [bankId] now: never-seen cards first, then by due time. */
    fun dueIds(bankId: Int, now: Long = Clock.System.now().toEpochMilliseconds()): List<Int> = results.keys
        .filter { it.startsWith("$bankId:") }
        .filter { key -> srs[key]?.let { it.dueAt <= now } ?: true }
        .mapNotNull { it.substringAfter(':').toIntOrNull() }

    /** Due cards across all banks, as (bankId, questionId). */
    fun allDueIds(now: Long = Clock.System.now().toEpochMilliseconds()): List<Pair<Int, Int>> =
        results.keys.filter { key -> srs[key]?.let { it.dueAt <= now } ?: true }.mapNotNull { key ->
            val bank = key.substringBefore(':').toIntOrNull() ?: return@mapNotNull null
            val q = key.substringAfter(':').toIntOrNull() ?: return@mapNotNull null
            bank to q
        }

    fun schedule(bankId: Int, questionId: Int): Srs? = srs["$bankId:$questionId"]

    /** Total attempts made in this install, and overall accuracy of answered questions. */
    val totalAnswered: Int get() = results.size
    val totalCorrect: Int get() = results.values.count { it }
    val accuracy: Float get() = if (totalAnswered == 0) 0f else totalCorrect.toFloat() / totalAnswered

    /** Consecutive calendar days with at least one answer, ending today or yesterday. */
    fun streakDays(now: Long = Clock.System.now().toEpochMilliseconds()): Int {
        val days = srs.values.map { it.lastAt / Srs.Day }.filter { it > 0 }.toSortedSet()
        if (days.isEmpty()) return 0
        val today = now / Srs.Day
        var cursor = if (days.contains(today)) today else if (days.contains(today - 1)) today - 1 else return 0
        var streak = 0
        while (days.contains(cursor)) { streak++; cursor-- }
        return streak
    }

    /** Per-bank (bankId, answered, correct) for the stats dashboard and cross-bank comparison. */
    fun bankStats(): List<Triple<Int, Int, Int>> = perBank.map { (bank, counts) -> Triple(bank, counts[0], counts[1]) }
        .sortedByDescending { it.second }

    fun clearWrong() {
        val it = results.entries.iterator()
        while (it.hasNext()) {
            val key = it.next().key
            if (results[key] == false) { it.remove(); choices.remove(key); srs.remove(key) }
        }
        recount()
        save()
    }

    /** Wipe all Q-Bank progress (correct history included). Used by Settings › Your data. */
    fun reset() {
        results.clear(); choices.clear(); srs.clear()
        recount()
        save()
    }

    /** Compact text for a user-owned progress backup, in the same format as the saved key. */
    fun exportText(): String = encode()

    /** Replace progress with a previously exported string. Invalid rows are ignored, never invented. */
    fun importText(text: String): Boolean {
        decode(text)
        recount()
        save()
        return results.isNotEmpty()
    }

    private fun recount() {
        // Replace the whole map so Compose observes the change (mutating int arrays in place would not).
        val next = HashMap<Int, IntArray>()
        for ((key, right) in results) {
            val bank = key.substringBefore(':').toIntOrNull() ?: continue
            val counts = next.getOrPut(bank) { IntArray(2) }
            counts[0] += 1
            if (right) counts[1] += 1
        }
        perBank = next
    }

    private fun load() {
        storage?.read(Key)?.let(::decode)
    }

    /**
     * Rows are `bank:question:right:choice:attempts:lastAt:dueAt:interval:easeX100`. Older
     * three- and four-part rows still load: a question answered before the SRS update simply gets
     * no schedule, which means "due now" on the flashcard screen. Nothing is invented for it.
     */
    private fun decode(raw: String) {
        results.clear(); choices.clear(); srs.clear()
        for (entry in raw.split(';')) {
            val parts = entry.split(':')
            if (parts.size < 3) continue
            val bank = parts[0].toIntOrNull() ?: continue
            val question = parts[1].toIntOrNull() ?: continue
            val key = "$bank:$question"
            results[key] = parts[2] == "1"
            if (parts.size >= 4) parts[3].toIntOrNull()?.takeIf { it >= 0 }?.let { choices[key] = it }
            if (parts.size >= 9) srs[key] = Srs(
                attempts = parts[4].toIntOrNull() ?: 0,
                lastAt = parts[5].toLongOrNull() ?: 0L,
                dueAt = parts[6].toLongOrNull() ?: 0L,
                intervalDays = parts[7].toIntOrNull() ?: 0,
                ease = (parts.getOrNull(8)?.toIntOrNull() ?: 250) / 100.0,
            )
        }
    }

    private fun encode(): String = results.entries.joinToString(";") { (key, right) ->
        val s = srs[key]
        listOf(
            key, if (right) "1" else "0", (choices[key] ?: -1).toString(),
            (s?.attempts ?: 0).toString(), (s?.lastAt ?: 0L).toString(),
            (s?.dueAt ?: 0L).toString(), (s?.intervalDays ?: 0).toString(),
            ((s?.ease ?: 2.5) * 100).toInt().toString(),
        ).joinToString(":")
    }

    private fun save() {
        // encode() walks the snapshot-backed maps; build the string on the caller and persist it
        // off the UI thread. Those maps must never be read from IO.
        val raw = encode()
        applicationScope().launch(Dispatchers.IO) { runCatching { storage?.write(Key, raw) } }
    }

    private companion object {
        const val Key = "qbank_progress"

        /** Older answers drop first; a few thousand is far more than one session can create. */
        const val MaxEntries = 5000
    }
}
