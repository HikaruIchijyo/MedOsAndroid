package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DataImporterRefreshTest {
    private lateinit var root: File
    private lateinit var context: Context

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        root = File(base.cacheDir, "data-import-refresh-${java.lang.System.nanoTime()}").apply { mkdirs() }
        context = IsolatedDataContext(base, root)
        DatabaseManager.closeAll()
        SearchService.invalidateCaches()
    }

    @After
    fun tearDown() {
        DatabaseManager.closeAll()
        SearchService.invalidateCaches()
        root.deleteRecursively()
    }

    @Test
    fun replacement_closes_old_database_handle_and_next_query_reads_new_file() = runBlocking {
        val installed = File(root, "data/search/global_search.sqlite")
        createMarkerDatabase(installed, "old")
        assertEquals("old", marker(DatabaseManager.getGlobalSearchDb(context)!!))

        val replacement = File(root, "replacement.sqlite")
        createMarkerDatabase(replacement, "new")
        val zip = File(root, "search-update.zip")
        createZip(zip, mapOf("data/search/global_search.sqlite" to replacement))

        val result = DataImporter.importZip(context, Uri.fromFile(zip)) {}

        assertTrue(result.isSuccess)
        assertEquals("new", marker(DatabaseManager.getGlobalSearchDb(context)!!))
    }

    @Test
    fun same_generation_catalog_replacement_is_visible_without_process_restart() = runBlocking {
        val catalog = File(root, "data/calculators/mdcalc-live-catalog.compact.json")
        val oldJson = catalogJson("Alpha score")
        val newJson = catalogJson("Bravo score")
        assertEquals(oldJson.length, newJson.length)
        catalog.parentFile?.mkdirs()
        catalog.writeText(oldJson)
        val stableStamp = 1_700_000_000_000L
        assertTrue(catalog.setLastModified(stableStamp))

        val backend = LocalArtifactSearchBackend(AndroidLocalArtifactGateway(context))
        assertEquals(listOf("Alpha score"), backend.query(calcRequest("alpha")).map { it.result.title })

        val replacement = File(root, "replacement-catalog.json").apply { writeText(newJson) }
        val zip = File(root, "catalog-update.zip")
        createZip(zip, mapOf("data/calculators/mdcalc-live-catalog.compact.json" to replacement))
        assertTrue(DataImporter.importZip(context, Uri.fromFile(zip)) {}.isSuccess)
        assertTrue(catalog.setLastModified(stableStamp))

        assertEquals(listOf("Bravo score"), backend.query(calcRequest("bravo")).map { it.result.title })
    }

    private fun calcRequest(query: String): BackendSearchRequest {
        val tokens = SearchRanking.tokens(query)
        return BackendSearchRequest(
            source = SearchSource.CALC,
            tokens = tokens,
            matchExpression = SearchRanking.ftsExpression(tokens, requireAllTokens = true),
            candidateLimit = 10,
            requireAllTokens = true,
        )
    }

    private fun createMarkerDatabase(file: File, value: String) {
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE marker(value TEXT NOT NULL)")
            db.execSQL("INSERT INTO marker(value) VALUES (?)", arrayOf(value))
        }
    }

    private fun marker(db: SQLiteDatabase): String =
        db.rawQuery("SELECT value FROM marker", null).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getString(0)
        }

    private fun createZip(zip: File, entries: Map<String, File>) {
        ZipOutputStream(zip.outputStream()).use { out ->
            entries.forEach { (name, source) ->
                out.putNextEntry(ZipEntry(name))
                source.inputStream().use { it.copyTo(out) }
                out.closeEntry()
            }
        }
    }

    private fun catalogJson(title: String): String =
        """{"calculators":[{"id":"one","title":"$title","shortDescription":"Local score"}]}"""

    private class IsolatedDataContext(
        base: Context,
        private val externalRoot: File,
    ) : ContextWrapper(base) {
        override fun getExternalFilesDir(type: String?): File = externalRoot
        override fun getFilesDir(): File = File(externalRoot, "internal").apply { mkdirs() }
    }
}
