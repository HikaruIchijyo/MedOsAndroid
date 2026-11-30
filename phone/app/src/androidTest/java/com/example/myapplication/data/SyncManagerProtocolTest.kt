package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.net.ServerSocket
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncManagerProtocolTest {
    private lateinit var context: Context
    private lateinit var root: File
    private val preferenceNames = mutableSetOf<String>()
    private lateinit var base: Context
    private lateinit var prefix: String

    @Before fun setUp() {
        base = ApplicationProvider.getApplicationContext()
        prefix = "sync-fixture-${java.lang.System.nanoTime()}"
        root = File(base.cacheDir, prefix).apply { mkdirs() }
        context = object : ContextWrapper(base) {
            override fun getExternalFilesDir(type: String?) = root
            override fun getFilesDir() = root
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("$prefix-$name", mode).also { preferenceNames.add("$prefix-$name") }
        }
        DatabaseManager.invalidateArtifactState()
    }
    @After fun tearDown() {
        DatabaseManager.invalidateArtifactState()
        preferenceNames.forEach { base.getSharedPreferences(it, 0).edit().clear().commit() }
        root.deleteRecursively()
    }

    @Test fun saved_legacy_address_and_token_never_transfer_the_local_bank_history() {
        val local = context.getSharedPreferences("medos_qbank_prefs", 0)
        val used = (1..700).map(Int::toString).toSet()
        val flags = setOf("42", "step2:17")
        local.edit().putStringSet("used_qids_nbme-2-12", used)
            .putStringSet("flagged_qids", flags).commit()
        ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { peer ->
            SyncManager.configure(context, "http://127.0.0.1:${peer.localPort}", "fixture-token")
            val result = SyncManager.syncNow(context, 10)
            assertFalse(result.successful)
            assertEquals(0, result.pushed)
            assertEquals(0L, SyncManager.settings(context).lastSuccessAt)
            assertEquals(used, local.getStringSet("used_qids_nbme-2-12", emptySet()))
            assertEquals(flags, local.getStringSet("flagged_qids", emptySet()))
            peer.soTimeout = 150
            try {
                peer.accept().use { fail("Unpaired sync contacted the saved legacy peer") }
            } catch (_: java.net.SocketTimeoutException) { }
        }
    }
}
