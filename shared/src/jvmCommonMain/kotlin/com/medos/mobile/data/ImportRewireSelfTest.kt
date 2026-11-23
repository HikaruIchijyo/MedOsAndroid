package com.medos.mobile.data

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.packs.JvmPackInstaller
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.data.packs.ModuleGroupKind
import com.medos.mobile.data.packs.PackJson
import com.medos.mobile.data.packs.ResourceDbV3
import com.medos.mobile.data.packs.ResourceFileV3
import com.medos.mobile.data.packs.ResourceManifestV3
import com.medos.mobile.data.packs.ResourceSourceV3
import com.medos.mobile.data.packs.ResourceV3Json
import com.medos.mobile.data.packs.classify
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

/**
 * End-to-end, no-restart proof of Items 1+2: a synthetic v3 pack carrying a lexidocs DB and a brand
 * new Q-Bank subject is imported through the real [JvmPackInstaller], the store/repository are
 * invalidated exactly as ImportController does, and the SAME repository instance immediately
 * recognises both DBs, groups them into Drugs and Question Banks, and serves the new subject.
 * No device, network, real medical data, fixtures or process restart are used.
 */
object ImportRewireSelfTest {

    fun run(): String {
        val out = StringBuilder()
        var checks = 0
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            checks++
            out.appendLine("${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}")
            if (!ok) failures++
        }

        val work = createTempDirectory("medos-import-rewire-selftest").toFile()
        try {
            val packsRoot = File(work, "packs")
            val zipDir = File(work, "zips").apply { mkdirs() }
            val driver = BundledSQLiteDriver()

            fun makeDb(name: String, ddl: List<String>): ByteArray {
                val f = File(work, name).apply { parentFile?.mkdirs() }
                driver.open(f.absolutePath).use { conn ->
                    ddl.forEach { sql -> conn.prepare(sql).use { st -> st.step() } }
                }
                return f.readBytes()
            }

            fun sha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
                .digest(bytes).joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }

            val lexiPath = "files/data/ref-lexi/lexi.db"
            val bankPath = "files/data/qbank/samplevendor/NewSubject.db"
            val lexiBytes = makeDb("lexi.db", listOf(
                "CREATE TABLE document(id INTEGER PRIMARY KEY, title TEXT)",
                "CREATE TABLE field(id INTEGER, name TEXT)",
                "CREATE TABLE chapter(id INTEGER, name TEXT)",
                "CREATE TABLE \"view\"(name TEXT)",
                "INSERT INTO document VALUES(1, 'Sample monograph')",
            ))
            val bankBytes = makeDb("NewSubject.db", listOf(
                "CREATE TABLE Questions(id INTEGER PRIMARY KEY, subId INTEGER, sysId INTEGER)",
                "CREATE TABLE Answers(id INTEGER, qid INTEGER)",
                "CREATE TABLE Subjects(id INTEGER, name TEXT, count INTEGER)",
                "CREATE TABLE Systems(id INTEGER, name TEXT, count INTEGER)",
                "INSERT INTO Questions VALUES(1, 1, 1)",
                "INSERT INTO Subjects VALUES(1, 'NewSubject', 1)",
                "INSERT INTO Systems VALUES(1, 'Cardiovascular', 1)",
            ))

            val files = listOf(
                ResourceFileV3(path = lexiPath, bytes = lexiBytes.size.toLong(), sha256 = sha(lexiBytes), method = "stored", role = "db"),
                ResourceFileV3(path = bankPath, bytes = bankBytes.size.toLong(), sha256 = sha(bankBytes), method = "stored", role = "db"),
            )
            val dbs = listOf(
                ResourceDbV3(
                    path = lexiPath, role = "lexi-drugs", schemaKind = "lexidocs.v1",
                    tables = mapOf("document" to 1, "field" to 0, "chapter" to 0),
                    family = "", subject = "",
                ),
                ResourceDbV3(
                    path = bankPath, role = "qbank", schemaKind = "qbank.v1",
                    tables = mapOf("Questions" to 1, "Answers" to 0, "Subjects" to 1, "Systems" to 1),
                    family = "SampleVendor", subject = "NewSubject",
                ),
            )
            val manifest = ResourceManifestV3(
                schema = ResourceV3Json.SCHEMA, schemaVersion = ResourceV3Json.SCHEMA_VERSION,
                id = "rewire-test", type = "mixed", title = "Rewire Test", version = "1",
                capabilities = listOf("lexi-drugs", "qbank"),
                files = files, dbs = dbs, source = ResourceSourceV3(archive = "synthetic.zip"),
                installBytes = lexiBytes.size.toLong() + bankBytes.size.toLong(),
            )
            val manifestJson = ResourceV3Json.format.encodeToString(ResourceManifestV3.serializer(), manifest)
            val zip = File(zipDir, "rewire.zip")
            ZipOutputStream(zip.outputStream()).use { z ->
                z.putNextEntry(ZipEntry(PackJson.MANIFEST))
                z.write(manifestJson.toByteArray(Charsets.UTF_8))
                z.closeEntry()
                z.putNextEntry(ZipEntry(lexiPath)); z.write(lexiBytes); z.closeEntry()
                z.putNextEntry(ZipEntry(bankPath)); z.write(bankBytes); z.closeEntry()
            }

            // The repository exists BEFORE the import — no process restart, only the normal invalidation.
            val store = JvmPackStore(packsRoot.absolutePath)
            val repo = SqliteMedRepository(store)
            check("empty before import", repo.genericDbIndex().isEmpty() && repo.quizBanks().isEmpty())

            val result = JvmPackInstaller(store).importFile(zip.absolutePath)
            check("synthetic pack imports through the real installer", result.ok, result.message)

            // Same sequence as ImportController after a successful batch.
            store.invalidate()
            repo.invalidate()

            val gdi = repo.genericDbIndex()
            check("both imported DBs appear on the first post-import snapshot", gdi.size == 2, "got ${gdi.map { it.fileName }}")

            val lexiRef = gdi.firstOrNull { it.fileName == "lexi.db" }
            check("lexidocs recognised with a non-blank schemaKind",
                lexiRef?.schemaKind == "lexi-drugs" && lexiRef.schemaKind.isNotBlank(), "got ${lexiRef?.schemaKind}")
            check("lexidocs is reader-badged", lexiRef?.knownSchema == true, "got ${lexiRef?.knownSchema}")
            val bankRef = gdi.firstOrNull { it.fileName == "NewSubject.db" }
            check("new qbank recognised with a non-blank schemaKind",
                bankRef?.schemaKind == "qbank" && bankRef.schemaKind.isNotBlank(), "got ${bankRef?.schemaKind}")
            check("new qbank is reader-badged", bankRef?.knownSchema == true, "got ${bankRef?.knownSchema}")

            val index = classify(store.installed(), gdi)
            check("imported lexidocs lands in Drugs",
                index.groups.firstOrNull { it.kind == ModuleGroupKind.DRUGS }?.dbs?.contains(lexiRef) == true)
            check("imported qbank lands in Question Banks",
                index.groups.firstOrNull { it.kind == ModuleGroupKind.QUIZ_BANKS }?.dbs?.contains(bankRef) == true)
            check("no imported DB is hidden as a search feed", index.hidden.isEmpty())

            val banks = repo.quizBanks()
            check("new subject bank is available without restart", banks.size == 1, "got ${banks.map { it.name }}")
            check("new family/subject metadata survives import",
                banks.firstOrNull()?.family == "SampleVendor" &&
                    banks.firstOrNull()?.subjects?.any { it.name == "NewSubject" } == true,
                "got ${banks.map { "${it.family}/${it.subjects.map { s -> s.name }}" }}")
        } finally {
            work.deleteRecursively()
        }

        val header = if (failures == 0) "ImportRewire OK · $checks checks"
        else "ImportRewire FAILED · $failures of $checks checks"
        return "$header\n$out"
    }
}
