package com.example.myapplication.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MingMingPackTest {
    @Test
    fun manifest_pack_maps_to_a_qbank_pack() = withFixture { root ->
        val directory = pack(root, "my-qbank")
        directory.database("my-qbank.db")
        directory.manifest(
            """
            {
              "manifestVersion": 1,
              "resourceId": "my-qbank",
              "displayName": "Synthetic QBank 2025",
              "description": "Synthetic description",
              "type": "qbank",
              "publisher": "Synthetic Publisher",
              "adapter": "qbank",
              "version": "2025",
              "icon": "icon.png",
              "tags": ["USMLE", "Step 2 CK"],
              "primaryDb": "my-qbank.db",
              "files": ["media/", "my-qbank.db"],
              "searchDb": null,
              "metaScheme": {}
            }
            """.trimIndent()
        )
        directory.database("icon.png")
        File(directory, "media").mkdirs()

        val pack = requirePack(MingMingPacks.scan(directory))
        val manifest = pack.manifest!!
        assertEquals("my-qbank", pack.key)
        assertEquals("Synthetic QBank 2025", pack.displayName)
        assertEquals(MingMingManifest.TYPE_QBANK, manifest.type)
        assertEquals("qbank", manifest.adapter)
        assertEquals("Synthetic Publisher", manifest.publisher)
        assertEquals(listOf("USMLE", "Step 2 CK"), manifest.tags)
        assertEquals(listOf("media/", "my-qbank.db"), manifest.files)
        assertEquals("my-qbank.db", pack.database.name)
        assertNotNull(pack.mediaDirectory)
        assertNotNull(pack.icon)
        assertTrue(pack.isQbank)
        assertFalse(pack.legacy)
        assertTrue(pack.warnings.isEmpty())
    }

    @Test
    fun sqlite_extension_is_accepted_without_a_manifest() = withFixture { root ->
        val directory = pack(root, "legacy-pack")
        directory.database("bank.sqlite")

        val pack = requirePack(MingMingPacks.scan(directory))
        assertEquals("bank.sqlite", pack.database.name)
        assertTrue(pack.legacy)
        assertTrue(pack.isQbank)
        assertEquals("legacy-pack", pack.resourceId)
        assertNull(pack.displayName)
    }

    @Test
    fun search_fts_and_index_databases_are_never_the_primary_in_legacy_packs() = withFixture { root ->
        val directory = pack(root, "legacy-pack")
        directory.database("search_index.db", size = 4096)
        directory.database("bank-fts.sqlite", size = 4096)
        directory.database("bank.db", size = 16)

        val pack = requirePack(MingMingPacks.scan(directory))
        assertEquals("bank.db", pack.database.name)
    }

    @Test
    fun a_folder_with_only_search_databases_is_not_a_pack() = withFixture { root ->
        val directory = pack(root, "search-only")
        directory.database("search_index.db")
        directory.database("bank-fts.sqlite")

        assertNull(MingMingPacks.scan(directory))
    }

    @Test
    fun missing_primary_database_falls_back_to_name_sniffing() = withFixture { root ->
        val directory = pack(root, "my-qbank")
        directory.database("actual.db")
        directory.manifest(manifestJson(resourceId = "my-qbank", primaryDb = "missing.db"))

        val pack = requirePack(MingMingPacks.scan(directory))
        assertEquals("actual.db", pack.database.name)
        assertNotNull(pack.manifest)
        assertTrue(pack.warnings.any { it.contains("primaryDb") })
    }

    @Test
    fun unsafe_primary_database_never_escapes_the_pack() = withFixture { root ->
        val outside = File(root, "outside.db").apply { writeBytes(ByteArray(32)) }
        val directory = pack(root, "my-qbank")
        directory.database("inside.db")
        directory.manifest(manifestJson(resourceId = "my-qbank", primaryDb = "../outside.db"))

        val pack = requirePack(MingMingPacks.scan(directory))
        assertEquals("inside.db", pack.database.name)
        assertTrue(pack.warnings.any { it.contains("unsafe") || it.contains("leaves") })
        assertTrue(outside.exists())
    }

    @Test
    fun manifest_version_must_be_one() = withFixture { root ->
        val directory = pack(root, "my-qbank")
        directory.database("bank.db")
        directory.manifest(manifestJson(resourceId = "my-qbank", manifestVersion = 2))

        val pack = requirePack(MingMingPacks.scan(directory))
        assertTrue(pack.legacy)
        assertTrue(pack.warnings.any { it.contains("manifestVersion") })
    }

    @Test
    fun resource_id_must_match_the_folder_ignoring_case_and_punctuation() = withFixture { root ->
        val accepted = pack(root, "My Qbank_2025")
        accepted.database("bank.db")
        accepted.manifest(manifestJson(resourceId = "my-qbank-2025"))
        assertFalse(MingMingPacks.scan(accepted)!!.legacy)

        val rejected = pack(root, "another-pack")
        rejected.database("bank.db")
        rejected.manifest(manifestJson(resourceId = "some-other-id"))
        assertTrue(MingMingPacks.scan(rejected)!!.legacy)
    }

    @Test
    fun type_and_adapter_must_pair() = withFixture { root ->
        val mismatched = pack(root, "library-pack")
        mismatched.database("library.db")
        mismatched.manifest(manifestJson(resourceId = "library-pack", type = "library", adapter = "qbank"))
        val mismatchedPack = requirePack(MingMingPacks.scan(mismatched))
        assertTrue(mismatchedPack.legacy)

        val library = pack(root, "real-library")
        library.database("library.db")
        library.manifest(manifestJson(resourceId = "real-library", type = "library", adapter = "article"))
        val libraryPack = requirePack(MingMingPacks.scan(library))
        assertFalse(libraryPack.legacy)
        assertFalse(libraryPack.isQbank)
    }

    @Test
    fun unknown_type_and_adapter_are_rejected() = withFixture { root ->
        val directory = pack(root, "odd-pack")
        directory.database("bank.db")
        directory.manifest(manifestJson(resourceId = "odd-pack", type = "exam", adapter = "exam"))

        assertTrue(MingMingPacks.scan(directory)!!.legacy)
    }

    @Test
    fun invalid_json_falls_back_to_name_sniffing() = withFixture { root ->
        val directory = pack(root, "broken-pack")
        directory.database("bank.db")
        File(directory, "manifest.json").writeText("{not json")

        val pack = requirePack(MingMingPacks.scan(directory))
        assertEquals("bank.db", pack.database.name)
        assertTrue(pack.legacy)
        assertTrue(pack.warnings.any { it.contains("not valid JSON") })
    }

    @Test
    fun empty_folder_and_zero_byte_database_are_not_packs() = withFixture { root ->
        assertNull(MingMingPacks.scan(pack(root, "empty")))
        val emptyDb = pack(root, "empty-db")
        File(emptyDb, "bank.db").writeBytes(ByteArray(0))
        assertNull(MingMingPacks.scan(emptyDb))
    }

    @Test
    fun largest_database_wins_when_several_are_present() = withFixture { root ->
        val directory = pack(root, "multi")
        directory.database("small.db", size = 16)
        directory.database("large.sqlite", size = 4096)

        assertEquals("large.sqlite", MingMingPacks.scan(directory)!!.database.name)
    }

    @Test
    fun safe_relative_path_rules() {
        assertTrue(MingMingPacks.isSafeRelativePath("bank.db"))
        assertTrue(MingMingPacks.isSafeRelativePath("sub/bank.sqlite"))
        assertTrue(MingMingPacks.isSafeRelativePath("media/"))
        assertFalse(MingMingPacks.isSafeRelativePath(""))
        assertFalse(MingMingPacks.isSafeRelativePath("/"))
        assertFalse(MingMingPacks.isSafeRelativePath("/data/bank.db"))
        assertFalse(MingMingPacks.isSafeRelativePath("../bank.db"))
        assertFalse(MingMingPacks.isSafeRelativePath("sub/../bank.db"))
        assertFalse(MingMingPacks.isSafeRelativePath("C:/bank.db"))
        assertFalse(MingMingPacks.isSafeRelativePath("sub\\bank.db"))
    }

    @Test
    fun packs_are_found_in_qbank_and_local_databases() = withFixture { root ->
        pack(root, "native-pack").database("bank.db")
        pack(root, "mingming-pack").database("bank.sqlite3")
        val mingmingRoot = File(root, "local-databases/mingming-qbank").apply { mkdirs() }
        mingmingRoot.database("bank.bin")

        val packs = MingMingPacks.discoverQbankPacks(listOf(root)).associateBy { it.key }
        assertEquals(setOf("native-pack", "mingming-pack", "mingming-qbank"), packs.keys)
        assertEquals("bank.bin", packs.getValue("mingming-qbank").database.name)
    }

    @Test
    fun a_same_key_pack_in_qbank_wins_over_local_databases() = withFixture { root ->
        pack(root, "dup-pack").database("native.db")
        val duplicate = File(root, "local-databases/dup-pack").apply { mkdirs() }
        duplicate.database("mingming.db")

        val packs = MingMingPacks.discoverQbankPacks(listOf(root))
        assertEquals(1, packs.size)
        assertEquals("native.db", packs.single().database.name)
    }

    @Test
    fun qbank_still_wins_when_the_two_roots_differ() = withFixture { first ->
        withFixture { second ->
            val mingming = File(first, "local-databases/dup-pack").apply { mkdirs() }
            mingming.database("mingming.db")
            pack(second, "dup-pack").database("native.db")

            val pack = requirePack(MingMingPacks.findQbankPack(listOf(first, second), "dup-pack"))
            assertEquals("native.db", pack.database.name)
            assertEquals("native.db", MingMingPacks.discoverQbankPacks(listOf(first, second)).single().database.name)
        }
    }

    @Test
    fun library_packs_are_not_discovered_as_qbanks() = withFixture { root ->
        val library = pack(root, "library-pack")
        library.database("library.db")
        library.manifest(manifestJson(resourceId = "library-pack", type = "library", adapter = "article"))

        assertNotNull(MingMingPacks.scan(library))
        assertTrue(MingMingPacks.discoverQbankPacks(listOf(root)).isEmpty())
        assertNull(MingMingPacks.findQbankPack(listOf(root), "library-pack"))
    }

    @Test
    fun nested_primary_database_path_resolves_inside_the_pack() = withFixture { root ->
        val directory = pack(root, "nested-pack")
        val db = File(directory, "db/bank.sqlite").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(32))
        }
        directory.manifest(manifestJson(resourceId = "nested-pack", primaryDb = "db/bank.sqlite"))

        val pack = requirePack(MingMingPacks.scan(directory))
        assertEquals(db.canonicalFile, pack.database.canonicalFile)
    }

    private fun manifestJson(
        resourceId: String,
        type: String = "qbank",
        adapter: String = "qbank",
        primaryDb: String = "$resourceId.db",
        manifestVersion: Int = 1,
    ): String =
        """
        {
          "manifestVersion": $manifestVersion,
          "resourceId": "$resourceId",
          "displayName": "Synthetic Pack",
          "type": "$type",
          "adapter": "$adapter",
          "primaryDb": "$primaryDb"
        }
        """.trimIndent()

    private fun pack(root: File, name: String): File = File(root, "qbank/$name").apply { mkdirs() }

    private fun File.database(name: String, size: Int = 32): File = File(this, name).apply {
        parentFile?.mkdirs()
        writeBytes(ByteArray(size))
    }

    private fun File.manifest(json: String): File = File(this, "manifest.json").apply { writeText(json) }

    private fun requirePack(pack: MingMingPack?): MingMingPack = pack ?: error("expected a pack")

    private fun withFixture(test: (File) -> Unit) {
        val root = Files.createTempDirectory("mingming-pack").toFile()
        try { test(root) } finally { root.deleteRecursively() }
    }
}
