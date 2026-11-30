package com.example.myapplication.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveBackStateTest {
    @Test
    fun library_pdf_keeps_navigation_hidden_with_or_without_fullscreen() {
        assertFalse(libraryReaderFocused(bookOpen = false, immersive = false))
        assertTrue(libraryReaderFocused(bookOpen = true, immersive = false))
        assertTrue(libraryReaderFocused(bookOpen = true, immersive = true))
        assertTrue(libraryReaderFocused(bookOpen = false, immersive = true))
    }

    @Test
    fun clinical_source_tabs_yield_the_viewport_to_an_open_reader() {
        assertTrue(clinicalSourceTabsVisible(readerActive = false, readerImmersive = false))
        assertFalse(clinicalSourceTabsVisible(readerActive = true, readerImmersive = false))
        assertFalse(clinicalSourceTabsVisible(readerActive = false, readerImmersive = true))
    }

    @Test
    fun library_back_closes_the_topmost_internal_surface_before_the_book() {
        assertEquals(
            LibraryBackTarget.RESULTS_SHEET,
            libraryBackTarget(
                resultsSheetVisible = true,
                textSheetVisible = true,
                indexSheetVisible = true,
                searchBarVisible = true,
                immersive = true,
                bookOpen = true,
            ),
        )
        assertEquals(
            LibraryBackTarget.TEXT_SHEET,
            libraryBackTarget(false, true, true, true, true, true),
        )
        assertEquals(
            LibraryBackTarget.INDEX_SHEET,
            libraryBackTarget(false, false, true, true, true, true),
        )
        assertEquals(
            LibraryBackTarget.SEARCH_BAR,
            libraryBackTarget(false, false, false, true, true, true),
        )
        assertEquals(
            LibraryBackTarget.IMMERSIVE,
            libraryBackTarget(false, false, false, false, true, true),
        )
        assertEquals(
            LibraryBackTarget.BOOK,
            libraryBackTarget(false, false, false, false, false, true),
        )
        assertEquals(
            null,
            libraryBackTarget(false, false, false, false, false, false),
        )
    }

    @Test
    fun calculator_detail_intercepts_back_for_every_detail_variant_only() {
        assertTrue(calculatorDetailIsOpen(nativeSelected = true, catalogSelected = false, unavailableSelected = false))
        assertTrue(calculatorDetailIsOpen(nativeSelected = false, catalogSelected = true, unavailableSelected = false))
        assertTrue(calculatorDetailIsOpen(nativeSelected = false, catalogSelected = false, unavailableSelected = true))
        assertFalse(calculatorDetailIsOpen(nativeSelected = false, catalogSelected = false, unavailableSelected = false))
    }

    @Test
    fun calculator_selection_round_trip_restores_an_open_detail_and_close_clears_it() {
        val selection = CalculatorDetailSelectionState()

        assertTrue(selection.consumeInitial("calc://bmi"))
        assertEquals("bmi", selection.selectedId)

        val restored = CalculatorDetailSelectionState.restore(selection.savedValues())
        assertEquals("bmi", restored.selectedId)

        restored.close()
        assertNull(restored.selectedId)
        assertFalse(restored.consumeInitial(null))
    }
}
