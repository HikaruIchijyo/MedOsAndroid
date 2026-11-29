package com.medos.mobile.data

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.data.packs.PackContentMeta
import com.medos.mobile.data.packs.PackEntryInfo
import com.medos.mobile.data.packs.PackJson
import com.medos.mobile.data.packs.PackManifest
import com.medos.mobile.data.packs.PackTableInfo
import com.medos.mobile.data.packs.QBankGroup
import com.medos.mobile.data.packs.banksForGroup
import com.medos.mobile.data.packs.displayBankTitle
import com.medos.mobile.data.packs.displaySourceTitle
import com.medos.mobile.data.packs.familyTitle
import com.medos.mobile.data.packs.qbankFamilies
import com.medos.mobile.data.packs.qbankGroups
import com.medos.mobile.data.packs.qualifiedBankTitles
import com.medos.mobile.data.packs.qualifiedTitle
import com.medos.mobile.data.packs.resolveFamilyGroup
import com.medos.mobile.data.packs.sortedBanks
import com.medos.mobile.data.packs.sourceQualifier
import com.medos.mobile.data.packs.visibleFamilyRows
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
        check("qbankFamilies sorts case-insensitively without changing displayed case",
            qbankFamilies(listOf(
                QuizBank(1, "a", "p", 1, family = "Zebra"),
                QuizBank(2, "b", "p", 1, family = "alpha"),
                QuizBank(3, "c", "p", 1, family = "Family C"),
            )) == listOf("alpha", "Family C", "Zebra"))

        // One card per family, across every source. Source metadata still qualifies duplicate bank
        // titles in the second level, but it no longer splits the first level into source groups.
        val external = listOf(
            QuizBank(21, "NBME 1", "medos-data-a", 1, family = "NBME", origin = "imported",
                sourceId = "src-medical", sourceTitle = "medos-Medical Database"),
            QuizBank(22, "Prometric 1", "medos-data-b", 1, family = "Prometric", origin = "imported",
                sourceId = "src-medical", sourceTitle = "Medical Database"),
            QuizBank(23, "NBME 2", "medos-data-c", 1, family = "NBME", origin = "imported",
                sourceId = "src-other", sourceTitle = "Other Database"),
            QuizBank(24, "Family D 1", "medos-family-d", 1, family = "Family D", origin = "first_party",
                sourceId = "core-source", sourceTitle = "Source D Core"),
        )
        val rows = qbankGroups(external)
        check("each family gets one card across sources",
            rows.map { it.key } == listOf("family:Family D", "family:NBME", "family:Prometric"),
            rows.map { it.key }.joinToString())
        check("a family card keeps a plain family label, never a source label",
            rows.all { it.displayTitle == it.family && "Medical Database" !in it.displayTitle } &&
                rows.none { it.key.startsWith("source:") || it.key.startsWith("step:") })
        check("banks of a repeated family share one card",
            rows.first { it.family == "NBME" }.banks.map { it.id } == listOf(21, 23))
        check("source labels strip paths and install prefixes",
            displaySourceTitle("INCOMING-medos-data/files/Medical Database.db") == "Medical Database" &&
                displaySourceTitle("/sdcard/MedOs/medos-Form 1.zip") == "Form 1")
        val sameFamilyRows = qbankGroups(listOf(
            QuizBank(65, "A", "p", 1, family = "Family A", sourceId = "src-blank-a", sourceTitle = ""),
            QuizBank(66, "B", "p", 1, family = "Family A", sourceId = "src-blank-b", sourceTitle = "   "),
        ))
        check("blank source titles still share a family card",
            sameFamilyRows.size == 1 && sameFamilyRows.single().banks.map { it.id } == listOf(65, 66))
        check("grouping is flat and family-only",
            rows.all { it.key == "family:${it.family}" && it.family.isNotBlank() && it.banks.isNotEmpty() })
        check("family cards are alphabetical",
            rows.map { it.displayTitle } == listOf("Family D", "NBME", "Prometric"),
            rows.map { it.displayTitle }.joinToString())
        check("cards are deduplicated by family, not by source",
            rows.size == 3 && rows.map { it.family } == listOf("Family D", "NBME", "Prometric"))
        check("family cards sort case-insensitively",
            qbankGroups(listOf(
                QuizBank(41, "z", "p", 1, sourceId = "one", family = "Zebra"),
                QuizBank(42, "a", "p", 1, sourceId = "one", family = "alpha"),
                QuizBank(43, "n", "p", 1, sourceId = "one", family = "Family C"),
            )).map { it.family } == listOf("alpha", "Family C", "Zebra"))
        val stepRows = qbankGroups(listOf(
            QuizBank(51, "s3", "p", 1, sourceId = "one", family = "Step 3"),
            QuizBank(52, "s1", "p", 1, sourceId = "one", family = "Step 1"),
            QuizBank(53, "s2", "p", 1, sourceId = "one", family = "Step 2 CK"),
        )).map { it.key }
        check("Step families stay ordinary family cards",
            stepRows == listOf("family:Step 1", "family:Step 2 CK", "family:Step 3"),
            stepRows.joinToString())
        check("banks in one family are alphabetical with case preserved",
            sortedBanks(listOf(
                QuizBank(61, "Zebra Bank", "p", 1),
                QuizBank(62, "alpha Bank", "p", 1),
                QuizBank(63, "Beta Bank", "p", 1),
            )).map { it.name } == listOf("alpha Bank", "Beta Bank", "Zebra Bank"))
        val rawName = "medos-qbanks-Family A Form 1.db"
        val verbatimBank = QuizBank(64, rawName, "medos-qbanks", 1, family = "Family A", sourceId = "src-a")
        val verbatimGroup = qbankGroups(listOf(verbatimBank)).first { it.family == "Family A" }
        check("bank names stay verbatim through grouping and sorting",
            banksForGroup(listOf(verbatimBank), verbatimGroup).single().name === rawName &&
                sortedBanks(listOf(verbatimBank)).single().name === rawName)

        // Display titles are cosmetic: only artifact-looking names are cleaned, and only in the UI.
        val artifactBanks = listOf(
            QuizBank(80, "medos-qbanks-Family A Form 1.db", "medos-qbanks", 1, family = "Family A", sourceId = "src-a"),
            QuizBank(81, "medos-Medical Database.zip", "medos-data", 1, family = "NBME",
                sourceId = "src-b", sourceTitle = "medos-Medical Database.db"),
            QuizBank(82, "medos-Medical Database.sqlite3", "medos-data", 1, sourceId = "src-c"),
        )
        check("artifact bank names get a readable display title",
            displayBankTitle(artifactBanks[0]) == "Family A" &&
                displayBankTitle(artifactBanks[1]) == "NBME" &&
                displayBankTitle(artifactBanks[2]) == "Medical Database",
            artifactBanks.joinToString { displayBankTitle(it) })
        check("display cleanup leaves stored names and plain names untouched",
            artifactBanks.all { it.name.startsWith("medos-") } &&
                displayBankTitle(QuizBank(83, "Form 1", "p", 1, family = "NBME")) == "Form 1")
        val duplicateArtifacts = listOf(
            QuizBank(84, "medos-Form 1.zip", "p", 1, family = "Other",
                sourceId = "src-a", sourceTitle = "Form 1"),
            QuizBank(85, "medos-Form 1.zip", "p", 1, family = "Other",
                sourceId = "src-b", sourceTitle = "Form 1"),
        )
        val artifactTitles = qualifiedBankTitles(duplicateArtifacts)
        check("a source qualifier is not appended twice to a cleaned bank title",
            artifactTitles[84] == "Form 1" && artifactTitles[85] == "Form 1" &&
                duplicateArtifacts.all { it.name == "medos-Form 1.zip" }, artifactTitles.toString())

        // A plain artifact stem is already the title a person chose; no family/source override.
        val stemBanks = listOf(
            QuizBank(90, "NBME 1.db", "medos-data", 1, family = "NBME",
                sourceId = "src-medical", sourceTitle = "Medical Database"),
            QuizBank(91, "2.db", "medos-data", 1, family = "NBME",
                sourceId = "src-medical", sourceTitle = "Medical Database"),
            QuizBank(92, "3.sqlite3", "medos-data", 1, family = "NBME",
                sourceId = "src-medical", sourceTitle = "Medical Database"),
            QuizBank(93, "4.zip", "medos-data", 1, family = "NBME",
                sourceId = "src-medical", sourceTitle = "Medical Database"),
        )
        val stemTitles = stemBanks.map(::displayBankTitle)
        check("plain artifact stems give four distinct display titles",
            stemTitles == listOf("NBME 1", "2", "3", "4") && stemTitles.toSet().size == 4,
            stemTitles.joinToString())
        check("plain stem cleanup leaves stored bank identity verbatim",
            stemBanks.map { it.name } == listOf("NBME 1.db", "2.db", "3.sqlite3", "4.zip") &&
                stemBanks.all { it.family == "NBME" && it.sourceId == "src-medical" &&
                    it.sourceTitle == "Medical Database" })
        val qualifiedStems = qualifiedBankTitles(stemBanks)
        check("same family and source add no qualifier to plain stems",
            qualifiedStems.values.toSet() == setOf("NBME 1", "2", "3", "4"), qualifiedStems.toString())
        val scopedStems = listOf(
            QuizBank(94, "NBME 1.db", "medos-data-a", 1, family = "NBME",
                sourceId = "src-a", sourceTitle = "Medical Database"),
            QuizBank(95, "NBME 1.db", "medos-data-b", 1, family = "NBME",
                sourceId = "src-b", sourceTitle = "Other Database"),
        )
        val scopedStemTitles = qualifiedBankTitles(scopedStems)
        check("same stem across sources gets one qualifier each",
            scopedStemTitles[94] == "NBME 1 (Medical Database)" &&
                scopedStemTitles[95] == "NBME 1 (Other Database)", scopedStemTitles.toString())
        check("family rows are tappable and uniquely keyed",
            visibleFamilyRows(rows).all { it.banks.isNotEmpty() && it.key == "family:${it.family}" } &&
                visibleFamilyRows(rows).size == rows.size &&
                rows.map { it.key }.toSet().size == rows.size)

        // A duplicate title only gains a source suffix when it spans more than one source. The
        // qualifier comes from source metadata, never from the bank name or the install folder.
        check("source qualifier uses the DB title, not a path or prefix",
            sourceQualifier(QuizBank(70, "Form 1", "medos-data-a", 1,
                sourceTitle = "medos-Medical Database.db", sourceId = "src-a")) == "Medical Database" &&
                sourceQualifier(QuizBank(70, "Form 1", "medos-data-a", 1, sourceId = "src-a")) == "src-a" &&
                sourceQualifier(QuizBank(70, "Form 1", "medos-data-a", 1)) == "medos-data-a")
        check("qualifiedTitle adds a suffix only for cross-source duplicates",
            qualifiedTitle("Form 1", "Medical Database", true) == "Form 1 (Medical Database)" &&
                qualifiedTitle("Form 1", "Medical Database", false) == "Form 1" &&
                qualifiedTitle("Form 1", "", true) == "Form 1")
        val dupBanks = listOf(
            QuizBank(71, "Form 1", "p", 1, family = "Family A", sourceId = "src-a", sourceTitle = "medos-Medical Database"),
            QuizBank(72, "Form 1", "p", 1, family = "Family A", sourceId = "src-b", sourceTitle = "Other Database"),
            QuizBank(73, "Form 1", "p", 1, family = "Family A", sourceId = "src-a", sourceTitle = "medos-Medical Database"),
            QuizBank(74, "Unique Bank", "p", 1, family = "Family A", sourceId = "src-a", sourceTitle = "medos-Medical Database"),
        )
        val dupTitles = qualifiedBankTitles(dupBanks)
        check("duplicate bank names are qualified by source, same-source copies keep that source",
            dupTitles[71] == "Form 1 (Medical Database)" &&
                dupTitles[72] == "Form 1 (Other Database)" &&
                dupTitles[73] == "Form 1 (Medical Database)",
            dupTitles.toString())
        check("unique bank names stay verbatim", dupTitles[74] == "Unique Bank")
        val dupRow = qbankGroups(dupBanks).single()
        check("one family card keeps its plain title while duplicate bank titles are qualified",
            dupRow.displayTitle == "Family A" && dupRow.key == "family:Family A" &&
                dupTitles[71] == "Form 1 (Medical Database)" &&
                dupRow.banks.map { it.name } == listOf("Form 1", "Form 1", "Form 1", "Unique Bank"),
            dupRow.banks.map { it.name }.joinToString())
        val plainRow = qbankGroups(listOf(
            QuizBank(75, "Form 1", "p", 1, family = "Family A", sourceId = "src-a"),
        )).single()
        check("a single-source family keeps its plain card title and key",
            plainRow.displayTitle == "Family A" && plainRow.key == "family:Family A")

        // One "Family A" card serves all three sources. A tap must show the whole family, and a
        // stale source-scoped key must resolve to the same family rather than hiding banks.
        val scopedBanks = listOf(
            QuizBank(31, "Family A Core", "medos-qbanks", 1, family = "Family A", origin = "first_party",
                sourceId = "core-source", sourceTitle = "Family A Core"),
            QuizBank(32, "Family A Ext A", "medos-data-a", 1, family = "Family A", origin = "imported",
                sourceId = "src-a", sourceTitle = "Database A"),
            QuizBank(33, "Family A Ext B", "medos-data-b", 1, family = "Family A", origin = "imported",
                sourceId = "src-b", sourceTitle = "Database B"),
        )
        val scopedRows = qbankGroups(scopedBanks)
        val familyRow = scopedRows.single { it.family == "Family A" }
        check("all sources' Family A banks share one card",
            scopedRows.size == 1 && familyRow.key == "family:Family A" &&
                familyRow.banks.map { it.id } == listOf(31, 32, 33),
            scopedRows.map { it.key }.joinToString())
        check("a family tap shows every bank in that family",
            banksForGroup(scopedBanks, familyRow).map { it.id } == listOf(31, 32, 33))
        val legacyRow = QBankGroup(key = "family:src-a:Family A", family = "Family A")
        check("a legacy source-scoped row resolves to the whole family",
            banksForGroup(scopedBanks, legacyRow).map { it.id } == listOf(31, 32, 33))
        check("an unknown family still yields no banks",
            banksForGroup(scopedBanks, QBankGroup(key = "family:Unknown", family = "Unknown")).isEmpty())
        check("saved family key resolves to its live row",
            resolveFamilyGroup(scopedRows, "family:Family A") === familyRow)
        check("legacy source-scoped saved key resolves to that family",
            resolveFamilyGroup(scopedRows, "family:src-a:Family A") === familyRow)
        check("plain family name resolves to its live row",
            resolveFamilyGroup(scopedRows, " Family A ") === familyRow)
        check("uninstalled family selection resolves to null",
            resolveFamilyGroup(scopedRows, "family:src-a:Gone") == null &&
                resolveFamilyGroup(scopedRows, null) == null)
        val sameFamily = listOf(
            QuizBank(34, "Family A Form 2", "medos-data-a", 1, family = "Family A", sourceId = "src-a"),
            QuizBank(32, "Family A Form 1", "medos-data-b", 1, family = "Family A", sourceId = "src-b"),
        )
        val sameFamilyRow = qbankGroups(sameFamily).single()
        check("two banks from different sources share one family row, in name order",
            banksForGroup(sameFamily, sameFamilyRow).map { it.id } == listOf(32, 34) &&
                banksForGroup(sameFamily, sameFamilyRow).map { it.name } ==
                listOf("Family A Form 1", "Family A Form 2"))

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
            check("first_party bank keeps its own source metadata",
                coreBank != null &&
                    coreBank.sourceId == "core-source" && coreBank.sourceTitle == "NBME Core",
                "${coreBank?.family}/${coreBank?.sourceId}/${coreBank?.sourceTitle}")
            val importedBanks = originBanks.filter { it.origin == "imported" }
            check("two medos-data packs share one source id",
                importedBanks.size == 2 && importedBanks.all { it.sourceId == "shared-source" },
                importedBanks.map { "${it.packId}/${it.sourceId}" }.joinToString())
            val importedGroups = qbankGroups(importedBanks)
            check("two medos-data packs make one card per family",
                importedGroups.map { it.key } == listOf("family:NBME", "family:Prometric") &&
                    importedGroups.all { it.banks.isNotEmpty() },
                importedGroups.map { "${it.key}:${it.family}" }.joinToString())
            check("source title comes from DB metadata, not the ZIP",
                importedBanks.all { it.sourceTitle == "Medical Database" } &&
                    importedBanks.none { "medical-database.zip" in it.sourceTitle || "medos-" in it.sourceTitle },
                importedBanks.map { it.sourceTitle }.joinToString())

            // A manifest with no origin (no catalog on the device) still keeps its source metadata;
            // that metadata qualifies duplicate bank titles, never splits families into cards.
            val fallbackRoot = File(work, "fallback-packs").apply { mkdirs() }
            addOriginPack("medos-uworld", "medos-uworld", "UWorld", "data/UWorld_Blank/U.db",
                "UWorld", "Blank", "", "blank-core", "UWorld Core", root = fallbackRoot)
            addOriginPack("user-bank", "user-bank", "User Bank", "data/User_Blank/U.db",
                "Sample", "Blank", "", "blank-external", "User Bank", root = fallbackRoot)
            val fallbackBanks = SqliteMedRepository(JvmPackStore(fallbackRoot.absolutePath)).quizBanks()
            val blankCore = fallbackBanks.firstOrNull { it.sourceId == "blank-core" }
            val blankExternal = fallbackBanks.firstOrNull { it.sourceId == "blank-external" }
            val fallbackGroups = qbankGroups(fallbackBanks)
            check("blank origin on a family id keeps its family card",
                blankCore != null && blankCore.family == "UWorld" &&
                    fallbackGroups.any { it.key == "family:UWorld" && it.banks.any { bank -> bank.id == blankCore.id } },
                "${blankCore?.packId}/${blankCore?.family}")
            check("blank origin on a user id keeps its family card",
                blankExternal != null && blankExternal.family == "Sample" &&
                    fallbackGroups.any { it.key == "family:Sample" && it.banks.any { bank -> bank.id == blankExternal.id } },
                "${blankExternal?.packId}/${blankExternal?.family}")
        } finally {
            work.deleteRecursively()
        }

        val header = if (failures == 0) "QBankFamily OK · $checks checks"
        else "QBankFamily FAILED · $failures of $checks checks"
        return "$header\n$out"
    }
}
