package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.crypto.*
import java.io.File
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ContentCredentialsAndroidTest {
    private val alias = "medos_fixture_" + UUID.randomUUID()
    private lateinit var root: File
    private lateinit var context: Context
    private lateinit var store: ContentCredentials
    private val file get() = File(root, "medos-content/credentials.v1")
    private val provider get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun secret() = (" " + UUID.randomUUID() + " 雪 ").toByteArray()
    private fun code(block: () -> Unit) = (runCatching(block).exceptionOrNull() as? ContentFailure)?.code

    @Before fun setup() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        root = File(base.noBackupFilesDir, alias)
        context = object : ContextWrapper(base) { override fun getNoBackupFilesDir() = root }
        store = ContentCredentials(context, alias)
    }
    @After fun cleanup() {
        provider.deleteEntry(alias)
        root.deleteRecursively()
    }

    @Test fun interrupted_first_write_recovers_only_regular_uncommitted_staging() {
        file.parentFile!!.mkdirs()
        val staging = File(file.path + ".new")
        staging.writeBytes(byteArrayOf(1, 2, 3))
        assertNull(store.refresh().issue)
        assertFalse(staging.exists())
        val password = secret()
        store.change(ContentField.UTD, password, store.status.value.revision)
        assertTrue(ContentCredentials(context, alias).read(ContentNeed.UTD) { it.contentEquals(password) })
    }

    @Test fun uncertain_staging_remains_retryable_and_intact() {
        val staging = File(file.path + ".new")
        assertTrue(staging.mkdirs())
        assertEquals(ContentCode.RETRY, store.refresh().issue)
        assertTrue(staging.isDirectory)
        assertTrue(staging.delete())
        assertNull(store.refresh().issue)
    }

    @Test fun missing_is_lazy_and_only_current_fields_survive_reopen() {
        assertTrue(store.refresh().fields.isEmpty())
        assertFalse(file.exists())
        assertFalse(provider.containsAlias(alias))
        val common = secret()
        val override = secret()
        val snapshot = store.status.value.revision
        store.change(ContentField.COMMON, common, snapshot)
        store.change(ContentField.UWORLD, override, snapshot)
        assertEquals(ContentCode.STALE, code { store.change(ContentField.UWORLD, secret(), snapshot) })
        val cold = ContentCredentials(context, alias)
        assertTrue(cold.read(ContentNeed.QBANK) { it.contentEquals(override) })
        assertTrue(cold.read(ContentNeed.LIBRARY) { it.contentEquals(common) })
        assertEquals(ContentCode.REQUIRED, code { cold.read(ContentNeed.UTD) {} })
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains(common.toString(Charsets.UTF_8).trim().substringBefore(" ")))
        cold.change(ContentField.UWORLD, null, cold.refresh().revision)
        assertTrue(cold.read(ContentNeed.QBANK) { it.contentEquals(common) })
        cold.change(ContentField.COMMON, null, cold.refresh().revision)
        assertTrue(file.isFile && cold.refresh().fields.isEmpty())
    }

    @Test fun tampering_and_missing_wrapping_alias_remain_unreadable_until_confirmed_reset() {
        store.change(ContentField.UTD, secret(), store.refresh().revision)
        val original = file.readBytes()
        val damaged = original.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        file.writeBytes(damaged)
        assertEquals(ContentCode.RESET, store.refresh().issue)
        assertEquals(ContentCode.RESET, code { store.change(ContentField.COMMON, secret(), store.status.value.revision) })
        file.writeBytes(original)
        provider.deleteEntry(alias)
        assertEquals(ContentCode.RESET, store.refresh().issue)
        assertFalse(provider.containsAlias(alias))
        store.reset(store.status.value.revision)
        assertFalse(file.exists())
        assertFalse(provider.containsAlias(alias))
        val value = secret()
        store.change(ContentField.UTD, value, store.refresh().revision)
        assertTrue(store.read(ContentNeed.UTD) { it.contentEquals(value) })
    }

    @Test fun precommit_fault_preserves_previous_snapshot_and_uncertain_commit_requires_refresh() {
        val value = secret()
        store.change(ContentField.COMMON, value, store.refresh().revision)
        val pre = ContentCredentials(context, alias, beforeCommit = { throw java.io.IOException() })
        assertEquals(ContentCode.RETRY, code { pre.change(ContentField.COMMON, secret(), pre.refresh().revision) })
        assertTrue(pre.read(ContentNeed.QBANK) { it.contentEquals(value) })
        val post = ContentCredentials(context, alias, afterCommit = { throw java.io.IOException() })
        val new = secret()
        assertEquals(ContentCode.RETRY, code { post.change(ContentField.COMMON, new, post.refresh().revision) })
        assertEquals(ContentCode.RETRY, post.status.value.issue)
        assertTrue(post.read(ContentNeed.QBANK) { it.contentEquals(new) })
    }

    @Test fun replacement_revokes_inflight_result_without_waiting_for_decryption() {
        store.change(ContentField.COMMON, secret(), store.refresh().revision)
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val failure = AtomicReference<ContentCode?>()
        val reader = thread {
            failure.set(code { store.read(ContentNeed.QBANK) {
                started.countDown()
                check(resume.await(10, TimeUnit.SECONDS))
                true
            } })
        }
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS))
            store.change(ContentField.COMMON, null, store.status.value.revision)
        } finally { resume.countDown() }
        reader.join(10000)
        assertFalse(reader.isAlive)
        assertEquals(ContentCode.STALE, failure.get())
    }
}
