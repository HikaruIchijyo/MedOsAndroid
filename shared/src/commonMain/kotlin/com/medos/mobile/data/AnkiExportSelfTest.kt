package com.medos.mobile.data

/** Pure checks for the Anki interchange format — no files, packs or network needed. */
object AnkiExportSelfTest {

    fun run(): String {
        val questions = listOf(
            QuizQuestion(
                id = 1, subjectId = 1, sourceId = "Ethics", sourceKind = "SampleVendor Ethics",
                prompt = "A patient refuses a procedure.\nWhat should you do?",
                explanation = "Respect autonomy.\nDiscuss alternatives.",
                correctAnswerId = 2,
                answers = listOf(
                    QuizAnswer(1, "Force the procedure", 0),
                    QuizAnswer(2, "Discuss and respect the refusal", 100),
                ),
                refs = emptyList(),
                hint = "Think consent",
            ),
            QuizQuestion(
                id = 2, subjectId = 1, sourceId = "Ethics", sourceKind = "SampleVendor Ethics",
                prompt = "One-word answer", explanation = "",
                correctAnswerId = 1,
                answers = listOf(QuizAnswer(1, "Chaperone", 100)),
                refs = emptyList(),
            ),
        )

        val deck = AnkiExport.build("SampleVendor Ethics", questions, "20261123-1200")
        val lines = deck.text.lines()
        check(deck.noteCount == 2) { "expected 2 notes, got ${deck.noteCount}" }
        check(lines.size == 2) { "expected 2 lines, got ${lines.size}" }
        for (line in lines) {
            val parts = line.split('\t')
            check(parts.size == 3) { "a note must have exactly 3 tab-separated fields: ${parts.size}" }
            check(parts.all { it.isNotBlank() }) { "an Anki field was empty" }
            check('\n' !in line) { "a note spilled onto a second line" }
            check("<br>" in parts[0]) { "multi-line prompt did not become <br>" }
        }
        check("Discuss and respect the refusal" in lines[0]) { "correct answer missing from back" }
        check("Respect autonomy.<br>Discuss alternatives." in lines[0]) { "explanation line breaks not preserved" }
        check(lines[0].endsWith("medos samplevendor_ethics")) { "wrong front tags: ${lines[0].substringAfterLast('\t')}" }
        check("Chaperone" in lines[1]) { "second deck note missing" }

        val wrong = AnkiExport.build("SampleVendor Ethics", questions, "20261123-1200", onlyIds = setOf(2))
        check(wrong.noteCount == 1) { "wrong deck should hold only the selected question" }
        check(wrong.text.endsWith("medos samplevendor_ethics wrong")) { "wrong deck needs a wrong tag" }
        check("-wrong-" in wrong.fileName) { "wrong deck file name should be distinct" }
        check("_" in wrong.fileName && " " !in wrong.fileName) { "file name was not sanitized" }

        return "anki export self-test OK · ${deck.noteCount} notes · ${deck.fileName}"
    }
}
