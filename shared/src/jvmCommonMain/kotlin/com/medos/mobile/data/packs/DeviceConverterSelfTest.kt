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

            check(converter.needsDesktopConversion("CREATE VIRTUAL TABLE x USING fts4(body)")) { "FTS4 not detected" }
            check(converter.needsDesktopConversion("CREATE VIRTUAL TABLE x USING FTS3(a,b)")) { "FTS3 not detected" }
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
}
