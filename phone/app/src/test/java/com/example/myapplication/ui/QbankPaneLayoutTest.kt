package com.example.myapplication.ui

import org.junit.Assert.*
import org.junit.Test

class QbankPaneLayoutTest {
    @Test fun unfolded_phone_pins_references_and_temporarily_hides_the_navigator() {
        val references = qbankPaneLayout(932, navigatorPinned = true, referencesPinned = true)
        assertTrue(references.referencesVisible)
        assertFalse(references.navigatorVisible)
        assertFalse(references.allowBoth)
        assertTrue(qbankPaneLayout(932, navigatorPinned = true, referencesPinned = false).navigatorVisible)
    }

    @Test fun closing_references_respects_a_previously_hidden_navigator() {
        val closed = qbankPaneLayout(932, navigatorPinned = false, referencesPinned = false)
        assertFalse(closed.navigatorVisible)
        assertFalse(closed.referencesVisible)
    }

    @Test fun compact_window_uses_sheets_and_wide_window_can_keep_both_panes() {
        val compact = qbankPaneLayout(839, navigatorPinned = true, referencesPinned = true)
        assertFalse(compact.canPin)
        assertFalse(compact.referencesVisible)
        assertFalse(compact.navigatorVisible)
        assertTrue(qbankPaneLayout(840, true, true).referencesVisible)
        assertFalse(qbankPaneLayout(1179, true, true).navigatorVisible)
        val wide = qbankPaneLayout(1180, navigatorPinned = true, referencesPinned = true)
        assertTrue(wide.allowBoth)
        assertTrue(wide.navigatorVisible)
        assertTrue(wide.referencesVisible)
    }
}
