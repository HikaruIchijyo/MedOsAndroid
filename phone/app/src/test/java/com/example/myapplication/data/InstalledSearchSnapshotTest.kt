package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InstalledSearchSnapshotTest {
    @Test
    fun repeated_queries_reuse_one_immutable_installed_source_scan() {
        var now = 100L
        var loads = 0
        val mutableSource = linkedSetOf(SearchSource.AMBOSS)
        val cache = InstalledSearchSnapshotCache(maxAgeMillis = 5_000L) { now }

        val first = cache.getOrLoad {
            loads += 1
            mutableSource
        }
        mutableSource += SearchSource.UTD
        val second = cache.getOrLoad {
            loads += 1
            mutableSource
        }

        assertEquals(1, loads)
        assertEquals(setOf(SearchSource.AMBOSS), first.sources)
        assertEquals(first, second)
        assertFalse(SearchSource.UTD in second.sources)
    }

    @Test
    fun explicit_invalidation_reloads_immediately_with_a_new_generation() {
        var loads = 0
        var installed = setOf(SearchSource.AMBOSS)
        val cache = InstalledSearchSnapshotCache(maxAgeMillis = 5_000L) { 100L }
        val first = cache.getOrLoad { loads += 1; installed }

        installed = setOf(SearchSource.UTD)
        cache.clear()
        val second = cache.getOrLoad { loads += 1; installed }

        assertEquals(2, loads)
        assertNotEquals(first.generation, second.generation)
        assertEquals(setOf(SearchSource.UTD), second.sources)
    }

    @Test
    fun expired_snapshot_detects_files_changed_outside_the_app() {
        var now = 0L
        var installed = setOf(SearchSource.AMBOSS)
        val cache = InstalledSearchSnapshotCache(maxAgeMillis = 1_000L) { now }
        cache.getOrLoad { installed }

        installed = setOf(SearchSource.AMBOSS, SearchSource.BOOKS)
        now = 1_001L
        val refreshed = cache.getOrLoad { installed }

        assertEquals(setOf(SearchSource.AMBOSS, SearchSource.BOOKS), refreshed.sources)
    }

    @Test
    fun exact_candidate_results_are_reused_only_inside_the_same_generation() {
        var probes = 0
        val cache = SearchCandidateAvailabilityCache(maxEntries = 4)

        assertTrue(cache.getOrLoad(1L, "amboss:10") { probes += 1; true })
        assertTrue(cache.getOrLoad(1L, "amboss:10") { probes += 1; false })
        assertFalse(cache.getOrLoad(2L, "amboss:10") { probes += 1; false })

        assertEquals(2, probes)
    }

    @Test
    fun candidate_cache_is_bounded_and_clear_removes_generation_state() {
        var probes = 0
        val cache = SearchCandidateAvailabilityCache(maxEntries = 2)
        cache.getOrLoad(1L, "a") { true }
        cache.getOrLoad(1L, "b") { true }
        cache.getOrLoad(1L, "c") { true }
        cache.clear()

        cache.getOrLoad(1L, "b") { probes += 1; false }

        assertEquals(1, probes)
    }
}
