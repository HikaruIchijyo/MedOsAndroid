package com.medos.mobile.data

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.data.packs.PackContentMeta
import com.medos.mobile.data.packs.PackEntryInfo
import com.medos.mobile.data.packs.PackJson
import com.medos.mobile.data.packs.PackManifest
import com.medos.mobile.data.packs.PackTableInfo
import com.medos.mobile.data.packs.QBankGroup
import com.medos.mobile.data.packs.QBankLane
import com.medos.mobile.data.packs.banksForGroup
import com.medos.mobile.data.packs.displaySourceTitle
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

        // Origin is the only lane input: a family id or vendor name never decides where data came from.
        check("first_party bank stays in Core",
            qbankLane(QuizBank(9, "NBME", "medos-qbanks", 1, origin = "first_party")) == QBankLane.CORE)
        check("imported NBME bank stays in External",
            qbankLane(QuizBank(10, "NBME", "medos-qbanks", 1, origin = "imported")) == QBankLane.EXTERNAL)
        check("imported qbank-* bank stays in External",
            qbankLane(QuizBank(11, "Sample", "qbank-example", 1, origin = "imported")) == QBankLane.EXTERNAL)
        check("legacy flag never decides the lane",
            qbankLane(QuizBank(12, "NBME", "medos-qbanks", 1, origin = "first_party", external = true)) == QBankLane.CORE)

        // External grouping is by source database id, never by the medos-data install folder. Two
        // packs from one source merge into one source group; a different source gets its own group.
        val external = listOf(
            QuizBank(21, "NBME 1", "medos-data-a", 1, family = "NBME", origin = "imported",
                sourceId = "src-medical", sourceTitle = "medos-Medical Database"),
            QuizBank(22, "Prometric 1", "medos-data-b", 1, family = "Prometric", origin = "imported",
                sourceId = "src-medical", sourceTitle = "Medical Database"),
            QuizBank(23, "NBME 2", "medos-data-c", 1, family = "NBME", origin = "imported",
                sourceId = "src-other", sourceTitle = "Other Database"),
            QuizBank(24, "UWorld 1", "medos-uworld", 1, family = "UWorld", origin = "first_party"),
        )
        val rows = qbankGroups(external)
        // Only source headers carry a source label; family rows carry the source id as their
        // selection scope, so count headers here rather than every row with a source id.
        val sourceRows = rows.filter { it.key.startsWith("source:") }
        check("one source id gives one External source group",
            sourceRows.map { it.sourceId } == listOf("src-medical", "src-other"),
            sourceRows.map { it.sourceId }.joinToString())
        check("source label is the source title, not the install folder",
            rows.any { it.sourceId == "src-medical" && it.sourceTitle == "Medical Database" } &&
                rows.none { it.sourceTitle.contains("medos-data", true) })
        check("vendors from one source share that source group",
            rows.filter { it.family == "NBME" }.size == 2)
        check("source labels strip paths and install prefixes",
            displaySourceTitle("INCOMING-medos-data/files/Medical Database.db") == "Medical Database" &&
                displaySourceTitle("/sdcard/MedOs/medos-Form 1.zip") == "Form 1")
        check("Core vendors have no source layer",
            rows.none { it.family == "UWorld" && it.sourceId.isNotBlank() })
        check("Core and External lanes stay separate",
            rows.count { it.key.startsWith("lane:") } == 2)

        // BUG 1: a family tap resolves through the row's lane + source scope. The same "NBME"
        // family in Core and in two External sources must give exactly one bank per tap, never a
        // merged list. This is the pure core of the picker bug — no Compose or state involved.
        val scopedBanks = listOf(
            QuizBank(31, "NBME Core", "medos-qbanks", 1, family = "NBME", origin = "first_party",
                sourceId = "core-source", sourceTitle = "NBME Core"),
            QuizBank(32, "NBME Ext A", "medos-data-a", 1, family = "NBME", origin = "imported",
                sourceId = "src-a", sourceTitle = "Database A"),
            QuizBank(33, "NBME Ext B", "medos-data-b", 1, family = "NBME", origin = "imported",
                sourceId = "src-b", sourceTitle = "Database B"),
        )
        val scopedRows = qbankGroups(scopedBanks).filter { it.family == "NBME" }
        val coreNbmeRow = scopedRows.firstOrNull { it.lane == QBankLane.CORE }
        val extANbmeRow = scopedRows.firstOrNull { it.lane == QBankLane.EXTERNAL && it.sourceId == "src-a" }
        check("family rows carry their own lane and source scope",
            scopedRows.size == 3 && coreNbmeRow != null && extANbmeRow != null &&
                coreNbmeRow.sourceId == "" && extANbmeRow.sourceId == "src-a",
            scopedRows.map { "${it.key}:${it.lane}:${it.sourceId}" }.joinToString())
        check("Core NBME family never shows an External NBME bank",
            coreNbmeRow != null && banksForGroup(scopedBanks, coreNbmeRow).map { it.id } == listOf(31))
        check("External NBME family never shows Core or another source's NBME bank",
            extANbmeRow != null && banksForGroup(scopedBanks, extANbmeRow).map { it.id } == listOf(32))
        check("a scoped family row with no matching bank yields nothing",
            banksForGroup(scopedBanks, QBankGroup(
                key = "family:EXTERNAL:src-z:NBME", lane = QBankLane.EXTERNAL,
                sourceId = "src-z", family = "NBME",
            )).isEmpty())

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

            // Origin, not a reused family id, decides the lane. Two medos-data packs carrying the
            // same source DB SHA collapse to one External source; the DB's own title beats the ZIP.
            val originRoot = File(work, "origin-packs").apply { mkdirs() }
            fun addOriginPack(
                dir: String, id: String, title: String, rel: String, family: String, subject: String,
                origin: String, sourceSha: String, sourceTitle: String, root: File = originRoot,
            ) {
                val packDir = File(root, dir).apply { mkdirs() }
                val dbFile = File(packDir, rel).apply { parentFile?.mkdirs() }
                driver.open(dbFile.absolutePath).use { conn ->
                    conn.prepare("CREATE TABLE Questions(id INTEGER PRIMARY KEY, subId INTEGER, sysId INTEGER)").use { it.step() }
                    conn.prepare("CREATE TABLE Answers(id INTEGER, qid INTEGER)").use { it.step() }
                    conn.prepare("CREATE TABLE Subjects(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                    conn.prepare("INSERT INTO Questions VALUES(1, 1, 1)").use { it.step() }
                    conn.prepare("INSERT INTO Subjects VALUES(1, '$subject', 1)").use { it.step() }
                }
                val manifest = PackManifest(
                    schemaVersion = PackJson.SCHEMA_VERSION, id = id, title = title,
                    source = "medical-database.zip", origin = origin,
                    rawSourceName = "medical-database.zip", rawSourceSha256 = "zip-sha",
                    installBytes = dbFile.length(),
                    entries = listOf(PackEntryInfo(rel, dbFile.length(), "entry-sha", "stored")),
                    tables = mapOf(rel to listOf(
                        PackTableInfo("Questions", 1), PackTableInfo("Answers", 0), PackTableInfo("Subjects", 1),
                    )),
                    dbMeta = mapOf(rel to PackContentMeta(family, subject, sourceSha, sourceTitle)),
                )
                File(packDir, PackJson.MANIFEST).writeText(
                    PackJson.format.encodeToString(PackManifest.serializer(), manifest),
                )
            }
            addOriginPack("medos-qbanks", "medos-qbanks", "NBME", "data/NBME_Form1/Form1.db",
                "NBME", "Form 1", "first_party", "core-source", "NBME Core")
            addOriginPack("medos-data-a", "medos-data-a", "Question Banks", "data/NBME_Form1/Form1.db",
                "NBME", "Form 1", "imported", "shared-source", "Medical Database")
            addOriginPack("medos-data-b", "medos-data-b", "Question Banks", "data/Prometric_Form2/Form2.db",
                "Prometric", "Form 2", "imported", "shared-source", "Medical Database")

            val originBanks = SqliteMedRepository(JvmPackStore(originRoot.absolutePath)).quizBanks()
            val coreBank = originBanks.firstOrNull { it.origin == "first_party" }
            check("first_party bank with source metadata stays in Core",
                coreBank != null && qbankLane(coreBank) == QBankLane.CORE &&
                    coreBank.sourceId == "core-source" && coreBank.sourceTitle == "NBME Core",
                "${coreBank?.family}/${coreBank?.sourceId}/${coreBank?.sourceTitle}")
            val importedBanks = originBanks.filter { it.origin == "imported" }
            check("two medos-data packs share one source id",
                importedBanks.size == 2 && importedBanks.all { it.sourceId == "shared-source" },
                importedBanks.map { "${it.packId}/${it.sourceId}" }.joinToString())
            val importedGroups = qbankGroups(importedBanks)
            check("two medos-data packs collapse to one External group",
                importedGroups.count { it.key.startsWith("source:") && it.sourceId == "shared-source" } == 1 &&
                    importedGroups.count { it.family == "NBME" || it.family == "Prometric" } == 2,
                importedGroups.map { "${it.key}:${it.family}" }.joinToString())
            check("source title comes from DB metadata, not the ZIP",
                importedBanks.all { it.sourceTitle == "Medical Database" } &&
                    importedBanks.none { "medical-database.zip" in it.sourceTitle || "medos-" in it.sourceTitle },
                importedBanks.map { it.sourceTitle }.joinToString())

            // A manifest with no origin (no catalog on the device) is decided by the id fallback,
            // not forced into External: a family id stays Core, a user id stays External.
            val fallbackRoot = File(work, "fallback-packs").apply { mkdirs() }
            addOriginPack("medos-uworld", "medos-uworld", "UWorld", "data/UWorld_Blank/U.db",
                "UWorld", "Blank", "", "blank-core", "UWorld Core", root = fallbackRoot)
            addOriginPack("user-bank", "user-bank", "User Bank", "data/User_Blank/U.db",
                "Sample", "Blank", "", "blank-external", "User Bank", root = fallbackRoot)
            val fallbackBanks = SqliteMedRepository(JvmPackStore(fallbackRoot.absolutePath)).quizBanks()
            val blankCore = fallbackBanks.firstOrNull { it.sourceId == "blank-core" }
            val blankExternal = fallbackBanks.firstOrNull { it.sourceId == "blank-external" }
            check("blank origin on a family id falls back to Core",
                blankCore != null && blankCore.origin == "first_party" && qbankLane(blankCore) == QBankLane.CORE,
                "${blankCore?.packId}/${blankCore?.origin}")
            check("blank origin on a user id falls back to External",
                blankExternal != null && blankExternal.origin == "imported" && qbankLane(blankExternal) == QBankLane.EXTERNAL,
                "${blankExternal?.packId}/${blankExternal?.origin}")
        } finally {
            work.deleteRecursively()
        }

        val header = if (failures == 0) "QBankFamily OK · $checks checks"
        else "QBankFamily FAILED · $failures of $checks checks"
        return "$header\n$out"
    }
}
