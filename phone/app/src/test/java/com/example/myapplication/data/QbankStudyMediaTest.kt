package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Test

class QbankStudyMediaTest {
    @Test fun declared_media_is_not_lost_or_duplicated_when_already_inline() {
        assertEquals(listOf("second.PNG", "clip.mp4"), supplementalQbankMediaNames(
            "first.jpg,second.PNG;second.png|clip.mp4", "<img src='file:///pack/first.jpg'>"))
    }
    @Test fun malformed_or_unsafe_declared_paths_never_become_external_assets() {
        assertEquals(listOf("valid.jpg"), supplementalQbankMediaNames("../private.jpg https://bad.example/image.png valid.jpg <script>.jpg", ""))
    }
}
