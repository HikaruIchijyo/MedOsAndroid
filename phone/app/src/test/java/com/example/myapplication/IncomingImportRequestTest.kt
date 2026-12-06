package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IncomingImportRequestTest {
    private val view = "android.intent.action.VIEW"
    private val send = "android.intent.action.SEND"

    @Test
    fun view_accepts_a_zip_uri_with_a_zip_mime_type() {
        val uri = "content://com.example.provider/document/bundle.zip"

        assertEquals(uri, IncomingImportRequest.resolve(view, uri, "application/zip"))
    }

    @Test
    fun view_accepts_a_zip_uri_without_a_mime_type() {
        val uri = "content://com.example.provider/document/mingming%20pack.zip"

        assertEquals(uri, IncomingImportRequest.resolve(view, uri, null))
    }

    @Test
    fun send_accepts_a_shared_zip_stream() {
        val uri = "content://com.example.provider/document/pack.zip"

        assertEquals(uri, IncomingImportRequest.resolve(send, uri, "application/x-zip-compressed"))
    }

    @Test
    fun generic_octet_stream_needs_a_zip_filename() {
        val uri = "content://com.example.provider/document/pack"

        assertNull(IncomingImportRequest.resolve(send, uri, "application/octet-stream"))
        assertEquals(
            "$uri.zip",
            IncomingImportRequest.resolve(send, "$uri.zip", "application/octet-stream"),
        )
    }

    @Test
    fun other_or_missing_mime_types_still_need_a_zip_filename() {
        val uri = "content://com.example.provider/document/pack"

        assertNull(IncomingImportRequest.resolve(view, uri, "text/plain"))
        assertEquals(
            "$uri.zip",
            IncomingImportRequest.resolve(view, "$uri.zip", "text/plain"),
        )
    }

    @Test
    fun other_actions_and_deep_links_are_rejected() {
        assertNull(IncomingImportRequest.resolve("android.intent.action.MAIN", "file:///tmp/a.zip", "application/zip"))
        assertNull(IncomingImportRequest.resolve(view, "medos://search?q=sepsis", null))
        assertNull(IncomingImportRequest.resolve(view, "https://example.com/a.zip", null))
    }

    @Test
    fun blank_data_is_rejected() {
        assertNull(IncomingImportRequest.resolve(view, "   ", "application/zip"))
        assertNull(IncomingImportRequest.resolve(send, null, "application/zip"))
    }

    @Test
    fun an_already_consumed_uri_is_not_reopened_after_recreation() {
        val uri = "content://com.example.provider/document/pack.zip"

        assertEquals(uri, IncomingImportRequest.resolve(view, uri, "application/zip"))
        assertNull(IncomingImportRequest.resolve(view, uri, "application/zip", setOf(uri)))
        assertEquals(
            uri,
            IncomingImportRequest.resolve(view, uri, "application/zip", setOf("$uri.old")),
        )
    }

    @Test
    fun a_genuine_new_share_of_the_same_uri_is_allowed() {
        val uri = "content://com.example.provider/document/pack.zip"

        assertNull(IncomingImportRequest.resolve(send, uri, "application/zip", setOf(uri)))
        assertEquals(
            uri,
            IncomingImportRequest.resolve(send, uri, "application/zip", emptySet()),
        )
    }
}
