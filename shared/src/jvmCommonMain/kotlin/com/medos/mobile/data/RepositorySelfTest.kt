package com.medos.mobile.data

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.data.packs.PackEntryInfo
import com.medos.mobile.data.packs.PackJson
import com.medos.mobile.data.packs.PackManifest
import com.medos.mobile.data.packs.PackTableInfo
import java.io.File

/**
 * Checks that a bank's own vendor name wins over a generic pack title (plan B1). The phone archive
 * stores UWorld, AMBOSS and NBME databases under the same `data/qbank/…` folder, so they all install
 * into one "Question Banks" pack; each bank must still be presented under its real vendor.
 */
object RepositorySelfTest {

    fun run(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-repo-selftest").toFile()
        try {
            val packsRoot = File(scratch, "packs").apply { mkdirs() }
            val packDir = File(packsRoot, "medos-qbanks").apply { mkdirs() }
            val driver = BundledSQLiteDriver()
            val rels = listOf(
                "data/qbank/step1/uworldSTEP1-2026-march.db",
                "data/qbank/amboss/ambossqb-USMLE Step 12025.db",
                "data/qbank/nbme/nbme-form-1.db",
            )
            val entries = ArrayList<PackEntryInfo>()
            val tables = LinkedHashMap<String, List<PackTableInfo>>()
            for (rel in rels) {
                val out = File(packDir, rel).apply { parentFile?.mkdirs() }
                driver.open(out.absolutePath).use { conn ->
                    conn.prepare("CREATE TABLE Questions(id INTEGER PRIMARY KEY, subId INTEGER, sysId INTEGER)").use { it.step() }
                    conn.prepare("INSERT INTO Questions(subId, sysId) VALUES(1, 1)").use { it.step() }
                    conn.prepare("CREATE TABLE Answers(id INTEGER PRIMARY KEY, qid INTEGER)").use { it.step() }
                    conn.prepare("CREATE TABLE Subjects(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                    conn.prepare("INSERT INTO Subjects VALUES(1, 'Cardiology', 1)").use { it.step() }
                    conn.prepare("CREATE TABLE Systems(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                    conn.prepare("INSERT INTO Systems VALUES(1, 'Cardiovascular', 1)").use { it.step() }
                }
                entries += PackEntryInfo(rel, out.length(), "test", "stored")
                tables[rel] = listOf(
                    PackTableInfo("Questions", 1), PackTableInfo("Answers", 0),
                    PackTableInfo("Subjects", 1), PackTableInfo("Systems", 1),
                )
            }
            val manifest = PackManifest(
                schemaVersion = PackJson.SCHEMA_VERSION,
                id = "medos-qbanks",
                title = "Question Banks",
                summary = "grouped phone banks",
                source = "medos-phone-data.zip",
                installBytes = entries.sumOf { it.bytes },
                entries = entries,
                tables = tables,
            )
            File(packDir, PackJson.MANIFEST).writeText(
                PackJson.format.encodeToString(PackManifest.serializer(), manifest),
            )

            val repo = SqliteMedRepository(JvmPackStore(packsRoot.absolutePath))
            val banks = repo.quizBanks()
            check(banks.size == 3) { "expected 3 banks, got ${banks.map { it.name }}" }
            val byFamily = banks.associateBy { it.family }
            check(byFamily["UWorld"]?.name?.startsWith("UWorld") == true) {
                "UWorld bank not named by vendor: ${banks.map { "${it.family}/${it.name}" }}"
            }
            check(byFamily["AMBOSS"]?.name?.startsWith("AMBOSS") == true) { "AMBOSS vendor label missing" }
            check(byFamily["NBME"]?.name?.startsWith("NBME") == true) { "NBME vendor label missing" }
            check(banks.none { it.name.startsWith("Question Banks", true) }) {
                "generic pack title still shown: ${banks.map { it.name }}"
            }
            return "bank vendor naming self-test OK · ${banks.sortedBy { it.family }.joinToString { "${it.family}: ${it.name}" }}"
        } finally {
            scratch.deleteRecursively()
        }
    }
}
