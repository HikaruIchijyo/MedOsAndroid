package com.medos.mobile.data

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.data.packs.PackEntryInfo
import com.medos.mobile.data.packs.PackJson
import com.medos.mobile.data.packs.PackManifest
import com.medos.mobile.data.packs.PackTableInfo
import com.medos.mobile.data.packs.QBankLane
import com.medos.mobile.data.packs.familyTitle
import com.medos.mobile.data.packs.qbankFamilies
import com.medos.mobile.data.packs.qbankGroups
import com.medos.mobile.data.packs.qbankLane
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

        // A known id alone is not origin: the converter reuses family ids for user imports, so an
        // imported NBME bank must stay in External without renaming its stored family.
        check("known PC-data pack id stays in Core",
            qbankLane(QuizBank(9, "NBME", "medos-qbanks", 1)) == QBankLane.CORE)
        check("imported NBME pack stays in External",
            qbankLane(QuizBank(10, "NBME", "medos-qbanks", 1, external = true)) == QBankLane.EXTERNAL)
        check("imported qbank-* pack stays in External",
            qbankLane(QuizBank(11, "Sample", "qbank-example", 1, external = true)) == QBankLane.EXTERNAL)

        // External grouping is by source database id, never by the medos-data install folder. Two
        // packs from one source merge into one source group; a different source gets its own group.
        val external = listOf(
            QuizBank(21, "NBME 1", "medos-data-a", 1, family = "NBME", external = true,
                sourceId = "src-medical", sourceTitle = "Medical Database"),
            QuizBank(22, "Prometric 1", "medos-data-b", 1, family = "Prometric", external = true,
                sourceId = "src-medical", sourceTitle = "Medical Database"),
            QuizBank(23, "NBME 2", "medos-data-c", 1, family = "NBME", external = true,
                sourceId = "src-other", sourceTitle = "Other Database"),
            QuizBank(24, "UWorld 1", "medos-uworld", 1, family = "UWorld"),
        )
        val rows = qbankGroups(external)
        val sourceRows = rows.filter { it.sourceId.isNotBlank() }
        check("one source id gives one External source group",
            sourceRows.map { it.sourceId } == listOf("src-medical", "src-other"),
            sourceRows.map { it.sourceId }.joinToString())
        check("source label is the source title, not the install folder",
            rows.any { it.sourceId == "src-medical" && it.sourceTitle == "Medical Database" } &&
                rows.none { it.sourceTitle.contains("medos-data", true) })
        check("vendors from one source share that source group",
            rows.filter { it.family == "NBME" }.size == 2)
        check("Core vendors have no source layer",
            rows.none { it.family == "UWorld" && it.sourceId.isNotBlank() })
        check("Core and External lanes stay separate",
            rows.count { it.lane != null } == 2)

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

            // An imported NBME archive reuses the shipped family id. Its manifest origin, not the
            // id or the vendor label, must put the bank in External Qbanks.
            val importedRoot = File(work, "imported-packs")
            val importedDir = File(importedRoot, "medos-qbanks").apply { mkdirs() }
            val importedRel = "data/NBME_Form1/Form1.db"
            val sourceDb = File(work, "imported-nbme.db")
            driver.open(sourceDb.absolutePath).use { conn ->
                conn.prepare("CREATE TABLE Questions(id INTEGER PRIMARY KEY, subId INTEGER, sysId INTEGER)").use { it.step() }
                conn.prepare("CREATE TABLE Answers(id INTEGER, qid INTEGER)").use { it.step() }
                conn.prepare("CREATE TABLE Subjects(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                conn.prepare("INSERT INTO Questions VALUES(1, 1, 1)").use { it.step() }
                conn.prepare("INSERT INTO Subjects VALUES(1, 'Form 1', 1)").use { it.step() }
            }
            val bytes = sourceDb.readBytes()
            File(importedDir, importedRel).apply { parentFile?.mkdirs() }.writeBytes(bytes)
            val importedManifest = PackManifest(
                schemaVersion = PackJson.SCHEMA_VERSION, id = "medos-qbanks", title = "Question Banks",
                source = "nbme.zip", licence = "imported by the user",
                rawSourceName = "nbme.zip", rawSourceSha256 = "synthetic-sha",
                installBytes = bytes.size.toLong(),
                entries = listOf(PackEntryInfo(importedRel, bytes.size.toLong(), "test", "stored")),
                tables = mapOf(importedRel to listOf(
                    PackTableInfo("Questions", 1), PackTableInfo("Answers", 0), PackTableInfo("Subjects", 1),
                )),
            )
            File(importedDir, PackJson.MANIFEST).writeText(
                PackJson.format.encodeToString(PackManifest.serializer(), importedManifest),
            )
            val importedBank = SqliteMedRepository(JvmPackStore(importedRoot.absolutePath)).quizBanks().singleOrNull()
            check("imported NBME bank keeps its real family", importedBank?.family == "NBME", importedBank?.family.orEmpty())
            check("imported NBME bank is marked external", importedBank?.external == true)
            check("imported NBME bank lands in External", importedBank?.let(::qbankLane) == QBankLane.EXTERNAL)
            check("source identity comes from the source artifact",
                importedBank?.sourceId == "synthetic-sha", importedBank?.sourceId.orEmpty())
            check("source title comes from the source name, not the install folder",
                importedBank?.sourceTitle == "nbme" && "medos-qbanks" !in importedBank?.sourceTitle.orEmpty(),
                importedBank?.sourceTitle.orEmpty())
        } finally {
            work.deleteRecursively()
        }

        val header = if (failures == 0) "QBankFamily OK · $checks checks"
        else "QBankFamily FAILED · $failures of $checks checks"
        return "$header\n$out"
    }
}
