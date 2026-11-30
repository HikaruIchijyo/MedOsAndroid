package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test

class CompanionSyncAdmissionAndroidTest {
    @Test fun an_unpaired_phone_does_not_discover_or_upload_to_legacy_peers() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val prefix = "test_sync_admission_" + java.lang.System.nanoTime()
        val opened = mutableSetOf<String>()
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(prefix + name, mode).also { opened.add(prefix + name) }
            override fun getSystemService(name: String): Any? {
                check(name != Context.WIFI_SERVICE) { "Unpaired phones must not discover and merge legacy LAN peers" }
                return super.getSystemService(name)
            }
        }
        try {
            val result = SyncManager.syncNow(context, timeoutMs = 0)
            assertFalse(result.successful)
            assertEquals(0, result.pushed)
            assertTrue(result.message.contains("Pair", ignoreCase = true))
        } finally { opened.forEach(base::deleteSharedPreferences) }
    }
}
