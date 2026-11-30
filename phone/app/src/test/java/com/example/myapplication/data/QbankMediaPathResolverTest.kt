package com.example.myapplication.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QbankMediaPathResolverTest {
    @Test
    fun verified_amboss_alias_is_scoped_to_its_exact_bank_question_and_filename() {
        val stale = "big_5b55d3f2afa1d.jpg"
        val replacement = "big_5ab901e4b807a.jpg"

        assertEquals(replacement, qbankMediaCompatibilityName("amboss-step1", 948, stale))
        assertEquals(stale, qbankMediaCompatibilityName("amboss-step2", 948, stale))
        assertEquals(stale, qbankMediaCompatibilityName("amboss-step1", 949, stale))
        assertEquals("another.jpg", qbankMediaCompatibilityName("amboss-step1", 948, "another.jpg"))
    }

    @Test
    fun exact_lookup_does_not_enumerate_large_media_directories() {
        val root = Files.createTempDirectory("qbank-media-exact").toFile()
        try {
            val expected = File(root, "figure.jpg").apply { writeBytes(byteArrayOf(1)) }
            val directory = CountingDirectory(root)

            assertEquals(expected, QbankMediaPathResolver.resolve("figure.jpg", listOf(directory), emptyList()))
            assertEquals(0, directory.listings)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun repeated_missing_assets_reuse_one_directory_listing() {
        val root = Files.createTempDirectory("qbank-media-missing").toFile()
        try {
            File(root, "figure.jpg").writeBytes(byteArrayOf(1))
            val directory = CountingDirectory(root)

            repeat(3) {
                assertNull(QbankMediaPathResolver.resolve("missing-$it.jpg", listOf(directory), emptyList()))
            }

            assertEquals(1, directory.listings)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun zero_byte_primary_does_not_hide_a_valid_fallback() {
        val root = Files.createTempDirectory("qbank-media-empty").toFile()
        try {
            val primary = File(root, "primary").apply { mkdirs() }
            val fallback = File(root, "fallback").apply { mkdirs() }
            File(primary, "figure.jpg").writeBytes(byteArrayOf())
            val expected = File(fallback, "figure.jpg").apply { writeBytes(byteArrayOf(1)) }

            assertEquals(expected, QbankMediaPathResolver.resolve("figure.jpg", listOf(primary), listOf(fallback)))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun directory_changes_expire_negative_case_lookups() {
        val root = Files.createTempDirectory("qbank-media-invalidate").toFile()
        try {
            val directory = CountingDirectory(root)
            assertNull(QbankMediaPathResolver.resolve("missing.jpg", listOf(directory), emptyList()))
            root.setLastModified(root.lastModified() + 2_000L)

            assertNull(QbankMediaPathResolver.resolve("missing.jpg", listOf(directory), emptyList()))

            assertEquals(2, directory.listings)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun case_lookup_cache_does_not_retain_unbounded_directories() {
        val root = Files.createTempDirectory("qbank-media-bounded").toFile()
        try {
            val directories = (1..25).map { CountingDirectory(File(root, "$it").apply { mkdirs() }) }
            directories.forEach {
                assertNull(QbankMediaPathResolver.resolve("missing.jpg", listOf(it), emptyList()))
            }

            assertNull(QbankMediaPathResolver.resolve("missing.jpg", listOf(directories.first()), emptyList()))

            assertEquals(2, directories.first().listings)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun resolves_exact_asset_case_insensitively_from_fallback_directory() {
        val root = Files.createTempDirectory("qbank-media").toFile()
        try {
            val primary = File(root, "primary").apply { mkdirs() }
            val shared = File(root, "shared").apply { mkdirs() }
            val expected = File(shared, "Big_Clinical_Figure.JPG").apply {
                writeBytes(byteArrayOf(1, 2, 3))
            }

            assertEquals(
                expected.canonicalFile,
                QbankMediaPathResolver.resolve(
                    "big_clinical_figure.jpg",
                    primaryDirectories = listOf(primary),
                    fallbackDirectories = listOf(shared),
                )?.canonicalFile,
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejects_paths_instead_of_escaping_media_directories() {
        val root = Files.createTempDirectory("qbank-media-safe").toFile()
        try {
            assertNull(
                QbankMediaPathResolver.resolve(
                    "../private.jpg",
                    primaryDirectories = listOf(root),
                    fallbackDirectories = emptyList(),
                )
            )
        } finally {
            root.deleteRecursively()
        }
    }

    private class CountingDirectory(root: File) : File(root.absolutePath) {
        var listings = 0
        override fun listFiles(): Array<File>? {
            listings += 1
            return super.listFiles()
        }
        override fun list(): Array<String>? {
            listings += 1
            return super.list()
        }
    }
}
