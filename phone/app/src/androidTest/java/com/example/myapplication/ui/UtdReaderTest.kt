package com.example.myapplication.ui

import com.example.myapplication.data.parseUtdGraphicJson
import com.example.myapplication.data.ArticleOutline
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UtdReaderTest {
    @Test
    fun calculator_runtime_opt_in_requires_local_payload_calculator_metadata() {
        assertEquals(true, parseUtdTopic("""{"topicInfo":{"type":"calc"},"bodyHtml":"<form></form>"}""")?.localCalculator)
        assertEquals(false, parseUtdTopic("""{"topicInfo":{"type":"medical"},"bodyHtml":"<form></form>"}""")?.localCalculator)
        assertEquals(false, parseUtdTopic("""{"bodyHtml":"<form></form>"}""")?.localCalculator)
    }

    @Test
    fun internal_link_keeps_section_stored_on_the_target_entry() {
        val action = JSONObject("""{"meta":{"assetType":"topic","format":"json"},"data":[{"id":"1","type":"medical","section":"H7"}]}""")
        assertEquals(1, ArticleOutline.topicIdFromAction(action))
        assertEquals("H7", ArticleOutline.sectionFromAction(action))
    }

    @Test
    fun citation_and_contributor_actions_do_not_reopen_the_parent_topic() {
        assertNull(ArticleOutline.topicIdFromAction(JSONObject("""{"meta":{"assetType":"abstract","topicId":"1"},"data":[{"id":"1","type":"abstract"}]}""")))
        assertNull(ArticleOutline.topicIdFromAction(JSONObject("""{"meta":{"assetType":"topic","assetComponent":"contributors","topicId":"1"},"data":[{"type":"contributor"}]}""")))
    }

    @Test
    fun local_topic_json_exposes_related_tables_and_pictures() {
        val parsed = parseUtdTopic(
            """{
              "bodyHtml":"<p>Body</p>",
              "relatedGraphics":[
                {"headingTitle":"TABLES","graphics":[
                  {"graphicInfo":{"id":"79464","displayName":"Systemic inflammatory response","subtype":"graphic_table"},"label":"table 1"}
                ]},
                {"headingTitle":"PICTURES","graphics":[
                  {"graphicInfo":{"id":"67761","displayName":"Variola myocarditis","subtype":"graphic_picture"},"label":"picture 1A"}
                ]}
              ]
            }""",
        )

        assertNotNull(parsed)
        assertEquals(listOf("79464", "67761"), parsed?.graphics?.map { it.id })
        assertEquals(listOf("TABLES", "PICTURES"), parsed?.graphics?.map { it.group })
    }

    @Test
    fun encrypted_picture_shape_routes_full_resolution_bitmap_to_native_viewer() {
        val graphic = parseUtdGraphicJson(
            graphicId = "61786",
            json = """{
              "graphicInfo":{"displayName":"Toxic shock syndrome - macular erythema","title":"Toxic shock syndrome"},
              "imageHtml":"<div><div>Toxic shock syndrome</div><img src='61786.jpg'><div>Macular erythema is present on the arm.</div></div>",
              "base64Image":"/9j/example"
            }""",
        )

        assertEquals("data:image/jpeg;base64,/9j/example", graphic.imageUrl)
        assertEquals("Macular erythema is present on the arm.", graphic.caption)
    }
}
