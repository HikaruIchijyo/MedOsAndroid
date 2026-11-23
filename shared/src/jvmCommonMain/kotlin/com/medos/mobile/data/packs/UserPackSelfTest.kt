package com.medos.mobile.data.packs

import java.io.File

/**
 * Cross-tool compatibility check: a `.zip` produced by `tools/build_user_pack.py` must import
 * through the same code path the phone uses. The fixture at `tools/testdata/user-deck-fixture.zip`
 * is a real builder output (v3 `manifest.json`, whole `files/` tree, per-file hashes and a `dbs`
 * array), not a hand-written Kotlin zip — so this catches a builder/importer format drift that a
 * self-test which writes its own manifest would miss.
 *
 * Run with `--user-pack-selftest` on the desktop target; pass the fixture path as a second arg or
 * set `MEDOS_USER_PACK_FIXTURE` to override discovery.
 */
object UserPackSelfTest {

    private const val FIXTURE_ID = "user-deck-fixture"

    private fun findFixture(explicit: String?): File? {
        val candidates = listOfNotNull(
            explicit,
            System.getProperty("medos.userpack.fixture"),
            System.getenv("MEDOS_USER_PACK_FIXTURE"),
            "tools/testdata/user-deck-fixture.zip",
            "medos/tools/testdata/user-deck-fixture.zip",
        )
        candidates.forEach { File(it).takeIf { f -> f.isFile }?.let { return it } }
        var dir = File(".").absoluteFile
        repeat(8) {
            val f = File(dir, "tools/testdata/user-deck-fixture.zip")
            if (f.isFile) return f
            dir = dir.parentFile ?: return null
        }
        return null
    }

    fun run(explicitFixture: String? = null, extraPacks: List<String> = emptyList()): String {
        val failures = mutableListOf<String>()
        fun check(ok: Boolean, message: String) { if (!ok) failures += message }

        val fixture = findFixture(explicitFixture)
            ?: return "USER PACK SELFTEST FAILED · fixture not found (tools/testdata/user-deck-fixture.zip)"

        val work = kotlin.io.path.createTempDirectory("medos-user-pack-selftest").toFile()
        try {
            val store = JvmPackStore(File(work, "packs").absolutePath)
            val installer = JvmPackInstaller(store)

            // The discovery/pending path reads only the manifest, without unpacking.
            val quick = installer.readManifest(fixture.absolutePath)
            check(quick != null && quick.id == FIXTURE_ID,
                "readManifest id wrong: ${quick?.id}")
            check(quick?.version == "1.0", "readManifest version wrong: ${quick?.version}")
            check(quick?.type == "flashcard" && quick.capabilities.contains("flashcard"),
                "readManifest type/capabilities wrong: ${quick?.type} ${quick?.capabilities}")

            // The real install path: verify hashes, strip the files/ prefix, install atomically.
            val result = installer.importFile(fixture.absolutePath)
            check(result.ok, "import failed: ${result.message}")
            check(result.message.contains("Installed", true), "unexpected import message: ${result.message}")

            val pack = store.find(FIXTURE_ID)
            check(pack != null, "installed pack not found")
            if (pack != null) {
                check(pack.manifest.entries.size == 3, "v3 files not mapped to manifest entries: ${pack.manifest.entries.map { it.path }}")
                val dbTables = pack.manifest.tables["data/deck.sqlite"].orEmpty()
                check(dbTables.any { it.name == "Questions" }, "v3 dbs not mapped to manifest tables: ${pack.manifest.tables}")
                check(store.file(FIXTURE_ID, "data/deck.sqlite") != null, "database not extracted at original relative path")
                check(store.file(FIXTURE_ID, "data/media/1.jpg") != null, "media not extracted at original relative path")
                val notes = store.file(FIXTURE_ID, "data/notes.txt")
                check(notes != null && File(notes).readText().startsWith("User-supplied"), "text file content wrong")
            }

            val again = installer.importFile(fixture.absolutePath)
            check(again.ok && again.message.contains("skipped", true), "same zip bytes not skipped: ${again.message}")

            // Optional real published packs prove the same fix routes production modules through
            // the native v3 path (they used to fall through to compat import because their object
            // `source` broke the legacy decode). Pass paths after the fixture on the CLI.
            extraPacks.forEachIndexed { i, path ->
                val real = File(path)
                if (!real.isFile) {
                    failures += "real pack not found: $path"
                    return@forEachIndexed
                }
                val realStore = JvmPackStore(File(work, "real-$i").absolutePath)
                val realInstaller = JvmPackInstaller(realStore)
                val manifest = realInstaller.readManifest(real.absolutePath)
                check(manifest != null && manifest.id.isNotBlank(), "real pack peek failed: ${real.name}")
                val outcome = realInstaller.importFile(real.absolutePath)
                check(outcome.ok && outcome.message.contains("Installed", true),
                    "real pack not imported via v3 path: ${real.name} → ${outcome.message}")
            }
        } finally {
            work.deleteRecursively()
        }

        return if (failures.isEmpty()) {
            "user pack self-test OK · Python-built fixture read, installed and skipped by the Kotlin importer"
        } else {
            "USER PACK SELFTEST FAILED (${failures.size}):\n - ${failures.joinToString("\n - ")}"
        }
    }
}
