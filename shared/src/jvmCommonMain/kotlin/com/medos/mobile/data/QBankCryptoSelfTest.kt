package com.medos.mobile.data

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File

/**
 * Checks the qbank decryptor against a real question database supplied by path.
 * No database is ever committed: the caller passes a local sample, and the only output is
 * structural (which scheme was used, how many cells decoded) — never patient or answer text.
 */
object QBankCryptoSelfTest {

    fun run(dbPath: String): String {
        val db = File(dbPath)
        check(db.isFile) { "not a file: $dbPath" }
        val driver = BundledSQLiteDriver()
        driver.open(db.absolutePath).use { conn ->
            fun scalar(sql: String): Long = conn.prepare(sql).use { st -> if (st.step()) st.getLong(0) else -1 }
            check(scalar("SELECT count(*) FROM sqlite_master WHERE type='table' AND name='Questions'") > 0) {
                "not a qbank database (no Questions table)"
            }
            val total = scalar("SELECT count(*) FROM Questions")
            check(total > 0) { "bank has no questions" }

            val schemes = LinkedHashSet<String>()
            var cells = 0
            var failed = 0
            conn.prepare("SELECT id, question, explanation FROM Questions LIMIT 25").use { st ->
                while (st.step()) {
                    val qid = st.getLong(0).toInt()
                    for (col in 1..2) {
                        val raw = if (st.isNull(col)) null else st.getText(col)
                        if (raw.isNullOrEmpty()) continue
                        val expected = when {
                            raw.startsWith(QBankCrypto.PLAIN_MARKER) -> QBankCrypto.Scheme.Plain
                            raw.startsWith("v2:") -> QBankCrypto.Scheme.V2
                            else -> QBankCrypto.Scheme.Legacy
                        }
                        val d = QBankCrypto.decrypt(qid, raw)
                        check(d.scheme == expected) { "wrong scheme for qid $qid: ${d.scheme} != $expected" }
                        cells++
                        if (d.scheme == QBankCrypto.Scheme.Failed) {
                            failed++
                        } else {
                            check(!d.text.startsWith("v2:")) { "v2 marker left in decrypted cell" }
                            check(!d.text.startsWith(QBankCrypto.UNDECRYPTABLE_MARKER)) { "undecipherable marker" }
                            // NBME explanations are legitimately empty in the source. A question
                            // cell, or any legacy cell, must still decode to real HTML.
                            if (col == 1 || d.scheme == QBankCrypto.Scheme.Legacy) {
                                check(d.text.isNotBlank()) { "empty decrypted cell for qid $qid" }
                                check('<' in d.text) { "decrypted cell is not HTML for qid $qid" }
                            }
                        }
                        schemes += d.scheme.name
                    }
                }
            }
            check(cells > 0) { "no encrypted cells found" }
            check(failed == 0) { "$failed of $cells cells failed to decrypt" }

            // Hints: from the pack's own column when present, else derived from real title/stats.
            // Never fabricated — a bank with none of these fields simply has no hints.
            val columns = HashSet<String>()
            conn.prepare("PRAGMA table_info(Questions)").use { st ->
                while (st.step()) columns += if (st.isNull(1)) "" else st.getText(1)
            }
            fun pick(cols: Set<String>, name: String): String = if (name in cols) "q.$name" else "NULL"
            var hinted = 0
            conn.prepare(
                "SELECT ${pick(columns, "hint")}, ${pick(columns, "title")}, " +
                    "${pick(columns, "pplTaken")}, ${pick(columns, "corrTaken")} FROM Questions q LIMIT 25",
            ).use { st ->
                while (st.step()) {
                    val rawHint = if (st.isNull(0)) null else st.getText(0)
                    val title = if (st.isNull(1)) null else st.getText(1)
                    val ppl = if (st.isNull(2)) null else st.getDouble(2)
                    val corr = if (st.isNull(3)) null else st.getDouble(3)
                    val hint = hintFrom(rawHint, title, ppl, corr)
                    if (rawHint?.isNotBlank() == true || !title.isNullOrBlank() || (ppl != null && corr != null)) {
                        check(!hint.isNullOrBlank()) { "expected a derived hint but got none" }
                        check(!hint!!.startsWith("medos-")) { "hint leaked a raw cell marker" }
                        check('<' !in hint) { "hint leaked raw HTML" }
                        hinted++
                    } else {
                        check(hint == null) { "fabricated a hint with no source data" }
                    }
                }
            }

            return "qbank self-test OK · ${db.name} · $total questions · $cells cells · $hinted hints · schemes=${schemes.joinToString("/")}"
        }
    }
}
