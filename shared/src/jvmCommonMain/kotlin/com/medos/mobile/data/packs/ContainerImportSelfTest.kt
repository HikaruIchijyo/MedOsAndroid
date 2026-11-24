package com.medos.mobile.data.packs

import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

/**
 * Covers category-container imports: one manifest-less zip holding flat, whole member `.zip` packs.
 * Structural detection (no root manifest), per-member isolation, `skipIfSame` idempotence, unsafe
 * entry rejection, waiting-list hygiene and no-restart classification are all exercised here with
 * scratch directories and hand-built zips only. Run with `--container-import-selftest`; it is also
 * part of `--ci-selftests`.
 */
object ContainerImportSelfTest {

    fun run(): String {
        val report = StringBuilder()
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            report.appendLine("${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}")
            if (!ok) failures++
        }

        val work = createTempDirectory("medos-container-selftest").toFile()
        val store = JvmPackStore(File(work, "packs").absolutePath)
        val installer = JvmPackInstaller(store)
        val scanRoot = File(work, "MedOs/modules").apply { mkdirs() }

        fun sha(bytes: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }

        /** A real v3 member pack: root manifest plus one payload under files/. */
        fun memberZip(id: String, type: String, fileName: String, text: String): ByteArray {
            val payload = text.toByteArray(Charsets.UTF_8)
            val manifest = ResourceV3Json.format.encodeToString(
                ResourceManifestV3.serializer(),
                ResourceManifestV3(
                    schema = ResourceV3Json.SCHEMA, schemaVersion = ResourceV3Json.SCHEMA_VERSION,
                    id = id, type = type, title = "$id title", version = "1",
                    capabilities = listOf(type),
                    files = listOf(ResourceFileV3(path = "files/data/$fileName", bytes = payload.size.toLong(), sha256 = sha(payload))),
                    installBytes = payload.size.toLong(),
                ),
            )
            val file = File(work, "members/$id.zip").apply { parentFile?.mkdirs() }
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(PackJson.MANIFEST))
                zip.write(manifest.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("files/data/$fileName"))
                zip.write(payload)
                zip.closeEntry()
            }
            return file.readBytes()
        }

        /** A STORE-mode container of whole member zips, with no root manifest (the real upload shape). */
        fun container(name: String, vararg members: Pair<String, ByteArray>): File {
            val out = File(scanRoot, name)
            ZipOutputStream(out.outputStream()).use { zip ->
                zip.setMethod(ZipOutputStream.STORED)
                members.forEach { (entryName, bytes) ->
                    val entry = ZipEntry(entryName).apply {
                        method = ZipEntry.STORED
                        size = bytes.size.toLong()
                        compressedSize = bytes.size.toLong()
                        crc = CRC32().also { it.update(bytes) }.value
                    }
                    zip.putNextEntry(entry)
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            return out
        }

        try {
            val qbankBytes = memberZip("container-qbank", "qbank", "qbank.txt", "qbank payload")
            val utdBytes = memberZip("container-uptodate", "uptodate", "utd.txt", "uptodate payload")

            // ── A1/A2: both members install from one container ──
            val part1 = container("category-part1.zip", "container-qbank.zip" to qbankBytes, "container-uptodate.zip" to utdBytes)
            check("A1 · container waits before import",
                installer.pending(scanRoot.absolutePath).any { it.name == part1.name })
            val first = installer.importFile(part1.absolutePath)
            check("A1 · both members installed", first.ok &&
                store.find("container-qbank") != null && store.find("container-uptodate") != null, first.message)
            check("A2 · payloads at stripped data/ paths",
                store.file("container-qbank", "data/qbank.txt")?.let { File(it).readText() == "qbank payload" } == true &&
                    store.file("container-uptodate", "data/utd.txt")?.let { File(it).readText() == "uptodate payload" } == true)

            // ── A6: classification works with no restart ──
            val groups = classify(store.installed(), emptyList()).groups
            check("A6 · qbank member grouped as QUIZ_BANKS without restart",
                groups.any { it.kind == ModuleGroupKind.QUIZ_BANKS && it.packs.any { p -> p.id == "container-qbank" } },
                groups.map { it.kind }.joinToString())
            check("A6 · uptodate member grouped as LIBRARIES without restart",
                groups.any { it.kind == ModuleGroupKind.LIBRARIES && it.packs.any { p -> p.id == "container-uptodate" } },
                groups.map { it.kind }.joinToString())

            // ── A5: container leaves the waiting list via member install metadata ──
            val qbank = store.find("container-qbank")?.manifest
            val utd = store.find("container-uptodate")?.manifest
            check("A5 · container no longer waiting after import",
                installer.pending(scanRoot.absolutePath).none { it.name == part1.name } &&
                    qbank?.rawSourceSha256.isNullOrBlank() && qbank?.rawSourceName.isNullOrBlank() &&
                    utd?.rawSourceSha256.isNullOrBlank() && utd?.rawSourceName.isNullOrBlank())

            // ── A3/A4: idempotent re-import ──
            val beforeIds = store.installed().map { it.id }.toSet()
            val again = installer.importFile(part1.absolutePath)
            check("A4 · re-import reports both members skipped",
                again.ok && again.message.contains("0 installed") && again.message.contains("2 skipped"), again.message)
            check("A3 · re-import leaves installed set unchanged", store.installed().map { it.id }.toSet() == beforeIds)

            // ── A3: second container with an overlapping member ──
            val newBytes = memberZip("container-new", "qbank", "new.txt", "new payload")
            val part2 = container("category-part2.zip", "container-qbank.zip" to qbankBytes, "container-new.zip" to newBytes)
            val second = installer.importFile(part2.absolutePath)
            check("A3 · overlapping member skipped, new member installed", second.ok &&
                second.message.contains("1 installed") && second.message.contains("1 skipped") &&
                store.find("container-new") != null, second.message)

            // ── A2: unsafe path and non-zip top-level entries are rejected; good member still installs ──
            val safeBytes = memberZip("container-safe", "qbank", "safe.txt", "safe payload")
            val evilBytes = memberZip("container-evil", "qbank", "evil.txt", "evil payload")
            val unsafe = container(
                "unsafe-container.zip",
                "../evil.zip" to evilBytes,
                "notes.txt" to "not a member".toByteArray(Charsets.UTF_8),
                "container-safe.zip" to safeBytes,
            )
            val rejected = installer.importFile(unsafe.absolutePath)
            check("A2 · unsafe/non-zip entries rejected", !rejected.ok && rejected.message.contains("rejected"), rejected.message)
            check("A2 · valid member still installs despite unsafe siblings", store.find("container-safe") != null)
            check("A2 · no rejected file escapes into the work tree",
                !work.walkTopDown().any { it.isFile && it.name == "evil.zip" })

            // ── A7: one corrupt member isolated, good sibling installs ──
            val goodBytes = memberZip("container-good", "qbank", "good.txt", "good payload")
            val mixed = container(
                "mixed-container.zip",
                "container-good.zip" to goodBytes,
                "corrupt.zip" to "this is not a zip".toByteArray(Charsets.UTF_8),
            )
            val partial = installer.importFile(mixed.absolutePath)
            check("A7 · corrupt member fails, summary reports it", !partial.ok && partial.message.contains("1 failed"), partial.message)
            check("A7 · good member still installs", store.find("container-good") != null)
        } finally {
            work.deleteRecursively()
        }

        report.appendLine(if (failures == 0) "CONTAINER IMPORT SELFTEST OK" else "CONTAINER IMPORT SELFTEST FAILED: $failures")
        return report.toString()
    }
}
