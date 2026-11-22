package com.medos.mobile.data.packs

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

/**
 * Runnable check of the v3 `.zip` import contract: install, instant skip of the same zip bytes,
 * atomic update of the same id with a new version, and normalization of an external-format pack.
 * No real medical data or device paths are used. Run with `--v3-pack-selftest` on desktop.
 */
object V3PackSelfTest {

    fun run(): String {
        val report = StringBuilder()
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            report.appendLine("${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}")
            if (!ok) failures++
        }

        val work = createTempDirectory("medos-v3-selftest").toFile()
        val packsRoot = File(work, "packs")
        val zipDir = File(work, "zips").apply { mkdirs() }
        val store = JvmPackStore(packsRoot.absolutePath)
        val installer = JvmPackInstaller(store)

        fun sha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }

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

        fun v3Manifest(id: String, version: String, payload: String): String {
            val bytes = payload.toByteArray(Charsets.UTF_8)
            val manifest = ResourceManifestV3(
                schema = ResourceV3Json.SCHEMA,
                schemaVersion = ResourceV3Json.SCHEMA_VERSION,
                id = id, type = "qbank", title = "Test Bank", version = version,
                capabilities = listOf("qbank"),
                files = listOf(ResourceFileV3(path = "files/data/test.txt", bytes = bytes.size.toLong(), sha256 = sha(bytes))),
                installBytes = bytes.size.toLong(),
            )
            return ResourceV3Json.format.encodeToString(ResourceManifestV3.serializer(), manifest)
        }

        try {
            val v1 = writeZip("bank-v1.zip", v3Manifest("test-bank", "1", "hello v1"),
                "files/data/test.txt" to "hello v1".toByteArray(Charsets.UTF_8))
            val first = installer.importFile(v1.absolutePath)
            check("v3 install", first.ok && store.find("test-bank") != null, first.message)
            val path = store.file("test-bank", "data/test.txt")
            check("v3 file extracted with original relative path", path != null && File(path).readText() == "hello v1")

            val again = installer.importFile(v1.absolutePath)
            check("same zip bytes skipped instantly", again.ok && again.message.contains("skipped", true), again.message)

            val v2 = writeZip("bank-v2.zip", v3Manifest("test-bank", "2", "hello v2"),
                "files/data/test.txt" to "hello v2".toByteArray(Charsets.UTF_8))
            val updated = installer.importFile(v2.absolutePath)
            check("same id + newer version updates", updated.ok && updated.message.contains("Updated", true), updated.message)
            val updatedPath = store.file("test-bank", "data/test.txt")
            check("updated content replaced", updatedPath != null && File(updatedPath).readText() == "hello v2")

            // External-format pack: no v3 schema, so the importer normalizes it on install.
            val external = writeZip("external.zip", """{"type":"qbank","name":"External Bank","version":"1"}""",
                "assets/readme.txt" to "external".toByteArray(Charsets.UTF_8))
            val compat = installer.importFile(external.absolutePath)
            check("external pack normalized", compat.ok && compat.message.contains("normalized", true), compat.message)
            val compatPack = store.find("external-bank")
            check("normalized pack is a v3 resource", compatPack?.manifest?.type == "qbank" &&
                compatPack.manifest.capabilities.contains("qbank"))
            val compatAgain = installer.importFile(external.absolutePath)
            check("external duplicate skipped", compatAgain.ok && compatAgain.message.contains("skipped", true), compatAgain.message)

            // Published module sets are stored in group folders; the picker must find them there.
            val nested = File(zipDir, "modules/qbanks").apply { mkdirs() }
            v2.copyTo(File(nested, "nested-bank.zip"), true)
            check("findPacks sees zips inside group folders",
                installer.findPacks(zipDir.absolutePath).any { it.path.endsWith("nested-bank.zip") })
            check("installed versions are not listed as pending",
                installer.pending(zipDir.absolutePath).none { it.name == "bank-v2.zip" })
        } finally {
            work.deleteRecursively()
        }

        report.appendLine(if (failures == 0) "V3 PACK SELFTEST OK" else "V3 PACK SELFTEST FAILED: $failures")
        return report.toString()
    }
}
