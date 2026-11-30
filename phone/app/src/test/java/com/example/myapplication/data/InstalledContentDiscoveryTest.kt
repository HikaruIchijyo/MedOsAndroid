package com.example.myapplication.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstalledContentDiscoveryTest {
    @Test
    fun qbank_only_pack_enters_the_app_without_reference_databases() = withFixture { root ->
        asset(root, "qbank/nbme-1-33/questions.db")
        assertTrue(InstalledContentDiscovery.hasContent(listOf(root)))
    }

    @Test
    fun pdf_only_pack_enters_the_app_without_a_generated_search_index() = withFixture { root ->
        asset(root, "books/Cardiology/Reference.pdf")
        assertTrue(InstalledContentDiscovery.hasContent(listOf(root)))
    }

    @Test
    fun dated_library_database_is_discovered_without_a_hardcoded_filename() = withFixture { root ->
        asset(root, "uworld-library/new-edition.db")
        assertTrue(InstalledContentDiscovery.hasContent(listOf(root)))
    }

    @Test
    fun empty_folders_and_an_accelerator_alone_are_not_content() = withFixture { root ->
        File(root, "qbank/empty/media").mkdirs()
        asset(root, "search/global_search.sqlite")
        assertFalse(InstalledContentDiscovery.hasContent(listOf(root)))
    }

    @Test
    fun discovery_checks_only_supplied_roots() = withFixture { root ->
        val empty = File(root, "empty").apply { mkdirs() }
        asset(root, "amboss/amboss.db")
        assertFalse(InstalledContentDiscovery.hasContent(listOf(empty)))
        assertTrue(InstalledContentDiscovery.hasContent(listOf(empty, root)))
    }

    private fun asset(root: File, path: String) = File(root, path).apply {
        parentFile?.mkdirs()
        writeText("presence fixture; schema validation belongs to the reader tests")
    }

    private fun withFixture(test: (File) -> Unit) {
        val root = Files.createTempDirectory("installed-content").toFile()
        try { test(root) } finally { root.deleteRecursively() }
    }
}
