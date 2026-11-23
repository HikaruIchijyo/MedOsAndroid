package com.medos.mobile.data

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.data.packs.PackEntryInfo
import com.medos.mobile.data.packs.PackJson
import com.medos.mobile.data.packs.PackManifest
import com.medos.mobile.data.packs.PackTableInfo
import com.medos.mobile.data.packs.familyTitle
import com.medos.mobile.data.packs.qbankFamilies
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * Pure + repository-level checks of Item 3: a family holds all of its subjects, a newly imported
 * subject joins its existing family, a brand-new family needs no code change, and shipped vendor
 * labels stay byte-for-byte unchanged. Synthetic packs/DBs only — no device, network, real data.
 */
object QBankFamilySelfTest {

    fun run(): String {
        val out = StringBuilder()
        var checks = 0
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            checks++
            out.appendLine("${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}")
            if (!ok) failures++
        }

        // ── Pure resolver ────────────────────────────────────────────────────────────────────────
        check("shipped vendor token keeps its canonical title",
            familyTitle("Question Banks", "Uworld", "data/qbank/uworldSTEP1.db", "medos-qbanks") == "UWorld")
        check("shipped vendor from dbMeta keeps its canonical title",
            familyTitle("", "Uworld", "data/uworld/step1.db", "pack") == "UWorld")
        check("new family from metadata is used verbatim",
            familyTitle("", "BrandNew", "data/anything/x.db", "pack") == "BrandNew")
        check("new family from path needs no code entry",
            familyTitle("Medical Databases", "", "data/BrandNew_Cardiology/Cardiology.db", "pack") == "BrandNew")
        check("blank metadata falls back to the known pack family id",
            familyTitle("", "", "data/x.db", "medos-uptodate") == "UpToDate")

        val banks = listOf(
            QuizBank(1, "Ethics", "p", 1, family = "SampleVendor"),
            QuizBank(2, "Physiology", "p", 1, family = "UWorld"),
            QuizBank(3, "Cardiology", "p", 1, family = "SampleVendor"),
            QuizBank(4, "Unfiled", "p", 1, family = ""),
        )
        val families = qbankFamilies(banks)
        check("qbankFamilies deduplicates, sorts and drops blanks",
            families == listOf("SampleVendor", "UWorld"), families.joinToString())
        check("qbankFamilies of empty input is empty", qbankFamilies(emptyList()).isEmpty())

        // ── Repository-level: incremental subject/family import, no restart ──────────────────────
        val work = createTempDirectory("medos-qbank-family-selftest").toFile()
        try {
            val packsRoot = File(work, "packs")
            val packDir = File(packsRoot, "family-test").apply { mkdirs() }
            val driver = BundledSQLiteDriver()
            val files = LinkedHashMap<String, ByteArray>()

            fun addDb(rel: String, subject: String) {
                val f = File(work, rel.replace('/', '_')).apply { parentFile?.mkdirs() }
                driver.open(f.absolutePath).use { conn ->
                    conn.prepare("CREATE TABLE Questions(id INTEGER PRIMARY KEY, subId INTEGER, sysId INTEGER)").use { it.step() }
                    conn.prepare("CREATE TABLE Answers(id INTEGER, qid INTEGER)").use { it.step() }
                    conn.prepare("CREATE TABLE Subjects(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                    conn.prepare("INSERT INTO Questions VALUES(1, 1, 1)").use { it.step() }
                    conn.prepare("INSERT INTO Subjects VALUES(1, '$subject', 1)").use { it.step() }
                }
                File(packDir, rel).apply { parentFile?.mkdirs() }.writeBytes(f.readBytes())
                files[rel] = f.readBytes()
            }

            fun writeManifest() {
                val entries = files.keys.map { PackEntryInfo(it, files.getValue(it).size.toLong(), "test", "stored") }
                val tables = files.mapValues { (_, bytes) ->
                    listOf(PackTableInfo("Questions", 1), PackTableInfo("Answers", 0), PackTableInfo("Subjects", 1))
                }
                val manifest = PackManifest(
                    schemaVersion = PackJson.SCHEMA_VERSION, id = "family-test", title = "Question Banks",
                    source = "synthetic.zip", installBytes = entries.sumOf { it.bytes },
                    entries = entries, tables = tables,
                )
                File(packDir, PackJson.MANIFEST).writeText(PackJson.format.encodeToString(PackManifest.serializer(), manifest))
            }

            val store = JvmPackStore(packsRoot.absolutePath)
            val repo = SqliteMedRepository(store)

            // Phase 1: one subject in the SampleVendor family.
            addDb("data/SampleVendor_Ethics/Ethics.db", "Ethics")
            writeManifest()
            store.invalidate(); repo.invalidate()
            check("phase 1 · one family", qbankFamilies(repo.quizBanks()) == listOf("SampleVendor"))
            check("phase 1 · one bank", repo.quizBanks().size == 1)

            // Phase 2: a second subject in the SAME family — joins automatically, no restart.
            addDb("data/SampleVendor_Physiology/Physiology.db", "Physiology")
            writeManifest()
            store.invalidate(); repo.invalidate()
            val phase2 = repo.quizBanks()
            check("new subject joins its existing family", qbankFamilies(phase2) == listOf("SampleVendor"),
                qbankFamilies(phase2).joinToString())
            check("family now holds two banks", phase2.size == 2)
            check("all subjects are present", phase2.flatMap { it.subjects.map { s -> s.name } }.toSet() == setOf("Ethics", "Physiology"),
                phase2.flatMap { it.subjects.map { s -> s.name } }.joinToString())

            // Phase 3: a different new family — a new container with no code change.
            addDb("data/BrandNew_Cardiology/Cardiology.db", "Cardiology")
            writeManifest()
            store.invalidate(); repo.invalidate()
            val phase3 = repo.quizBanks()
            check("new family appears without a code change",
                qbankFamilies(phase3) == listOf("BrandNew", "SampleVendor"), qbankFamilies(phase3).joinToString())
            check("all three banks still present", phase3.size == 3)

            // Recents identity stays path-stable across the reimports.
            val ethics = phase3.first { it.subjects.any { s -> s.name == "Ethics" } }
            val ethicsSubject = ethics.subjects.first { it.name == "Ethics" }
            val key1 = QuizRecent.key(ethics, ethicsSubject, ethics.family)
            val key2 = QuizRecent.key(ethics.copy(), ethicsSubject.copy(), ethics.family)
            check("recents key resolves stably", key1 == key2 && key1.isNotBlank(), "$key1 vs $key2")
        } finally {
            work.deleteRecursively()
        }

        val header = if (failures == 0) "QBankFamily OK · $checks checks"
        else "QBankFamily FAILED · $failures of $checks checks"
        return "$header\n$out"
    }
}
