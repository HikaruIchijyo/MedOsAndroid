package com.example.myapplication.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedHeightTrackerTest {
    @Test
    fun first_report_for_a_document_sets_the_height() {
        val tracker = EmbeddedHeightTracker(tolerancePx = 4)
        tracker.beginDocument("doc-a")

        assertTrue(tracker.accept(900, "doc-a"))
    }

    @Test
    fun stale_reports_from_the_previous_document_are_ignored() {
        val tracker = EmbeddedHeightTracker(tolerancePx = 4)
        tracker.beginDocument("doc-a")
        assertTrue(tracker.accept(900, "doc-a"))

        tracker.beginDocument("doc-b")
        assertFalse(tracker.accept(2_400, "doc-a"))
        assertTrue(tracker.accept(640, "doc-b"))
    }

    @Test
    fun a_new_document_may_shrink_before_it_grows() {
        val tracker = EmbeddedHeightTracker(tolerancePx = 4)
        tracker.beginDocument("doc-a")
        assertTrue(tracker.accept(2_000, "doc-a"))

        tracker.beginDocument("doc-b")
        assertTrue(tracker.accept(500, "doc-b"))
    }

    @Test
    fun same_document_only_grows_beyond_the_tolerance() {
        val tracker = EmbeddedHeightTracker(tolerancePx = 4)
        tracker.beginDocument("doc-a")
        assertTrue(tracker.accept(800, "doc-a"))

        assertFalse(tracker.accept(796, "doc-a"))
        assertFalse(tracker.accept(804, "doc-a"))
        assertTrue(tracker.accept(820, "doc-a"))
        assertFalse(tracker.accept(810, "doc-a"))
    }

    @Test
    fun non_positive_reports_are_ignored() {
        val tracker = EmbeddedHeightTracker(tolerancePx = 4)
        tracker.beginDocument("doc-a")

        assertFalse(tracker.accept(0, "doc-a"))
        assertFalse(tracker.accept(-20, "doc-a"))
    }

    @Test
    fun a_small_shrink_in_the_same_document_is_ignored_as_reflow() {
        val tracker = EmbeddedHeightTracker(tolerancePx = 4)
        tracker.beginDocument("doc-a")
        assertTrue(tracker.accept(1_000, "doc-a"))

        assertFalse(tracker.accept(800, "doc-a"))
        assertTrue(tracker.accept(740, "doc-a"))
    }

    @Test
    fun a_large_shrink_in_the_same_document_is_accepted() {
        val tracker = EmbeddedHeightTracker(tolerancePx = 4)
        tracker.beginDocument("doc-a")
        assertTrue(tracker.accept(3_000, "doc-a"))

        // A blocked image reported at placeholder size, then hidden: the card must shrink.
        assertTrue(tracker.accept(900, "doc-a"))
        assertFalse(tracker.accept(880, "doc-a"))
    }
}
