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

        /** A zip written into an arbitrary directory, with an optional raw manifest entry. */
        fun writeZipIn(dir: File, name: String, manifest: String?, vararg files: Pair<String, ByteArray>): File {
            val out = File(dir, name)
            ZipOutputStream(out.outputStream()).use { zip ->
                if (manifest != null) {
                    zip.putNextEntry(ZipEntry(PackJson.MANIFEST))
                    zip.write(manifest.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                files.forEach { (path, bytes) ->
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            return out
        }

        /** The same zip as in-memory bytes, used as a flat member of a category container. */
        fun zipBytes(manifest: String?, vararg files: Pair<String, ByteArray>): ByteArray {
            val bos = java.io.ByteArrayOutputStream()
            ZipOutputStream(bos).use { zip ->
                if (manifest != null) {
                    zip.putNextEntry(ZipEntry(PackJson.MANIFEST))
                    zip.write(manifest.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                files.forEach { (path, bytes) ->
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            return bos.toByteArray()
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
            // Source identity is folded into the waiting check; the installed zip must carry the
            // exact source SHA, so a rescan cannot mistake it for a changed pack.
            check("pathway 1 · installed zip no longer waiting",
                installer.pending(scanRoot.absolutePath).none { it.name == scanZip.name } &&
                    store.find("pathway-one")?.manifest?.zipSha256 == installer.sha256(scanZip))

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
            // Truthful file/byte counts are folded into the existing normalization check.
            check("pathway 3 · subject zip normalized", compat.ok && compat.message.contains("normalized", true) &&
                compat.bytes > 0 && compat.files > 0,
                "${compat.message} · bytes=${compat.bytes} files=${compat.files}")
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

            // ── Issue 10: tri-state manifest rejection + real source SHA threading ──
            // A dedicated scan root keeps these cases independent of the flows above. The store is
            // shared, but every id here is unique, so no earlier pack is touched.
            val i10Root = File(work, "MedOs-issue10").apply { mkdirs() }

            fun v3(id: String, title: String, rel: String, bytes: ByteArray): String =
                ResourceV3Json.format.encodeToString(
                    ResourceManifestV3.serializer(),
                    ResourceManifestV3(
                        schema = ResourceV3Json.SCHEMA, schemaVersion = ResourceV3Json.SCHEMA_VERSION,
                        id = id, type = "qbank", title = title, version = "1",
                        capabilities = listOf("qbank"),
                        files = listOf(ResourceFileV3(path = "files/$rel", bytes = bytes.size.toLong(), sha256 = sha(bytes))),
                        installBytes = bytes.size.toLong(),
                    ),
                )

            // (a) A staging manifest inside a zip is a rejected scratch document, not a pack and not
            //     a container: it must be absent from pending() and never hit "Invalid pack id".
            val i10Staging = writeZipIn(
                i10Root, "staging.zip",
                """{"schema":"medos.telegram-staging.v3","type":"staging","qbanks":[]}""",
                "junk.txt" to "scratch".toByteArray(),
            )
            // (b) A genuinely manifest-less zip with no pack members is still offered as pending.
            val i10Unknown = writeZipIn(i10Root, "unknown.zip", null, "notes.txt" to "hello".toByteArray())

            // (c) A standalone "category part" zip whose payload is ALSO present as an extracted
            //     folder. Adoption must match the folder to the real zip (manifest + payload signature)
            //     and record that zip's SHA, so the part leaves "waiting" after adoption.
            val partBytes = "i10 part payload".toByteArray(Charsets.UTF_8)
            val partManifest = v3("i10-part", "I10 Part", "data/part.txt", partBytes)
            val i10PartZip = writeZipIn(i10Root, "i10-part.zip", partManifest, "files/data/part.txt" to partBytes)
            val partFolder = File(i10Root, "unzipped/i10-part").apply { mkdirs() }
            File(partFolder, PackJson.MANIFEST).writeText(partManifest)
            File(partFolder, "files/data/part.txt").apply { parentFile?.mkdirs(); writeBytes(partBytes) }

            // (d) A category container holding one flat pack member, whose payload is also present
            //     as an extracted folder. Adoption must record the OUTER container SHA, so the whole
            //     container leaves "waiting" once its member is installed.
            val memberBytes = "i10 member payload".toByteArray(Charsets.UTF_8)
            val memberManifest = v3("i10-member", "I10 Member", "data/member.txt", memberBytes)
            val memberZipBytes = zipBytes(memberManifest, "files/data/member.txt" to memberBytes)
            val i10Container = File(i10Root, "i10-container.zip")
            ZipOutputStream(i10Container.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("i10-member.zip"))
                zip.write(memberZipBytes)
                zip.closeEntry()
            }
            val memberFolder = File(i10Root, "unzipped/i10-member").apply { mkdirs() }
            File(memberFolder, PackJson.MANIFEST).writeText(memberManifest)
            File(memberFolder, "files/data/member.txt").apply { parentFile?.mkdirs(); writeBytes(memberBytes) }

            val before = installer.pending(i10Root.absolutePath)
            // pendingDetailed() carries the same file list plus a real PENDING_* reason per file.
            // Folded in here so the check count is unchanged.
            val beforeDetailed = installer.pendingDetailed(i10Root.absolutePath)
            val beforeReasons = beforeDetailed.associate { it.file.name to it.reason }
            val pendingParityOk = beforeDetailed.map { it.file } == before &&
                beforeDetailed.all { it.reason.code.startsWith("PENDING_") } &&
                beforeReasons[i10Unknown.name] == PackPendingReason.UNKNOWN_ZIP &&
                beforeReasons[i10Container.name] == PackPendingReason.CONTAINER_NEW
            check("issue 10 · rejected staging zip absent from pending", before.none { it.name == i10Staging.name },
                before.map { it.name }.toString())
            check("issue 10 · manifest-less unknown zip still pending",
                before.any { it.name == i10Unknown.name } && pendingParityOk,
                beforeReasons.toString())
            check("issue 10 · category part waiting before adoption", before.any { it.name == i10PartZip.name })
            check("issue 10 · container waiting before adoption", before.any { it.name == i10Container.name })

            val i10Adopted = installer.importUncompressedFolders(i10Root.absolutePath)
            check("issue 10 · both folders adopted",
                i10Adopted.any { it.packId == "i10-part" && it.ok } &&
                    i10Adopted.any { it.packId == "i10-member" && it.ok }, i10Adopted.toString())

            val after = installer.pending(i10Root.absolutePath)
            check("issue 10 · category part no longer pending after adoption", after.none { it.name == i10PartZip.name },
                after.map { it.name }.toString())
            check("issue 10 · container SHA recognized after folder adoption", after.none { it.name == i10Container.name },
                after.map { it.name }.toString())

            // (e) B2: a same-id/same-version zip with DIFFERENT bytes must stay "waiting". The payload
            //     signature check must not mistake it for the adopted copy just because id+version match.
            val otherBytes = "DIFFERENT i10 part payload".toByteArray(Charsets.UTF_8)
            val otherManifest = v3("i10-part", "I10 Part", "data/part.txt", otherBytes)
            val i10Different = writeZipIn(i10Root, "i10-part-different.zip", otherManifest, "files/data/part.txt" to otherBytes)
            val afterDifferent = installer.pending(i10Root.absolutePath)
            val afterDifferentReason = installer.pendingDetailed(i10Root.absolutePath)
                .firstOrNull { it.file.name == i10Different.name }?.reason
            check("issue 10 · same-id/version different-bytes zip still pending (B2)",
                afterDifferent.any { it.name == i10Different.name } &&
                    afterDifferentReason == PackPendingReason.BYTES_CHANGED,
                "${afterDifferent.map { it.name }} · $afterDifferentReason")

            // (f) Legacy v0.1.x packs carry no source metadata: sourcePath is empty and
            //     installBytes are unpacked sizes, so name+size can never equal the source ZIP.
            //     The migration must identify it from the ZIP central directory alone (no
            //     decompression), record the real ZIP SHA, and still leave a changed struct
            //     pending. Synthetic files only — no real medical data.
            val legacyBytes = "legacy database placeholder".toByteArray(Charsets.UTF_8)
            val legacySourceDir = File(work, "MedOs-legacy").apply { mkdirs() }
            val legacyChangedDir = File(work, "MedOs-legacy-changed").apply { mkdirs() }
            val legacyZip = writeZipIn(
                legacySourceDir, "legacy-archive.zip", null,
                "qbanks/legacy-one.sqlite" to legacyBytes,
            )
            val legacyChangedZip = writeZipIn(
                legacyChangedDir, "legacy-archive.zip", null,
                "qbanks/legacy-renamed.sqlite" to legacyBytes,
            )
            val legacyDir = File(store.root, "legacy-module").apply { mkdirs() }
            File(legacyDir, PackJson.MANIFEST).writeText(
                PackJson.format.encodeToString(
                    PackManifest.serializer(),
                    PackManifest(
                        schemaVersion = PackJson.SCHEMA_VERSION, id = "legacy-module",
                        title = "Legacy Module", summary = "installed from legacy-archive.zip",
                        source = legacyZip.name, sourcePath = "",
                        installBytes = legacyBytes.size.toLong(),
                        entries = listOf(
                            PackEntryInfo(
                                "data/qbanks/legacy-one.sqlite", legacyBytes.size.toLong(), "legacy", "stored",
                            ),
                        ),
                        tables = mapOf(
                            "data/qbanks/legacy-one.sqlite" to listOf(PackTableInfo("legacy-one", 1)),
                        ),
                    ),
                ),
            )
            store.invalidate()
            // The changed structure is scanned FIRST, while the legacy pack still has no source
            // metadata, so it proves the structural match is not a name-only suppression.
            val changedLegacyReason = installer.pendingDetailed(legacyChangedDir.absolutePath)
                .firstOrNull { it.file.name == legacyChangedZip.name }?.reason
            val legacyStillPending = installer.pending(legacySourceDir.absolutePath)
            store.invalidate()
            val legacyAfter = store.find("legacy-module")
            val legacyMigrationOk =
                changedLegacyReason == PackPendingReason.UNKNOWN_ZIP &&
                    legacyStillPending.none { it.name == legacyZip.name } &&
                    legacyAfter?.manifest?.rawSourceSha256 == installer.sha256(legacyZip) &&
                    legacyAfter.manifest.rawSourceName == legacyZip.name

            // (g) C4 ghost source-string mismatch: a historic install records a stale source name and
            //     SHA (repack/rename/legacy metadata), while every database the archive ships is
            //     already installed. Structural reconciliation must retire the ghost pending row
            //     WITHOUT rewriting the stored name/SHA, and the decision survives rescans and a
            //     fresh installer (persisted ledger) — an idempotent, one-time reconciliation.
            val ghostDir = File(work, "MedOs-ghost").apply { mkdirs() }
            val ghostZip = writeZipIn(ghostDir, "ghost-archive.zip", null,
                "qbanks/ghost.sqlite" to legacyBytes)
            val ghostPackDir = File(store.root, "ghost-module").apply { mkdirs() }
            File(ghostPackDir, PackJson.MANIFEST).writeText(
                PackJson.format.encodeToString(
                    PackManifest.serializer(),
                    PackManifest(
                        schemaVersion = PackJson.SCHEMA_VERSION, id = "ghost-module",
                        title = "Ghost Module", summary = "installed from an older name",
                        source = "older-name.zip", sourcePath = "",
                        rawSourceSha256 = "stale-source-sha", rawSourceName = "older-name.zip",
                        installBytes = legacyBytes.size.toLong(),
                        entries = listOf(
                            PackEntryInfo("data/qbanks/ghost.sqlite", legacyBytes.size.toLong(), "ghost", "stored"),
                        ),
                        tables = mapOf("data/qbanks/ghost.sqlite" to listOf(PackTableInfo("ghost", 1))),
                    ),
                ),
            )
            store.invalidate()
            val ghostFirst = installer.pending(ghostDir.absolutePath)
            val ghostSecond = installer.pending(ghostDir.absolutePath)
            val ghostFresh = JvmPackInstaller(store).pending(ghostDir.absolutePath)
            val ghostAfter = store.find("ghost-module")
            // A changed archive (different mtime/size key) forces a fresh decision: its database is
            // no longer installed, so it must stay pending instead of inheriting the ledger entry.
            val changedGhostDir = File(work, "MedOs-ghost-changed").apply { mkdirs() }
            val changedGhostZip = writeZipIn(changedGhostDir, "ghost-archive.zip", null,
                "qbanks/ghost-renamed.sqlite" to legacyBytes)
            changedGhostZip.setLastModified(ghostZip.lastModified() + 60_000L)
            val changedGhostReason = installer.pendingDetailed(changedGhostDir.absolutePath)
                .firstOrNull { it.file.name == changedGhostZip.name }?.reason
            val ghostOk = ghostFirst.none { it.name == ghostZip.name } &&
                ghostSecond == ghostFirst && ghostFresh == ghostFirst &&
                ghostAfter?.manifest?.rawSourceName == "older-name.zip" &&
                ghostAfter.manifest.rawSourceSha256 == "stale-source-sha" &&
                changedGhostReason == PackPendingReason.UNKNOWN_ZIP

            check("issue 10 · manifest-less unknown still pending throughout",
                afterDifferent.any { it.name == i10Unknown.name } && legacyMigrationOk && ghostOk,
                "unknown=${afterDifferent.map { it.name }} · changed=$changedLegacyReason · " +
                    "legacyPending=${legacyStillPending.map { it.name }} · " +
                    "sha=${legacyAfter?.manifest?.rawSourceSha256} · ghostOk=$ghostOk")
        } finally {
            work.deleteRecursively()
        }

        report.appendLine(if (failures == 0) "IMPORT PATHWAYS SELFTEST OK" else "IMPORT PATHWAYS SELFTEST FAILED: $failures")
        return report.toString()
    }

    private fun sha(bytes: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
}
