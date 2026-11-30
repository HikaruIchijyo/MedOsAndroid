package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankingTest {
    @Test
    fun portable_fts4_conjunction_keeps_prefixes_and_relaxed_disjunction() {
        val tokens = listOf("myocardial", "infarction")
        assertEquals("myocardial* infarction*", SearchRanking.ftsExpression(tokens, true, useImplicitAnd = true))
        assertEquals("myocardial* OR infarction*", SearchRanking.ftsExpression(tokens, false, useImplicitAnd = true))
        assertEquals("myocardial* AND infarction*", SearchRanking.ftsExpression(tokens, true))
    }

    @Test
    fun clinical_intent_promotes_the_matching_tool_without_hiding_relevant_articles() {
        val medication = SearchRanking.rank(
            query = "vancomycin dose",
            candidates = listOf(
                candidate("article", "Vancomycin dose", source = SearchSource.UTD, kind = "article"),
                candidate(
                    "drug",
                    "Vancomycin",
                    source = SearchSource.DRUGS,
                    kind = "monograph",
                    metadata = "adult dose renal adjustment",
                ),
            ),
        )
        val calculator = SearchRanking.rank(
            query = "wells score",
            candidates = listOf(
                candidate("article", "Wells score", source = SearchSource.AMBOSS, kind = "article"),
                candidate("calculator", "Wells criteria", source = SearchSource.CALC, kind = "calculator"),
            ),
        )

        assertEquals("drug", medication.first().candidate.result.id)
        assertEquals("calculator", calculator.first().candidate.result.id)
        assertEquals(2, medication.size)
        assertEquals(2, calculator.size)
    }
    @Test
    fun exact_and_normalized_title_matches_outrank_prefix_and_body_matches() {
        val ranked = SearchRanking.rank(
            query = "Acute ischemic stroke",
            candidates = listOf(
                candidate("body", "Stroke overview", body = "Acute ischemic stroke treatment"),
                candidate("prefix", "Acute ischemic stroke management"),
                candidate("exact", "ACUTE-ISCHEMIC STROKE"),
            ),
        )

        assertEquals(listOf("exact", "prefix", "body"), ranked.map { it.candidate.result.id })
    }

    @Test
    fun source_priority_breaks_ties_but_does_not_override_relevance() {
        val ranked = SearchRanking.rank(
            query = "sepsis",
            candidates = listOf(
                candidate("high-body", "Critical illness", body = "Sepsis", source = SearchSource.FIRSTAID),
                candidate("low-exact", "Sepsis", source = SearchSource.BOOKS),
                candidate("low-tie", "Sepsis syndrome", source = SearchSource.BOOKS),
                candidate("high-tie", "Sepsis syndrome", source = SearchSource.AMBOSS),
            ),
        )

        assertTrue(ranked.indexOfFirst { it.candidate.result.id == "low-exact" } < ranked.indexOfFirst { it.candidate.result.id == "high-body" })
        assertTrue(ranked.indexOfFirst { it.candidate.result.id == "high-tie" } < ranked.indexOfFirst { it.candidate.result.id == "low-tie" })
    }

    @Test
    fun ranking_deduplicates_by_source_kind_and_external_id() {
        val ranked = SearchRanking.rank(
            query = "shock",
            candidates = listOf(
                candidate("same", "Shock", kind = "article", weight = 5.0),
                candidate("same", "Shock overview", kind = "article", weight = 1.0),
                candidate("same", "Shock table", kind = "table", weight = 1.0),
            ),
        )

        assertEquals(2, ranked.size)
        assertEquals(listOf("Shock", "Shock table"), ranked.map { it.candidate.result.title })
    }

    @Test
    fun query_intent_adjusts_tools_and_questions_without_source_buckets() {
        val calculatorQuery = SearchRanking.rank(
            query = "calculate wells score",
            candidates = listOf(
                candidate("article", "Wells score", source = SearchSource.AMBOSS, kind = "article"),
                candidate("calculator", "Wells score", source = SearchSource.CALC, kind = "calculator"),
            ),
        )
        val clinicalQuery = SearchRanking.rank(
            query = "sepsis",
            candidates = listOf(
                candidate("question", "Sepsis", source = SearchSource.QBANK, kind = "question"),
                candidate("article", "Sepsis", source = SearchSource.AMBOSS, kind = "article"),
            ),
        )

        assertEquals("calculator", calculatorQuery.first().candidate.result.id)
        assertEquals("article", clinicalQuery.first().candidate.result.id)
    }

    @Test
    fun bounded_source_and_kind_priors_overcome_a_small_bm25_question_advantage() {
        val ranked = SearchRanking.rank(
            query = "sepsis",
            candidates = listOf(
                candidate(
                    id = "raw-question",
                    title = "Sepsis",
                    source = SearchSource.QBANK,
                    kind = "question",
                    bm25 = -25.0,
                ),
                candidate(
                    id = "clinical-article",
                    title = "Sepsis",
                    source = SearchSource.AMBOSS,
                    kind = "article",
                    bm25 = 0.0,
                ),
            ),
        )

        assertEquals("clinical-article", ranked.first().candidate.result.id)
    }

    @Test
    fun exact_raw_question_stays_below_a_title_prefix_clinical_article_without_question_intent() {
        val ranked = SearchRanking.rank(
            query = "sepsis",
            candidates = listOf(
                candidate(
                    id = "raw-question",
                    title = "Sepsis",
                    source = SearchSource.QBANK,
                    kind = "question",
                    bm25 = -25.0,
                ),
                candidate(
                    id = "clinical-article",
                    title = "Sepsis management",
                    source = SearchSource.AMBOSS,
                    kind = "article",
                ),
            ),
        )

        assertEquals("clinical-article", ranked.first().candidate.result.id)
    }

    @Test
    fun explicit_question_intent_restores_qbank_priority() {
        val ranked = SearchRanking.rank(
            query = "sepsis practice question",
            candidates = listOf(
                candidate(
                    id = "raw-question",
                    title = "Sepsis practice question",
                    source = SearchSource.QBANK,
                    kind = "question",
                ),
                candidate(
                    id = "clinical-article",
                    title = "Sepsis practice question",
                    source = SearchSource.AMBOSS,
                    kind = "article",
                ),
            ),
        )

        assertEquals("raw-question", ranked.first().candidate.result.id)
    }

    @Test
    fun query_bounds_do_not_truncate_candidate_body_evidence() {
        val ranked = SearchRanking.rank(
            query = "sepsis",
            candidates = listOf(
                candidate("unrelated", "Critical illness", body = "supportive care"),
                candidate("late-body", "Critical illness", body = "x".repeat(600) + " sepsis"),
            ),
        )

        assertEquals("late-body", ranked.first().candidate.result.id)
        assertTrue(ranked.first().score > ranked.last().score)
    }

    @Test
    fun authoritative_source_order_reorders_only_that_sources_existing_global_slots() {
        val ordinary = listOf(
            candidate("fa-weak", "Critical illness", body = "sepsis", source = SearchSource.FIRSTAID),
            candidate("amboss", "Sepsis", source = SearchSource.AMBOSS),
            candidate("fa-exact", "Sepsis", source = SearchSource.FIRSTAID),
            candidate("book", "Sepsis review", source = SearchSource.BOOKS),
        )
        val ordinaryRanked = SearchRanking.rank("sepsis", ordinary)
        val authoritativeRanked = SearchRanking.rank(
            "sepsis",
            ordinary.map { candidate ->
                when (candidate.result.id) {
                    "fa-weak" -> candidate.copy(authoritativeSourceOrder = 0)
                    "fa-exact" -> candidate.copy(authoritativeSourceOrder = 1)
                    else -> candidate
                }
            },
        )

        assertEquals(
            ordinaryRanked.map { it.candidate.result.source },
            authoritativeRanked.map { it.candidate.result.source },
        )
        assertEquals(
            listOf("fa-weak", "fa-exact"),
            authoritativeRanked.filter { it.candidate.result.source == SearchSource.FIRSTAID }
                .map { it.candidate.result.id },
        )
    }

    @Test
    fun fts_expression_rebounds_supplied_tokens_by_unicode_code_points() {
        val supplementaryLetter = String(Character.toChars(0x10400))

        val expression = SearchRanking.ftsExpression(listOf(supplementaryLetter.repeat(60)), false)
        val renderedToken = expression.removePrefix("\"").removeSuffix("\"*")

        assertEquals(48, renderedToken.codePointCount(0, renderedToken.length))
    }

    private fun candidate(
        id: String,
        title: String,
        body: String = "",
        metadata: String = "",
        source: SearchSource = SearchSource.UTD,
        kind: String = "article",
        weight: Double = 0.0,
        bm25: Double = 0.0,
        authoritativeSourceOrder: Int? = null,
    ) = SearchCandidate(
        result = SearchResult(id, title, body, source, kind = kind),
        body = body,
        metadata = metadata,
        bm25 = bm25,
        curatedWeight = weight,
        authoritativeSourceOrder = authoritativeSourceOrder,
    )
}
