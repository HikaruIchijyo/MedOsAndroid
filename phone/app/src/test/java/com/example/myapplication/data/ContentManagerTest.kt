package com.example.myapplication.data

import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentManagerTest {
    @Test
    fun failed_replacement_reports_artifact_change_and_removes_partial_download() {
        val directory = Files.createTempDirectory("medos-book-replace").toFile()
        try {
            val target = directory.resolve("installed.pdf").apply { writeText("old") }
            val partial = directory.resolve("missing.part")

            val result = replaceDownloadedArtifact(target, partial)

            assertFalse(result.installed)
            assertTrue(result.artifactsChanged)
            assertFalse(target.exists())
            assertFalse(partial.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun successful_replacement_reports_install_and_artifact_change() {
        val directory = Files.createTempDirectory("medos-book-replace").toFile()
        try {
            val target = directory.resolve("installed.pdf").apply { writeText("old") }
            val partial = directory.resolve("installed.pdf.part").apply { writeText("new") }

            val result = replaceDownloadedArtifact(target, partial)

            assertTrue(result.installed)
            assertTrue(result.artifactsChanged)
            assertTrue(target.readText() == "new")
            assertFalse(partial.exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
