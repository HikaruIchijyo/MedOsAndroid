package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalculatorCatalogRepositoryTest {
    @Test
    fun catalog_description_is_readable_and_falls_back_when_blank() {
        assertEquals(
            "First line\nSecond line",
            CalculatorCatalogRepository.readableDescription(
                "<p>First <b>line</b></p><p>Second&nbsp;line</p>",
                "Fallback",
            ),
        )
        assertEquals(
            "Fallback",
            CalculatorCatalogRepository.readableDescription("  ", "Fallback"),
        )
    }

    @Test
    fun metadata_only_mdcalc_entry_is_reference() {
        assertEquals(
            CalculatorExecutionStatus.REFERENCE,
            CalculatorCatalogRepository.classify(source = "MDCalc", localDataPresent = true, executable = false),
        )
    }

    @Test
    fun missing_source_file_is_unavailable() {
        assertEquals(
            CalculatorExecutionStatus.UNAVAILABLE_DATA,
            CalculatorCatalogRepository.classify(source = "Lexi", localDataPresent = false, executable = false),
        )
    }

    @Test
    fun initial_id_resolves_after_catalog_load() {
        val state = CalculatorSelectionState(requestedId = "mdcalc:42")

        state.onCatalogLoaded(listOf(catalogEntry(id = "mdcalc_42")))

        assertEquals("mdcalc_42", state.selectedEntry?.id)
        assertNull(state.requestedId)
    }

    @Test
    fun calculator_aliases_share_one_canonical_catalog_id() {
        assertEquals("lexi_123", CalculatorCatalogIds.normalize("lexi-calc:123"))
        assertEquals("lexi_123", CalculatorCatalogIds.normalize("lexi_123"))
        assertEquals("mdcalc_42", CalculatorCatalogIds.normalize("mdcalc:42"))
        assertEquals("bmi", CalculatorCatalogIds.normalize("calc://bmi"))
    }

    @Test
    fun search_and_catalog_resolution_use_the_same_canonical_id() {
        assertEquals("lexi_123", SearchService.calculatorCatalogId("lexi-calc:123"))
        assertEquals(
            "lexi_123",
            CalculatorCatalogRepository.resolveAfterLoad(
                "lexi-calc:123",
                listOf(catalogEntry(id = "lexi_123")),
            )?.id,
        )
    }

    @Test
    fun unknown_initial_id_is_retained_as_unavailable_after_catalog_load() {
        val state = CalculatorSelectionState(requestedId = "not-present")

        state.onCatalogLoaded(listOf(catalogEntry(id = "mdcalc_42")))

        assertEquals("not-present", state.unavailableId)
        assertNull(state.requestedId)
    }

    @Test
    fun local_utd_calculator_url_is_a_topic_reference_locator() {
        assertEquals(
            LocalContentLocator.UtdTopic(topicId = "31415", anchor = "calculator"),
            SearchService.localContentLocator("file:///offline/uptodate/article.htm?topic=31415#calculator"),
        )
    }

    @Test
    fun local_topic_htm_id_url_preserves_topic_and_anchor() {
        assertEquals(
            LocalContentLocator.UtdTopic(topicId = "123", anchor = "dose-calculator"),
            SearchService.localContentLocator("file:///offline/uptodate/topic.htm?id=123#dose-calculator"),
        )
    }

    @Test
    fun nonexact_topic_htm_title_preserves_original_local_url_and_anchor() {
        val original = "file:///offline/uptodate/topic.htm?id=123#dose-calculator"
        assertEquals(
            original,
            CalculatorCatalogRepository.routeLocalUtdCalculatorLink(original, "BMI calculator"),
        )
    }

    @Test
    fun formula_failure_downgrades_validated_entry_to_reference() {
        val validated = catalogEntry(id = "mdcalc_42").copy(executionStatus = CalculatorExecutionStatus.VALIDATED)

        assertEquals(
            CalculatorExecutionStatus.REFERENCE,
            CalculatorCatalogRepository.effectiveStatus(validated, executionFailed = true),
        )
    }

    @Test
    fun exact_native_title_routes_through_the_production_calculator_link_scheme() {
        assertEquals(
            "calc://bmi",
            CalculatorCatalogRepository.routeLocalUtdCalculatorLink(
                url = "file:///offline/uptodate/article.htm?topic=31415#calculator",
                title = "BMI",
            ),
        )
    }

    @Test
    fun nonexact_native_title_keeps_the_original_local_utd_url_and_anchor() {
        val original = "file:///offline/uptodate/article.htm?topic=31415#calculator"
        assertEquals(
            original,
            CalculatorCatalogRepository.routeLocalUtdCalculatorLink(
                url = original,
                title = "BMI calculator",
            ),
        )
    }

    private fun catalogEntry(id: String) = CalculatorCatalogEntry(
        id = id,
        title = "Catalog entry",
        category = "General",
        description = "Local catalog entry",
        source = "MDCalc",
    )
}
