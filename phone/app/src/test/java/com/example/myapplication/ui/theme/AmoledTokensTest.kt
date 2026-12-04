package com.example.myapplication.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Host-JVM checks for the AMOLED token ramp. Compose's `luminance()` is not used here:
 * the colours are opaque sRGB constants, so plain ARGB comparisons are enough.
 */
class AmoledTokensTest {
    private fun brightness(color: Color): Float = color.red + color.green + color.blue

    @Test
    fun amoled_background_is_true_black() {
        assertEquals(1f, AmoledBg.alpha)
        assertEquals(0f, AmoledBg.red)
        assertEquals(0f, AmoledBg.green)
        assertEquals(0f, AmoledBg.blue)
    }

    @Test
    fun amoled_surfaces_are_raised_above_the_background() {
        listOf(AmoledSurface, AmoledSurfaceVariant, AmoledElevated, AmoledSurfaceHigh).forEach { surface ->
            assertNotEquals(AmoledBg.value, surface.value)
            assertTrue("$surface should be lighter than AmoledBg", brightness(surface) > brightness(AmoledBg))
        }
        assertTrue(brightness(AmoledSurface) < brightness(AmoledSurfaceVariant))
        assertTrue(brightness(AmoledSurfaceVariant) < brightness(AmoledElevated))
        assertTrue(brightness(AmoledElevated) < brightness(AmoledSurfaceHigh))
    }

    @Test
    fun amoled_border_is_distinct_from_both_surface_and_background() {
        assertNotEquals(BorderColor.value, AmoledBg.value)
        assertNotEquals(BorderColor.value, AmoledSurface.value)
        assertTrue(brightness(BorderColor) > brightness(AmoledSurface))
    }
}
