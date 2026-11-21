package com.medos.mobile.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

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
        results[key] = correct
        if (choiceId != null) choices[key] = choiceId else choices.remove(key)
        while (results.size > MaxEntries) {
            val oldest = results.keys.firstOrNull() ?: break
            results.remove(oldest)
            choices.remove(oldest)
        }
        recount()
        save()
    }

    /** Drop every wrong answer so the Incorrect-answers list can start fresh. Correct history stays. */
    fun clearWrong() {
        val it = results.entries.iterator()
        while (it.hasNext()) {
            val key = it.next().key
            if (results[key] == false) { it.remove(); choices.remove(key) }
        }
        recount()
        save()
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
        val raw = storage?.read(Key) ?: return
        for (entry in raw.split(';')) {
            val parts = entry.split(':')
            if (parts.size < 3) continue
            val bank = parts[0].toIntOrNull() ?: continue
            val question = parts[1].toIntOrNull() ?: continue
            val key = "$bank:$question"
            results[key] = parts[2] == "1"
            if (parts.size >= 4) parts[3].toIntOrNull()?.takeIf { it >= 0 }?.let { choices[key] = it }
        }
        recount()
    }

    private fun save() {
        val text = results.entries.joinToString(";") { (key, right) ->
            "$key:${if (right) 1 else 0}:${choices[key] ?: -1}"
        }
        runCatching { storage?.write(Key, text) }
    }

    private companion object {
        const val Key = "qbank_progress"

        /** Older answers drop first; a few thousand is far more than one session can create. */
        const val MaxEntries = 5000
    }
}
