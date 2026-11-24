package com.medos.mobile.data.packs

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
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

            return "converter self-test OK · discovered ${found[0].name} → ${installed.title} · $count rows · stages=${stages.joinToString("/")}"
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

            return "raw PC-data zip self-test OK · 1 database + sibling media at original path, desktop exclusions skipped · ${outcome.message}"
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
}
