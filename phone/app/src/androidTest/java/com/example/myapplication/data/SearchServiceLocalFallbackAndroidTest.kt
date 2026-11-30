package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchServiceLocalFallbackAndroidTest {
    private lateinit var root: File
    private lateinit var context: Context

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        root = File(base.cacheDir, "local-search-${java.lang.System.nanoTime()}").apply { mkdirs() }
        context = IsolatedDataContext(base, root)
        DatabaseManager.invalidateArtifactState()
    }

    @After
    fun tearDown() {
        DatabaseManager.invalidateArtifactState()
        root.deleteRecursively()
    }

    @Test
    fun missing_global_index_uses_installed_amboss_titles() {
        createAmbossDatabase(id = 1, title = "Asthma")

        val response = SearchService.search(
            context,
            SearchRequest("asthma", setOf(SearchSource.AMBOSS), mode = SearchMode.SOURCE),
        )

        assertEquals(listOf("1"), response.flat.map { it.id })
        assertTrue(response.diagnostics.failedSources.isEmpty())
    }

    @Test
    fun stale_global_schema_uses_local_without_failure_warning() {
        createAmbossDatabase(id = 2, title = "Pneumonia")
        database("data/search/global_search.sqlite").use { db ->
            db.execSQL("CREATE TABLE legacy_search(term TEXT)")
        }
        DatabaseManager.invalidateArtifactState()

        val response = SearchService.search(
            context,
            SearchRequest("pneumonia", setOf(SearchSource.AMBOSS), mode = SearchMode.SOURCE),
        )

        assertEquals(listOf("2"), response.flat.map { it.id })
        assertTrue(response.diagnostics.failedSources.isEmpty())
    }

    @Test
    fun stale_index_row_is_rejected_and_installed_route_replaces_it() {
        createAmbossDatabase(id = 3, title = "Sepsis")
        createGlobalIndexRow(externalId = "999", title = "Sepsis")
        DatabaseManager.invalidateArtifactState()

        val response = SearchService.search(
            context,
            SearchRequest("sepsis", setOf(SearchSource.AMBOSS), mode = SearchMode.SOURCE),
        )

        assertEquals(listOf("3"), response.flat.map { it.id })
        assertTrue(response.diagnostics.failedSources.isEmpty())
    }

    @Test
    fun android_fts4_body_match_uses_the_accelerator_without_a_local_title_match() {
        createAmbossDatabase(id = 4, title = "Acute coronary syndromes")
        createGlobalIndexRow(
            externalId = "4",
            title = "Acute coronary syndromes",
            searchText = "myocardial infarction diagnosis management",
        )
        DatabaseManager.invalidateArtifactState()

        val response = SearchService.search(
            context,
            SearchRequest("myocardial infarction", setOf(SearchSource.AMBOSS), mode = SearchMode.SOURCE),
        )

        assertEquals(listOf("4"), response.flat.map { it.id })
        assertTrue(response.diagnostics.failedSources.isEmpty())
    }

    @Test
    fun broken_fts4_does_not_discard_a_valid_indexed_title_alias() {
        createAmbossDatabase(id = 4, title = "Acute coronary syndromes")
        createGlobalIndexRow(externalId = "4", title = "Myocardial infarction")
        database("data/search/global_search.sqlite").use { db ->
            db.execSQL("UPDATE entries_fts_segdir SET root = X'FFFF'")
        }
        DatabaseManager.invalidateArtifactState()

        val response = SearchService.search(
            context,
            SearchRequest("myocardial infarction", setOf(SearchSource.AMBOSS), mode = SearchMode.SOURCE),
        )

        assertEquals(listOf("4"), response.flat.map { it.id })
        assertTrue(response.diagnostics.failedSources.isEmpty())
    }

    @Test
    fun data_context_override_never_probes_the_real_installed_pack() {
        val allowed = setOf(File(root, "data"), File(root, "internal/data"))

        assertEquals(allowed, DatabaseManager.dataDirectories(context).toSet())
    }

    @Test
    fun one_corrupt_qbank_does_not_erase_a_readable_discovered_bank() {
        database("data/qbank/good/good.db").use { db ->
            db.execSQL(
                """
                CREATE TABLE Questions(
                    id INTEGER PRIMARY KEY,
                    title TEXT,
                    question TEXT,
                    subId INTEGER,
                    sysId INTEGER
                )
                """.trimIndent(),
            )
            db.execSQL(
                "INSERT INTO Questions(id, title, question) VALUES (1, 'Sepsis question', 'sepsis shock')",
            )
        }
        File(root, "data/qbank/bad/bad.db").apply {
            parentFile?.mkdirs()
            writeText("not a sqlite database")
        }
        DatabaseManager.invalidateArtifactState()
        val backend = LocalArtifactSearchBackend(AndroidLocalArtifactGateway(context))
        val tokens = SearchRanking.tokens("sepsis")

        val candidates = backend.query(
            BackendSearchRequest(
                source = SearchSource.QBANK,
                tokens = tokens,
                matchExpression = SearchRanking.ftsExpression(tokens, requireAllTokens = true),
                candidateLimit = 10,
                requireAllTokens = true,
            ),
        )

        assertEquals(listOf("good:1"), candidates.map { it.result.id })
    }

    @Test
    fun missing_custom_qbank_never_reuses_an_installed_step2_database() {
        database("data/qbank/step2/step2.db").use { db ->
            db.execSQL("CREATE TABLE Questions(id INTEGER PRIMARY KEY, title TEXT)")
            db.execSQL("INSERT INTO Questions(id, title) VALUES (1, 'Sepsis question')")
        }
        DatabaseManager.invalidateArtifactState()

        assertEquals(null, DatabaseManager.getQbankDb(context, "future-bank"))
    }

    @Test
    fun local_search_includes_banks_beyond_the_first_sixteen() {
        repeat(17) { index ->
            database("data/qbank/bank${index.toString().padStart(2, '0')}/questions.db").use { db ->
                db.execSQL("CREATE TABLE Questions(id INTEGER PRIMARY KEY, title TEXT)")
                val title = if (index == 16) "Sepsis treatment" else "Unrelated topic"
                db.execSQL("INSERT INTO Questions(id, title) VALUES (1, ?)", arrayOf(title))
            }
        }
        DatabaseManager.invalidateArtifactState()
        val backend = LocalArtifactSearchBackend(AndroidLocalArtifactGateway(context))

        val rows = backend.query(localRequest(SearchSource.QBANK, "sepsis"))

        assertEquals(listOf("bank16:1"), rows.map { it.result.id })
    }

    @Test
    fun document_library_toc_orphans_are_not_returned_as_openable_articles() {
        database("data/amboss/amboss.db").use { db ->
            db.execSQL("CREATE TABLE Docs(id INTEGER PRIMARY KEY, title TEXT, doc TEXT)")
            db.execSQL("CREATE TABLE TOC(id INTEGER PRIMARY KEY, name TEXT, docId INTEGER, section TEXT)")
            db.execSQL("INSERT INTO TOC(id, name, docId, section) VALUES (1, 'Asthma', 999, 'Pulmonary')")
        }
        DatabaseManager.invalidateArtifactState()
        val backend = LocalArtifactSearchBackend(AndroidLocalArtifactGateway(context))

        assertTrue(backend.query(localRequest(SearchSource.AMBOSS, "asthma")).isEmpty())
    }

    @Test
    fun utd_title_rows_require_matching_reader_content() {
        database("data/uptodate/unidex.en.sqlite").use { db ->
            db.execSQL("CREATE TABLE topic(topic_id INTEGER PRIMARY KEY, title TEXT NOT NULL)")
            db.execSQL("INSERT INTO topic(topic_id, title) VALUES (1, 'Asthma stale'), (2, 'Asthma treatment')")
        }
        database("data/uptodate/utd_content.db").use { db ->
            db.execSQL("CREATE TABLE topic_content(id INTEGER PRIMARY KEY, content TEXT NOT NULL)")
            db.execSQL("INSERT INTO topic_content(id, content) VALUES (2, '{}')")
        }
        DatabaseManager.invalidateArtifactState()
        val backend = LocalArtifactSearchBackend(AndroidLocalArtifactGateway(context))

        val rows = backend.query(localRequest(SearchSource.UTD, "asthma"))

        assertEquals(listOf("2"), rows.map { it.result.id })
    }

    @Test
    fun document_library_rows_without_reader_payload_are_not_returned() {
        database("data/amboss/amboss.db").use { db ->
            db.execSQL("CREATE TABLE Docs(id INTEGER PRIMARY KEY, title TEXT, doc TEXT)")
            db.execSQL("INSERT INTO Docs(id, title, doc) VALUES (1, 'Asthma', '')")
        }
        DatabaseManager.invalidateArtifactState()
        val backend = LocalArtifactSearchBackend(AndroidLocalArtifactGateway(context))

        assertTrue(backend.query(localRequest(SearchSource.AMBOSS, "asthma")).isEmpty())
    }

    @Test
    fun stale_chapter_schema_does_not_discard_installed_book_title_hits() {
        File(root, "data/library/books/Cardiology.pdf").apply {
            parentFile?.mkdirs()
            writeText("pdf")
        }
        database("data/library/book_chapter_index.sqlite").use { db ->
            db.execSQL("CREATE TABLE books(id TEXT PRIMARY KEY, title TEXT, path TEXT)")
            db.execSQL("CREATE TABLE headings(book_id TEXT, title TEXT, page INTEGER)")
            db.execSQL("INSERT INTO books(id, title, path) VALUES ('Cardiology.pdf', 'Cardiology', 'stale')")
            db.execSQL("INSERT INTO headings(book_id, title, page) VALUES ('Cardiology.pdf', 'Asthma', 10)")
        }
        DatabaseManager.invalidateArtifactState()
        val backend = LocalArtifactSearchBackend(AndroidLocalArtifactGateway(context))

        val rows = backend.query(localRequest(SearchSource.BOOKS, "cardiology"))

        assertEquals(1, rows.size)
        assertTrue(rows.single().result.id.endsWith("Cardiology.pdf"))
    }

    @Test
    fun chapter_routes_use_exact_relative_book_id_when_filenames_repeat() {
        File(root, "data/library/books/Cardiology/guide.pdf").apply {
            parentFile?.mkdirs()
            writeText("cardiology")
        }
        File(root, "data/library/books/Surgery/guide.pdf").apply {
            parentFile?.mkdirs()
            writeText("surgery")
        }
        database("data/library/book_chapter_index.sqlite").use { db ->
            db.execSQL("CREATE TABLE books(id TEXT PRIMARY KEY, title TEXT, path TEXT)")
            db.execSQL(
                "CREATE TABLE headings(book_id TEXT, title TEXT, page INTEGER, depth INTEGER, position INTEGER)",
            )
            db.execSQL("INSERT INTO books(id, title, path) VALUES ('Surgery/guide.pdf', 'Surgery', 'stale')")
            db.execSQL(
                "INSERT INTO headings(book_id, title, page, depth, position) " +
                    "VALUES ('Surgery/guide.pdf', 'Appendectomy', 12, 1, 1)",
            )
        }
        DatabaseManager.invalidateArtifactState()
        val backend = LocalArtifactSearchBackend(AndroidLocalArtifactGateway(context))

        val row = backend.query(localRequest(SearchSource.BOOKS, "appendectomy")).single()

        assertTrue(row.result.id.replace('\\', '/').contains("/Surgery/guide.pdf?page=12"))
    }

    @Test
    fun stale_drug_schema_never_emits_a_dead_monograph_route() {
        database("data/drugs/drug_reference.sqlite").use { db ->
            db.execSQL("CREATE TABLE drug_quick_info(drug_id INTEGER PRIMARY KEY, generic_name TEXT)")
            db.execSQL("INSERT INTO drug_quick_info(drug_id, generic_name) VALUES (1, 'Vancomycin')")
        }
        DatabaseManager.invalidateArtifactState()
        val backend = LocalArtifactSearchBackend(AndroidLocalArtifactGateway(context))

        val rows = runCatching {
            backend.query(localRequest(SearchSource.DRUGS, "vancomycin"))
        }.getOrDefault(emptyList())

        assertTrue(rows.isEmpty())
    }

    @Test
    fun stale_disease_schema_never_emits_a_dead_disease_route() {
        database("data/cliniccons/cliniccons_disease_reference.sqlite").use { db ->
            db.execSQL("CREATE TABLE diseases(document_id TEXT PRIMARY KEY, disease_name TEXT)")
            db.execSQL("INSERT INTO diseases(document_id, disease_name) VALUES ('1', 'Asthma')")
        }
        DatabaseManager.invalidateArtifactState()
        val backend = LocalArtifactSearchBackend(AndroidLocalArtifactGateway(context))

        val rows = runCatching {
            backend.query(localRequest(SearchSource.DISEASES, "asthma"))
        }.getOrDefault(emptyList())

        assertTrue(rows.isEmpty())
    }

    private fun createAmbossDatabase(id: Int, title: String) {
        database("data/amboss/amboss.db").use { db ->
            db.execSQL("CREATE TABLE Docs(id INTEGER PRIMARY KEY, title TEXT, doc TEXT)")
            db.execSQL(
                "INSERT INTO Docs(id, title, doc) VALUES (?, ?, ?)",
                arrayOf<Any>(id, title, "<h1>$title</h1>"),
            )
        }
        DatabaseManager.invalidateArtifactState()
    }

    private fun localRequest(source: SearchSource, query: String): BackendSearchRequest {
        val tokens = SearchRanking.tokens(query)
        return BackendSearchRequest(
            source = source,
            tokens = tokens,
            matchExpression = SearchRanking.ftsExpression(tokens, requireAllTokens = true),
            candidateLimit = 10,
            requireAllTokens = true,
        )
    }

    private fun createGlobalIndexRow(
        externalId: String,
        title: String,
        searchText: String = title,
    ) {
        database("data/search/global_search.sqlite").use { db ->
            db.execSQL(
                """
                CREATE TABLE entries(
                    id INTEGER PRIMARY KEY,
                    source TEXT NOT NULL,
                    kind TEXT NOT NULL,
                    external_id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    title_norm TEXT NOT NULL,
                    subtitle TEXT NOT NULL,
                    href TEXT NOT NULL,
                    search_text TEXT NOT NULL,
                    preview_json TEXT NOT NULL DEFAULT '',
                    weight REAL NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE VIRTUAL TABLE entries_fts USING fts4(
                    title, subtitle, search_text
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO entries(
                    id, source, kind, external_id, title, title_norm,
                    subtitle, href, search_text, preview_json, weight
                ) VALUES (1, 'amboss', 'article', ?, ?, ?, 'AMBOSS', '', ?, '', 0)
                """.trimIndent(),
                arrayOf(externalId, title, title.lowercase(), searchText),
            )
            db.execSQL(
                "INSERT INTO entries_fts(docid, title, subtitle, search_text) VALUES (1, ?, 'AMBOSS', ?)",
                arrayOf<Any>(title, searchText),
            )
        }
    }

    private fun database(relativePath: String): SQLiteDatabase {
        val file = File(root, relativePath)
        file.parentFile?.mkdirs()
        return SQLiteDatabase.openOrCreateDatabase(file, null)
    }

    private class IsolatedDataContext(
        base: Context,
        private val externalRoot: File,
    ) : ContextWrapper(base) {
        override fun getExternalFilesDir(type: String?): File = externalRoot
        override fun getFilesDir(): File = File(externalRoot, "internal").apply { mkdirs() }
    }
}
