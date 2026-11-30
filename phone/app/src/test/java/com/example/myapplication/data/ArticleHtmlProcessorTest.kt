package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.myapplication.ui.OutlineNavigationQueue
import com.example.myapplication.ui.OutlineTarget

class ArticleHtmlProcessorTest {
    private val processor = ArticleHtmlProcessor()

    @Test
    fun heading_ids_exist_in_returned_html() {
        val prepared = processor.prepare("<h2>MANAGEMENT</h2><p>Body</p>")

        assertEquals("management", prepared.outline.single().anchorId)
        assertEquals("Management", prepared.outline.single().title)
        assertTrue(prepared.html.contains("<h2 id=\"management\">Management</h2>"))
    }

    @Test
    fun duplicate_headings_receive_stable_suffixes() {
        val prepared = processor.prepare("<h2>Treatment</h2><p>A</p><h2>Treatment</h2><p>B</p>")

        assertEquals(listOf("treatment", "treatment-2"), prepared.outline.map { it.anchorId })
        assertTrue(prepared.html.contains("<h2 id=\"treatment\">Treatment</h2>"))
        assertTrue(prepared.html.contains("<h2 id=\"treatment-2\">Treatment</h2>"))
    }

    @Test
    fun heading_anchor_paragraph_preserves_its_id_and_does_not_duplicate_nested_span() {
        val prepared = processor.prepare(
            "<p id=\"intro-anchor\" class=\"headingAnchor\"><span class=\"h1\">INTRODUCTION</span></p><p>Clinical body.</p>"
        )

        assertEquals(listOf("intro-anchor"), prepared.outline.map { it.anchorId })
        assertEquals(listOf("Introduction"), prepared.outline.map { it.title })
        assertTrue(
            prepared.html.contains(
                "<p id=\"intro-anchor\" class=\"headingAnchor medos-section-heading medos-heading-level-1\" role=\"heading\" aria-level=\"1\">",
            ),
        )
        assertEquals(1, Regex("<span class=\"h1 medos-heading-label\"").findAll(prepared.html).count())
        assertTrue(prepared.html.contains("<span class=\"h1 medos-heading-label\" role=\"heading\" aria-level=\"1\">Introduction</span>"))
        assertTrue(prepared.html.contains("<p>Clinical body.</p>"))
    }

    @Test
    fun uptodate_heading_levels_and_lead_paragraphs_gain_phone_reading_structure() {
        val prepared = processor.prepare(
            "<p class=\"headingAnchor\" id=\"H1\"><span class=\"h1\" role=\"heading\" aria-level=\"2\">EPIDEMIOLOGY</span></p>" +
                "<p class=\"headingAnchor\" id=\"H2\"><span class=\"h3\" role=\"heading\" aria-level=\"4\">Profiles of acute myocarditis</span>" +
                "<span class=\"headingEndMark\">&#160;&#8212;&#160;</span>Among patients, presentation varies.</p>",
        )

        assertEquals(listOf(2, 4), prepared.outline.map { it.level })
        assertEquals(listOf("Epidemiology", "Profiles of acute myocarditis"), prepared.outline.map { it.title })
        assertTrue(prepared.html.contains("class=\"headingAnchor medos-section-heading medos-heading-level-2\""))
        assertTrue(prepared.html.contains("class=\"headingAnchor medos-lead-paragraph medos-heading-level-4\""))
        assertTrue(prepared.html.contains("class=\"h3 medos-heading-label\""))
        assertTrue(prepared.html.contains("Among patients, presentation varies."))
        assertEquals(1, Regex("Among patients, presentation varies\\.").findAll(prepared.html).count())
    }

    @Test
    fun source_class_headings_use_name_or_generated_ids_in_the_rendered_html() {
        val prepared = processor.prepare(
            "<div name=\"assessment-source\" class=\"article-body-header\">ASSESSMENT</div>" +
                "<span class=\"section-title\">FOLLOW UP</span>"
        )

        assertEquals(listOf("assessment-source", "follow-up"), prepared.outline.map { it.anchorId })
        assertEquals(listOf(2, 2), prepared.outline.map { it.level })
        assertTrue(prepared.html.contains("name=\"assessment-source\" class=\"article-body-header\" id=\"assessment-source\""))
        assertTrue(prepared.html.contains("<span class=\"section-title\" id=\"follow-up\""))
        assertTrue(prepared.html.contains("role=\"heading\" aria-level=\"2\">Follow UP</span>"))
    }

    @Test
    fun pseudo_headings_gain_real_heading_aria_without_changing_their_source_tag() {
        val prepared = processor.prepare(
            "<div class=\"article-body-header\">ASSESSMENT</div>" +
                "<p class=\"headingAnchor\"><span class=\"h1\">PLAN</span></p>",
        )

        assertTrue(prepared.html.contains("role=\"heading\""))
        assertTrue(prepared.html.contains("aria-level=\"2\""))
        assertTrue(prepared.html.contains("aria-level=\"1\""))
        assertEquals(listOf(2, 1), prepared.outline.map { it.level })
    }

    @Test
    fun existing_aria_heading_is_outlined_and_preserves_its_declared_level() {
        val prepared = processor.prepare(
            "<div role='heading' aria-level='4'>SPECIAL POPULATIONS</div>",
        )

        assertEquals(listOf("Special Populations"), prepared.outline.map { it.title })
        assertEquals(listOf(4), prepared.outline.map { it.level })
        assertTrue(prepared.html.contains("role='heading' aria-level='4' id=\"special-populations\""))
    }

    @Test
    fun real_html_heading_keeps_its_native_level_for_accessibility_and_outline_depth() {
        val prepared = processor.prepare("<h5>MONITORING DETAILS</h5>")

        assertEquals(5, prepared.outline.single().level)
        assertTrue(prepared.html.contains("<h5 id=\"monitoring-details\">Monitoring Details</h5>"))
    }

    @Test
    fun plural_article_body_headers_class_is_a_semantic_heading() {
        val prepared = processor.prepare("<div class=\"article-body-headers\">CLINICAL PEARLS</div>")

        assertEquals(listOf("clinical-pearls"), prepared.outline.map { it.anchorId })
        assertTrue(prepared.html.contains("class=\"article-body-headers\" id=\"clinical-pearls\""))
    }

    @Test
    fun ordinary_containers_do_not_mask_nested_real_headings_or_change_body_text() {
        val prepared = processor.prepare("<div><h2>TREATMENT</h2><p>Preserve PaCO2 exactly.</p></div>")

        assertEquals(listOf("treatment"), prepared.outline.map { it.anchorId })
        assertTrue(prepared.html.contains("<h2 id=\"treatment\">Treatment</h2>"))
        assertTrue(prepared.html.contains("<p>Preserve PaCO2 exactly.</p>"))
    }

    @Test
    fun data_id_is_not_mistaken_for_an_anchor_id() {
        val prepared = processor.prepare("<h2 data-id=\"source-row\">Title</h2>")

        assertEquals("title", prepared.outline.single().anchorId)
        assertTrue(prepared.html.contains("data-id=\"source-row\" id=\"title\""))
        assertFalse(prepared.html.contains("<h2 data-id=\"source-row\">"))
    }

    @Test
    fun outline_list_without_explicit_targets_never_fabricates_dom_anchors() {
        assertTrue(ArticleOutline.fromUtdOutlineHtml("<ul><li>Introduction</li><li>Diagnosis</li></ul>").isEmpty())
    }

    @Test
    fun preparation_does_not_change_paragraph_text() {
        val source = "Do not alter Na+, PaCO2, HIV, or 5-FU."
        val prepared = processor.prepare("<h2>LABS</h2><p>$source</p>")

        assertTrue(prepared.html.contains("<p>$source</p>"))
    }

    @Test
    fun unresolved_article_metadata_tokens_are_rendered_as_honest_local_edition_copy() {
        val prepared = processor.prepare(
            "<p>Literature review current through: ${'$'}literature-review-date${'$'}.</p>" +
                "<p>Costs remain ${'$'}5 and dose remains 5-FU.</p>",
        )

        assertTrue(
            prepared.html.contains(
                "<p>Literature review current through: not available in this local edition.</p>",
            ),
        )
        assertTrue(prepared.html.contains("<p>Costs remain ${'$'}5 and dose remains 5-FU.</p>"))
        assertFalse(prepared.html.contains("${'$'}literature-review-date${'$'}"))
    }

    @Test
    fun metadata_cleanup_changes_only_visible_text_nodes_not_markup_script_or_style() {
        val prepared = processor.prepare(
            "<a title=\"threshold > ${'$'}attribute-token${'$'}\">Keep</a>" +
                "<script>const token = '${'$'}script-token${'$'}';</script>" +
                "<style>.${'$'}style-token${'$'} { color: red; }</style>" +
                "<p>Updated: ${'$'}visible-token${'$'}.</p>",
        )

        assertTrue(prepared.html.contains("title=\"threshold > ${'$'}attribute-token${'$'}\""))
        assertTrue(prepared.html.contains("const token = '${'$'}script-token${'$'}';"))
        assertTrue(prepared.html.contains(".${'$'}style-token${'$'} { color: red; }"))
        assertTrue(prepared.html.contains("<p>Updated: not available in this local edition.</p>"))
    }

    @Test
    fun tolerated_raw_clinical_comparison_does_not_hide_later_metadata_tokens() {
        val prepared = processor.prepare(
            "<p>Threshold < 5. Updated: ${'$'}review-date${'$'}.</p>",
        )

        assertTrue(
            prepared.html.contains(
                "<p>Threshold < 5. Updated: not available in this local edition.</p>",
            ),
        )
    }

    @Test
    fun heading_humanization_preserves_short_clinical_abbreviations() {
        val prepared = processor.prepare("<h2>HIV AND COPD MANAGEMENT</h2><p>HIV and COPD remain exact body text.</p>")

        assertTrue(prepared.html.contains("<h2 id=\"hiv-and-copd-management\">HIV and COPD Management</h2>"))
        assertTrue(prepared.html.contains("<p>HIV and COPD remain exact body text.</p>"))
    }

    @Test
    fun uptodate_all_caps_headings_lowercase_common_short_words_but_keep_acronyms() {
        val prepared = processor.prepare(
            "<p class=\"headingAnchor\"><span class=\"h1\">NORMAL RESPONSE TO INFECTION IN HIV</span>" +
                "<span class=\"headingEndMark\">&#160;&#8212;&#160;</span></p>",
        )

        assertEquals("Normal Response to Infection in HIV", prepared.outline.single().title)
        assertTrue(prepared.html.contains(">Normal Response to Infection in HIV</span>"))
    }

    @Test
    fun uptodate_self_closing_spacer_paragraph_does_not_consume_the_following_section_heading() {
        val prepared = processor.prepare(
            "<p/><p class=\"headingAnchor\" id=\"H2\"><span class=\"h1\" role=\"heading\" aria-level=\"2\">DEFINITIONS</span></p>" +
                "<p>Clinical body.</p>",
        )

        assertEquals(listOf("Definitions"), prepared.outline.map { it.title })
        assertTrue(prepared.html.contains("class=\"headingAnchor medos-section-heading medos-heading-level-2\""))
        assertTrue(prepared.html.contains(">Definitions</span>"))
        assertTrue(prepared.html.startsWith("<p/><p"))
    }

    @Test
    fun supplementary_numeric_entities_decode_as_code_points_for_outline_text() {
        val prepared = processor.prepare("<h2>&#x1F600; SMILE</h2>")

        assertEquals("😀 Smile", prepared.outline.single().title)
        assertEquals("smile", prepared.outline.single().anchorId)
    }

    @Test
    fun outline_target_is_consumed_once_per_document_and_nonce() {
        val queue = OutlineNavigationQueue()
        val first = OutlineTarget("diagnosis", requestNonce = 1L)

        queue.request(first)
        assertEquals(first, queue.consume("load-a"))
        assertNull(queue.consume("load-a"))
        queue.request(first.copy(requestNonce = 2L))
        assertEquals(first.copy(requestNonce = 2L), queue.consume("load-a"))
        assertNull(queue.consume("load-a"))
    }

    @Test
    fun existing_and_hostile_ids_are_preserved_or_safely_uniquified_in_rendered_dom() {
        val prepared = processor.prepare(
            "<h2 id='already'>Overview</h2><h2 id='already'>Overview</h2><h2>  5-FU &amp; HIV / C++  </h2>"
        )

        assertEquals(listOf("already", "overview", "5-fu-hiv-c"), prepared.outline.map { it.anchorId })
        assertTrue(prepared.html.contains("<h2 id='already'>Overview</h2>"))
        assertTrue(prepared.html.contains("<h2 id=\"overview\">Overview</h2>"))
        assertTrue(prepared.html.contains("id=\"5-fu-hiv-c\""))
    }

    @Test
    fun malformed_markup_keeps_clinical_text_and_generates_outline_from_actual_heading_ids() {
        val source = "PaCO2 &amp; Na+ remain clinically meaningful."
        val prepared = processor.prepare("<h2 class='article-body-header'>DIAGNOSIS &amp; MANAGEMENT<p>$source")

        assertEquals(listOf("diagnosis-management"), prepared.outline.map { it.anchorId })
        assertEquals("Diagnosis & Management", prepared.outline.single().title)
        assertTrue(prepared.html.contains(source))
    }
}
