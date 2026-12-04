package com.example.myapplication.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Modules must see every installed pack from every data root, with the same discovery rules the
 * reader uses: qbank/ wins over local-databases/, manifest labels win over folder names, and a
 * folder without a usable database is never listed.
 */
class ContentPackInventoryTest {
    @Test
    fun inventory_lists_a_local_databases_pack_from_the_second_root() = withRoots { first, second ->
        second.pack("local-databases", "mingming-cardio").database("bank.db")

        val groups = ContentManager.inventory(listOf(first, second))

        val group = groups.single()
        assertEquals("local-databases/mingming-cardio", group.key)
        assertEquals("Mingming Cardio", group.label)
        assertEquals("qbank", group.kind)
        assertEquals(second.absolutePath, group.rootPath)
    }

    @Test
    fun inventory_prefers_qbank_over_a_same_key_pack() = withRoots { first, second ->
        first.pack("local-databases", "shared-key").database("stale.db", size = 8)
        val preferred = second.pack("qbank", "shared-key").database("bank.db", size = 64)

        val groups = ContentManager.inventory(listOf(first, second))

        val group = groups.single()
        assertEquals("qbank/shared-key", group.relativePath)
        assertEquals(second.absolutePath, group.rootPath)
        assertEquals(64L, group.sizeBytes)
        assertTrue(preferred.exists())
    }

    @Test
    fun inventory_uses_the_manifest_display_name() = withRoots { first, _ ->
        val directory = first.pack("local-databases", "synthetic-pack")
        directory.database("bank.db")
        directory.manifest(
            """
            {
              "manifestVersion": 1,
              "resourceId": "synthetic-pack",
              "displayName": "Synthetic QBank 2025",
              "type": "qbank",
              "adapter": "qbank",
              "primaryDb": "bank.db"
            }
            """.trimIndent(),
        )

        val group = ContentManager.inventory(listOf(first)).single()

        assertEquals("Synthetic QBank 2025", group.label)
        assertEquals("qbank-pack", group.kind)
    }

    @Test
    fun inventory_skips_a_folder_without_a_database() = withRoots { first, _ ->
        first.pack("qbank", "empty-folder")

        assertTrue(ContentManager.inventory(listOf(first)).isEmpty())
    }

    @Test
    fun inventory_lists_a_non_qbank_pack_from_local_databases() = withRoots { first, _ ->
        val directory = first.pack("local-databases", "atlas")
        directory.database("atlas.db")
        directory.manifest(
            """
            {
              "manifestVersion": 1,
              "resourceId": "atlas",
              "displayName": "Synthetic Atlas",
              "type": "library",
              "adapter": "article",
              "primaryDb": "atlas.db"
            }
            """.trimIndent(),
        )

        val group = ContentManager.inventory(listOf(first)).single()

        assertEquals("local-databases/atlas", group.relativePath)
        assertEquals("Synthetic Atlas", group.label)
        assertEquals("library-pack", group.kind)
        assertNotNull(group.rootPath)
    }

    @Test
    fun delete_removes_the_pack_from_its_own_root() = withRoots { first, second ->
        val keep = first.pack("local-databases", "mingming-a").database("bank.db")
        val remove = second.pack("local-databases", "mingming-b").database("bank.db")

        val group = ContentManager.inventory(listOf(first, second))
            .single { it.rootPath == second.absolutePath }

        assertTrue(ContentManager.delete(second, group.relativePath))
        assertFalse(remove.exists())
        assertTrue(keep.exists())
    }

    @Test
    fun delete_refuses_a_relative_path_that_escapes_its_root() = withRoots { first, _ ->
        val outside = File(first.parentFile, "outside-${java.lang.System.nanoTime()}.txt").apply {
            writeText("keep me")
        }
        try {
            assertFalse(ContentManager.delete(first, "../${outside.name}"))
            assertTrue(outside.exists())
            assertFalse(ContentManager.delete(first, "."))
        } finally {
            outside.delete()
        }
    }

    private fun File.pack(parent: String, name: String): File =
        File(this, "$parent/$name").apply { mkdirs() }

    private fun File.database(name: String, size: Int = 32): File = File(this, name).apply {
        parentFile?.mkdirs()
        writeBytes(ByteArray(size))
    }

    private fun File.manifest(json: String): File = File(this, "manifest.json").apply { writeText(json) }

    private fun withRoots(test: (File, File) -> Unit) {
        val base = Files.createTempDirectory("content-inventory").toFile()
        val first = File(base, "external").apply { mkdirs() }
        val second = File(base, "internal").apply { mkdirs() }
        try { test(first, second) } finally { base.deleteRecursively() }
    }
}
