package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.myapplication.ui.findDrugBodySection
import com.example.myapplication.ui.ReaderNavigationDisposition
import com.example.myapplication.ui.readerNavigationDisposition

class DrugDocumentAssemblerTest {
    private val assembler = DrugDocumentAssembler()

    @Test
    fun plain_text_section_is_rendered_when_html_is_missing() {
        val prepared = assembler.combine(
            title = "Drug",
            sections = listOf(DrugSectionContent("Dosing", html = null, text = "Give with food.")),
            baseUrl = "file:///drugs/",
        )

        assertTrue(prepared.html.contains("Give with food."))
        assertFalse(prepared.html.contains("No data"))
        assertEquals("file:///drugs/", prepared.baseUrl)
    }

    @Test
    fun nonblank_sections_share_one_document_with_real_outline_anchors() {
        val prepared = assembler.combine(
            title = "Drug",
            sections = listOf(
                DrugSectionContent("Dosing", "<p>Dose</p>", null),
                DrugSectionContent("Adverse effects", "<p>Nausea</p>", null),
            ),
            baseUrl = "file:///drugs/",
        )

        assertEquals(listOf("drug", "dosing", "adverse-effects"), prepared.outline.map { it.anchorId })
        assertEquals(listOf(1, 2, 2), prepared.outline.map { it.level })
        assertTrue(prepared.html.contains("<h1 class=\"medos-drug-title\" id=\"drug\">Drug</h1>"))
        assertTrue(prepared.html.contains("id=\"dosing\""))
        assertTrue(prepared.html.contains("id=\"adverse-effects\""))
    }

    @Test
    fun missing_id_returns_error_for_its_own_request_after_successful_load() {
        val loader = DrugDocumentLoader(
            object : DrugDocumentRepository {
                override fun load(id: String): DrugDocumentPayload? =
                    if (id == "amoxicillin") {
                        DrugDocumentPayload(
                            title = "Amoxicillin",
                            sections = listOf(DrugSectionContent("Dosing", "<p>Dose</p>", null)),
                            baseUrl = "file:///drugs/",
                        )
                    } else {
                        null
                    }
            },
        )

        assertTrue(loader.load("amoxicillin") is ReaderLoadState.Content)
        val missing = loader.load("missing") as ReaderLoadState.Error
        assertEquals(ReaderSource.DRUGS, missing.request.source)
        assertEquals("missing", missing.request.id)
    }

    @Test
    fun body_match_resolves_to_the_preceding_real_section_anchor() {
        val outline = listOf(
            ArticleOutlineItem("dosing", "Dosing", 2),
            ArticleOutlineItem("adverse-effects", "Adverse effects", 2),
        )

        val result = findDrugBodySection(
            "<h2 id=\"dosing\">Dosing</h2><p>Take with food.</p><h2 id=\"adverse-effects\">Adverse effects</h2><p>Nausea</p>",
            "nausea",
            outline,
        )

        assertEquals("adverse-effects", result?.anchorId)
    }

    @Test
    fun hostile_html_is_stripped_without_losing_clinical_table_or_relative_image() {
        val prepared = assembler.combine(
            "Drug",
            listOf(
                DrugSectionContent(
                    "Dosing",
                    "<script>AndroidBridge.onLinkClick('x')</script><style>p{display:none}</style>" +
                        "<p onclick=\"alert(1)\">Use <a href=\"java&#x0a;script:alert(1)\">care</a>.</p>" +
                        "<iframe srcdoc=\"<script>x</script>\"></iframe><img src=\"images/dose.png\" onerror=\"x()\" srcset=\"https://bad/x 2x\">" +
                        "<table><tr><td>Clinical table</td></tr></table><a href=\"#dosing\">Jump</a>",
                    null,
                ),
            ),
            "file:///drugs/",
        )

        assertFalse(prepared.html.contains("<script", ignoreCase = true))
        assertFalse(prepared.html.contains("onclick", ignoreCase = true))
        assertFalse(prepared.html.contains("javascript:", ignoreCase = true))
        assertFalse(prepared.html.contains("srcdoc", ignoreCase = true))
        assertTrue(prepared.html.contains("Clinical table"))
        assertTrue(prepared.html.contains("src=\"images/dose.png\""))
        assertTrue(prepared.html.contains("href=\"#dosing\""))
    }

    @Test
    fun allowlist_rebuild_drops_malformed_active_markup_and_keeps_clinical_content() {
        val prepared = assembler.combine(
            "Drug",
            listOf(
                DrugSectionContent(
                    "Safety",
                    "<svg/onload=AndroidBridge.onLinkClick('x')><image href=https://bad/x></svg>" +
                        "<img/onerror=alert(1) src=https://bad/x><link rel=stylesheet href=https://bad/x>" +
                        "<video poster=https://bad/x><source src=https://bad/x></video>" +
                        "<a href=\"java&#x09;script:alert(1)\">bad</a><p>Use <strong>clinical judgment</strong> < 5 mg.</p>" +
                        "<ul><li>One</li></ul><table><tr><th>Dose</th><td>5 mg</td></tr></table>" +
                        "<img src=\"images/dose.png\" data-source=\"pack\" alt=\"Dose table\"><a href=\"#safety\">Jump</a>",
                    null,
                ),
            ),
            "file:///drugs/",
        )
        val html = prepared.html.lowercase()

        assertFalse(html.contains("svg"))
        assertFalse(html.contains("onload"))
        assertFalse(html.contains("onerror"))
        assertFalse(html.contains("https://bad"))
        assertFalse(html.contains("javascript:"))
        assertFalse(html.contains("<link"))
        assertTrue(prepared.html.contains("<p>Use <strong>clinical judgment</strong> &lt; 5 mg.</p>"))
        assertTrue(prepared.html.contains("<ul><li>One</li></ul>"))
        assertTrue(prepared.html.contains("<table><tr><th>Dose</th><td>5 mg</td></tr></table>"))
        assertTrue(prepared.html.contains("src=\"images/dose.png\""))
        assertTrue(prepared.html.contains("data-source=\"pack\""))
        assertTrue(prepared.html.contains("alt=\"Dose table\""))
        assertTrue(prepared.html.contains("href=\"#safety\""))
    }

    @Test
    fun quoted_greater_than_and_existing_entities_survive_attribute_reconstruction() {
        val prepared = assembler.combine(
            "Drug",
            listOf(DrugSectionContent("Monitoring", "<img src=\"images/crcl.png\" alt=\"CrCl > 50 &amp; stable\" title='A \"quote\" & B'>", null)),
            "file:///drugs/",
        )

        assertTrue(prepared.html.contains("alt=\"CrCl > 50 &amp; stable\""))
        assertTrue(prepared.html.contains("title=\"A &quot;quote&quot; &amp; B\""))
        assertFalse(prepared.html.contains("&amp;amp;"))
    }

    @Test
    fun navigation_attributes_reject_active_local_and_encoded_schemes_but_keep_safe_links() {
        val dangerous = listOf(
            "data:text/html,x", "about:blank", "file:///tmp/x.svg", "content://evil/x", "intent://evil",
            "javascript:alert(1)", "vbscript:x", "java&#x09;script:x", "java%0ascript:x",
        ).joinToString("") { "<a href=\"$it\">bad</a>" }
        val prepared = assembler.combine(
            "Drug",
            listOf(DrugSectionContent("Links", dangerous + "<a href=\"#links\">hash</a><a href=\"topic/2\">relative</a><a href=\"https://example.org/ref\">web</a>", null)),
            "file:///drugs/",
        )

        assertFalse(Regex("(?i)href=\\\"(?:data|about|file|content|intent|javascript|vbscript)").containsMatchIn(prepared.html))
        assertFalse(prepared.html.contains("java%0ascript", ignoreCase = true))
        assertTrue(prepared.html.contains("href=\"#links\""))
        assertTrue(prepared.html.contains("href=\"topic/2\""))
        assertTrue(prepared.html.contains("href=\"https://example.org/ref\""))
    }

    @Test
    fun bridge_clobber_id_and_svg_resource_are_removed_and_file_navigation_is_blocked() {
        val prepared = assembler.combine(
            "Drug",
            listOf(DrugSectionContent("Safety", "<p id=\"__medosReaderInstalled\">Text</p><svg><a href=\"file:///evil.svg\">x</a></svg>", null)),
            "file:///drugs/",
        )

        assertFalse(prepared.html.contains("__medosReaderInstalled"))
        assertFalse(prepared.html.contains("file:///evil.svg"))
        assertEquals(ReaderNavigationDisposition.BLOCK, readerNavigationDisposition("file:///drugs/evil.svg"))
        assertEquals(ReaderNavigationDisposition.BLOCK, readerNavigationDisposition("data:text/html,x"))
        assertEquals(ReaderNavigationDisposition.BLOCK, readerNavigationDisposition("about:blank"))
        assertEquals(ReaderNavigationDisposition.ROUTE_TO_APP, readerNavigationDisposition("https://example.org/ref"))
    }
}
