package com.example.myapplication.data

import com.example.myapplication.ui.parseUtdTopic
import com.example.myapplication.ui.UtdGraphicInput
import com.example.myapplication.ui.cancelUtdReaderLoad
import com.example.myapplication.ui.normalizeUtdRelatedGraphics
import com.example.myapplication.ui.selectUtdTopicBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderLoadCoordinatorTest {
    private val coordinator = ReaderLoadCoordinator()

    @Test
    fun older_completion_cannot_replace_newer_request() {
        val a = coordinator.begin(ReaderRequest(ReaderSource.UTD, "A"))
        val b = coordinator.begin(ReaderRequest(ReaderSource.UTD, "B"))

        coordinator.complete(a, document("A"))

        val loading = coordinator.state as ReaderLoadState.Loading
        assertEquals(ReaderRequest(ReaderSource.UTD, "B"), loading.request)

        coordinator.complete(b, document("B"))

        assertEquals("B", (coordinator.state as ReaderLoadState.Content).document.id)
    }

    @Test
    fun missing_document_clears_old_content_and_shows_error() {
        val a = coordinator.begin(ReaderRequest(ReaderSource.UTD, "A"))
        coordinator.complete(a, document("A"))

        val b = coordinator.begin(ReaderRequest(ReaderSource.UTD, "missing"))

        assertEquals(ReaderRequest(ReaderSource.UTD, "missing"), (coordinator.state as ReaderLoadState.Loading).request)
        coordinator.fail(b, "Topic unavailable")

        val error = coordinator.state as ReaderLoadState.Error
        assertEquals("missing", error.request.id)
        assertEquals("Topic unavailable", error.message)
    }

    @Test
    fun unknown_document_cannot_commit_under_the_requested_identity() {
        val token = coordinator.begin(ReaderRequest(ReaderSource.UTD, "known"))

        coordinator.complete(token, document("unknown"))

        assertTrue(coordinator.state is ReaderLoadState.Loading)
    }

    @Test
    fun each_request_receives_a_new_generation() {
        val first = coordinator.begin(ReaderRequest(ReaderSource.AMBOSS, "1"))
        val second = coordinator.begin(ReaderRequest(ReaderSource.AMBOSS, "1"))

        assertTrue(second.generation > first.generation)
        assertEquals(second.generation, (coordinator.state as ReaderLoadState.Loading).generation)
    }

    @Test
    fun toolbar_back_cancellation_cannot_commit_after_leaving_reader() {
        val token = coordinator.begin(ReaderRequest(ReaderSource.UTD, "12"))

        assertEquals(ReaderLoadState.Idle, cancelUtdReaderLoad(coordinator, token))
        coordinator.complete(token, document("12"))

        assertTrue(coordinator.state is ReaderLoadState.Idle)
    }

    @Test
    fun malformed_utd_topic_payload_is_rejected_for_retry() {
        assertNull(parseUtdTopic("{not valid json"))
    }

    @Test
    fun bodyless_utd_topic_payload_is_rejected_for_retry() {
        assertNull(selectUtdTopicBody(emptyMap()))
        assertNull(selectUtdTopicBody(mapOf("bodyHtml" to "   ")))
    }

    @Test
    fun alternate_nonblank_utd_html_fields_remain_valid() {
        assertEquals("<p>Alternate body</p>", selectUtdTopicBody(mapOf("content" to "<p>Alternate body</p>")))
    }

    @Test
    fun uptodate_topic_retains_grouped_offline_graphics_for_the_reader_tools() {
        val graphics = normalizeUtdRelatedGraphics(
            listOf(
                UtdGraphicInput("79464", "Systemic inflammatory response", "TABLES", "table 1", "graphic_table"),
                UtdGraphicInput("67761", "Variola myocarditis", "PICTURES", "picture 1A", "graphic_picture"),
                UtdGraphicInput("79464", "Duplicate", "TABLES", "table duplicate", "graphic_table"),
                UtdGraphicInput("", "Missing id", "TABLES", "table 2", "graphic_table"),
            ),
        )

        assertEquals(listOf("79464", "67761"), graphics.map { it.id })
        assertEquals(listOf("TABLES", "PICTURES"), graphics.map { it.group })
        assertEquals(listOf("table 1", "picture 1A"), graphics.map { it.label })
    }

    @Test
    fun stale_failure_cannot_replace_newer_content() {
        val first = coordinator.begin(ReaderRequest(ReaderSource.AMBOSS, "1"))
        val second = coordinator.begin(ReaderRequest(ReaderSource.AMBOSS, "2"))
        coordinator.complete(second, document("2", ReaderSource.AMBOSS))

        coordinator.fail(first, "Article unavailable")

        assertEquals("2", (coordinator.state as ReaderLoadState.Content).document.id)
    }

    private fun document(id: String, source: ReaderSource = ReaderSource.UTD) = ReaderDocument(
        id = id,
        title = "Title $id",
        html = "<p>$id</p>",
        outline = emptyList(),
        baseUrl = "file:///reader/",
        source = source,
    )
}
