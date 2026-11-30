package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicResolverTest {
    @Test
    fun same_cui_and_target_source_resolves_exactly() {
        val resolver = resolverWith(
            candidate(
                source = ReaderSource.AMBOSS,
                id = "a1",
                title = "Acute pancreatitis",
                cui = "C0001339",
            ),
        )

        val result = resolver.resolve(
            TopicIdentity("Acute pancreatitis", "C0001339"),
            ReaderSource.AMBOSS,
        ) as TopicResolution.Exact

        assertEquals("a1", result.candidate.id)
    }

    @Test
    fun exact_normalized_title_resolves_when_cui_is_absent() {
        val resolver = resolverWith(
            candidate(
                source = ReaderSource.UWORLD_LIBRARY,
                id = "u1",
                title = "ST-elevation myocardial infarction",
            ),
        )

        assertTrue(
            resolver.resolve(
                TopicIdentity("ST elevation myocardial infarction", null),
                ReaderSource.UWORLD_LIBRARY,
            ) is TopicResolution.Exact,
        )
    }

    @Test
    fun exact_alias_resolves_when_primary_title_differs() {
        val resolver = resolverWith(
            candidate(
                source = ReaderSource.UTD,
                id = "u1",
                title = "Myocardial infarction with ST elevation",
                aliases = listOf("ST elevation myocardial infarction"),
            ),
        )

        assertTrue(
            resolver.resolve(
                TopicIdentity("ST-elevation myocardial infarction", null),
                ReaderSource.UTD,
            ) is TopicResolution.Exact,
        )
    }

    @Test
    fun close_but_ambiguous_titles_return_bounded_ranked_candidates() {
        val resolver = resolverWith(
            candidate(ReaderSource.AMBOSS, "a1", "Acute kidney injury"),
            candidate(ReaderSource.AMBOSS, "a2", "Acute kidney injury in pregnancy"),
            candidate(ReaderSource.AMBOSS, "a3", "Chronic kidney disease"),
            candidate(ReaderSource.AMBOSS, "a4", "Kidney injury biomarkers"),
            candidate(ReaderSource.AMBOSS, "a5", "Acute kidney injury treatment"),
            candidate(ReaderSource.AMBOSS, "a6", "Acute kidney injury prevention"),
        )

        val result = resolver.resolve(
            TopicIdentity("acute kidney injury pregnancy", null),
            ReaderSource.AMBOSS,
        ) as TopicResolution.Candidates

        assertEquals(5, result.items.size)
        assertEquals("a2", result.items.first().id)
        assertTrue(result.items.zipWithNext().all { (left, right) -> left.score >= right.score })
    }

    @Test
    fun unique_high_confidence_fuzzy_title_opens_directly() {
        val resolver = resolverWith(
            candidate(ReaderSource.AMBOSS, "a1", "Bronchial asthma in adults"),
            candidate(ReaderSource.AMBOSS, "a2", "Status asthmaticus"),
        )

        val result = resolver.resolve(
            TopicIdentity("bronchial asthma adults", null),
            ReaderSource.AMBOSS,
        )

        assertTrue(result is TopicResolution.Exact)
        assertEquals("a1", (result as TopicResolution.Exact).candidate.id)
    }

    @Test
    fun uninstalled_source_returns_not_found_without_querying() {
        val repository = CountingTopicRepository()
        val resolver = TopicResolver(repository, installedSources = emptySet())

        assertTrue(
            resolver.resolve(TopicIdentity("Asthma", null), ReaderSource.UTD) is TopicResolution.NotFound,
        )
        assertEquals(0, repository.queryCount)
    }

    @Test
    fun partial_utd_pack_without_content_is_not_installed() {
        val installed = installedReaderSources(
            listOf(
                ReaderSourceCapability(
                    source = ReaderSource.UTD,
                    hasTitleIndex = true,
                    hasContent = false,
                ),
                ReaderSourceCapability(
                    source = ReaderSource.AMBOSS,
                    hasTitleIndex = true,
                    hasContent = true,
                ),
            ),
        )

        assertEquals(setOf(ReaderSource.AMBOSS), installed)
    }

    @Test
    fun related_items_include_installed_uworld_and_remove_absent_pack_ghosts() {
        val rows = listOf(
            RelatedContentRepository.RelatedItem("amboss", "1", "Asthma", "amboss://1"),
            RelatedContentRepository.RelatedItem("uworld", "2", "Asthma management", ""),
            RelatedContentRepository.RelatedItem("utd", "3", "Asthma in adults", "uptodate://3"),
        )

        val filtered = relatedItemsForInstalledReaders(
            items = rows,
            installedSources = setOf(ReaderSource.UWORLD_LIBRARY),
            excludeKey = null,
            limit = 10,
        )

        assertEquals(1, filtered.size)
        assertEquals("uworld", filtered.single().source)
        assertEquals("uworld://2", filtered.single().url)
    }

    @Test
    fun global_concept_items_preserve_routable_non_reader_sources() {
        val rows = listOf(
            RelatedContentRepository.RelatedItem("firstaid", "fa-1", "Asthma", ""),
            RelatedContentRepository.RelatedItem("qbank", "step2:10", "Asthma question", ""),
            RelatedContentRepository.RelatedItem("books", "chapter:4", "Asthma chapter", ""),
            RelatedContentRepository.RelatedItem("diseases", "asthma", "Asthma disease", ""),
            RelatedContentRepository.RelatedItem("unsupported", "x", "Ghost", ""),
        )

        val filtered = relatedItemsForGlobalConcepts(
            items = rows,
            allowedSourceNames = globalConceptSourceNames(installedReaders = emptySet()),
            excludeKey = null,
            limit = 10,
        )

        assertEquals(listOf("firstaid", "qbank", "books", "diseases"), filtered.map { it.source })
    }

    @Test
    fun reader_sql_source_filter_contains_only_installed_reader_names() {
        val allowed = readerRelatedSourceNames(setOf(ReaderSource.UTD, ReaderSource.UWORLD_LIBRARY))
        val filter = relatedSourceQuery(allowed)

        assertEquals(listOf("up_to_date", "uptodate", "utd", "uworld"), filter.args)
        assertEquals("source IN (?,?,?,?)", filter.predicate)
        assertTrue("amboss" !in filter.args)
        assertTrue("firstaid" !in filter.args)
    }

    @Test
    fun abbreviation_query_patterns_are_expanded_and_bounded() {
        val patterns = topicQueryPatterns(TopicIdentity("STEMI"))
        val excessiveRequest = topicQueryPatterns(
            TopicIdentity(
                title = "acute kidney injury",
                aliases = listOf(
                    "acute renal failure",
                    "kidney injury in hospital",
                    "acute tubular injury",
                ),
            ),
            maxPatterns = 50,
        )

        assertTrue(patterns.any { it.contains("myocardial") })
        assertTrue(patterns.any { it.contains("infarction") })
        assertTrue(patterns.size <= 6)
        assertTrue(excessiveRequest.size <= 6)
    }

    @Test
    fun retrieved_clinical_abbreviation_is_a_high_confidence_exact_match() {
        val resolver = resolverWith(
            candidate(
                ReaderSource.UTD,
                "u1",
                "ST-elevation myocardial infarction",
            ),
        )

        val result = resolver.resolve(TopicIdentity("STEMI"), ReaderSource.UTD)

        assertTrue(result is TopicResolution.Exact)
    }

    @Test
    fun unrelated_titles_return_not_found() {
        val resolver = resolverWith(
            candidate(ReaderSource.UTD, "u1", "Pulmonary embolism"),
        )

        assertTrue(
            resolver.resolve(
                TopicIdentity("Acute pancreatitis", null),
                ReaderSource.UTD,
            ) is TopicResolution.NotFound,
        )
    }

    @Test
    fun related_content_query_distinguishes_success_empty_and_failure() {
        val item = RelatedContentRepository.RelatedItem(
            source = "amboss",
            id = "1",
            title = "Asthma",
            url = "amboss://1",
        )

        assertTrue(relatedContentResult { listOf(item) } is RelatedContentResult.Success)
        assertTrue(relatedContentResult { emptyList() } is RelatedContentResult.Empty)
        val failure = relatedContentResult { error("database corrupt") } as RelatedContentResult.Failure
        assertEquals("Related content is unavailable.", failure.message)
    }

    private fun resolverWith(vararg candidates: TopicCandidate): TopicResolver {
        val installed = candidates.mapTo(linkedSetOf()) { it.source }
        return TopicResolver(
            repository = TopicRepository { target, _ -> candidates.filter { it.source == target } },
            installedSources = installed,
        )
    }

    private fun candidate(
        source: ReaderSource,
        id: String,
        title: String,
        cui: String? = null,
        aliases: List<String> = emptyList(),
    ) = TopicCandidate(
        source = source,
        id = id,
        title = title,
        cui = cui,
        aliases = aliases,
    )

    private class CountingTopicRepository : TopicRepository {
        var queryCount = 0

        override fun candidates(targetSource: ReaderSource, identity: TopicIdentity): List<TopicCandidate> {
            queryCount += 1
            return emptyList()
        }
    }
}
