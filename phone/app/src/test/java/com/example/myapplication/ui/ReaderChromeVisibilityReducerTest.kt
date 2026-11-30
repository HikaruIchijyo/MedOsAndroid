package com.example.myapplication.ui

import com.example.myapplication.data.ReaderSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderChromeVisibilityReducerTest {
    @Test
    fun uptodate_native_actions_are_routed_to_the_offline_reader() {
        assertEquals(
            ReaderNavigationDisposition.ROUTE_TO_APP,
            readerNavigationDisposition("uptodateappaction://%7B%22meta%22%3A%7B%22assetType%22%3A%22topic%22%7D%7D"),
        )
    }

    @Test
    fun source_switch_labels_are_compact_and_unambiguous() {
        assertEquals("UT", ReaderSource.UTD.shortReaderLabel())
        assertEquals("AB", ReaderSource.AMBOSS.shortReaderLabel())
        assertEquals("UW", ReaderSource.UWORLD_LIBRARY.shortReaderLabel())
        assertEquals("Rx", ReaderSource.DRUGS.shortReaderLabel())
    }

    @Test
    fun first_position_and_small_jitter_keep_chrome_visible() {
        var state = ReaderChromeScrollState()

        state = reduceReaderChromeVisibility(state, 240)
        state = reduceReaderChromeVisibility(state, 252)
        state = reduceReaderChromeVisibility(state, 244)

        assertTrue(state.visible)
    }

    @Test
    fun sustained_downward_reading_collapses_chrome_after_leaving_top() {
        var state = ReaderChromeScrollState()
        listOf(0, 30, 58, 86).forEach { position ->
            state = reduceReaderChromeVisibility(state, position)
        }

        assertFalse(state.visible)
    }

    @Test
    fun upward_reading_restores_chrome_without_requiring_the_top() {
        var state = ReaderChromeScrollState()
        listOf(0, 40, 80, 120).forEach { position ->
            state = reduceReaderChromeVisibility(state, position)
        }
        assertFalse(state.visible)

        listOf(108, 92).forEach { position ->
            state = reduceReaderChromeVisibility(state, position)
        }

        assertTrue(state.visible)
    }

    @Test
    fun returning_near_top_always_restores_chrome() {
        var state = ReaderChromeScrollState()
        listOf(0, 40, 80, 120).forEach { position ->
            state = reduceReaderChromeVisibility(state, position)
        }

        state = reduceReaderChromeVisibility(state, 20)

        assertTrue(state.visible)
    }

    @Test
    fun reset_state_shows_chrome_for_a_new_document_even_when_restored_mid_article() {
        val restored = reduceReaderChromeVisibility(ReaderChromeScrollState(), 1_200)

        assertTrue(restored.visible)
    }
}
