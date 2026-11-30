package com.example.myapplication.data

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.system.measureTimeMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Optional release-device gate; skipped unless the generated phone index and AMBOSS are installed. */
@RunWith(AndroidJUnit4::class)
class RealPhoneSearchIndexAndroidTest {
    /** Diagnostic only: the cache-size experiment is connection-local and restored in finally. */
    @Test
    fun profile_first_aid_query_stages_and_connection_cache() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = DatabaseManager.getFirstAidDb(context)
        assumeTrue("First Aid index is not installed", db != null)
        assumeTrue("First Aid PDF is not installed", SearchSource.FIRSTAID in SearchService.installedSources(context))
        val firstAidDb = requireNotNull(db)
        val originalCache = firstAidDb.rawQuery("PRAGMA cache_size", null).use {
            check(it.moveToFirst())
            it.getInt(0)
        }
        val pageSize = firstAidDb.rawQuery("PRAGMA page_size", null).use {
            check(it.moveToFirst())
            it.getInt(0)
        }
        val ftsAvailable = runCatching {
            firstAidDb.rawQuery(
                "SELECT rowid FROM firstaid_fts WHERE firstaid_fts MATCH 'myocardial* AND infarction*' LIMIT 1",
                null,
            ).use { it.moveToFirst() }
        }.onFailure { Log.i("MedOSFirstAidPerf", "ftsUnavailable=${it.message}") }.getOrDefault(false)
        val index = AndroidFirstAidIndexDataSource(context)
        val repository = FirstAidRepository.from(context)
        val normalized = MedicalQueryNormalizer().normalized("myocardial infarction")
        val request = SearchRequest("myocardial infarction", setOf(SearchSource.FIRSTAID), 10, SearchMode.SOURCE)
        Log.i("MedOSFirstAidPerf", "originalCache=$originalCache pageSize=$pageSize ftsAvailable=$ftsAvailable")

        fun measureStages(label: String): List<String> {
            lateinit var read: FirstAidIndexRead
            lateinit var local: FirstAidSearchResponse
            lateinit var global: SearchResponse
            val indexMs = measureTimeMillis { read = index.searchRows(normalized, 240, true) }
            val repositoryMs = measureTimeMillis { local = repository.search("myocardial infarction", 10) }
            val globalMs = measureTimeMillis { global = SearchService.search(context, request) }
            assertTrue("Expected actual First Aid index rows", read.rows.isNotEmpty())
            assertTrue("Expected verified First Aid PDF hits", local.hits.isNotEmpty())
            assertTrue("Expected routed First Aid hits", global.flat.isNotEmpty())
            Log.i(
                "MedOSFirstAidPerf",
                "$label index=${indexMs}ms repository=${repositoryMs}ms global=${globalMs}ms rows=${read.rows.size}",
            )
            return global.flat.map { it.id }
        }

        try {
            measureStages("baseline-1")
            val baselineIds = measureStages("baseline-2")
            firstAidDb.execSQL("PRAGMA cache_size=-8192")
            assertEquals(baselineIds, measureStages("cache8mb-1"))
            assertEquals(baselineIds, measureStages("cache8mb-2"))
        } finally {
            firstAidDb.execSQL("PRAGMA cache_size=$originalCache")
        }
    }

    @Test
    fun background_prepare_makes_the_first_visible_queries_warm() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DatabaseManager.invalidateArtifactState()
        assumeTrue("Generated Android FTS4 index is not installed", DatabaseManager.getGlobalSearchDb(context) != null)
        assumeTrue(
            "AMBOSS and First Aid fixtures are not installed",
            setOf(SearchSource.AMBOSS, SearchSource.FIRSTAID).all(SearchService.installedSources(context)::contains),
        )

        val prepareElapsed = measureTimeMillis { SearchService.prepare(context) }
        val globalElapsed = measureTimeMillis {
            val response = SearchService.search(
                context,
                SearchRequest("sepsis", setOf(SearchSource.AMBOSS), 10, SearchMode.SOURCE),
            )
            assertTrue(response.flat.isNotEmpty())
        }
        val firstAidElapsed = measureTimeMillis {
            val response = SearchService.search(
                context,
                SearchRequest("myocardial infarction", setOf(SearchSource.FIRSTAID), 10, SearchMode.SOURCE),
            )
            assertTrue(response.flat.isNotEmpty())
        }

        Log.i(
            "MedOSSearchPerf",
            "prepare=${prepareElapsed}ms visibleGlobal=${globalElapsed}ms visibleFirstAid=${firstAidElapsed}ms",
        )
        assertTrue("Prepared global query took ${globalElapsed}ms", globalElapsed < 750L)
        assertTrue("Prepared First Aid query took ${firstAidElapsed}ms", firstAidElapsed < 750L)
    }

    @Test
    fun complete_fts4_index_returns_an_exact_installed_article_with_phone_latency() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DatabaseManager.invalidateArtifactState()
        val db = DatabaseManager.getGlobalSearchDb(context)
        val declaration = db?.rawQuery(
            "SELECT sql FROM sqlite_master WHERE name='entries_fts'",
            null,
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else "" }.orEmpty()
        assumeTrue("Generated Android FTS4 index is not installed", "fts4" in declaration.lowercase())
        assumeTrue("AMBOSS fixture/data is not installed", SearchSource.AMBOSS in SearchService.installedSources(context))

        lateinit var response: SearchResponse
        val coldElapsed = measureTimeMillis {
            response = SearchService.search(
                context,
                SearchRequest(
                    query = "sepsis",
                    sources = setOf(SearchSource.AMBOSS),
                    limit = 10,
                    mode = SearchMode.SOURCE,
                ),
            )
        }

        assertTrue("Expected a routed installed AMBOSS result", response.flat.isNotEmpty())
        assertEquals(SearchSource.AMBOSS, response.flat.first().source)
        val warmElapsed = measureTimeMillis {
            response = SearchService.search(
                context,
                SearchRequest("sepsis", setOf(SearchSource.AMBOSS), 10, SearchMode.SOURCE),
            )
        }
        Log.i("MedOSSearchPerf", "global cold=${coldElapsed}ms warm=${warmElapsed}ms")
        assertTrue("Cold indexed search took ${coldElapsed}ms", coldElapsed < 5_000L)
        assertTrue("Warm indexed search took ${warmElapsed}ms", warmElapsed < 750L)
    }

    @Test
    fun installed_first_aid_pdf_and_index_return_results_through_global_search() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DatabaseManager.invalidateArtifactState()
        assumeTrue(
            "First Aid index and exact PDF are not installed",
            SearchSource.FIRSTAID in SearchService.installedSources(context),
        )

        lateinit var response: SearchResponse
        val coldElapsed = measureTimeMillis {
            response = SearchService.search(
                context,
                SearchRequest(
                    query = "myocardial infarction",
                    sources = setOf(SearchSource.FIRSTAID),
                    limit = 10,
                    mode = SearchMode.SOURCE,
                ),
            )
        }

        assertTrue("Expected First Aid results for a canonical indexed topic", response.flat.isNotEmpty())
        assertEquals(SearchSource.FIRSTAID, response.flat.first().source)
        val warmElapsed = measureTimeMillis {
            response = SearchService.search(
                context,
                SearchRequest("myocardial infarction", setOf(SearchSource.FIRSTAID), 10, SearchMode.SOURCE),
            )
        }
        Log.i("MedOSSearchPerf", "firstaid cold=${coldElapsed}ms warm=${warmElapsed}ms")
        assertTrue("Cold First Aid search took ${coldElapsed}ms", coldElapsed < 5_000L)
        assertTrue("Warm First Aid search took ${warmElapsed}ms", warmElapsed < 750L)
    }
}
