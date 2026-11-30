package com.example.myapplication.ui

import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.runtime.mutableStateOf
import com.example.myapplication.data.FirstAidAvailability
import com.example.myapplication.data.AndroidFirstAidIndexDataSource
import com.example.myapplication.data.FirstAidDiagnostics
import com.example.myapplication.data.FirstAidHit
import com.example.myapplication.data.FirstAidLookupResponse
import com.example.myapplication.data.FirstAidSearchResponse
import com.example.myapplication.data.MedicalQueryNormalizer
import com.example.myapplication.ui.theme.MyApplicationTheme
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FirstAidSearchTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun disk_search_waits_for_debounce_and_result_exposes_hierarchy_snippet_and_page() {
        val gateway = FakeFirstAidGateway()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                FirstAidScreen(
                    initialHeadingId = null,
                    onOpenPdf = { _, _ -> },
                    gateway = gateway,
                )
            }
        }

        compose.onNodeWithTag(FirstAidTestTags.Query).performTextInput("nephrotic")
        compose.mainClock.advanceTimeBy(219)
        assertTrue(gateway.queries.none { it == "nephrotic" })
        compose.mainClock.advanceTimeBy(1)
        compose.waitForTag(FirstAidTestTags.result("fa-nephrotic"))
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(
                "Heavy proteinuria",
                substring = true,
                useUnmergedTree = true,
            ).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithTag(FirstAidTestTags.result("fa-nephrotic"))
            .assertIsDisplayed()
        compose.onNodeWithText(
            "Renal > Glomerular disease",
            useUnmergedTree = true,
        ).assertIsDisplayed()
        compose.onNodeWithText(
            "Heavy proteinuria",
            substring = true,
            useUnmergedTree = true,
        ).assertIsDisplayed()
        compose.onNodeWithText(
            "Page 42",
            substring = true,
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    fun exact_pdf_diagnostic_is_not_rendered_as_an_empty_result_message() {
        val gateway = FakeFirstAidGateway(
            response = FirstAidSearchResponse(
                emptyList(),
                FirstAidDiagnostics(
                    FirstAidAvailability.PDF_MISSING,
                    "The indexed First Aid PDF is missing.",
                    skippedMissingPdf = 1,
                ),
            ),
        )
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                FirstAidScreen(
                    initialHeadingId = null,
                    onOpenPdf = { _, _ -> },
                    gateway = gateway,
                    initialQuery = "asthma",
                )
            }
        }

        compose.waitForTag(FirstAidTestTags.Diagnostic)
        compose.onNodeWithTag(FirstAidTestTags.Diagnostic)
            .assertIsDisplayed()
            .assertTextContains("PDF is missing", substring = true)
        compose.onNodeWithText(
            "The indexed First Aid PDF is missing.",
            useUnmergedTree = true,
        ).assertIsDisplayed()
        compose.onNodeWithText("No First Aid headings found").assertDoesNotExist()
    }

    @Test
    fun partial_integrity_warning_is_visible_without_hiding_valid_results() {
        val hit = FakeFirstAidGateway().defaultHit()
        val gateway = FakeFirstAidGateway(
            FirstAidSearchResponse(
                listOf(hit),
                FirstAidDiagnostics(
                    availability = FirstAidAvailability.READY,
                    message = "Some First Aid headings were skipped: 1 invalid region.",
                    skippedInvalidRegion = 1,
                ),
            ),
        )
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                FirstAidScreen(null, onOpenPdf = { _, _ -> }, gateway = gateway, initialQuery = "nephrotic")
            }
        }

        compose.waitForTag(FirstAidTestTags.IntegrityWarning)
        compose.waitForTag(FirstAidTestTags.result(hit.headingId))
        compose.onNodeWithTag(FirstAidTestTags.IntegrityWarning)
            .assertIsDisplayed()
            .assertTextContains("1 invalid", substring = true)
        compose.onNodeWithText(
            "Some First Aid headings were skipped: 1 invalid region.",
            useUnmergedTree = true,
        ).assertIsDisplayed()
        compose.onNodeWithTag(FirstAidTestTags.result(hit.headingId)).assertIsDisplayed()
    }

    @Test
    fun relaxed_first_aid_matches_are_explained_without_hiding_results() {
        val hit = FakeFirstAidGateway().defaultHit()
        val gateway = FakeFirstAidGateway(
            FirstAidSearchResponse(hits = listOf(hit), broadenedMatch = true),
        )
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                FirstAidScreen(null, onOpenPdf = { _, _ -> }, gateway = gateway, initialQuery = "nephrotic syndrome")
            }
        }

        compose.waitForTag(FirstAidTestTags.BroadenedMatch)
        compose.onNodeWithTag(FirstAidTestTags.BroadenedMatch)
            .assertTextContains("broader", substring = true)
        compose.waitForTag(FirstAidTestTags.result(hit.headingId))
    }

    @Test
    fun heading_navigation_resolves_once_and_opens_the_verified_pdf_page() {
        val consumed = AtomicInteger()
        val opened = AtomicReference<Pair<String?, Int?>>()
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                FirstAidScreen(
                    initialHeadingId = "fa-nephrotic",
                    onOpenPdf = { path, page -> opened.set(path to page) },
                    gateway = FakeFirstAidGateway(),
                    onInitialHeadingConsumed = { consumed.incrementAndGet() },
                )
            }
        }

        compose.waitForText("Open verified PDF · page 42")
        compose.waitUntil(5_000) {
            compose.onNodeWithText("Open verified PDF · page 42").isDisplayed()
        }
        compose.onNodeWithText("Open verified PDF · page 42").assertIsDisplayed().performClick()

        compose.runOnIdle {
            assertTrue(consumed.get() == 1)
            assertTrue(opened.get() == "/fixture/First Aid.pdf" to 42)
        }
    }

    @Test
    fun canonical_schema_requires_identity_book_page_edition_and_a_complete_coordinate_quartet() {
        SQLiteDatabase.create(null).use { db ->
            db.execSQL(
                """CREATE TABLE firstaid_regions(
                    id INTEGER PRIMARY KEY, heading_id TEXT, book_id TEXT, page INTEGER,
                    edition TEXT, title TEXT, x0 REAL
                )""".trimIndent(),
            )
            val read = AndroidFirstAidIndexDataSource { db }.searchRows(
                MedicalQueryNormalizer().normalized("shock"),
                20,
            )

            assertTrue(read.rows.isEmpty())
            assertTrue(read.availability == FirstAidAvailability.SCHEMA_UNSUPPORTED)
        }
    }

    @Test
    fun legacy_projection_reads_the_stable_id_page_and_meta_book() {
        SQLiteDatabase.create(null).use { db ->
            db.execSQL("CREATE TABLE headings(id TEXT PRIMARY KEY, title TEXT, page INTEGER)")
            db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
            db.execSQL("INSERT INTO meta(key,value) VALUES('book_id','legacy/First Aid.pdf')")
            db.execSQL("INSERT INTO headings(id,title,page) VALUES('legacy-shock','Shock',17)")

            val read = AndroidFirstAidIndexDataSource { db }.searchRows(
                MedicalQueryNormalizer().normalized("shock"),
                20,
            )

            assertTrue(read.availability == FirstAidAvailability.READY)
            assertTrue(read.rows.single().headingId == "legacy-shock")
            assertTrue(read.rows.single().bookId == "legacy/First Aid.pdf")
            assertTrue(read.rows.single().page == 17)
        }
    }

    @Test
    fun broken_fts_falls_back_to_sql_relevance_before_the_bounded_candidate_limit() {
        SQLiteDatabase.create(null).use { db ->
            db.execSQL(
                """CREATE TABLE firstaid_regions(
                    id INTEGER PRIMARY KEY, heading_id TEXT, book_id TEXT, page INTEGER,
                    page_end INTEGER, edition TEXT, title TEXT, hierarchy TEXT, body_text TEXT,
                    keywords TEXT, x0 REAL, y0 REAL, x1 REAL, y1 REAL
                )""".trimIndent(),
            )
            db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
            db.execSQL("INSERT INTO meta(key,value) VALUES('edition','2026')")
            // Deliberately not an FTS virtual table: MATCH fails and must fall back safely.
            db.execSQL("CREATE TABLE firstaid_fts(title TEXT, hierarchy TEXT, body_text TEXT, keywords TEXT)")
            db.beginTransaction()
            try {
                repeat(240) { index ->
                    db.execSQL(
                        """INSERT INTO firstaid_regions(
                            heading_id,book_id,page,page_end,edition,title,hierarchy,body_text,keywords
                        ) VALUES(?,?,?,?,?,?,?,?,?)""".trimIndent(),
                        arrayOf<Any?>("weak-$index", "First Aid.pdf", index + 1, index + 1, "2026", "Review $index", "", "sepsis", ""),
                    )
                }
                db.execSQL(
                    """INSERT INTO firstaid_regions(
                        heading_id,book_id,page,page_end,edition,title,hierarchy,body_text,keywords
                    ) VALUES(?,?,?,?,?,?,?,?,?)""".trimIndent(),
                    arrayOf<Any?>("exact", "First Aid.pdf", 500, 500, "2026", "Sepsis", "", "", ""),
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }

            val read = AndroidFirstAidIndexDataSource { db }.searchRows(
                MedicalQueryNormalizer().normalized("sepsis"),
                240,
            )

            assertTrue(read.availability == FirstAidAvailability.READY)
            assertTrue(read.rows.any { it.headingId == "exact" })
            assertTrue(read.rows.size <= 240)
        }
    }

    @Test
    fun platform_fts4_schema_ranks_source_titles_before_bounded_truncation() {
        SQLiteDatabase.create(null).use { db ->
            db.execSQL(
                """CREATE TABLE firstaid_regions(
                    id INTEGER PRIMARY KEY, heading_id TEXT, book_id TEXT, page INTEGER,
                    page_end INTEGER, edition TEXT, title TEXT, hierarchy TEXT, body_text TEXT,
                    keywords TEXT, x0 REAL, y0 REAL, x1 REAL, y1 REAL
                )""".trimIndent(),
            )
            db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
            db.execSQL("INSERT INTO meta(key,value) VALUES('edition','2026')")
            db.execSQL("CREATE VIRTUAL TABLE firstaid_fts USING fts4(title,hierarchy,body_text,keywords)")
            db.beginTransaction()
            try {
                repeat(240) { index ->
                    val rowId = index + 1
                    db.execSQL(
                        """INSERT INTO firstaid_regions(
                            id,heading_id,book_id,page,page_end,edition,title,hierarchy,body_text,keywords
                        ) VALUES(?,?,?,?,?,?,?,?,?,?)""".trimIndent(),
                        arrayOf<Any?>(rowId, "weak-$index", "First Aid.pdf", rowId, rowId, "2026", "Review $index", "", "sepsis", ""),
                    )
                    db.execSQL(
                        "INSERT INTO firstaid_fts(rowid,title,hierarchy,body_text,keywords) VALUES(?,?,?,?,?)",
                        arrayOf<Any?>(rowId, "sepsis", "", "", ""),
                    )
                }
                db.execSQL(
                    """INSERT INTO firstaid_regions(
                        id,heading_id,book_id,page,page_end,edition,title,hierarchy,body_text,keywords
                    ) VALUES(?,?,?,?,?,?,?,?,?,?)""".trimIndent(),
                    arrayOf<Any?>(241, "exact", "First Aid.pdf", 500, 500, "2026", "Sepsis", "", "", ""),
                )
                // This row matches successfully but is weaker in FTS because the term is body-only.
                db.execSQL(
                    "INSERT INTO firstaid_fts(rowid,title,hierarchy,body_text,keywords) VALUES(?,?,?,?,?)",
                    arrayOf<Any?>(241, "", "", "sepsis", ""),
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }

            val read = AndroidFirstAidIndexDataSource { db }.searchRows(
                MedicalQueryNormalizer().normalized("sepsis"),
                240,
            )

            assertTrue(read.availability == FirstAidAvailability.READY)
            assertTrue(read.rows.size == 240)
            assertTrue(read.rows.first().headingId == "exact")
        }
    }

    @Test
    fun a_cancelled_search_cannot_replace_the_newer_query_generation() {
        val gateway = DelayedFirstAidGateway()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                FirstAidScreen(null, onOpenPdf = { _, _ -> }, gateway = gateway)
            }
        }

        compose.onNodeWithTag(FirstAidTestTags.Query).performTextInput("old")
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(220)
        compose.waitUntil(5_000) { gateway.queries.contains("old") }
        compose.onNodeWithTag(FirstAidTestTags.Query).performTextReplacement("new")
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(220)
        compose.waitUntil(5_000) { gateway.queries.contains("new") }
        compose.mainClock.autoAdvance = true
        compose.waitForTag(FirstAidTestTags.result("new"))

        compose.onNodeWithTag(FirstAidTestTags.result("new")).assertIsDisplayed()
        compose.onNodeWithTag(FirstAidTestTags.result("old")).assertDoesNotExist()
    }

    @Test
    fun replacing_an_initial_heading_consumes_only_the_latest_lookup() {
        val gateway = DelayedFirstAidGateway()
        val heading = mutableStateOf<String?>("old")
        val consumed = AtomicInteger()
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                FirstAidScreen(
                    initialHeadingId = heading.value,
                    onOpenPdf = { _, _ -> },
                    gateway = gateway,
                    onInitialHeadingConsumed = { consumed.incrementAndGet() },
                )
            }
        }
        compose.waitUntil(5_000) { gateway.headingLookups.contains("old") }

        compose.runOnIdle { heading.value = "new" }
        compose.waitForText("New heading")

        compose.onNodeWithText("New heading").assertIsDisplayed()
        compose.runOnIdle { assertTrue(consumed.get() == 1) }
    }

    private class FakeFirstAidGateway(
        private val response: FirstAidSearchResponse = FirstAidSearchResponse(
            listOf(
                FirstAidHit(
                    headingId = "fa-nephrotic",
                    edition = "2026",
                    bookId = "USMLE/First Aid 2026.pdf",
                    verifiedPdfPath = "/fixture/First Aid.pdf",
                    page = 42,
                    pageEnd = 42,
                    coordinates = null,
                    title = "Nephrotic syndrome",
                    hierarchy = "Renal > Glomerular disease",
                    snippet = "Heavy proteinuria with edema and hyperlipidemia.",
                    rankScore = 1_000.0,
                ),
            ),
        ),
    ) : FirstAidGateway {
        val queries = CopyOnWriteArrayList<String>()

        override suspend fun search(query: String, limit: Int): FirstAidSearchResponse {
            queries += query
            return response
        }

        override suspend fun findByHeadingId(headingId: String): FirstAidLookupResponse =
            FirstAidLookupResponse(response.hits.firstOrNull { it.headingId == headingId }, response.diagnostics)

        fun defaultHit(): FirstAidHit = response.hits.single()
    }

    private class DelayedFirstAidGateway : FirstAidGateway {
        val queries = CopyOnWriteArrayList<String>()
        val headingLookups = CopyOnWriteArrayList<String>()
        private val neverCompletes = CompletableDeferred<Unit>()

        override suspend fun search(query: String, limit: Int): FirstAidSearchResponse {
            queries += query
            if (query == "old") neverCompletes.await()
            return FirstAidSearchResponse(listOf(hit(query, "${query.replaceFirstChar(Char::uppercase)} heading")))
        }

        override suspend fun findByHeadingId(headingId: String): FirstAidLookupResponse {
            headingLookups += headingId
            if (headingId == "old") neverCompletes.await()
            return FirstAidLookupResponse(hit(headingId, "${headingId.replaceFirstChar(Char::uppercase)} heading"))
        }

        private fun hit(id: String, title: String) = FirstAidHit(
            headingId = id,
            edition = "2026",
            bookId = "First Aid.pdf",
            verifiedPdfPath = "/fixture/First Aid.pdf",
            page = 42,
            pageEnd = 42,
            coordinates = null,
            title = title,
            hierarchy = "Systems",
            snippet = "$title summary",
            rankScore = 1_000.0,
        )
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.waitForTag(tag: String) {
        waitUntil(5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.waitForText(text: String) {
        waitUntil(5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}
