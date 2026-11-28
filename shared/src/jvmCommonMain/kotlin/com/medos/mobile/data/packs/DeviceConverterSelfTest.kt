package com.medos.mobile.data.packs

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.SqliteMedRepository
import java.io.File

/**
 * A runnable check of the whole on-device converter path, used by the desktop `main` with
 * `--converter-selftest`. It builds a real SQLite file, converts it, and verifies the installed
 * pack has the same row — so a change to the converter cannot silently lose data. No app data or
 * secrets are involved: the source is created in a temporary folder and deleted afterwards.
 */
object DeviceConverterSelfTest {

    fun run(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-converter-selftest").toFile()
        try {
            val inbox = File(scratch, "inbox").apply { mkdirs() }
            val packs = File(scratch, "packs")
            val source = File(inbox, "My Reference.db")

            // Build a source DB with the bundled driver, keeping a row we can verify afterwards.
            val driver = BundledSQLiteDriver()
            driver.open(source.absolutePath).use { conn ->
                conn.prepare("CREATE TABLE notes(id INTEGER PRIMARY KEY, body TEXT NOT NULL)").use { it.step() }
                conn.prepare("INSERT INTO notes(body) VALUES('alpha')").use { it.step() }
                conn.prepare("INSERT INTO notes(body) VALUES('beta')").use { it.step() }
            }

            val store = JvmPackStore(packs.absolutePath)
            val converter = DeviceConverter(store)

            check(!converter.needsDesktopConversion("CREATE VIRTUAL TABLE x USING fts4(body)")) { "FTS4 should import directly now" }
            check(!converter.needsDesktopConversion("CREATE VIRTUAL TABLE x USING FTS3(a,b)")) { "FTS3 should import directly now" }
            check(converter.needsDesktopConversion("CREATE VIRTUAL TABLE x USING spellfix1")) { "spellfix1 not detected" }
            check(!converter.needsDesktopConversion("CREATE TABLE notes(id INTEGER)")) { "plain table misdetected" }

            val found = converter.discover(inbox.absolutePath)
            check(found.size == 1) { "expected one candidate, got ${found.size}" }
            check(found[0].packId == "my-reference-db") { "unexpected id ${found[0].packId}" }

            val stages = ArrayList<String>()
            val outcome = converter.convert(source.absolutePath, { stages += it.stage }, { false })
            check(outcome.ok) { "convert failed: ${outcome.message}" }
            check(stages.isNotEmpty() && stages.last() == "installing") { "no install progress: $stages" }

            val installed = store.find("my-reference-db") ?: error("pack not installed")
            check(installed.manifest.entries.size == 1) { "manifest should list one file" }
            check(installed.manifest.origin == "imported") { "loose database was not marked imported: ${installed.manifest.origin}" }
            check(installed.manifest.folderName == "My Reference" && File(installed.directory).name == "My Reference") {
                "unreadable install folder: ${installed.manifest.folderName} at ${File(installed.directory).name}"
            }
            val dbMeta = installed.manifest.dbMeta["data/My Reference.db"]
            val sourceSha = JvmPackInstaller(store).sha256(source)
            check(dbMeta?.sourceSha == sourceSha && dbMeta?.sourceTitle == "My Reference") {
                "source identity missing from manifest: $dbMeta (expected sha $sourceSha)"
            }
            val dbPath = store.file("my-reference-db", "data/My Reference.db") ?: error("converted DB missing")
            val count = driver.open(dbPath).use { conn ->
                conn.prepare("SELECT count(*) FROM notes").use { st -> if (st.step()) st.getLong(0) else -1 }
            }
            check(count == 2L) { "expected 2 rows in the converted pack, got $count" }

            // A cancelled run must leave no half-built temp folder behind.
            val before = packs.listFiles().orEmpty().count { it.name.startsWith(".convert-") }
            check(before == 0) { "temp folder left behind after success" }
            val cancelled = runCatching {
                converter.convert(source.absolutePath, {}, { true })
            }
            check(cancelled.exceptionOrNull() is DeviceConverter.Cancelled) { "cancel did not throw" }
            check(packs.listFiles().orEmpty().none { it.name.startsWith(".convert-") }) { "temp folder left after cancel" }

            return "converter self-test OK · discovered ${found[0].name} → ${installed.title} · $count rows · stages=${stages.joinToString("/")} · ${rawArchiveChecks(scratch)}"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * Legacy installs used the pack id as the folder name and carried no origin. Renaming them must
     * not change a single pack id, bank id, file route or nested discovery result — the folder is
     * cosmetic. Synthetic packs only; no device, network or real medical data.
     */
    fun runFolderMigration(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-folder-migration-selftest").toFile()
        try {
            fun writeDb(file: File) {
                file.parentFile?.mkdirs()
                BundledSQLiteDriver().open(file.absolutePath).use { conn ->
                    conn.prepare("CREATE TABLE Questions(id INTEGER PRIMARY KEY, subId INTEGER, sysId INTEGER)").use { it.step() }
                    conn.prepare("CREATE TABLE Answers(id INTEGER, qid INTEGER)").use { it.step() }
                    conn.prepare("CREATE TABLE Subjects(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                }
            }
            fun writeManifest(dir: File, id: String, title: String, rel: String) {
                val file = File(dir, rel)
                File(dir, PackJson.MANIFEST).writeText(
                    PackJson.format.encodeToString(
                        PackManifest.serializer(),
                        PackManifest(
                            schemaVersion = PackJson.SCHEMA_VERSION, id = id, title = title,
                            entries = listOf(PackEntryInfo(rel, file.length(), "", "stored")),
                            tables = mapOf(rel to listOf(
                                PackTableInfo("Questions", 1), PackTableInfo("Answers", 0), PackTableInfo("Subjects", 1),
                            )),
                        ),
                    ),
                )
            }

            // ── A: a published qbank folder, with a nested manifest whose id must not drift ──
            val rootA = File(scratch, "a").apply { mkdirs() }
            val legacy = File(rootA, "qbank-nbme").apply { mkdirs() }
            val rel = "data/NBME_Form1/Form1.db"
            writeDb(File(legacy, rel))
            writeManifest(legacy, "qbank-nbme", "NBME Assessments", rel)
            val nestedDir = File(legacy, "data/NBME_Form1/Nested").apply { mkdirs() }
            writeDb(File(nestedDir, "form.db"))
            writeManifest(nestedDir, "nested-form", "Nested Form", "form.db")

            val storeA = JvmPackStore(rootA.absolutePath)
            storeA.discoverNestedOnIo()
            val nestedBefore = storeA.installed().firstOrNull { it.manifest.title == "Nested Form" }?.id
                ?: error("nested manifest was not discovered before migration")
            check(storeA.file("qbank-nbme", rel) != null) { "legacy folder could not resolve its file" }

            storeA.migrateFolderNames()

            val renamed = File(rootA, "NBME Assessments")
            check(renamed.isDirectory && !legacy.exists()) { "legacy folder was not renamed: ${rootA.listFiles()?.map { it.name }}" }
            val firstParty = storeA.find("qbank-nbme") ?: error("pack id changed during migration")
            check(firstParty.manifest.origin == "first_party") { "canonical qbank was not classified first-party: ${firstParty.manifest.origin}" }
            check(firstParty.manifest.folderName == "NBME Assessments" && File(firstParty.directory).name == "NBME Assessments") {
                "folderName does not match the renamed folder: ${firstParty.manifest.folderName}"
            }
            check(storeA.file("qbank-nbme", rel)?.let { File(it).isFile } == true) { "file(id, rel) broke after rename" }
            storeA.invalidate()
            storeA.discoverNestedOnIo()
            val nestedAfter = storeA.installed().firstOrNull { it.manifest.title == "Nested Form" }?.id
            check(nestedAfter == nestedBefore) { "nested bank id changed: $nestedBefore → $nestedAfter" }
            check(storeA.file(nestedBefore, "form.db")?.let { File(it).isFile } == true) { "nested file route broke after rename" }

            // ── B: a published family id folder collides with another pack's readable name ──
            val rootB = File(scratch, "b").apply { mkdirs() }
            val occupied = File(rootB, "Question Banks").apply { mkdirs() }
            val occupiedRel = "data/other.db"
            writeDb(File(occupied, occupiedRel))
            writeManifest(occupied, "other-pack", "Question Banks", occupiedRel)
            val importedOld = File(rootB, "medos-qbanks").apply { mkdirs() }
            val importedRel = "data/nbme.db"
            writeDb(File(importedOld, importedRel))
            writeManifest(importedOld, "medos-qbanks", "Question Banks", importedRel)

            val storeB = JvmPackStore(rootB.absolutePath)
            storeB.migrateFolderNames()
            val familyPack = storeB.find("medos-qbanks") ?: error("family pack id changed")
            check(familyPack.manifest.origin == "first_party") {
                "published family id was not classified first-party: ${familyPack.manifest.origin}"
            }
            check(File(familyPack.directory).name == "Question Banks-2" && familyPack.manifest.folderName == "Question Banks-2") {
                "duplicate readable folder was not made unique: ${File(familyPack.directory).name}"
            }
            check(storeB.file("medos-qbanks", importedRel) != null && storeB.file("other-pack", occupiedRel) != null) {
                "a collision broke one of the two packs"
            }

            // ── D: no catalog and no canonical name: origin stays blank for the repo to decide ──
            val rootD = File(scratch, "d").apply { mkdirs() }
            val unknownOld = File(rootD, "user-bank").apply { mkdirs() }
            val unknownRel = "data/user.db"
            writeDb(File(unknownOld, unknownRel))
            writeManifest(unknownOld, "user-bank", "User Bank", unknownRel)
            val storeD = JvmPackStore(rootD.absolutePath)
            storeD.migrateFolderNames()
            val unknown = storeD.find("user-bank") ?: error("unknown pack id changed during migration")
            check(unknown.manifest.origin.isBlank()) {
                "no-catalog migration stamped an origin: ${unknown.manifest.origin}"
            }

            // ── C: a rename that cannot succeed keeps the old folder and all of its data ──
            val rootC = File(scratch, "c").apply { mkdirs() }
            File(rootC, "Medical Database").writeText("occupied by an unrelated file")
            val blockedOld = File(rootC, "medos-data").apply { mkdirs() }
            val blockedRel = "data/form.db"
            writeDb(File(blockedOld, blockedRel))
            writeManifest(blockedOld, "medos-data", "Medical Database", blockedRel)
            val storeC = JvmPackStore(rootC.absolutePath)
            storeC.migrateFolderNames()
            check(blockedOld.isDirectory && File(blockedOld, PackJson.MANIFEST).isFile) { "failed rename deleted the old folder" }
            check(storeC.file("medos-data", blockedRel)?.let { File(it).isFile } == true) { "failed rename broke file routing" }
            val warned = storeC.find("medos-data")?.manifest?.healthWarnings.orEmpty()
            check(warned.any { "kept the old folder" in it } && File(rootC, ".folder-migration-warnings.log").isFile) {
                "failed rename was not reported: $warned"
            }

            return "readable-folder migration self-test OK · first-party + family ids, no-catalog origin left blank, nested id stable, collision suffixed, blocked rename kept the old folder"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * A real v3 manifest must survive folder migration unchanged except for the two identity
     * fields, and one that already has them must not be rewritten at all. Round-tripping a v3 pack
     * through the legacy serializer would drop schema/files/dbs/source/health permanently.
     */
    fun runV3MigrationPreservation(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-v3-migration-selftest").toFile()
        try {
            val rel = "data/v3.db"
            val bytes = "real v3 payload".toByteArray()
            val sha = java.security.MessageDigest.getInstance("SHA-256")
                .digest(bytes).joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
            val manifestV3 = ResourceManifestV3(
                schema = ResourceV3Json.SCHEMA,
                schemaVersion = ResourceV3Json.SCHEMA_VERSION,
                id = "v3-migration-bank", type = "qbank", title = "V3 Migration Bank",
                files = listOf(ResourceFileV3(path = "files/$rel", bytes = bytes.size.toLong(), sha256 = sha, method = "stored", role = "db")),
                dbs = listOf(ResourceDbV3(path = "files/$rel", role = "qbank", schemaKind = "qbank", tables = mapOf("Questions" to 9), sourceSha = sha, sourceTitle = "V3 Database Title")),
                source = ResourceSourceV3(archive = "v3-bank.zip", sourcePaths = listOf("incoming/v3-bank.zip"), builtAt = "2026-01-02", builder = "medos-build"),
                health = ResourceHealthV3(warnings = listOf(ResourceWarningV3(kind = "index", path = rel, reason = "FTS5 rebuilt", payload = "9"))),
                installBytes = bytes.size.toLong(),
            )
            val original = ResourceV3Json.format.encodeToString(ResourceManifestV3.serializer(), manifestV3)

            // ── a legacy id folder holding a real v3 pack ──
            val root = File(scratch, "packs").apply { mkdirs() }
            val old = File(root, manifestV3.id).apply { mkdirs() }
            File(old, rel).apply { parentFile?.mkdirs(); writeBytes(bytes) }
            File(old, PackJson.MANIFEST).writeText(original)

            val store = JvmPackStore(root.absolutePath)
            store.migrateFolderNames()

            val renamed = File(root, "V3 Migration Bank")
            check(renamed.isDirectory && !old.exists()) {
                "v3 pack folder was not renamed: ${root.listFiles()?.map { it.name }}"
            }
            val after = File(renamed, PackJson.MANIFEST).readText()
            val expected = ResourceV3Json.format.encodeToString(
                ResourceManifestV3.serializer(),
                manifestV3.copy(folderName = "V3 Migration Bank"),
            )
            check(after == expected) { "v3 manifest changed beyond identity fields:\nexpected $expected\nactual   $after" }
            val v3 = ResourceV3Json.format.decodeFromString<ResourceManifestV3>(after)
            check(v3.schema == ResourceV3Json.SCHEMA && v3.schemaVersion == ResourceV3Json.SCHEMA_VERSION) {
                "v3 schema was downgraded: ${v3.schema}/${v3.schemaVersion}"
            }
            check(v3.files == manifestV3.files && v3.dbs == manifestV3.dbs &&
                v3.source == manifestV3.source && v3.health == manifestV3.health
            ) { "v3 content/health metadata was lost: $v3" }
            check(v3.origin.isBlank() && v3.folderName == "V3 Migration Bank") {
                "no-catalog migration stamped an origin: ${v3.origin}/${v3.folderName}"
            }
            // The compatibility view the UI reads must still show the real warning text.
            check(store.find(manifestV3.id)?.manifest?.healthWarnings?.any { "FTS5 rebuilt" in it } == true) {
                "health warnings vanished from the compatibility view"
            }
            check(store.file(manifestV3.id, rel)?.let { File(it).isFile } == true) { "v3 file route broke" }

            // ── already correct in a readable folder: not a single byte may change ──
            val unchangedRoot = File(scratch, "unchanged").apply { mkdirs() }
            val good = File(unchangedRoot, "V3 Migration Bank").apply { mkdirs() }
            File(good, rel).apply { parentFile?.mkdirs(); writeBytes(bytes) }
            val goodManifest = File(good, PackJson.MANIFEST).apply { writeText(expected) }
            JvmPackStore(unchangedRoot.absolutePath).migrateFolderNames()
            check(goodManifest.readText() == expected) { "an unchanged v3 manifest was rewritten" }

            return "v3 migration preservation self-test OK · schema/files/dbs/source/health intact, identity backfilled, unchanged manifest left alone"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * The origin backfill repairs only manifests a historic migration mis-stamped. A published
     * family id becomes first_party; the generic family and genuine user ids stay imported. The v3
     * case asserts the patch is textual: schema/files/dbs/source/health survive untouched.
     */
    fun runOriginBackfill(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-origin-backfill-selftest").toFile()
        try {
            val root = File(scratch, "packs").apply { mkdirs() }
            val bytes = "backfill payload".toByteArray()
            val sha = java.security.MessageDigest.getInstance("SHA-256")
                .digest(bytes).joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
            val rel = "data/backfill.db"
            val v3 = ResourceManifestV3(
                schema = ResourceV3Json.SCHEMA, schemaVersion = ResourceV3Json.SCHEMA_VERSION,
                id = "medos-qbanks", type = "qbank", title = "Question Banks",
                files = listOf(ResourceFileV3(path = "files/$rel", bytes = bytes.size.toLong(), sha256 = sha, method = "stored", role = "db")),
                dbs = listOf(ResourceDbV3(path = "files/$rel", role = "qbank", schemaKind = "qbank", tables = mapOf("Questions" to 3), sourceSha = sha, sourceTitle = "NBME")),
                source = ResourceSourceV3(archive = "qbanks.zip", builtAt = "2026-01-02", builder = "medos-build"),
                health = ResourceHealthV3(warnings = listOf(ResourceWarningV3(kind = "index", path = rel, reason = "FTS5 rebuilt", payload = "3"))),
                installBytes = bytes.size.toLong(), origin = "imported", folderName = "Readable Bank",
            )
            fun writeV3(dirName: String, text: String) {
                val dir = File(root, dirName).apply { mkdirs() }
                File(dir, rel).apply { parentFile?.mkdirs(); writeBytes(bytes) }
                File(dir, PackJson.MANIFEST).writeText(text)
            }
            fun writeLegacy(dirName: String, id: String, origin: String) {
                val dir = File(root, dirName).apply { mkdirs() }
                File(dir, PackJson.MANIFEST).writeText(
                    PackJson.format.encodeToString(
                        PackManifest.serializer(),
                        PackManifest(schemaVersion = PackJson.SCHEMA_VERSION, id = id, title = id, origin = origin),
                    ),
                )
            }
            val v3Text = ResourceV3Json.format.encodeToString(ResourceManifestV3.serializer(), v3)
            writeV3("medos-qbanks", v3Text) // already readable folder: only origin is patched
            writeLegacy("medical-databases", "medos-data", "imported")
            writeLegacy("user-bank", "user-bank", "imported")
            writeLegacy("canonical", "qbank-nbme", "first_party")

            val store = JvmPackStore(root.absolutePath)
            store.backfillOrigins()

            check(File(root, ".origin-backfill-v1").isFile) { "backfill marker was not written" }
            val afterText = File(File(root, "medos-qbanks"), PackJson.MANIFEST).readText()
            val expected = ResourceV3Json.format.encodeToString(
                ResourceManifestV3.serializer(), v3.copy(origin = "first_party"),
            )
            check(afterText == expected) { "v3 manifest changed beyond origin:\nexpected $expected\nactual   $afterText" }
            check(store.find("medos-data")?.manifest?.origin == "imported") { "generic family was rewritten" }
            check(store.find("user-bank")?.manifest?.origin == "imported") { "user pack was rewritten" }
            check(store.find("qbank-nbme")?.manifest?.origin == "first_party") { "first_party pack was rewritten" }
            check(store.file("medos-qbanks", rel)?.let { File(it).isFile } == true) { "v3 file route broke" }

            // One shot: a later launch must not touch a manifest even if its origin looks stale.
            File(File(root, "medos-qbanks"), PackJson.MANIFEST).writeText(v3Text)
            store.backfillOrigins()
            check(File(File(root, "medos-qbanks"), PackJson.MANIFEST).readText() == v3Text) {
                "backfill ran twice"
            }
            return "origin backfill self-test OK · family id repaired, v3 metadata intact, generic + user ids untouched, one shot"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * An old PC-data zip whose database uses FTS4 must import end-to-end with its search index
     * intact — no desktop re-conversion, no re-download. This is the exact case the user hit.
     */
    fun runRawZipFts(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-rawzip-fts-selftest").toFile()
        try {
            val inbox = File(scratch, "inbox").apply { mkdirs() }
            val packs = File(scratch, "packs")
            val source = File(inbox, "pc-data-fts.zip")
            val db = File(scratch, "old-fts4.db")
            val driver = BundledSQLiteDriver()
            driver.open(db.absolutePath).use { conn ->
                conn.prepare("CREATE TABLE topics(id INTEGER PRIMARY KEY, body TEXT)").use { it.step() }
                conn.prepare("CREATE VIRTUAL TABLE topics_fts USING fts4(body, content=topics)").use { it.step() }
                conn.prepare("INSERT INTO topics(body) VALUES('bleeding and shock')").use { it.step() }
                conn.prepare("INSERT INTO topics_fts(docid,body) VALUES(1,'bleeding and shock')").use { it.step() }
            }
            java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(source.outputStream())).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("data/old-fts4.db"))
                db.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            val store = JvmPackStore(packs.absolutePath)
            val outcome = DeviceConverter(store).convert(source.absolutePath, {}, { false })
            check(outcome.ok) { "old FTS4 zip import failed: ${outcome.message}" }
            // Raw ZIP databases are grouped by family; an unknown vendor lands in "Medical Databases".
            val path = store.file(ModuleFamily.OTHER.id, "data/old-fts4.db") ?: error("FTS4 DB pack missing")
            driver.open(path).use { conn ->
                val hits = conn.prepare("SELECT count(*) FROM topics_fts WHERE topics_fts MATCH 'bleeding'").use { st ->
                    if (st.step()) st.getLong(0) else -1
                }
                check(hits == 1L) { "FTS4 MATCH in installed pack returned $hits" }
            }
            return "old FTS4 PC-data zip self-test OK · index survived VACUUM · ${outcome.message}"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * A PC database that declares spellfix1 (the one module the bundled SQLite lacks) installs
     * without a desktop step: the spelling index is stripped and every real row survives. The
     * virtual table is simulated through sqlite_master because the bundled driver cannot create it.
     */
    fun runSpellfixStrip(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-spellfix-selftest").toFile()
        try {
            val inbox = File(scratch, "inbox").apply { mkdirs() }
            val packs = File(scratch, "packs")
            val source = File(inbox, "old-spellfix.db")
            BundledSQLiteDriver().open(source.absolutePath).use { conn ->
                conn.prepare("CREATE TABLE notes(id INTEGER PRIMARY KEY, body TEXT NOT NULL)").use { it.step() }
                conn.prepare("INSERT INTO notes(body) VALUES('alpha')").use { it.step() }
                conn.prepare("INSERT INTO notes(body) VALUES('beta')").use { it.step() }
                conn.prepare("CREATE TABLE spell(word TEXT)").use { it.step() }
                conn.prepare("CREATE TABLE spell_data(id INTEGER, word TEXT)").use { it.step() }
                conn.prepare("PRAGMA writable_schema=ON").use { it.step() }
                conn.prepare(
                    "UPDATE sqlite_master SET sql='CREATE VIRTUAL TABLE spell USING spellfix1' WHERE type='table' AND name='spell'",
                ).use { it.step() }
                conn.prepare("PRAGMA schema_version=99").use { it.step() }
                conn.prepare("PRAGMA writable_schema=OFF").use { it.step() }
            }

            val store = JvmPackStore(packs.absolutePath)
            val converter = DeviceConverter(store)
            check(converter.needsDesktopConversion("CREATE VIRTUAL TABLE spell USING spellfix1")) { "spellfix1 not detected" }
            val outcome = converter.convert(source.absolutePath, {}, { false })
            check(outcome.ok) { "spellfix1 database import failed: ${outcome.message}" }
            val installed = store.find("old-spellfix-db") ?: error("spellfix pack not installed")
            check("spellfix1 index removed" in installed.manifest.summary) { "manifest does not record the stripped index: ${installed.manifest.summary}" }
            val path = store.file("old-spellfix-db", "data/old-spellfix.db") ?: error("converted DB missing")
            BundledSQLiteDriver().open(path).use { conn ->
                val schema = ArrayList<String>()
                conn.prepare("SELECT sql FROM sqlite_master WHERE sql IS NOT NULL").use { st ->
                    while (st.step()) schema += st.getText(0)
                }
                check(schema.none { it.contains("spellfix1", true) }) { "spellfix1 schema survived: $schema" }
                val count = conn.prepare("SELECT count(*) FROM notes").use { st -> if (st.step()) st.getLong(0) else -1 }
                check(count == 2L) { "expected 2 notes after stripping, got $count" }
            }
            return "spellfix1 auto-conversion self-test OK · spelling index removed, 2 rows kept"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * Does the bundled SQLite that ships in the app actually understand the old FTS3/FTS4 modules?
     * The raw source DBs in PC-data archives use them; the answer decides whether the converter can
     * import them directly or must keep the honest "convert on a computer" message.
     */
    fun runFtsSupport(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-fts-selftest").toFile()
        try {
            val driver = BundledSQLiteDriver()
            val results = ArrayList<String>()
            fun probe(module: String) {
                val file = File(scratch, "$module.db")
                val ok = runCatching {
                    driver.open(file.absolutePath).use { conn ->
                        when (module) {
                            "spellfix1" -> conn.prepare("CREATE VIRTUAL TABLE t USING spellfix1").use { it.step() }
                            else -> {
                                conn.prepare("CREATE VIRTUAL TABLE t USING $module(body)").use { it.step() }
                                conn.prepare("INSERT INTO t(body) VALUES('alpha beta')").use { it.step() }
                                val n = conn.prepare("SELECT count(*) FROM t WHERE t MATCH 'alpha'").use { st ->
                                    if (st.step()) st.getLong(0) else -1
                                }
                                check(n == 1L) { "$module MATCH returned $n" }
                            }
                        }
                    }
                }
                results += "$module=${if (ok.isSuccess) "yes" else "no (${ok.exceptionOrNull()?.message})"}"
            }
            probe("fts3")
            probe("fts4")
            probe("spellfix1")
            return "bundled SQLite FTS probe · ${results.joinToString(" · ")}"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * Direct PC-data zip import: a raw zip with no manifest must install each SQLite database it
     * contains as a verified pack and bring its sibling media along at the original relative path
     * (the desktop's whole-folder model). Cache noise is skipped and no temp tree is left behind.
     */
    fun runRawZip(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-rawzip-selftest").toFile()
        try {
            val inbox = File(scratch, "inbox").apply { mkdirs() }
            val packs = File(scratch, "packs")
            val source = File(inbox, "pc-data.zip")
            val db = File(scratch, "reference.db")

            BundledSQLiteDriver().open(db.absolutePath).use { conn ->
                conn.prepare("CREATE TABLE notes(id INTEGER PRIMARY KEY, body TEXT NOT NULL)").use { it.step() }
                conn.prepare("INSERT INTO notes(body) VALUES('gamma')").use { it.step() }
            }

            java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(source.outputStream())).use { zip ->
                java.util.zip.ZipEntry("data/reference.db").let { e ->
                    zip.putNextEntry(e)
                    db.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                // Real bank media sits in the vendor's folder, so it groups with that bank's DB.
                zip.putNextEntry(java.util.zip.ZipEntry("data/reference/readme.txt"))
                zip.write("not a database".toByteArray())
                zip.closeEntry()
                // The desktop's exact-name, cache-dir and sidecar exclusions must not be copied.
                zip.putNextEntry(java.util.zip.ZipEntry("data/cache/junk.png"))
                zip.write(byteArrayOf(1, 2, 3))
                zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("data/qbank_state.sqlite3"))
                zip.write(byteArrayOf(1, 2, 3))
                zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("data/reference.db-wal"))
                zip.write(byteArrayOf(1, 2, 3))
                zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("data/rxnorm_full_05042026/junk.txt"))
                zip.write(byteArrayOf(1, 2, 3))
                zip.closeEntry()
            }

            val store = JvmPackStore(packs.absolutePath)
            val converter = DeviceConverter(store)
            val found = converter.discover(inbox.absolutePath)
            check(found.size == 1) { "expected one candidate, got ${found.size}" }
            check(found[0].isRawData) { "raw data zip was not recognised" }

            val outcome = converter.convert(source.absolutePath, {}, { false })
            check(outcome.ok) { "raw zip import failed: ${outcome.message}" }
            // Source identity and truthful counts are folded into the existing summary check: a
            // rescanned raw ZIP with matching metadata must not come back as pending.
            val sourceSha = JvmPackInstaller(store).sha256(source)
            val grouped = store.find(ModuleFamily.LIBRARY.id)
            val sourceMetaOk = grouped?.manifest?.rawSourceSha256 == sourceSha &&
                grouped.manifest.rawSourceName == source.name &&
                outcome.bytes > 0 && outcome.files > 0 &&
                JvmPackInstaller(store).pending(inbox.absolutePath).none { it.name == source.name }
            check("1 database and 1 media file unpacked" in outcome.message && sourceMetaOk) {
                "unexpected summary: ${outcome.message} · sha=${grouped?.manifest?.rawSourceSha256} " +
                    "bytes=${outcome.bytes} files=${outcome.files}"
            }
            // "reference.db" is classified into Library & Indexes by its name.
            val installed = store.find(ModuleFamily.LIBRARY.id) ?: error("grouped pack from zip was not installed")
            check(installed.manifest.entries.size == 2) { "unexpected manifest: ${installed.manifest.entries}" }
            val path = store.file(ModuleFamily.LIBRARY.id, "data/reference.db") ?: error("converted DB missing")
            val count = BundledSQLiteDriver().open(path).use { conn ->
                conn.prepare("SELECT count(*) FROM notes").use { st -> if (st.step()) st.getLong(0) else -1 }
            }
            check(count == 1L) { "expected 1 row in the imported pack, got $count" }
            // The sibling media lands in the same pack at its original path. Unencrypted media is
            // left in the source ZIP (lazy) and materialised on first access, so it may carry a
            // locator instead of an eagerly computed hash — the content must still be verbatim.
            val media = installed.manifest.entries.firstOrNull { it.path == "data/reference/readme.txt" }
                ?: error("sibling media missing from manifest: ${installed.manifest.entries}")
            check(media.bytes == 14L) { "unexpected media size: $media" }
            check(media.isLazy || media.sha256.isNotBlank()) { "media has neither locator nor hash: $media" }
            if (media.isLazy) check(installed.manifest.sourcePath == source.absolutePath) { "lazy media has no source ZIP path" }
            val mediaPath = store.file(ModuleFamily.LIBRARY.id, "data/reference/readme.txt") ?: error("sibling media missing")
            check(File(mediaPath).readText() == "not a database") { "sibling media was altered" }
            // A second call must return the now-materialised file without re-reading the ZIP.
            check(store.file(ModuleFamily.LIBRARY.id, "data/reference/readme.txt") == mediaPath) { "lazy media not cached on disk" }
            check(store.file(ModuleFamily.LIBRARY.id, "data/cache/junk.png") == null) { "cache file was imported" }
            check(installed.manifest.entries.none { e ->
                e.path.contains("qbank_state") || e.path.endsWith("-wal") || e.path.contains("rxnorm")
            }) { "desktop exclusion was imported: ${installed.manifest.entries.map { it.path }}" }
            check(store.find("readme-txt") == null) { "media file became its own pack" }
            check(packs.listFiles().orEmpty().none { it.name.startsWith(".convert-") }) { "temp folder left after raw zip import" }

            return "raw PC-data zip self-test OK · 1 database + sibling media at original path, desktop exclusions skipped · ${outcome.message} · ${rawArchiveChecks(scratch)}"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * Flat, path-first media (plan v4.1): sibling media is copied verbatim to its original path at
     * import time, with a SHA-256, and needs no source ZIP afterwards. Deleting the archive must
     * not make a question image disappear.
     */
    fun runLazyMedia(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-lazymedia-selftest").toFile()
        try {
            val inbox = File(scratch, "inbox").apply { mkdirs() }
            val packs = File(scratch, "packs")
            val source = File(inbox, "bank-data.zip")
            val db = File(scratch, "uworldSTEP1.db")
            BundledSQLiteDriver().open(db.absolutePath).use { conn ->
                conn.prepare("CREATE TABLE questions(id INTEGER PRIMARY KEY, stem TEXT)").use { it.step() }
                conn.prepare("INSERT INTO questions(stem) VALUES('q')").use { it.step() }
            }
            java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(source.outputStream())).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("data/qbank/step1/${db.name}"))
                db.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("data/qbank/step1/media/first.png"))
                zip.write("first-image-bytes".toByteArray()); zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("data/qbank/step1/media/second.png"))
                zip.write("second-image-bytes".toByteArray()); zip.closeEntry()
            }
            val store = JvmPackStore(packs.absolutePath)
            val outcome = DeviceConverter(store).convert(source.absolutePath, {}, { false })
            check(outcome.ok) { "lazy media import failed: ${outcome.message}" }
            // The DB sits under data/qbank/step1/, so whole-folder grouping puts it in Question
            // Banks; the vendor name is restored for display by the repository (plan B1).
            val pack = store.find(ModuleFamily.QBANK.id) ?: error("Question Banks pack missing")
            val first = "data/qbank/step1/media/first.png"
            val second = "data/qbank/step1/media/second.png"
            val firstInfo = pack.manifest.entries.firstOrNull { it.path == first } ?: error("first media not listed")
            check(!firstInfo.isLazy && firstInfo.sha256.isNotBlank()) { "media was not stored verbatim: $firstInfo" }
            check(pack.manifest.sourcePath.isBlank()) { "flat import still points at the source ZIP" }
            check(File(pack.directory, first).isFile) { "media was not copied to disk at import time" }

            val onDisk = store.file(ModuleFamily.QBANK.id, first) ?: error("first media not found on disk")
            check(File(onDisk).readText() == "first-image-bytes") { "copied bytes differ" }
            check(store.verifyAndRepair().healthy) { "verification found damaged files" }

            // With every byte on disk, removing the archive changes nothing.
            source.delete()
            store.invalidate()
            check(store.file(ModuleFamily.QBANK.id, second)?.let { File(it).readText() } == "second-image-bytes") {
                "media disappeared after the source ZIP was deleted"
            }
            return "flat media self-test OK · copied at import, hashed, source removed → still readable"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * PC-style whole-folder grouping: a bank database and a media file with no vendor word in its
     * name share a folder, so both must land in the SAME module. The old per-file classifier split
     * them because "uworld" was in the DB name but not in L39394.jpg.
     */
    fun runRawZipFolderGrouping(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-rawzip-folder-selftest").toFile()
        try {
            val inbox = File(scratch, "inbox").apply { mkdirs() }
            val packs = File(scratch, "packs")
            val source = File(inbox, "step2-data.zip")
            val db = File(scratch, "uworldSTEP2-2026-march.db")
            BundledSQLiteDriver().open(db.absolutePath).use { conn ->
                conn.prepare("CREATE TABLE questions(id INTEGER PRIMARY KEY, stem TEXT)").use { it.step() }
                conn.prepare("INSERT INTO questions(stem) VALUES('a question')").use { it.step() }
            }
            java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(source.outputStream())).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("data/qbank/step2/${db.name}"))
                db.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("data/qbank/step2/media/L39394.jpg"))
                zip.write(byteArrayOf(1, 2, 3, 4))
                zip.closeEntry()
            }
            val store = JvmPackStore(packs.absolutePath)
            val outcome = DeviceConverter(store).convert(source.absolutePath, {}, { false })
            check(outcome.ok) { "folder group import failed: ${outcome.message}" }
            check("1 database and 1 media file unpacked" in outcome.message) { "unexpected summary: ${outcome.message}" }
            val pack = store.find(ModuleFamily.QBANK.id)
                ?: error("folder group was not installed as one pack: ${store.installed().map { it.id }}")
            check(pack.manifest.entries.size == 2) {
                "expected DB + media in one pack, got ${pack.manifest.entries.map { it.path }}"
            }
            check(store.file(ModuleFamily.QBANK.id, "data/qbank/step2/${db.name}") != null) { "database missing" }
            check(store.file(ModuleFamily.QBANK.id, "data/qbank/step2/media/L39394.jpg") != null) {
                "sibling media went to a different pack"
            }
            check(store.find(ModuleFamily.UWORLD.id) == null) { "database and media split across families" }
            return "folder-grouped raw zip self-test OK · DB + vendor-less media in one pack · ${outcome.message}"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * One family = one module. Two AMBOSS databases plus one UWorld database in the same raw archive
     * must install as two packs (AMBOSS with both files in one manifest, UWorld with one), and an
     * Anki collection — which this app cannot read — must be skipped rather than installed.
     */
    fun runRawZipGrouping(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-rawzip-grouping-selftest").toFile()
        try {
            val inbox = File(scratch, "inbox").apply { mkdirs() }
            val packs = File(scratch, "packs")
            val source = File(inbox, "family-data.zip")
            val driver = BundledSQLiteDriver()

            fun makeDb(file: File, table: String) {
                driver.open(file.absolutePath).use { conn ->
                    conn.prepare("CREATE TABLE $table(id INTEGER PRIMARY KEY, body TEXT)").use { it.step() }
                    conn.prepare("INSERT INTO $table(body) VALUES('row')").use { it.step() }
                }
            }
            val ambossBank = File(scratch, "ambossqb-step1.db").also { makeDb(it, "questions") }
            val ambossBook = File(scratch, "amboss-2025.db").also { makeDb(it, "docs") }
            val uworldBank = File(scratch, "uworldSTEP1.db").also { makeDb(it, "questions") }
            val anki = File(scratch, "collection.anki2").also { it.writeBytes(byteArrayOf(1, 2, 3)) }

            java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(source.outputStream())).use { zip ->
                listOf(
                    "data/amboss/${ambossBank.name}" to ambossBank,
                    "data/amboss/${ambossBook.name}" to ambossBook,
                    "data/uworld/${uworldBank.name}" to uworldBank,
                    "data/anki/${anki.name}" to anki,
                ).forEach { (path, file) ->
                    zip.putNextEntry(java.util.zip.ZipEntry(path))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }

            val store = JvmPackStore(packs.absolutePath)
            val outcome = DeviceConverter(store).convert(source.absolutePath, {}, { false })
            check(outcome.ok) { "grouped zip import failed: ${outcome.message}" }
            val amboss = store.find(ModuleFamily.AMBOSS.id) ?: error("AMBOSS module not installed")
            check(amboss.manifest.entries.size == 2) { "AMBOSS should hold 2 databases, got ${amboss.manifest.entries.size}" }
            val uworld = store.find(ModuleFamily.UWORLD.id) ?: error("UWorld module not installed")
            check(uworld.manifest.entries.size == 1) { "UWorld should hold 1 database, got ${uworld.manifest.entries.size}" }
            check("unsupported file" in outcome.message) { "Anki skip not reported: ${outcome.message}" }
            check(store.find("collection-anki2") == null) { "Anki collection was installed as a pack" }
            return "grouped raw zip self-test OK · AMBOSS=2 databases, UWorld=1, Anki skipped · ${outcome.message}"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * The raw-archive cases CI must see (folded into [run], the only converter check in CI, and into
     * [runRawZip]): a database that declares spellfix1 imports with its index stripped, next to its
     * sibling media; a database that cannot be read commits nothing, reports where it failed without
     * a device path, and leaves the archive pending until a corrected copy arrives; and a media-only
     * module an older build left behind can no longer hide an archive whose database is missing.
     * Synthetic files only; no new CI entry and no new CLI flag.
     */
    private fun rawArchiveChecks(scratch: File): String {
        val base = File(scratch, "raw-checks").apply { mkdirs() }
        val inbox = File(base, "inbox").apply { mkdirs() }
        val packsA = File(base, "packs-a")
        val packsB = File(base, "packs-b")
        val packsC = File(base, "packs-c")
        val probeTmp = File(base, "tmpdir").apply { mkdirs() }
        val driver = BundledSQLiteDriver()

        // ── A: one spellfix1 database plus two sibling media files, one family ──
        val dbA = File(base, "spell.db")
        driver.open(dbA.absolutePath).use { conn ->
            conn.prepare("CREATE TABLE notes(id INTEGER PRIMARY KEY, body TEXT NOT NULL)").use { it.step() }
            conn.prepare("INSERT INTO notes(body) VALUES('alpha')").use { it.step() }
            conn.prepare("INSERT INTO notes(body) VALUES('beta')").use { it.step() }
            conn.prepare("CREATE TABLE spell(word TEXT)").use { it.step() }
            conn.prepare("CREATE TABLE spell_data(id INTEGER, word TEXT)").use { it.step() }
            conn.prepare("PRAGMA writable_schema=ON").use { it.step() }
            conn.prepare(
                "UPDATE sqlite_master SET sql='CREATE VIRTUAL TABLE spell USING spellfix1' WHERE type='table' AND name='spell'",
            ).use { it.step() }
            conn.prepare("PRAGMA schema_version=99").use { it.step() }
            conn.prepare("PRAGMA writable_schema=OFF").use { it.step() }
        }
        val zipA = File(inbox, "spellfix-raw.zip")
        java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(zipA.outputStream())).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("data/qbank/spell.db"))
            dbA.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("data/qbank/media/one.png"))
            zip.write("one-image-bytes".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("data/qbank/media/two.png"))
            zip.write("two-image-bytes".toByteArray())
            zip.closeEntry()
        }

        val storeA = JvmPackStore(packsA.absolutePath)
        val installerA = JvmPackInstaller(storeA)
        // A converter that still staged in the app cache would leave its scratch in this folder.
        val oldTmp = System.getProperty("java.io.tmpdir")
        System.setProperty("java.io.tmpdir", probeTmp.absolutePath)
        val outA = try {
            DeviceConverter(storeA).convert(zipA.absolutePath, {}, { false })
        } finally {
            System.setProperty("java.io.tmpdir", oldTmp ?: ".")
        }
        check(outA.ok) { "spellfix raw archive import failed: ${outA.message}" }
        check("1 database and 2 media files unpacked from spellfix-raw.zip" in outA.message) {
            "unexpected summary: ${outA.message}"
        }
        check(outA.files == 3 && outA.bytes > 0) { "counts are not truthful: ${outA.files}/${outA.bytes}" }
        val packA = storeA.find(ModuleFamily.QBANK.id) ?: error("spellfix module missing")
        check(packA.manifest.entries.size == 3) { "unexpected manifest: ${packA.manifest.entries.map { it.path }}" }
        check(packA.manifest.summary.contains("unpacked verbatim")) { "summary: ${packA.manifest.summary}" }
        check(packA.manifest.rawSourceSha256 == installerA.sha256(zipA)) { "source identity missing" }
        val dbPath = storeA.file(ModuleFamily.QBANK.id, "data/qbank/spell.db") ?: error("database missing")
        BundledSQLiteDriver().open(dbPath).use { conn ->
            val schema = ArrayList<String>()
            conn.prepare("SELECT sql FROM sqlite_master WHERE sql IS NOT NULL").use { st ->
                while (st.step()) schema += st.getText(0)
            }
            check(schema.none { it.contains("spellfix1", true) }) { "spellfix1 schema survived: $schema" }
            val rows = conn.prepare("SELECT count(*) FROM notes").use { st -> if (st.step()) st.getLong(0) else -1 }
            check(rows == 2L) { "expected 2 notes after stripping, got $rows" }
        }
        val one = storeA.file(ModuleFamily.QBANK.id, "data/qbank/media/one.png") ?: error("media missing")
        val two = storeA.file(ModuleFamily.QBANK.id, "data/qbank/media/two.png") ?: error("media missing")
        check(File(one).readText() == "one-image-bytes" && File(two).readText() == "two-image-bytes") { "media altered" }
        check(packA.manifest.entries.none { it.isLazy }) { "raw import wrote a lazy entry" }
        // The strip is recorded where a user can see it, not only in the manifest.
        val logA = File(base, "import.log")
        check(logA.isFile && logA.readText().contains("spell.db: spellfix1 index removed")) {
            "import.log does not record the strip: ${if (logA.isFile) logA.readText() else "missing"}"
        }
        check(packsA.listFiles().orEmpty().none { it.name.startsWith(".convert-") }) { "staging/temp dir left behind" }
        check(probeTmp.listFiles().orEmpty().none { it.name.startsWith("medos-") }) { "staging still written to java.io.tmpdir" }
        check(installerA.pending(inbox.absolutePath).none { it.name == zipA.name }) {
            "archive still pending after a full import"
        }

        // ── B: same shape, but the database is not a SQLite file ──
        val zipB = File(inbox, "broken-data.zip")
        fun writeDrugArchive(dbBytes: ByteArray) {
            java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(zipB.outputStream())).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("data/drugs/broken.db"))
                zip.write(dbBytes)
                zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("data/drugs/media/x.png"))
                zip.write("x-image-bytes".toByteArray())
                zip.closeEntry()
            }
        }
        writeDrugArchive("this is not a sqlite database".toByteArray())
        val storeB = JvmPackStore(packsB.absolutePath)
        val installerB = JvmPackInstaller(storeB)
        val outB = DeviceConverter(storeB).convert(zipB.absolutePath, {}, { false })
        check(!outB.ok) { "unreadable database was reported as OK: ${outB.message}" }
        check("0 databases unpacked from broken-data.zip" in outB.message) { "unexpected summary: ${outB.message}" }
        check("1 unreadable (broken.db: is not a readable SQLite database)" in outB.message) {
            "no honest cause: ${outB.message}"
        }
        check(outB.message.split(Regex("\\s+")).none { it.startsWith("/") }) { "absolute path in the message: ${outB.message}" }
        check(listOf("medos-raw-", "medos-staging-", ".convert-").none { it in outB.message }) {
            "staging name in the message: ${outB.message}"
        }
        check("The archive was not fully imported" in outB.message) { "no retry hint: ${outB.message}" }
        check(outB.files == 0 && outB.bytes == 0L) { "partial bytes were counted: ${outB.files}/${outB.bytes}" }
        check(storeB.installed().isEmpty()) { "an incomplete module was committed: ${storeB.installed().map { it.id }}" }
        val shaB = installerB.sha256(zipB)
        check(
            installerB.pendingDetailed(inbox.absolutePath)
                .firstOrNull { it.file.name == zipB.name }?.reason == PackPendingReason.UNKNOWN_ZIP,
        ) { "archive is not offered again: ${installerB.pendingDetailed(inbox.absolutePath).map { it.file.name }}" }
        check(storeB.installed().none { it.manifest.rawSourceSha256.equals(shaB, true) }) {
            "partial archive was stamped as consumed"
        }

        // A corrected archive of the same name installs on the next attempt, and then leaves pending.
        val fixedDb = File(base, "fixed.db")
        driver.open(fixedDb.absolutePath).use { conn ->
            conn.prepare("CREATE TABLE notes(id INTEGER PRIMARY KEY, body TEXT NOT NULL)").use { it.step() }
            conn.prepare("INSERT INTO notes(body) VALUES('fixed')").use { it.step() }
        }
        writeDrugArchive(fixedDb.readBytes())
        val outFixed = DeviceConverter(storeB).convert(zipB.absolutePath, {}, { false })
        check(outFixed.ok) { "corrected archive did not import: ${outFixed.message}" }
        val fixedPack = storeB.find(ModuleFamily.DRUGS.id) ?: error("corrected module missing")
        check(fixedPack.manifest.entries.size == 2) { "corrected manifest: ${fixedPack.manifest.entries.map { it.path }}" }
        check(storeB.file(ModuleFamily.DRUGS.id, "data/drugs/broken.db") != null) { "corrected database missing" }
        check(installerB.pending(inbox.absolutePath).none { it.name == zipB.name }) { "corrected archive still pending" }

        // ── C: the state an older build left on the device — a media-only module carrying the SHA ──
        val zipC = File(inbox, "device-state.zip")
        java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(zipC.outputStream())).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("data/drugs/lost.db"))
            zip.write("this is not a sqlite database".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("data/drugs/media/x.png"))
            zip.write("x-image-bytes".toByteArray())
            zip.closeEntry()
        }
        val storeC = JvmPackStore(packsC.absolutePath)
        val shaC = JvmPackInstaller(storeC).sha256(zipC)
        val stale = File(packsC, ModuleFamily.DRUGS.id).apply { mkdirs() }
        File(stale, PackJson.MANIFEST).writeText(
            PackJson.format.encodeToString(
                PackManifest.serializer(),
                PackManifest(
                    schemaVersion = PackJson.SCHEMA_VERSION,
                    id = ModuleFamily.DRUGS.id,
                    title = ModuleFamily.DRUGS.title,
                    summary = "Installed from ${zipC.name} · 1 media file · unpacked verbatim",
                    source = zipC.name,
                    rawSourceSha256 = shaC,
                    rawSourceName = zipC.name,
                    entries = listOf(PackEntryInfo("data/drugs/media/x.png", 13, "", "stored")),
                ),
            ),
        )
        val storeCAgain = JvmPackStore(packsC.absolutePath)
        check(JvmPackInstaller(storeCAgain).pending(inbox.absolutePath).any { it.name == zipC.name }) {
            "a media-only module hid an archive whose database is still missing"
        }

        val collisionDetail = rawFamilyCollisionChecks(base)
        return "raw spellfix archive installed with its index stripped; unreadable database stays pending; $collisionDetail"
    }

    /**
     * Two different archives in the same family (Medical Databases) must coexist instead of the
     * second replacing the first, in both the pack store and Q-Bank. Reimporting either archive must
     * stay a no-op with stable ids. Folded into [rawArchiveChecks] so CI sees it without a new flag.
     */
    private fun rawFamilyCollisionChecks(scratch: File): String {
        val work = File(scratch, "family-collision").apply { mkdirs() }
        val inbox = File(work, "inbox").apply { mkdirs() }
        val packs = File(work, "packs")
        val installer = JvmPackInstaller(JvmPackStore(packs.absolutePath))
        val driver = BundledSQLiteDriver()

        fun makeDb(file: String, subject: String): File {
            val db = File(work, file)
            driver.open(db.absolutePath).use { conn ->
                conn.prepare("CREATE TABLE Questions(id INTEGER PRIMARY KEY, subId INTEGER, sysId INTEGER)").use { it.step() }
                conn.prepare("CREATE TABLE Answers(id INTEGER, qid INTEGER)").use { it.step() }
                conn.prepare("CREATE TABLE Subjects(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                conn.prepare("CREATE TABLE Systems(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                conn.prepare("INSERT INTO Questions VALUES(1, 1, 1)").use { it.step() }
                conn.prepare("INSERT INTO Answers VALUES(1, 1)").use { it.step() }
                conn.prepare("INSERT INTO Subjects VALUES(1, '$subject', 1)").use { it.step() }
                conn.prepare("INSERT INTO Systems VALUES(1, 'System', 1)").use { it.step() }
            }
            return db
        }

        fun writeArchive(zip: File, db: File, rel: String) {
            java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(zip.outputStream())).use { out ->
                out.putNextEntry(java.util.zip.ZipEntry(rel))
                db.inputStream().use { it.copyTo(out) }
                out.closeEntry()
            }
        }

        val firstZip = File(inbox, "bank-one.zip")
        val secondZip = File(inbox, "bank-two.zip")
        writeArchive(firstZip, makeDb("ethics.db", "Ethics"), "data/BankOne_Ethics/Ethics.db")
        writeArchive(secondZip, makeDb("physiology.db", "Physiology"), "data/BankTwo_Physiology/Physiology.db")

        val store = JvmPackStore(packs.absolutePath)
        val one = DeviceConverter(store).convert(firstZip.absolutePath, {}, { false })
        check(one.ok) { "first medical archive failed: ${one.message}" }
        val two = DeviceConverter(store).convert(secondZip.absolutePath, {}, { false })
        check(two.ok) { "second medical archive failed: ${two.message}" }

        val installed = store.installed()
        check(installed.size == 2) { "two distinct archives should coexist, got ${installed.map { it.id }}" }
        val firstId = installed.firstOrNull {
            it.manifest.rawSourceSha256.equals(installer.sha256(firstZip), true)
        }?.id ?: error("first archive is not installed")
        val secondId = installed.firstOrNull {
            it.manifest.rawSourceSha256.equals(installer.sha256(secondZip), true)
        }?.id ?: error("second archive is not installed")
        check(firstId == ModuleFamily.OTHER.id) { "first archive lost its family id: $firstId" }
        check(secondId != firstId && secondId.startsWith("${ModuleFamily.OTHER.id}-")) {
            "second archive did not get a per-archive id: $secondId"
        }
        val folders = installed.map { File(it.directory).name }
        check(folders.toSet().size == 2) { "archives share an install folder: $folders" }
        check(installed.all { it.manifest.folderName == File(it.directory).name }) {
            "manifest folder name disagrees with install folder: ${installed.map { it.manifest.folderName to File(it.directory).name }}"
        }
        val banks = SqliteMedRepository(store).quizBanks()
        check(banks.size == 2) { "Q-Bank lost a distinct archive: ${banks.map { it.name }}" }
        val subjects = banks.flatMap { it.subjects.map { s -> s.name } }.toSet()
        check(subjects == setOf("Ethics", "Physiology")) { "Q-Bank subjects are incomplete: $subjects" }

        val againOne = DeviceConverter(store).convert(firstZip.absolutePath, {}, { false })
        check(againOne.ok) { "first archive reimport failed: ${againOne.message}" }
        val againTwo = DeviceConverter(store).convert(secondZip.absolutePath, {}, { false })
        check(againTwo.ok) { "second archive reimport failed: ${againTwo.message}" }
        check(store.installed().size == 2) { "reimport created a third pack: ${store.installed().map { it.id }}" }
        check(store.find(firstId) != null && store.find(secondId) != null) {
            "reimport changed a stable id: ${store.installed().map { it.id }}"
        }
        check(SqliteMedRepository(store).quizBanks().size == 2) { "reimport changed the Q-Bank banks" }
        return "two medical archives coexist in storage/Q-Bank, reimports stay stable"
    }
}
