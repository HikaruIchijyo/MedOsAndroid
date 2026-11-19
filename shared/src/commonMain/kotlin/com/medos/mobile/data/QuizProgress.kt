package com.medos.mobile.data

/**
 * Per-question Q-Bank results, kept for the next launch as one compact string.
 *
 * A key is `bankId:questionId` and the value is whether the answer was right. The whole map is
 * small (one short entry per answered question, capped), so it lives in the same key/value storage
 * as the settings instead of another database. Counts per bank are kept alongside so the bank and
 * subject rows can show progress without walking the map on every composition.
 */
class QuizProgress(private val storage: SettingsStorage?) {

    private val results = LinkedHashMap<String, Boolean>()

    /** bankId -> [answered, correct]. */
    private val perBank = HashMap<Int, IntArray>()

    init { load() }

    fun result(bankId: Int, questionId: Int): Boolean? = results["$bankId:$questionId"]

    fun answered(bankId: Int): Int = perBank[bankId]?.get(0) ?: 0

    fun correct(bankId: Int): Int = perBank[bankId]?.get(1) ?: 0

    fun record(bankId: Int, questionId: Int, correct: Boolean) {
        results["$bankId:$questionId"] = correct
        while (results.size > MaxEntries) {
            val oldest = results.keys.firstOrNull() ?: break
            results.remove(oldest)
        }
        recount()
        save()
    }

    private fun recount() {
        perBank.clear()
        for ((key, right) in results) {
            val bank = key.substringBefore(':').toIntOrNull() ?: continue
            val counts = perBank.getOrPut(bank) { IntArray(2) }
            counts[0] += 1
            if (right) counts[1] += 1
        }
    }

    private fun load() {
        val raw = storage?.read(Key) ?: return
        for (entry in raw.split(';')) {
            val parts = entry.split(':')
            if (parts.size != 3) continue
            val bank = parts[0].toIntOrNull() ?: continue
            val question = parts[1].toIntOrNull() ?: continue
            results["$bank:$question"] = parts[2] == "1"
        }
        recount()
    }

    private fun save() {
        val text = results.entries.joinToString(";") { (key, right) ->
            "$key:${if (right) 1 else 0}"
        }
        runCatching { storage?.write(Key, text) }
    }

    private companion object {
        const val Key = "qbank_progress"

        /** Older answers drop first; a few thousand is far more than one session can create. */
        const val MaxEntries = 5000
    }
}
