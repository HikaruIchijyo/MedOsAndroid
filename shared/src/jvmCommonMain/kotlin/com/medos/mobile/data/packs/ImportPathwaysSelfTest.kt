package com.medos.mobile.data.packs

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

/**
 * Covers the three ways a module can arrive on the device:
 *  1. a `.zip` found by scanning the MedOs folder → appears as "waiting" → import-all,
 *  2. a folder the user already unzipped → adopted automatically with no import step,
 *  3. an external/subject zip ("amboss step 1 physiology") → normalized, with a distinct id and
 *     every database capability detected, even when the manifest declares a generic id.
 *
 * Only scratch directories and hand-built data are used. Run with `--import-pathways-selftest`.
 */
object ImportPathwaysSelfTest {

    fun run(): String {
        val report = StringBuilder()
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            report.appendLine("${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}")
            if (!ok) failures++
        }

        val work = createTempDirectory("medos-pathways-selftest").toFile()
        val store = JvmPackStore(File(work, "packs").absolutePath)
        val installer = JvmPackInstaller(store)
        val scanRoot = File(work, "MedOs").apply { mkdirs() }
        val zipDir = File(scanRoot, "modules/qbanks").apply { mkdirs() }

        fun writeZip(name: String, manifest: String, vararg files: Pair<String, ByteArray>): File {
            val out = File(zipDir, name)
            ZipOutputStream(out.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(PackJson.MANIFEST))
                zip.write(manifest.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                files.forEach { (path, bytes) ->
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            return out
        }

        fun writeDb(file: File, vararg ddl: String) {
            file.parentFile?.mkdirs()
            BundledSQLiteDriver().open(file.absolutePath).use { conn ->
                ddl.forEach { conn.prepare(it).use { st -> st.step() } }
            }
        }

        try {
            // ── Pathway 1: scan folder → waiting list → import-all ──
            val content = "pathway one payload".toByteArray(Charsets.UTF_8)
            // A v3 manifest built by hand through the shared serializer keeps this test honest about
            // the real file layout (files/ prefix stripped to data/... in the installed store).
            val v3Manifest = ResourceV3Json.format.encodeToString(
                ResourceManifestV3.serializer(),
                ResourceManifestV3(
                    schema = ResourceV3Json.SCHEMA, schemaVersion = ResourceV3Json.SCHEMA_VERSION,
                    id = "pathway-one", type = "qbank", title = "Pathway One", version = "1",
                    capabilities = listOf("qbank"),
                    files = listOf(ResourceFileV3(path = "files/data/one.txt", bytes = content.size.toLong(), sha256 = sha(content))),
                    installBytes = content.size.toLong(),
                ),
            )
            val scanZip = writeZip("pathway-one.zip", v3Manifest, "files/data/one.txt" to content)
            val waiting = installer.pending(scanRoot.absolutePath)
            check("pathway 1 · scan finds zip in group folder", waiting.any { it.path.endsWith(scanZip.name) })
            val importAll = installer.pending(scanRoot.absolutePath).map { installer.importFile(it.path) }
            check("pathway 1 · import-all installs it", importAll.any { it.ok && it.packId == "pathway-one" })
            check("pathway 1 · installed zip no longer waiting",
                installer.pending(scanRoot.absolutePath).none { it.name == scanZip.name })

            // ── Pathway 2: already-extracted folder adopted automatically ──
            val extracted = File(scanRoot, "unzipped/pathway-two").apply { mkdirs() }
            val twoBytes = "pathway two payload".toByteArray(Charsets.UTF_8)
            val twoManifest = ResourceV3Json.format.encodeToString(
                ResourceManifestV3.serializer(),
                ResourceManifestV3(
                    schema = ResourceV3Json.SCHEMA, schemaVersion = ResourceV3Json.SCHEMA_VERSION,
                    id = "pathway-two", type = "qbank", title = "Pathway Two", version = "1",
                    capabilities = listOf("qbank"),
                    files = listOf(ResourceFileV3(path = "files/data/two.txt", bytes = twoBytes.size.toLong(),
                        sha256 = sha(twoBytes))),
                    installBytes = twoBytes.size.toLong(),
                ),
            )
            File(extracted, PackJson.MANIFEST).writeText(twoManifest)
            File(extracted, "files/data/two.txt").apply { parentFile?.mkdirs(); writeBytes(twoBytes) }

            val adopted = installer.importUncompressedFolders(scanRoot.absolutePath)
            val adoptedTwo = adopted.firstOrNull { it.packId == "pathway-two" }
            check("pathway 2 · extracted folder adopted", adoptedTwo?.ok == true &&
                adoptedTwo.message.contains("uncompressed folder", true), adoptedTwo?.message ?: "no result")
            check("pathway 2 · files installed at original relative path",
                store.file("pathway-two", "data/two.txt")?.let { File(it).readText() == "pathway two payload" } == true)
            val adoptedAgain = installer.importUncompressedFolders(scanRoot.absolutePath)
            val skipTwo = adoptedAgain.firstOrNull { it.packId == "pathway-two" }
            check("pathway 2 · second scan skips it", skipTwo?.ok == true &&
                skipTwo.message.contains("skipped", true), skipTwo?.message ?: "no result")

            // ── Pathway 3: subject-named external zip ──
            // The manifest declares the generic id "qbank"; the filename must supply the identity
            // and metadata so subject packs do not overwrite one another.
            val qbankDb = File(work, "scratch/questions.db")
            writeDb(qbankDb,
                "CREATE TABLE Questions(id INTEGER PRIMARY KEY, q TEXT)",
                "CREATE TABLE Answers(id INTEGER PRIMARY KEY, a TEXT)",
            )
            val cardsDb = File(work, "scratch/cards.db")
            writeDb(cardsDb, "CREATE TABLE Cards(id INTEGER PRIMARY KEY, front TEXT, back TEXT)")
            val subjectZip = writeZip(
                "amboss step 1 physiology.zip",
                """{"type":"qbank","id":"qbank","name":"Generic Bank"}""",
                "data/questions.sqlite" to qbankDb.readBytes(),
                "data/cards.sqlite" to cardsDb.readBytes(),
            )
            val compat = installer.importFile(subjectZip.absolutePath)
            check("pathway 3 · subject zip normalized", compat.ok && compat.message.contains("normalized", true), compat.message)
            check("pathway 3 · filename gives a distinct id", compat.packId == "amboss-step1-physiology", compat.packId)
            val subjectPack = store.find("amboss-step1-physiology")
            check("pathway 3 · vendor/title inferred from filename",
                subjectPack?.manifest?.vendor == "AMBOSS" &&
                    subjectPack.manifest.title.contains("AMBOSS", true) &&
                    subjectPack.manifest.title.contains("Physiology", true),
                "${subjectPack?.manifest?.vendor} / ${subjectPack?.manifest?.title}")
            check("pathway 3 · all database types detected",
                subjectPack?.manifest?.capabilities?.contains("qbank") == true &&
                    subjectPack.manifest.capabilities.contains("flashcard"),
                subjectPack?.manifest?.capabilities.toString())

            // A second subject with the same generic manifest id must install separately.
            val otherZip = writeZip(
                "amboss step 2 ck pharmacology.zip",
                """{"type":"qbank","id":"qbank"}""",
                "data/questions.sqlite" to qbankDb.readBytes(),
            )
            val other = installer.importFile(otherZip.absolutePath)
            check("pathway 3 · different subject does not collide",
                other.ok && other.packId == "amboss-step2ck-pharmacology" &&
                    store.find(other.packId) != null && store.find("amboss-step1-physiology") != null,
                "${other.packId} · ${other.message}")

            // ── Persistence: two sequential imports coexist, and both survive a store restart ──
            // The store is a filesystem view; a fresh instance models reopening the app after boot.
            // Both packs must still be listed, with their own files intact — a later subject import
            // must never delete or overwrite an earlier, unrelated one.
            val firstId = "amboss-step1-physiology"
            val secondId = "amboss-step2ck-pharmacology"
            check("persistence · both imports present before restart",
                store.find(firstId) != null && store.find(secondId) != null)
            val restarted = JvmPackStore(store.root)
            val firstAfter = restarted.find(firstId)
            val secondAfter = restarted.find(secondId)
            check("persistence · both imports survive restart",
                firstAfter != null && secondAfter != null,
                "first=${firstAfter != null} second=${secondAfter != null}")
            check("persistence · files still readable after restart",
                restarted.file(firstId, "data/questions.sqlite")?.let { File(it).isFile } == true &&
                    restarted.file(secondId, "data/questions.sqlite")?.let { File(it).isFile } == true)
            check("persistence · distinct titles after restart",
                firstAfter?.manifest?.title != secondAfter?.manifest?.title,
                "${firstAfter?.manifest?.title} / ${secondAfter?.manifest?.title}")

            // ── Regression: a Telegram staging manifest is not a pack ──
            // A scratch folder with schema medos.telegram-staging.v3, a top-level `qbanks` array and
            // no id used to decode leniently into a blank-id manifest, so every 45s rescan logged
            // "Invalid pack id in modules:". It must be rejected before that error path: no result,
            // no install, no log line. Real v3/v2 packs above remain untouched.
            val staging = File(scanRoot, "unzipped/telegram-staging").apply { mkdirs() }
            File(staging, PackJson.MANIFEST).writeText(
                """{"schema":"medos.telegram-staging.v3","type":"staging","qbanks":[]}""",
            )
            check("staging manifest · parsePackManifest rejects it",
                parsePackManifest(File(staging, PackJson.MANIFEST).readText()) == null)
            val stagingResults = installer.importUncompressedFolders(scanRoot.absolutePath)
            check("staging manifest · adoption emits no Invalid pack id",
                stagingResults.none { it.message.contains("Invalid pack id", true) },
                stagingResults.toString())
            check("staging manifest · not installed", store.find("telegram-staging") == null)
        } finally {
            work.deleteRecursively()
        }

        report.appendLine(if (failures == 0) "IMPORT PATHWAYS SELFTEST OK" else "IMPORT PATHWAYS SELFTEST FAILED: $failures")
        return report.toString()
    }

    private fun sha(bytes: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
}
