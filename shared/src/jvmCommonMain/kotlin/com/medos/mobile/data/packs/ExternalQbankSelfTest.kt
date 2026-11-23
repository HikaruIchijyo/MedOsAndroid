package com.medos.mobile.data.packs

import com.medos.mobile.data.AnkiExport
import com.medos.mobile.data.SqliteMedRepository
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * Diagnostic for a real third-party question-bank zip (for example a MingMing/FCPS pack): does it
 * import through the compat adapter and does the Q-Bank reader then actually find and page its
 * questions? Run with `--external-qbank-check <path-to.zip>` on desktop.
 *
 * This is deliberately an end-to-end check against the real installer and repository, not a
 * hand-built fixture: it answers "will this data work in our app?" with the app's own code.
 */
object ExternalQbankSelfTest {

    fun run(zipPath: String): String {
        val zip = File(zipPath)
        if (!zip.isFile) return "EXTERNAL QBANK CHECK FAILED · no such file: $zipPath"
        val work = createTempDirectory("medos-external-qbank-check").toFile()
        return try {
            val store = JvmPackStore(File(work, "packs").absolutePath)
            val installer = JvmPackInstaller(store)
            val sb = StringBuilder()
            sb.appendLine("FILE · ${zip.name} (${zip.length()} bytes)")

            val result = installer.importFile(zip.absolutePath)
            sb.appendLine("IMPORT · ok=${result.ok} id=${result.packId} files=${result.files}")
            sb.appendLine("  ${result.message}")
            if (!result.ok) return sb.toString().trimEnd() + "\nVERDICT · NO — import failed"

            // The raw-data converter may install under a generated id that the result does not
            // echo, so inspect the store itself rather than trusting result.packId.
            val packs = store.installed()
            sb.appendLine("INSTALLED PACKS · ${packs.size}")
            for (p in packs) {
                sb.appendLine("  id='${p.id}' title='${p.manifest.title}' type='${p.manifest.type}' " +
                    "caps=${p.manifest.capabilities} entries=${p.manifest.entries.size}")
            }
            val qbanks = packs.flatMap { p ->
                p.manifest.tables.filter { (_, cols) ->
                    cols.map { it.name }.toSet().let { "Questions" in it && "Answers" in it }
                }.keys.map { "${p.id}:$it" }
            }
            sb.appendLine("QBANK TABLES · $qbanks")

            // Reader-level check: the repository must discover the bank and page real questions.
            val repo = SqliteMedRepository(store)
            val banks = repo.quizBanks()
            sb.appendLine("READER BANKS · ${banks.map { "${it.name} (${it.questionCount} questions, ${it.subjects.size} subjects)" }}")
            val bank = banks.firstOrNull()
            var questionOk = false
            if (bank != null) {
                val subjects = bank.subjects.map { "${it.name}=${it.questionCount}" }
                sb.appendLine("BANK DETAIL · total=${bank.questionCount} subjects=[${subjects.joinToString()}]")
                val questions = repo.quizQuestions(bank.id, limit = 3)
                val q = questions.firstOrNull()
                val bad = "could not be decrypted"
                questionOk = q != null && q.prompt.isNotBlank() && bad !in q.prompt &&
                    q.answers.isNotEmpty() && q.explanation.isNotBlank() && bad !in q.explanation
                sb.appendLine("SAMPLE QUESTION · ${questions.size} loaded · " +
                    "q='${q?.prompt?.take(60)}' answers=${q?.answers?.size} " +
                    "explanation=${q?.explanation?.take(40)}")
                sb.appendLine("DECODE · scheme=${q?.scheme} promptOk=${q?.prompt?.let { bad !in it }} " +
                    "answersOk=${q?.answers?.all { bad !in it.text }}")
                val all = repo.quizQuestions(bank.id, limit = Int.MAX_VALUE)
                val deck = AnkiExport.build(bank.name, all, "selftest")
                val ankiOk = deck.noteCount == bank.questionCount && deck.text.lines().all { line ->
                    line.split('\t').size == 3 && bad !in line
                }
                sb.appendLine("ANKI DECK · ${deck.noteCount} notes · ${deck.fileName} · formatOk=$ankiOk")
            }
            val works = banks.isNotEmpty() && questionOk
            sb.appendLine(if (works) "VERDICT · YES — imports as a qbank and the reader reads its real question text"
            else "VERDICT · NO — installed, but question text did not decode")
            sb.toString().trimEnd()
        } finally {
            work.deleteRecursively()
        }
    }
}
