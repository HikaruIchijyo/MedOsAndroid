package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderTextZoomTest {
    @Test
    fun effective_zoom_combines_reader_preference_with_system_font_scale() {
        assertEquals(150, effectiveReaderTextZoom(userZoomPercent = 100, systemFontScale = 1.5f))
        assertEquals(180, effectiveReaderTextZoom(userZoomPercent = 120, systemFontScale = 1.5f))
    }

    @Test
    fun effective_zoom_clamps_hostile_or_extreme_scale_values_safely() {
        assertEquals(100, effectiveReaderTextZoom(100, Float.NaN))
        assertEquals(100, effectiveReaderTextZoom(100, Float.POSITIVE_INFINITY))
        assertEquals(50, effectiveReaderTextZoom(80, 0.1f))
        assertEquals(300, effectiveReaderTextZoom(150, 4f))
    }
}
