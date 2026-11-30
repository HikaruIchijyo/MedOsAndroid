package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderBookmarksAndroidTest {
    @Test
    fun bookmarks_persist_without_crossing_sources_or_documents() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val fixtureName = "reader-bookmarks-test-${java.lang.System.nanoTime()}"
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(fixtureName, mode)
        }
        try {
            ReaderPrefs.setBookmarked(context, "utd:42", true)
            assertTrue(ReaderPrefs.isBookmarked(context, "utd:42"))
            assertFalse(ReaderPrefs.isBookmarked(context, "amboss:42"))
            assertFalse(ReaderPrefs.isBookmarked(context, "utd:43"))
            ReaderPrefs.setBookmarked(context, "utd:42", false)
            assertFalse(ReaderPrefs.isBookmarked(context, "utd:42"))
        } finally {
            base.getSharedPreferences(fixtureName, Context.MODE_PRIVATE).edit().clear().commit()
            base.deleteSharedPreferences(fixtureName)
        }
    }
}
