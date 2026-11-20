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
            val path = store.file("old-fts4-db", "data/old-fts4.db") ?: error("FTS4 DB pack missing")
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
     * contains as a verified pack, ignore non-database files and leave no temp tree behind.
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
                zip.putNextEntry(java.util.zip.ZipEntry("data/readme.txt"))
                zip.write("not a database".toByteArray())
                zip.closeEntry()
            }

            val store = JvmPackStore(packs.absolutePath)
            val converter = DeviceConverter(store)
            val found = converter.discover(inbox.absolutePath)
            check(found.size == 1) { "expected one candidate, got ${found.size}" }
            check(found[0].isRawData) { "raw data zip was not recognised" }

            val outcome = converter.convert(source.absolutePath, {}, { false })
            check(outcome.ok) { "raw zip import failed: ${outcome.message}" }
            check("1 pack installed" in outcome.message) { "unexpected summary: ${outcome.message}" }
            check(store.find("reference-db") != null) { "pack from zip was not installed" }
            val path = store.file("reference-db", "data/reference.db") ?: error("converted DB missing")
            val count = BundledSQLiteDriver().open(path).use { conn ->
                conn.prepare("SELECT count(*) FROM notes").use { st -> if (st.step()) st.getLong(0) else -1 }
            }
            check(count == 1L) { "expected 1 row in the imported pack, got $count" }
            check(store.find("readme-txt") == null) { "non-database entry became a pack" }
            check(packs.listFiles().orEmpty().none { it.name.startsWith(".convert-") }) { "temp folder left after raw zip import" }

            return "raw PC-data zip self-test OK · 1 database installed, non-database file ignored · ${outcome.message}"
        } finally {
            scratch.deleteRecursively()
        }
    }
}
