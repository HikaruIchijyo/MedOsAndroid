package com.example.myapplication.data

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** In-memory source/index fixtures; never touches an installed data pack. */
@RunWith(AndroidJUnit4::class)
class FirstAidFts4AndroidTest {
    @Test
    fun multiword_fts4_requires_both_prefixes_before_relaxing_to_either() {
        fixture().use { db ->
            insert(db, 7, "both", "Behçet disease", "arteritis", "2026")
            insert(db, 19, "first-only", "Behçet disease", "ulcers", "2026")
            insert(db, 25, "second-only", "Arteritis", "vascular", "2026")
            db.execSQL("INSERT INTO firstaid_fts(firstaid_fts) VALUES('rebuild')")
            val source = AndroidFirstAidIndexDataSource { db }
            val query = MedicalQueryNormalizer().normalized("behcet arterit")

            // LIKE cannot fold Behçet to behcet: the strict hit proves FTS ran,
            // and the relaxed set proves the explicit OR branch still works.
            assertEquals(listOf("both"), source.searchRows(query, 10, true).rows.map { it.headingId })
            assertEquals(
                setOf("both", "first-only", "second-only"),
                source.searchRows(query, 10, false).rows.map { it.headingId }.toSet(),
            )
        }
    }

    @Test
    fun fts4_matches_folded_medical_terms_and_preserves_the_exact_region() {
        fixture().use { db ->
            insert(db, 7, "42", "Behçet disease", "vasculitis", "2026")
            insert(db, 19, "42", "Behçet disease", "older edition", "2025")
            db.execSQL("INSERT INTO firstaid_fts(firstaid_fts) VALUES('rebuild')")

            val read = AndroidFirstAidIndexDataSource { db }.searchRows(
                MedicalQueryNormalizer().normalized("behcet"), 10,
            )

            assertEquals(FirstAidAvailability.READY, read.availability)
            assertEquals(listOf("42"), read.rows.map { it.headingId })
            assertEquals("2026", read.rows.single().edition)
            assertEquals("USMLE/First Aid 2026.pdf", read.rows.single().bookId)
            assertEquals(12, read.rows.single().page)
            assertEquals(PdfRegionPoints(1f, 2f, 90f, 80f), read.rows.single().coordinates)
        }
    }

    @Test
    fun empty_fts4_accelerator_falls_back_to_installed_region_text() {
        fixture().use { db ->
            insert(db, 7, "42", "Sepsis", "infection", "2026")

            val read = AndroidFirstAidIndexDataSource { db }.searchRows(
                MedicalQueryNormalizer().normalized("sepsis"), 10,
            )

            assertEquals(listOf("42"), read.rows.map { it.headingId })
        }
    }

    private fun fixture(): SQLiteDatabase = SQLiteDatabase.create(null).apply {
        execSQL("""CREATE TABLE firstaid_regions(
            id INTEGER PRIMARY KEY, heading_id TEXT, book_id TEXT, page INTEGER, page_end INTEGER,
            x0 REAL, y0 REAL, x1 REAL, y1 REAL, title TEXT, hierarchy TEXT, body_text TEXT,
            keywords TEXT, edition TEXT)""".trimIndent())
        execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
        execSQL("INSERT INTO meta VALUES('edition','2026')")
        execSQL("""CREATE VIRTUAL TABLE firstaid_fts USING fts4(
            title,hierarchy,body_text,keywords,content='firstaid_regions',tokenize=unicode61)""".trimIndent())
    }

    private fun insert(db: SQLiteDatabase, id: Int, heading: String, title: String, body: String, edition: String) {
        db.execSQL(
            "INSERT INTO firstaid_regions VALUES(?,?,?,12,13,1,2,90,80,?,'Rheumatology',?,'',?)",
            arrayOf(id, heading, "USMLE/First Aid 2026.pdf", title, body, edition),
        )
    }
}
