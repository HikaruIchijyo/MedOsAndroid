package com.example.myapplication.data

import android.os.Bundle
import android.os.Process
import android.os.UserManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Two independent instrumentation processes under a new, host-verified disposable Android user. */
class HighlightRestartAndroidTest {
    private fun <T> EditResult<T>.ok() = (this as EditResult.Ok).value
    @Test fun restartStage() {
        val args = InstrumentationRegistry.getArguments()
        val stage = args.getString("outboxStage")
        assumeTrue(stage != null)
        val nonce = checkNotNull(args.getString("nonce")).also { check(it.matches(Regex("[0-9a-f]{32}"))) }
        val runner = InstrumentationRegistry.getInstrumentation()
        val ctx = runner.targetContext
        check(!ctx.getSystemService(UserManager::class.java).isSystemUser)
        val uid = checkNotNull(args.getString("user")).toInt()
        check(uid >= 10)
        check(ctx.dataDir.canonicalPath == "/data/user/$uid/com.example.myapplication")
        val credentials = CompanionCredentials(ctx, keyAlias = "medos.fixture.outbox.$nonce")
        val fixture = File(ctx.cacheDir, "outbox-$nonce")
        val value = StudyHighlight("uworld", "42", "article", "x", "", "", 0, 1, HighlightColor.BLUE, HighlightStyle.HIGHLIGHT, "A")
        fun store(): CompanionStore = CompanionStore(checkNotNull(credentials.capture()))
        fun outbox(): HighlightOutbox = store().let { it.outbox(HighlightAdmission.verified(it.session)) }
        fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        when (stage) {
            "seed" -> {
                check(credentials.capture() == null && !fixture.exists())
                credentials.save(CompanionProfile("a".repeat(32), "fixture@medos", "b".repeat(32),
                    "https://192.168.1.1", "c".repeat(64), "d".repeat(43), "e".repeat(64)))
                val db = store()
                db.applySnapshotPage(db.startSnapshot(db.checkpoint(), "start"), HighlightSnapshotPage(emptyList(), emptyMap(), 0, true, "tail"))
                val s = outbox()
                val new = s.observeNew("42").ok()
                s.saveEdit(new, value).ok()
                val a = checkNotNull(s.nextSend().ok())
                check(a.attempt == 1L)
                s.saveEdit(s.observe("42", new.entity).ok(), value.copy(note = "B")).ok()
                check(s.nextSend(a.order).ok() == null)
                fixture.writeText(listOf(new.entity, a.operation, digest(a.bytes), Process.myPid().toString()).joinToString("\n"))
                runner.sendStatus(2, Bundle().apply { putString("outbox_ready", "$nonce-${Process.myPid()}-${digest(a.bytes)}") })
                check(CountDownLatch(1).await(120, TimeUnit.SECONDS)) { "Host did not terminate the fixture" }
            }
            "verify" -> {
                val (entity, operation, hash, oldPid) = fixture.readLines()
                assertNotEquals(oldPid.toInt(), Process.myPid())
                val s = outbox()
                val observed = s.observe("42", entity).ok()
                assertEquals(value.copy(note = "B"), observed.visible)
                assertEquals(EditState.WAITING, observed.state)
                val a = checkNotNull(s.nextSend().ok())
                assertEquals(2L, a.attempt)
                assertEquals(operation, a.operation)
                assertEquals(hash, digest(a.bytes))
                assertNull(s.nextSend(a.order).ok())
                s.applyReceipt(a, HighlightReceipt(HighlightReceiptStatus.APPLIED, 1, 1, 1, true)).ok()
                val recovered = outbox()
                assertEquals(value, recovered.observe("42", entity).ok().accepted?.record?.value)
                val b = checkNotNull(recovered.nextSend().ok())
                val push = HighlightProtocol.decodePush(b.bytes)
                assertNotEquals(operation, push.operation)
                assertEquals(1L, push.mutation.baseRevision)
                assertEquals(value.copy(note = "B"), push.mutation.value)
                runner.sendStatus(2, Bundle().apply { putString("outbox_reopened", "$nonce-${Process.myPid()}-$hash") })
            }
            else -> error("Unknown fixture stage")
        }
    }
}
