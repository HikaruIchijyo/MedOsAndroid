package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalArtifactSearchBackendTest {
    @Test
    fun unknown_qbank_keys_never_inherit_the_step2_legacy_database_paths() {
        assertTrue(DatabaseManager.qbankRelativePaths("future-bank").isEmpty())
        assertTrue(DatabaseManager.qbankRelativePaths("amboss-step2").isEmpty())
        assertFalse(DatabaseManager.qbankRelativePaths("step2").isEmpty())
    }

    @Test
    fun local_rows_convert_to_rankable_candidates_for_every_phone_source() {
        val rows = listOf(
            row(SearchSource.AMBOSS, "101", "Asthma"),
            row(SearchSource.UTD, "202", "Asthma in adults"),
            row(SearchSource.DRUGS, "303", "Albuterol", body = "asthma", metadata = "Bronchodilator"),
            row(SearchSource.QBANK, "step1:404", "Asthma question", kind = "question"),
            row(SearchSource.BOOKS, "Pulmonary/book.pdf?page=12", "Asthma chapter", kind = "chapter"),
            row(SearchSource.FIRSTAID, "fa-heading-5", "Asthma", kind = "region"),
            row(SearchSource.UWORLD_LIB, "505", "Asthma overview"),
            row(SearchSource.CALC, "mdcalc_asthma-score", "Asthma score", kind = "mdcalc"),
            row(SearchSource.DISEASES, "disease:Asthma", "Asthma", kind = "disease"),
        )
        val backend = LocalArtifactSearchBackend(LocalArtifactGateway { request ->
            rows.filter { it.source == request.source }
        })

        val candidates = SearchSource.values().flatMap { source ->
            backend.query(request(source, "asthma"))
        }

        assertEquals(rows.map { it.id }.toSet(), candidates.map { it.result.id }.toSet())
        assertEquals("Bronchodilator", candidates.single { it.result.id == "303" }.metadata)
        assertTrue(candidates.all { it.result.title.isNotBlank() })
    }

    @Test
    fun qbank_candidates_keep_their_discovered_bank_prefixes() {
        val backend = LocalArtifactSearchBackend(LocalArtifactGateway {
            listOf(
                row(SearchSource.QBANK, "step1:10", "Shock question"),
                row(SearchSource.QBANK, "step2:10", "Shock question"),
                row(SearchSource.QBANK, "amboss-step2:10", "Shock question"),
            )
        })

        val ids = backend.query(request(SearchSource.QBANK, "shock")).map { it.result.id }

        assertEquals(listOf("step1:10", "step2:10", "amboss-step2:10"), ids)
    }

    @Test
    fun aliases_body_and_metadata_are_preserved_for_central_ranking() {
        val backend = LocalArtifactSearchBackend(LocalArtifactGateway {
            listOf(
                row(
                    SearchSource.DRUGS,
                    "9",
                    "Acetaminophen",
                    preview = "Usual adult dose",
                    body = "paracetamol tylenol",
                    metadata = "analgesic antipyretic",
                ),
            )
        })

        val candidate = backend.query(request(SearchSource.DRUGS, "tylenol")).single()

        assertEquals("paracetamol tylenol", candidate.body)
        assertEquals("analgesic antipyretic", candidate.metadata)
        assertEquals("Usual adult dose", candidate.result.previewText)
    }

    @Test
    fun wrong_source_unavailable_and_malformed_routes_are_rejected() {
        val backend = LocalArtifactSearchBackend(LocalArtifactGateway {
            listOf(
                row(SearchSource.AMBOSS, "100", "Asthma"),
                row(SearchSource.QBANK, "unprefixed", "Asthma", kind = "question"),
                row(SearchSource.QBANK, "step2:101", "Asthma", artifactAvailable = false),
                row(SearchSource.QBANK, "step2:102", "Asthma", kind = "question"),
            )
        })

        val candidates = backend.query(request(SearchSource.QBANK, "asthma"))

        assertEquals(listOf("step2:102"), candidates.map { it.result.id })
    }

    @Test
    fun gateway_work_and_returned_candidates_are_bounded() {
        var receivedLimit = 0
        val backend = LocalArtifactSearchBackend(LocalArtifactGateway { request ->
            receivedLimit = request.candidateLimit
            (1..200).map { row(SearchSource.AMBOSS, it.toString(), "Asthma $it") }
        })

        val candidates = backend.query(request(SearchSource.AMBOSS, "asthma", candidateLimit = 17))

        assertEquals(17, receivedLimit)
        assertEquals(17, candidates.size)
    }

    @Test
    fun all_token_and_relaxed_requests_are_applied_to_local_evidence() {
        val backend = LocalArtifactSearchBackend(LocalArtifactGateway {
            listOf(
                row(SearchSource.UTD, "1", "Acute stroke"),
                row(SearchSource.UTD, "2", "Acute ischemic stroke"),
            )
        })

        val all = backend.query(request(SearchSource.UTD, "acute ischemic", requireAll = true))
        val relaxed = backend.query(request(SearchSource.UTD, "acute ischemic", requireAll = false))

        assertEquals(listOf("2"), all.map { it.result.id })
        assertEquals(listOf("1", "2"), relaxed.map { it.result.id })
        assertFalse(all.isEmpty())
    }

    private fun request(
        source: SearchSource,
        query: String,
        candidateLimit: Int = 20,
        requireAll: Boolean = true,
    ): BackendSearchRequest {
        val tokens = SearchRanking.tokens(query)
        return BackendSearchRequest(
            source = source,
            tokens = tokens,
            matchExpression = SearchRanking.ftsExpression(tokens, requireAll),
            candidateLimit = candidateLimit,
            requireAllTokens = requireAll,
        )
    }

    private fun row(
        source: SearchSource,
        id: String,
        title: String,
        preview: String = title,
        body: String = title,
        metadata: String = "",
        kind: String = "article",
        artifactAvailable: Boolean = true,
    ) = LocalArtifactRow(
        source = source,
        id = id,
        title = title,
        preview = preview,
        body = body,
        metadata = metadata,
        kind = kind,
        artifactAvailable = artifactAvailable,
    )
}
