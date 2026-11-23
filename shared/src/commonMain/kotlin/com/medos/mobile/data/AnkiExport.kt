package com.medos.mobile.data

/**
 * Export installed Q-Bank questions as an Anki deck.
 *
 * Anki's **File › Import** with the *Basic* note type, **Tab** separator and *Allow HTML* checked
 * imports one note per line as `Front<TAB>Back<TAB>Tags`. Using the plain-text interchange format
 * keeps this fully cross-platform and offline: no `.apkg` binary, no Anki install, no account.
 *
 * Real tabs and newlines cannot appear inside a field, so newlines become `<br>` and tabs become a
 * space. Source text is already sanitised by [quizDisplayText] before it reaches here; this class
 * only shapes it into cards and never changes the medical wording.
 */
object AnkiExport {

    data class Deck(
        val fileName: String,
        val text: String,
        val noteCount: Int,
    )

    /**
     * Build one deck. [stamp] is supplied by the caller so the file name is stable in tests.
     * When [onlyIds] is given, only those questions become cards (used for a wrong-answer deck);
     * such cards get an extra `wrong` tag so Anki can filter them later.
     */
    fun build(
        bankName: String,
        questions: List<QuizQuestion>,
        stamp: String,
        onlyIds: Set<Int>? = null,
    ): Deck {
        val bankTag = tag(bankName)
        val selected = if (onlyIds == null) questions else questions.filter { it.id in onlyIds }
        val lines = selected.mapNotNull { q ->
            val answers = q.answers.sortedBy { it.answerId }
            if (answers.isEmpty()) return@mapNotNull null

            val options = answers.joinToString("<br>") { a ->
                "${a.answerId}. ${field(a.text)}"
            }
            val correct = answers.firstOrNull { it.answerId == q.correctAnswerId }
            val correctLabel = correct?.let { "${it.answerId}. ${field(it.text)}" } ?: "not marked in source"
            val front = listOf(field(q.prompt), "Options:<br>$options").joinToString("<br><br>")
            val back = buildString {
                append("Correct: $correctLabel")
                if (q.explanation.isNotBlank()) append("<br><br>${field(q.explanation)}")
                if (q.hint != null && q.hint!!.isNotBlank()) append("<br><br>Hint: ${field(q.hint!!)}")
            }
            val tags = buildList {
                add("medos")
                if (bankTag.isNotBlank()) add(bankTag)
                if (onlyIds != null) add("wrong")
            }.joinToString(" ")
            listOf(front, back, tags).joinToString("\t")
        }
        val suffix = if (onlyIds == null) "" else "wrong-"
        return Deck(
            fileName = "MedOS-Anki-${tag(bankName)}-${suffix}$stamp.txt",
            text = lines.joinToString("\n"),
            noteCount = lines.size,
        )
    }

    /** One field: a single logical line, no literal tab, HTML line breaks preserved. */
    private fun field(raw: String): String = raw
        .replace("\r\n", "\n").replace('\r', '\n')
        .replace('\t', ' ')
        .replace("\n", "<br>")
        .trim()

    /** Anki tags are lowercase and cannot contain spaces or most punctuation. */
    private fun tag(raw: String): String = raw.lowercase()
        .replace(Regex("[^a-z0-9]+"), "_")
        .trim('_')
        .take(40)
        .ifEmpty { "qbank" }
}
