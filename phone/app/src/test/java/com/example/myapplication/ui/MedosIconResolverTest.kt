package com.example.myapplication.ui

import com.example.myapplication.data.IconStyle
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class MedosIconResolverTest {
    @Test
    fun every_key_resolves_in_material_for_both_selection_states() {
        MedosIcon.entries.forEach { key ->
            assertNotNull("Material vector missing for $key", materialIcon(key, selected = false))
            assertNotNull("Selected Material vector missing for $key", materialIcon(key, selected = true))
        }
    }

    @Test
    fun every_key_has_a_lucide_mapping() {
        MedosIcon.entries.forEach { key ->
            assertNotNull("Lucide vector missing for $key", lucideIcon(key))
            assertNotNull("Lucide resolution missing for $key", medosIcon(key, IconStyle.Lucide))
        }
    }

    @Test
    fun unmapped_lucide_key_falls_back_to_the_material_vector() {
        val fallback = resolveMedosIcon(MedosIcon.Home, IconStyle.Lucide, lucide = { null })

        assertSame(medosIcon(MedosIcon.Home, IconStyle.Material), fallback)
    }

    @Test
    fun lucide_and_material_are_distinct_vector_sets() {
        assertNotSame(
            medosIcon(MedosIcon.Home, IconStyle.Material),
            medosIcon(MedosIcon.Home, IconStyle.Lucide),
        )
    }

    @Test
    fun selected_material_uses_the_filled_variant() {
        assertNotSame(
            medosIcon(MedosIcon.Home, IconStyle.Material, selected = false),
            medosIcon(MedosIcon.Home, IconStyle.Material, selected = true),
        )
    }
}
