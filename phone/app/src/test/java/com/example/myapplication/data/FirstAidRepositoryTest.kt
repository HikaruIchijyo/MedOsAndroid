package com.example.myapplication.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstAidRepositoryTest {
    @Test
    fun global_and_dedicated_limits_keep_the_same_ranked_prefix() {
        val repository = repository(
            rows = listOf(
                row("body", "Renal review", body = "nephrotic syndrome"),
                row("exact", "Nephrotic syndrome", keywords = "proteinuria"),
                row("prefix", "Nephrotic syndrome treatment"),
            ),
        )

        val short = repository.search("nephrotic syndrome", 2).hits
        val deep = repository.search("nephrotic syndrome", 40).hits
        val global = SearchRanking.rank(
            "nephrotic syndrome",
            repository.searchCandidates("nephrotic syndrome", 40),
        ).map { it.candidate.result.id }

        assertEquals(listOf("exact", "prefix"), short.map { it.headingId })
        assertEquals(short, deep.take(short.size))
        assertEquals(deep.map { it.headingId }, global)
    }

    @Test
    fun title_then_keyword_then_hierarchy_then_body_matches_are_ranked_clinically() {
        val repository = repository(
            rows = listOf(
                row("body", "Cardiology review", body = "heart failure"),
                row("hierarchy", "Treatment", hierarchy = "Cardiology > Heart failure > Treatment"),
                row("keyword", "Systolic dysfunction", keywords = "heart failure"),
                row("title", "Heart failure"),
            ),
        )

        val ids = repository.search("heart failure", 10).hits.map { it.headingId }
        val globalIds = SearchRanking.rank(
            "heart failure",
            repository.searchCandidates("heart failure", 10),
        ).map { it.candidate.result.id }

        assertEquals(listOf("title", "keyword", "hierarchy", "body"), ids)
        assertEquals(ids, globalIds)
    }

    @Test
    fun relaxed_global_retry_reaches_first_aid_rows_with_any_query_token() {
        val source = FakeIndexSource(
            rows = listOf(row("partial", "Acute care", body = "ischemic stroke")),
        )
        val repository = FirstAidRepository(source, allPdfs())

        val candidates = repository.searchCandidates(
            query = "acute ischemic",
            limit = 10,
            requireAllTokens = false,
        )

        assertEquals(listOf("partial"), candidates.map { it.result.id })
        assertEquals(listOf(false), source.searchMatchModes)
    }

    @Test
    fun dedicated_search_retries_with_any_token_only_after_a_healthy_strict_miss() {
        val partial = row("partial", "Shock management", body = "sepsis resuscitation")
        val source = object : FirstAidIndexDataSource {
            val modes = mutableListOf<Boolean>()
            override fun activeEdition(): String = "2026"
            override fun searchRows(query: NormalizedQuery, candidateLimit: Int, requireAllTokens: Boolean): FirstAidIndexRead {
                modes += requireAllTokens
                return FirstAidIndexRead(if (requireAllTokens) emptyList() else listOf(partial))
            }
            override fun rowByHeadingId(headingId: String, edition: String?): FirstAidIndexRead = FirstAidIndexRead(emptyList())
        }

        val response = FirstAidRepository(source, allPdfs()).searchWithFallback("sepsis shock", 10)

        assertEquals(listOf(true, false), source.modes)
        assertEquals(listOf("partial"), response.hits.map { it.headingId })
        assertTrue(response.broadenedMatch)
    }

    @Test
    fun dedicated_search_does_not_relax_a_strict_hit_or_an_artifact_failure() {
        val strictSource = FakeIndexSource(listOf(row("strict", "Sepsis shock")))
        val strict = FirstAidRepository(strictSource, allPdfs()).searchWithFallback("sepsis shock", 10)
        assertEquals(listOf(true), strictSource.searchMatchModes)
        assertTrue(!strict.broadenedMatch)

        val failureSource = FakeIndexSource(
            rows = emptyList(),
            availability = FirstAidAvailability.SCHEMA_UNSUPPORTED,
            message = "unsupported fixture",
        )
        val failure = FirstAidRepository(failureSource, allPdfs()).searchWithFallback("sepsis shock", 10)
        assertEquals(listOf(true), failureSource.searchMatchModes)
        assertEquals(FirstAidAvailability.SCHEMA_UNSUPPORTED, failure.diagnostics.availability)
    }

    @Test
    fun exact_row_pdf_is_required_even_when_an_unrelated_first_aid_pdf_exists() {
        val source = FakeIndexSource(listOf(row("missing", "Pneumonia", bookId = "missing.pdf")))
        val resolver = MapPdfResolver(
            mapOf("other-first-aid.pdf" to InstalledFirstAidPdf("/packs/other-first-aid.pdf", 900)),
        )

        val response = FirstAidRepository(source, resolver).search("pneumonia", 10)

        assertTrue(response.hits.isEmpty())
        assertEquals(FirstAidAvailability.PDF_MISSING, response.diagnostics.availability)
        assertEquals(1, response.diagnostics.skippedMissingPdf)
    }

    @Test
    fun one_search_resolves_each_exact_pdf_only_once() {
        var resolutions = 0
        val resolver = FirstAidPdfResolver { bookId ->
            resolutions += 1
            InstalledFirstAidPdf("/packs/$bookId", 900)
        }
        val repository = FirstAidRepository(
            FakeIndexSource(
                listOf(
                    row("one", "Myocardial infarction"),
                    row("two", "Acute myocardial infarction"),
                    row("three", "Myocardial infarction complications"),
                ),
            ),
            resolver,
        )

        assertEquals(3, repository.search("myocardial infarction", 10).hits.size)
        assertEquals(1, resolutions)
    }

    @Test
    fun one_search_caches_a_missing_exact_pdf_for_every_heading_in_that_book() {
        var resolutions = 0
        val repository = FirstAidRepository(
            FakeIndexSource(
                listOf(
                    row("one", "Pneumonia", bookId = "missing.pdf"),
                    row("two", "Pneumonia treatment", bookId = "missing.pdf"),
                ),
            ),
            FirstAidPdfResolver {
                resolutions += 1
                null
            },
        )

        val response = repository.search("pneumonia", 10)

        assertTrue(response.hits.isEmpty())
        assertEquals(2, response.diagnostics.skippedMissingPdf)
        assertEquals(1, resolutions)
    }

    @Test
    fun missing_exact_pdf_is_reported_when_first_aid_has_no_global_index_layer() {
        val repository = FirstAidRepository(
            FakeIndexSource(listOf(row("missing", "Pneumonia", bookId = "missing.pdf"))),
            MapPdfResolver(
                mapOf("other-first-aid.pdf" to InstalledFirstAidPdf("/packs/other.pdf", 900)),
            ),
        )
        val backend = LayeredSearchBackend(
            primary = SearchBackend { error("First Aid is not stored in the global index.") },
            local = SearchBackend { request ->
                repository.searchCandidates(
                    query = request.tokens.joinToString(" "),
                    limit = request.candidateLimit,
                    requireAllTokens = request.requireAllTokens,
                )
            },
        )
        val coordinator = SearchCoordinator(
            backend = backend,
            availability = SearchAvailabilityProvider { setOf(SearchSource.FIRSTAID) },
        )

        val response = coordinator.search(
            SearchRequest("pneumonia", setOf(SearchSource.FIRSTAID), mode = SearchMode.SOURCE),
        )

        assertTrue(response.flat.isEmpty())
        assertTrue(SearchSource.FIRSTAID in response.diagnostics.failedSources)
    }

    @Test
    fun active_edition_is_the_only_edition_emitted_and_resolved() {
        val source = FakeIndexSource(
            rows = listOf(
                row("same", "Old asthma", edition = "2025"),
                row("same", "Asthma", edition = "2026"),
            ),
            edition = "2026",
        )
        val repository = FirstAidRepository(source, allPdfs())

        val searched = repository.search("asthma", 10).hits.single()
        val resolved = repository.findByHeadingId("same").hit

        assertEquals("2026", searched.edition)
        assertEquals("Asthma", searched.title)
        assertEquals("2026", resolved?.edition)
        assertEquals(listOf("same" to "2026"), source.headingLookups)
    }

    @Test
    fun invalid_pages_and_malformed_regions_never_become_hits() {
        val nan = Float.NaN
        val repository = repository(
            rows = listOf(
                row("zero-page", "Sepsis", page = 0),
                row("past-end", "Sepsis", page = 901),
                row("nan", "Sepsis", coordinates = PdfRegionPoints(nan, 1f, 20f, 30f)),
                row("reversed", "Sepsis", coordinates = PdfRegionPoints(20f, 20f, 10f, 30f)),
                row("partial", "Sepsis", coordinatesMalformed = true),
                row("valid", "Sepsis", coordinates = PdfRegionPoints(10f, 20f, 110f, 220f)),
            ),
            pdfPageCount = 900,
        )

        val response = repository.search("sepsis", 20)

        assertEquals(listOf("valid"), response.hits.map { it.headingId })
        assertEquals(5, response.diagnostics.skippedInvalidRegion)
    }

    @Test
    fun missing_coordinates_are_allowed_for_an_explicit_full_page_fallback() {
        val hit = repository(rows = listOf(row("full", "Shock", page = 1, coordinates = null)))
            .search("shock", 5)
            .hits
            .single()

        assertNull(hit.coordinates)
        assertEquals(0, validatedPdfPageIndex(hit.page, 900))
        assertNull(validatedPdfPageIndex(0, 900))
        assertNull(validatedPdfPageIndex(901, 900))
    }

    @Test
    fun repository_propagates_explicit_index_diagnostics() {
        val source = FakeIndexSource(
            rows = emptyList(),
            availability = FirstAidAvailability.SCHEMA_UNSUPPORTED,
            message = "No supported heading table",
        )

        val response = FirstAidRepository(source, allPdfs()).search("asthma", 10)

        assertTrue(response.hits.isEmpty())
        assertEquals(FirstAidAvailability.SCHEMA_UNSUPPORTED, response.diagnostics.availability)
        assertEquals("No supported heading table", response.diagnostics.message)
    }

    @Test
    fun invalid_only_and_partially_invalid_results_have_visible_integrity_diagnostics() {
        val repository = repository(
            rows = listOf(
                row("invalid", "Sepsis", page = 0),
                row("valid", "Sepsis management", page = 12),
            ),
        )

        val partial = repository.search("sepsis", 10)
        val invalidOnly = repository(rows = listOf(row("invalid", "Shock", page = 0)))
            .search("shock", 10)

        assertEquals(listOf("valid"), partial.hits.map { it.headingId })
        assertTrue(partial.diagnostics.message.orEmpty().contains("1 invalid"))
        assertEquals(FirstAidAvailability.INDEX_INVALID, invalidOnly.diagnostics.availability)
        assertTrue(invalidOnly.diagnostics.message.orEmpty().contains("invalid"))
    }

    @Test
    fun pdf_render_bounds_cap_pathological_pages_and_reject_outside_regions() {
        val size = boundedPdfBitmapSize(pageWidth = 1, pageHeight = 100_000, targetWidth = 3_400)

        assertTrue(size != null)
        assertTrue(size!!.first > 0 && size.second > 0)
        assertTrue(size.first.toLong() * size.second <= MAX_RENDERED_BITMAP_PIXELS)
        assertNull(clampedPdfRegion(PdfRegionPoints(700f, 900f, 800f, 1_000f), 612, 792))
        assertEquals(
            PdfRegionPoints(600f, 780f, 612f, 792f),
            clampedPdfRegion(PdfRegionPoints(600f, 780f, 700f, 900f), 612, 792),
        )
    }

    @Test
    fun a_saturated_successful_fts_window_cannot_hide_a_better_like_candidate() {
        val weakFts = (0 until 240).map { index ->
            row("weak-$index", "Review $index", body = "sepsis", bm25 = -20.0 + index / 100.0)
        }
        val exactLike = row("exact", "Sepsis", bm25 = 0.0)

        val merged = mergeFirstAidCandidateRows(
            ftsRows = weakFts,
            likeRows = weakFts + exactLike,
            query = MedicalQueryNormalizer().normalized("sepsis"),
            limit = 240,
        )

        assertEquals(240, merged.size)
        assertEquals("exact", merged.first().headingId)
    }

    @Test
    fun search_backend_candidates_are_mapped_from_the_authoritative_repository_hits() {
        val repository = repository(
            rows = listOf(
                row(
                    "stable-heading",
                    "Nephrotic syndrome",
                    hierarchy = "Renal > Glomerular disease",
                    body = "Proteinuria and edema",
                ),
            ),
        )

        val candidates = repository.searchCandidates("nephrotic", 20)

        assertEquals(listOf("stable-heading"), candidates.map { it.result.id })
        assertEquals(SearchSource.FIRSTAID, candidates.single().result.source)
        assertEquals("region", candidates.single().result.kind)
        assertTrue(candidates.single().metadata.contains("Renal"))
    }

    @Test
    fun artifact_resolver_uses_an_exact_safe_path_across_later_data_roots() {
        val container = Files.createTempDirectory("medos-firstaid-artifact").toFile()
        val firstRoot = File(container, "empty").apply { mkdirs() }
        val laterRoot = File(container, "later").apply { mkdirs() }
        try {
            val pdf = File(laterRoot, "library/books/USMLE/First Aid 2026.pdf")
            pdf.parentFile?.mkdirs()
            pdf.writeBytes(byteArrayOf(1, 2, 3))
            val resolver = FirstAidArtifactResolver(listOf(firstRoot, laterRoot)) { 901 }

            val installed = resolver.resolve("USMLE/First Aid 2026.pdf")

            assertEquals(pdf.canonicalPath, installed?.canonicalPath)
            assertEquals(901, installed?.pageCount)
            assertNull(resolver.resolve("../First Aid 2026.pdf"))
            assertNull(resolver.resolve(pdf.absolutePath))
            assertNull(resolver.resolve("/library/books/USMLE/First Aid 2026.pdf"))
        } finally {
            container.deleteRecursively()
        }
    }

    @Test
    fun artifact_resolver_can_require_a_pdf_that_the_engine_can_actually_open() {
        val root = Files.createTempDirectory("medos-firstaid-corrupt").toFile()
        try {
            val pdf = File(root, "books/First Aid.pdf")
            pdf.parentFile?.mkdirs()
            pdf.writeBytes(byteArrayOf(1, 2, 3))
            val resolver = FirstAidArtifactResolver(
                roots = listOf(root),
                requireReadablePdf = true,
                pageCountProbe = { null },
            )

            assertNull(resolver.resolve("First Aid.pdf"))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun repository(
        rows: List<FirstAidIndexRow>,
        pdfPageCount: Int = 900,
    ) = FirstAidRepository(
        FakeIndexSource(rows),
        MapPdfResolver(mapOf(DEFAULT_BOOK to InstalledFirstAidPdf("/packs/$DEFAULT_BOOK", pdfPageCount))),
    )

    private fun allPdfs() = FirstAidPdfResolver { bookId ->
        InstalledFirstAidPdf("/packs/$bookId", 900)
    }

    private fun row(
        headingId: String,
        title: String,
        edition: String = "2026",
        bookId: String = DEFAULT_BOOK,
        page: Int = 10,
        coordinates: PdfRegionPoints? = null,
        hierarchy: String = "",
        body: String = "",
        keywords: String = "",
        bm25: Double = 0.0,
        coordinatesMalformed: Boolean = false,
    ) = FirstAidIndexRow(
        headingId = headingId,
        edition = edition,
        bookId = bookId,
        page = page,
        pageEnd = page,
        coordinates = coordinates,
        title = title,
        hierarchy = hierarchy,
        bodyText = body,
        keywords = keywords,
        bm25 = bm25,
        coordinatesMalformed = coordinatesMalformed,
    )

    private class MapPdfResolver(
        private val installed: Map<String, InstalledFirstAidPdf>,
    ) : FirstAidPdfResolver {
        override fun resolve(bookId: String): InstalledFirstAidPdf? = installed[bookId]
    }

    private class FakeIndexSource(
        private val rows: List<FirstAidIndexRow>,
        private val edition: String? = "2026",
        private val availability: FirstAidAvailability = FirstAidAvailability.READY,
        private val message: String? = null,
    ) : FirstAidIndexDataSource {
        val headingLookups = mutableListOf<Pair<String, String?>>()
        val searchMatchModes = mutableListOf<Boolean>()

        override fun activeEdition(): String? = edition

        override fun searchRows(
            query: NormalizedQuery,
            candidateLimit: Int,
            requireAllTokens: Boolean,
        ): FirstAidIndexRead {
            searchMatchModes += requireAllTokens
            return FirstAidIndexRead(rows.take(candidateLimit), availability, message)
        }

        override fun rowByHeadingId(headingId: String, edition: String?): FirstAidIndexRead {
            headingLookups += headingId to edition
            return FirstAidIndexRead(
                rows.filter { it.headingId == headingId && (edition == null || it.edition == edition) },
                availability,
                message,
            )
        }
    }

    private companion object {
        const val DEFAULT_BOOK = "USMLE/First Aid 2026.pdf"
    }
}
