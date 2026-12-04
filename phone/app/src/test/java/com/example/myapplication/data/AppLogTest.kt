package com.example.myapplication.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppLogTest {
    @Before fun clearBefore() = AppLog.clear()
    @After fun clearAfter() = AppLog.clear()

    @Test fun buffer_keeps_only_the_most_recent_entries() {
        repeat(AppLog.MAX_ENTRIES + 25) { index -> AppLog.d("T", "entry $index") }
        val entries = AppLog.snapshot()
        assertEquals(AppLog.MAX_ENTRIES, entries.size)
        assertEquals("entry ${AppLog.MAX_ENTRIES + 24}", entries.first().message)
        assertEquals("entry 25", entries.last().message)
    }

    @Test fun snapshot_is_newest_first() {
        AppLog.i("T", "first")
        AppLog.w("T", "second")
        assertEquals(listOf("second", "first"), AppLog.snapshot().map { it.message })
    }

    @Test fun clear_empties_the_buffer() {
        AppLog.e("T", "boom")
        AppLog.clear()
        assertTrue(AppLog.snapshot().isEmpty())
    }

    @Test fun entry_keeps_level_tag_and_throwable() {
        val failure = IllegalStateException("bad state")
        AppLog.e("Repo", "open failed", failure)
        val entry = AppLog.snapshot().single()
        assertEquals(AppLog.Level.E, entry.level)
        assertEquals("Repo", entry.tag)
        assertTrue(entry.throwable!!.contains("IllegalStateException"))
        assertTrue(entry.throwable!!.contains("at "))
    }

    @Test fun redacts_password_token_and_authorization() {
        val redacted = AppLog.redact("password=hunter2 token: abc123 Authorization: Bearer xyz")
        assertFalse(redacted.contains("hunter2"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("xyz"))
        assertTrue(redacted.contains("<redacted>"))
    }

    @Test fun redacts_content_uris_and_absolute_paths() {
        val redacted = AppLog.redact("open content://media/external/file/42 from /data/user/0/app/files/a.db")
        assertFalse(redacted.contains("content://"))
        assertFalse(redacted.contains("/data/user/0"))
        assertTrue(redacted.contains("<uri>"))
        assertTrue(redacted.contains("<path>"))
    }

    @Test fun redacts_http_query_strings() {
        val redacted = AppLog.redact("GET https://example.com/books?token=abc&user=42 failed")
        assertFalse(redacted.contains("abc"))
        assertFalse(redacted.contains("user=42"))
        assertTrue(redacted.contains("https://example.com/books"))
    }

    @Test fun redacts_emails_and_long_digit_runs() {
        val redacted = AppLog.redact("mail dr.who@example.org card 4111111111111111")
        assertFalse(redacted.contains("dr.who@example.org"))
        assertFalse(redacted.contains("4111111111111111"))
        assertTrue(redacted.contains("<email>"))
        assertTrue(redacted.contains("<number>"))
    }

    @Test fun message_is_capped() {
        AppLog.d("T", "x".repeat(5000))
        assertTrue(AppLog.snapshot().single().message.length <= 2000)
    }

    @Test fun throwable_is_reduced_to_a_bounded_summary() {
        val failure = RuntimeException("x".repeat(9000))
        AppLog.e("T", "boom", failure)
        assertTrue(AppLog.snapshot().single().throwable!!.length <= 4000)
    }
}
