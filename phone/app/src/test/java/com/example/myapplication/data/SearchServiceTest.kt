package com.example.myapplication.data

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchServiceTest {
    @Test
    fun title_acceleration_keeps_body_matches_and_deduplicates_the_same_result() {
        val exact = candidate("exact", "Sepsis", SearchSource.AMBOSS)
        val prefix = candidate("prefix", "Sepsis syndromes", SearchSource.AMBOSS)
        val body = candidate("body", "Critical illness", SearchSource.AMBOSS, body = "sepsis physiology")

        assertEquals(
            listOf("exact", "prefix", "body"),
            mergeTitleAndBodyIndexCandidates(
                queryTokens = listOf("sepsis"),
                titleCandidates = listOf(exact, prefix),
                bodyCandidates = listOf(exact, body),
                limit = 10,
            ).map { it.result.id },
        )
    }

    @Test
    fun bounded_source_runner_overlaps_independent_sources_and_preserves_source_order() {
        val runner = BoundedConcurrentSearchSourceRunner(maxConcurrency = 3)
        val started = CountDownLatch(3)
        val release = CountDownLatch(1)
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)
        val sources = listOf(SearchSource.AMBOSS, SearchSource.UTD, SearchSource.DRUGS)

        val caller = Thread {
            val outcomes = runner.run(sources) { source ->
                val now = active.incrementAndGet()
                peak.updateAndGet { current -> maxOf(current, now) }
                started.countDown()
                release.await(2, TimeUnit.SECONDS)
                active.decrementAndGet()
                listOf(candidate(source.name, source.displayName(), source))
            }
            assertEquals(sources, outcomes.map { it.source })
            assertTrue(outcomes.all { it.failure == null })
        }
        caller.start()

        assertTrue(started.await(2, TimeUnit.SECONDS))
        release.countDown()
        caller.join(2_000)

        assertTrue("Expected at least two overlapping source reads", peak.get() >= 2)
        assertFalse(caller.isAlive)
    }

    @Test
    fun related_content_navigation_rejects_unknown_and_known_unroutable_sources() {
        assertNull(SearchService.navTargetFor("future_source", "42", "/future/42"))
        assertNull(SearchService.navTargetFor("sanford", "42", "/sanford/42"))

        assertEquals(
            SearchSource.AMBOSS to "42",
            SearchService.navTargetFor("amboss", "42", "/amboss/42"),
        )
    }

    @Test
    fun multiword_primary_query_requires_all_effective_tokens() {
        val backend = FixtureBackend(
            mapOf(
                SearchSource.AMBOSS to listOf(
                    candidate("acute", "Acute stroke"),
                    candidate("ischemic", "Ischemic stroke"),
                    candidate("complete", "Acute ischemic stroke"),
                ),
            ),
        )
        val service = coordinator(backend, setOf(SearchSource.AMBOSS))

        val titles = service.search(
            SearchRequest("acute ischemic stroke", setOf(SearchSource.AMBOSS)),
        ).flat.map { it.title }

        assertEquals(listOf("Acute ischemic stroke"), titles)
        assertTrue(backend.requests.single().requireAllTokens)
        assertEquals("acute* AND ischemic* AND stroke*", backend.requests.single().matchExpression)
    }

    @Test
    fun unavailable_sources_are_filtered_before_query_and_reported() {
        val backend = FixtureBackend(
            mapOf(SearchSource.AMBOSS to listOf(candidate("asthma", "Asthma"))),
        )
        val service = coordinator(backend, setOf(SearchSource.AMBOSS))

        val response = service.search(
            SearchRequest("asthma", setOf(SearchSource.AMBOSS, SearchSource.UTD)),
        )

        assertEquals(setOf(SearchSource.AMBOSS), backend.requests.map { it.source }.toSet())
        assertEquals(setOf(SearchSource.UTD), response.diagnostics.unavailableSources)
        assertEquals(listOf("Asthma"), response.flat.map { it.title })
    }

    @Test
    fun source_mode_returns_deeper_results_than_all_source_cap() {
        val entries = (1..20).map { candidate("heart-$it", "Heart disease $it", SearchSource.UTD) }
        val backend = FixtureBackend(mapOf(SearchSource.UTD to entries))
        val service = SearchCoordinator(
            backend = backend,
            availability = SearchAvailabilityProvider { setOf(SearchSource.UTD) },
            limits = SearchExecutionLimits(allPerSource = 5, maxCandidatesPerSource = 60),
        )

        val all = service.search(SearchRequest("heart", setOf(SearchSource.UTD), 40, SearchMode.ALL))
        val source = service.search(SearchRequest("heart", setOf(SearchSource.UTD), 40, SearchMode.SOURCE))

        assertEquals(5, all.flat.size)
        assertEquals(20, source.flat.size)
        assertEquals(20, all.totals.getValue(SearchSource.UTD))
    }

    @Test
    fun all_mode_preserves_global_rank_while_applying_post_rank_source_caps() {
        val backend = FixtureBackend(
            mapOf(
                SearchSource.CALC to listOf(candidate("calc", "Sepsis score", SearchSource.CALC, kind = "calculator", weight = 50.0)),
                SearchSource.AMBOSS to listOf(
                    candidate("exact", "Sepsis", SearchSource.AMBOSS),
                    candidate("broader", "Sepsis management", SearchSource.AMBOSS),
                ),
                SearchSource.UTD to listOf(candidate("body", "Shock syndromes", SearchSource.UTD, body = "Sepsis")),
            ),
        )
        val service = SearchCoordinator(
            backend = backend,
            availability = SearchAvailabilityProvider { setOf(SearchSource.CALC, SearchSource.AMBOSS, SearchSource.UTD) },
            limits = SearchExecutionLimits(allPerSource = 2),
        )

        val response = service.search(
            SearchRequest("sepsis", setOf(SearchSource.CALC, SearchSource.AMBOSS, SearchSource.UTD), limit = 4),
        )

        assertEquals(listOf("exact", "broader", "calc", "body"), response.flat.map { it.id })
        assertEquals(listOf(SearchSource.AMBOSS, SearchSource.CALC, SearchSource.UTD), response.groups.map { it.source })
    }

    @Test
    fun source_failure_is_reported_without_erasing_other_results() {
        val backend = FixtureBackend(
            entries = mapOf(SearchSource.AMBOSS to listOf(candidate("shock", "Shock", SearchSource.AMBOSS))),
            failures = setOf(SearchSource.UTD),
        )
        val service = coordinator(backend, setOf(SearchSource.AMBOSS, SearchSource.UTD))

        val response = service.search(
            SearchRequest("shock", setOf(SearchSource.AMBOSS, SearchSource.UTD)),
        )

        assertEquals(listOf("Shock"), response.flat.map { it.title })
        assertTrue(SearchSource.UTD in response.diagnostics.failedSources)
        assertFalse(SearchSource.AMBOSS in response.diagnostics.failedSources)
    }

    @Test
    fun missing_primary_index_uses_local_candidate_for_each_required_source() {
        val primary = FixtureBackend(emptyMap(), failures = setOf(SearchSource.AMBOSS, SearchSource.UTD))
        val local = FixtureBackend(
            mapOf(
                SearchSource.AMBOSS to listOf(candidate("amboss-local", "Asthma", SearchSource.AMBOSS)),
                SearchSource.UTD to listOf(candidate("utd-local", "Asthma management", SearchSource.UTD)),
            ),
        )
        val service = coordinator(
            LayeredSearchBackend(primary, local),
            setOf(SearchSource.AMBOSS, SearchSource.UTD),
        )

        val response = service.search(
            SearchRequest("asthma", setOf(SearchSource.AMBOSS, SearchSource.UTD)),
        )

        assertEquals(setOf("amboss-local", "utd-local"), response.flat.map { it.id }.toSet())
        assertTrue(response.diagnostics.failedSources.isEmpty())
    }

    @Test
    fun stale_primary_schema_uses_local_without_failed_diagnostic() {
        val primary = FixtureBackend(emptyMap(), failures = setOf(SearchSource.DRUGS))
        val local = FixtureBackend(
            mapOf(SearchSource.DRUGS to listOf(candidate("42", "Vancomycin", SearchSource.DRUGS))),
        )
        val service = coordinator(LayeredSearchBackend(primary, local), setOf(SearchSource.DRUGS))

        val response = service.search(SearchRequest("vancomycin", setOf(SearchSource.DRUGS)))

        assertEquals(listOf("42"), response.flat.map { it.id })
        assertTrue(response.diagnostics.failedSources.isEmpty())
    }

    @Test
    fun empty_stale_source_uses_local_while_another_source_keeps_index_results() {
        val primary = FixtureBackend(
            mapOf(SearchSource.AMBOSS to listOf(candidate("indexed", "Heart failure", SearchSource.AMBOSS))),
        )
        val local = FixtureBackend(
            mapOf(SearchSource.UTD to listOf(candidate("local", "Heart failure treatment", SearchSource.UTD))),
        )
        val service = coordinator(
            LayeredSearchBackend(primary, local),
            setOf(SearchSource.AMBOSS, SearchSource.UTD),
        )

        val response = service.search(
            SearchRequest("heart failure", setOf(SearchSource.AMBOSS, SearchSource.UTD)),
        )

        assertEquals(setOf("indexed", "local"), response.flat.map { it.id }.toSet())
        assertTrue(response.diagnostics.failedSources.isEmpty())
    }

    @Test
    fun both_layers_failing_marks_only_that_installed_source_failed() {
        val primary = FixtureBackend(
            mapOf(SearchSource.AMBOSS to listOf(candidate("indexed", "Shock", SearchSource.AMBOSS))),
            failures = setOf(SearchSource.UTD),
        )
        val local = FixtureBackend(emptyMap(), failures = setOf(SearchSource.UTD))
        val service = coordinator(
            LayeredSearchBackend(primary, local),
            setOf(SearchSource.AMBOSS, SearchSource.UTD),
        )

        val response = service.search(
            SearchRequest("shock", setOf(SearchSource.AMBOSS, SearchSource.UTD)),
        )

        assertEquals(listOf("indexed"), response.flat.map { it.id })
        assertEquals(setOf(SearchSource.UTD), response.diagnostics.failedSources.keys)
    }

    @Test
    fun successful_primary_does_not_invoke_local_fallback() {
        val primary = FixtureBackend(
            mapOf(SearchSource.AMBOSS to listOf(candidate("indexed", "Asthma", SearchSource.AMBOSS))),
        )
        val local = FixtureBackend(
            mapOf(SearchSource.AMBOSS to listOf(candidate("local", "Asthma", SearchSource.AMBOSS))),
        )
        val service = coordinator(LayeredSearchBackend(primary, local), setOf(SearchSource.AMBOSS))

        val response = service.search(SearchRequest("asthma", setOf(SearchSource.AMBOSS)))

        assertEquals(listOf("indexed"), response.flat.map { it.id })
        assertTrue(local.requests.isEmpty())
    }

    @Test
    fun stale_primary_candidate_is_rejected_and_local_route_is_returned() {
        val indexed = FixtureBackend(
            mapOf(SearchSource.AMBOSS to listOf(candidate("missing-doc", "Asthma"))),
        )
        val primary = ArtifactValidatingSearchBackend(indexed) { candidate ->
            candidate.result.id != "missing-doc"
        }
        val local = FixtureBackend(
            mapOf(SearchSource.AMBOSS to listOf(candidate("installed-doc", "Asthma"))),
        )
        val service = coordinator(LayeredSearchBackend(primary, local), setOf(SearchSource.AMBOSS))

        val response = service.search(SearchRequest("asthma", setOf(SearchSource.AMBOSS)))

        assertEquals(listOf("installed-doc"), response.flat.map { it.id })
        assertTrue(response.diagnostics.failedSources.isEmpty())
    }

    @Test
    fun candidate_limits_are_forwarded_and_enforced_by_both_layers() {
        val primary = FixtureBackend(emptyMap(), failures = setOf(SearchSource.AMBOSS))
        val local = FixtureBackend(
            mapOf(
                SearchSource.AMBOSS to (1..40).map {
                    candidate("local-$it", "Asthma $it", SearchSource.AMBOSS)
                },
            ),
        )
        val service = SearchCoordinator(
            backend = LayeredSearchBackend(primary, local),
            availability = SearchAvailabilityProvider { setOf(SearchSource.AMBOSS) },
            limits = SearchExecutionLimits(maxCandidatesPerSource = 11),
        )

        val response = service.search(
            SearchRequest("asthma", setOf(SearchSource.AMBOSS), limit = 40, mode = SearchMode.SOURCE),
        )

        assertEquals(11, primary.requests.single().candidateLimit)
        assertEquals(11, local.requests.single().candidateLimit)
        assertEquals(11, response.flat.size)
    }

    @Test
    fun local_body_and_metadata_participate_in_global_flat_ranking() {
        val backend = LocalArtifactSearchBackend(LocalArtifactGateway {
            listOf(
                LocalArtifactRow(
                    source = SearchSource.AMBOSS,
                    id = "body",
                    title = "Critical care",
                    body = "sepsis",
                ),
                LocalArtifactRow(
                    source = SearchSource.AMBOSS,
                    id = "metadata",
                    title = "Clinical overview",
                    metadata = "sepsis syndrome",
                ),
            )
        })
        val service = coordinator(backend, setOf(SearchSource.AMBOSS))

        val response = service.search(SearchRequest("sepsis", setOf(SearchSource.AMBOSS)))

        assertEquals(listOf("metadata", "body"), response.flat.map { it.id })
    }

    @Test
    fun controlled_fallback_runs_only_after_an_empty_all_token_pass_and_stays_bounded() {
        val backend = FixtureBackend(
            mapOf(
                SearchSource.AMBOSS to listOf(
                    candidate("acute", "Acute stroke", SearchSource.AMBOSS),
                    candidate("ischemic", "Ischemic stroke", SearchSource.AMBOSS),
                ),
            ),
        )
        val service = SearchCoordinator(
            backend = backend,
            availability = SearchAvailabilityProvider { setOf(SearchSource.AMBOSS) },
            limits = SearchExecutionLimits(maxFallbackCandidatesPerSource = 3),
        )

        val response = service.search(
            SearchRequest("acute ischemic", setOf(SearchSource.AMBOSS), limit = 40),
        )

        assertEquals(2, backend.requests.size)
        assertTrue(backend.requests.first().requireAllTokens)
        assertFalse(backend.requests.last().requireAllTokens)
        assertEquals("acute* OR ischemic*", backend.requests.last().matchExpression)
        assertEquals(3, backend.requests.last().candidateLimit)
        assertEquals(listOf("acute", "ischemic"), response.flat.map { it.id })
    }

    @Test
    fun relaxed_token_retry_is_scoped_to_each_empty_source() {
        val backend = FixtureBackend(
            mapOf(
                SearchSource.AMBOSS to listOf(candidate("all", "Acute ischemic stroke", SearchSource.AMBOSS)),
                SearchSource.UTD to listOf(candidate("partial", "Ischemic stroke", SearchSource.UTD)),
            ),
        )
        val service = coordinator(backend, setOf(SearchSource.AMBOSS, SearchSource.UTD))

        val response = service.search(
            SearchRequest("acute ischemic", setOf(SearchSource.AMBOSS, SearchSource.UTD)),
        )

        assertEquals(setOf("all", "partial"), response.flat.map { it.id }.toSet())
        assertEquals(1, backend.requests.count { it.source == SearchSource.AMBOSS })
        assertEquals(2, backend.requests.count { it.source == SearchSource.UTD })
        assertFalse(backend.requests.last { it.source == SearchSource.UTD }.requireAllTokens)
    }

    @Test
    fun primary_candidate_work_is_capped_for_each_phone_source() {
        val backend = FixtureBackend(
            mapOf(SearchSource.AMBOSS to (1..200).map { candidate("asthma-$it", "Asthma $it") }),
        )
        val service = SearchCoordinator(
            backend = backend,
            availability = SearchAvailabilityProvider { setOf(SearchSource.AMBOSS) },
            limits = SearchExecutionLimits(maxCandidatesPerSource = 36),
        )

        service.search(SearchRequest("asthma", setOf(SearchSource.AMBOSS), limit = 100))

        assertEquals(36, backend.requests.single().candidateLimit)
    }

    @Test
    fun artifact_filter_paging_can_reach_an_installed_candidate_after_a_full_missing_page() {
        val rows = (1..72).map { "missing-$it" } + "installed-73"
        val offsets = mutableListOf<Int>()

        val results: List<String> = SearchCandidatePager.collect(
            targetCount = 1,
            pageSize = 72,
            maxInspectedRows = 144,
            fetchPage = { offset, limit ->
                offsets += offset
                rows.drop(offset).take(limit)
            },
            transform = { row -> row.takeIf { it.startsWith("installed") } },
        )

        assertEquals(listOf("installed-73"), results)
        assertEquals(listOf(0, 72), offsets)
    }

    @Test
    fun artifact_filter_paging_continues_after_a_mixed_page_with_one_survivor() {
        val rows = listOf("stale-1", "installed-2", "stale-3", "installed-4")
        val offsets = mutableListOf<Int>()

        val results: List<String> = SearchCandidatePager.collect(
            targetCount = 2,
            pageSize = 3,
            maxInspectedRows = 6,
            fetchPage = { offset, limit ->
                offsets += offset
                rows.drop(offset).take(limit)
            },
            transform = { row -> row.takeIf { it.startsWith("installed") } },
        )

        assertEquals(listOf("installed-2", "installed-4"), results)
        assertEquals(listOf(0, 3), offsets)
    }

    @Test
    fun artifact_filter_paging_stops_at_the_strict_inspected_row_cap() {
        val offsets = mutableListOf<Int>()

        val results: List<String> = SearchCandidatePager.collect(
            targetCount = 2,
            pageSize = 10,
            maxInspectedRows = 20,
            fetchPage = { offset, limit ->
                offsets += offset
                List(limit) { "missing-${offset + it}" }
            },
            transform = { null },
        )

        assertTrue(results.isEmpty())
        assertEquals(listOf(0, 10), offsets)
    }

    @Test
    fun oversized_pasted_query_is_bounded_before_fts_and_source_work() {
        val firstTokens = (1..12).map { "term$it" }
        val query = (1..200).joinToString(" ") { "term$it" }
        val backend = FixtureBackend(
            mapOf(SearchSource.AMBOSS to listOf(candidate("bounded", firstTokens.joinToString(" ")))),
        )
        val service = coordinator(backend, setOf(SearchSource.AMBOSS))

        service.search(SearchRequest(query, setOf(SearchSource.AMBOSS)))

        val request = backend.requests.single()
        assertEquals(firstTokens, request.tokens)
        assertEquals(12, request.matchExpression.count { it == '*' })
        assertTrue(request.matchExpression.length <= 256)
    }

    private fun coordinator(backend: SearchBackend, available: Set<SearchSource>) = SearchCoordinator(
        backend = backend,
        availability = SearchAvailabilityProvider { available },
    )

    private class FixtureBackend(
        private val entries: Map<SearchSource, List<SearchCandidate>>,
        private val failures: Set<SearchSource> = emptySet(),
    ) : SearchBackend {
        val requests = mutableListOf<BackendSearchRequest>()

        override fun query(request: BackendSearchRequest): List<SearchCandidate> {
            requests += request
            if (request.source in failures) error("fixture database unavailable")
            return entries[request.source].orEmpty()
                .filter { candidate ->
                    val haystack = SearchRanking.normalize(
                        listOf(candidate.result.title, candidate.body, candidate.metadata).joinToString(" "),
                    )
                    if (request.requireAllTokens) request.tokens.all { token -> token in haystack.split(' ') }
                    else request.tokens.any { token -> token in haystack.split(' ') }
                }
                .take(request.candidateLimit)
        }
    }

    private fun candidate(
        id: String,
        title: String,
        source: SearchSource = SearchSource.AMBOSS,
        body: String = "",
        kind: String = "article",
        weight: Double = 0.0,
    ) = SearchCandidate(
        result = SearchResult(id, title, body, source, kind = kind),
        body = body,
        curatedWeight = weight,
    )
}
