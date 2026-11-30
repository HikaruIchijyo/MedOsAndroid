package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UtdRepositoryTest {
    @Test
    fun picture_payload_exposes_native_image_and_readable_caption() {
        val graphic = assembleUtdGraphic(
            graphicId = "61786",
            displayTitle = "Toxic shock syndrome - macular erythema",
            sourceTitle = "Toxic shock syndrome",
            html = "<div class='graphic'><div class='ttl'>Toxic shock syndrome</div>" +
                "<div class='cntnt'><img src='61786.jpg'></div>" +
                "<div class='caption'>Macular erythema is present on the arm.<br>Graphic 61786.</div></div>",
            rawImage = "iVBORw0KGgoAAA",
        )

        assertEquals("Toxic shock syndrome - macular erythema", graphic.title)
        assertEquals("data:image/png;base64,iVBORw0KGgoAAA", graphic.imageUrl)
        assertTrue(graphic.caption.contains("Macular erythema is present on the arm."))
        assertFalse(graphic.caption.startsWith("Toxic shock syndrome"))
    }

    @Test
    fun table_payload_stays_in_responsive_html_viewer() {
        val graphic = assembleUtdGraphic(
            graphicId = "table-1",
            displayTitle = "Clinical table",
            sourceTitle = "Clinical table",
            html = "<table><tr><td>Result</td></tr></table>",
            rawImage = null,
        )

        assertEquals(null, graphic.imageUrl)
        assertTrue(graphic.html.contains("<table>"))
    }
}
