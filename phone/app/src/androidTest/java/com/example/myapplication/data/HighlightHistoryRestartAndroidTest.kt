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

/** Three independent instrumentation processes under a new, host-verified disposable Android user. */
class HighlightHistoryRestartAndroidTest {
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
        val credentials = CompanionCredentials(ctx, keyAlias = "medos.fixture.history.$nonce")
        val fixture = File(ctx.cacheDir, "history-$nonce")
        val value = StudyHighlight("uworld", "42", "article", "x", "", "", 0, 1, HighlightColor.BLUE, HighlightStyle.HIGHLIGHT, "A")
        fun store(): CompanionStore = CompanionStore(checkNotNull(credentials.capture()))
        fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        fun history() = store().let { it.history(HighlightAdmission.verified(it.session)) }
        fun conflict(sequence: Long) = HighlightConflictEvent(sequence, 1,"other", java.util.UUID.nameUUIDFromBytes(
            "$nonce-$sequence".toByteArray()).toString(),"fixture", HighlightConflictValue(
            HighlightMutation("fixture", 1, 3, false, value.copy(note = "submitted $sequence")), null, HighlightConflictReason.REVISION))
        fun barrier(marker: String, hash: String) {
            runner.sendStatus(2, Bundle().apply { putString(marker,"$nonce-${Process.myPid()}-$hash") })
            check(CountDownLatch(1).await(120, TimeUnit.SECONDS)) { "Host did not terminate the fixture process" }
        }
        fun confirmDigest(t: HighlightAck) = digest("${t.epoch}/${t.version}/${t.sequence}/${t.cursor}".toByteArray())
        when (stage) {
            "seed" -> {
                check(credentials.capture() == null && !fixture.exists())
                credentials.save(CompanionProfile("a".repeat(32),"fixture@medos","b".repeat(32),"https://192.168.1.1",
                    "c".repeat(64),"d".repeat(43),"e".repeat(64)))
                val db = store()
                db.applySnapshotPage(db.startSnapshot(db.checkpoint(),"start"), HighlightSnapshotPage(emptyList(), emptyMap(), 3, true,"tail3"))
                val h = history()
                h.applyConflictsPage(h.workState().ok(), historyWire(listOf(conflict(1)), false,"sparse1", true)).ok()
                assertNull(h.pendingAck().ok())
                fixture.writeText(Process.myPid().toString())
                barrier("outbox_ready", digest("partial-$nonce".toByteArray()))
            }
            "resume" -> {
                assertNotEquals(fixture.readText().toInt(), Process.myPid())
                val h = history()
                val initial = h.workState().ok()
                assertEquals("sparse1", initial.conflictCursor)
                assertNull(h.pendingAck().ok())
                h.applyConflictsPage(initial, historyWire(listOf(conflict(3)), true,"done", true)).ok()
                val ticket = checkNotNull(h.pendingAck().ok())
                assertEquals(3L, ticket.sequence)
                val tail = historyWire(listOf(conflict(4)), true,"tail4", false)
                val db = store()
                db.transaction { sql, _ -> sql.execSQL("CREATE TRIGGER crash BEFORE UPDATE OF tail_cursor ON stream_state BEGIN SELECT RAISE(ABORT,'fixture'); END") }
                assertEquals(EditResult.Storage, h.applyTailPage(h.workState().ok(), tail))
                assertEquals(ticket, history().pendingAck().ok())
                db.transaction { sql, _ -> sql.execSQL("DROP TRIGGER crash") }
                h.applyTailPage(h.workState().ok(), tail).ok()
                val hash = confirmDigest(checkNotNull(h.pendingAck().ok()))
                fixture.appendText("\n${Process.myPid()}\n$hash")
                barrier("history_pending", hash)
            }
            "verify" -> {
                val (old, second, hash) = fixture.readLines()
                assertFalse(Process.myPid() in listOf(old.toInt(), second.toInt()))
                val h = history()
                val t = checkNotNull(h.pendingAck().ok())
                assertEquals(hash, confirmDigest(t))
                val evidence = h.listHistoryIssues().ok().map { checkNotNull(h.readIssue(it.id).ok()).evidence }
                assertEquals(listOf(conflict(1), conflict(3), conflict(4)), evidence)
                h.ackSent(t, ackResponse(99)).ok()
                assertNull(history().pendingAck().ok())
                assertEquals(4L, store().checkpoint().tailSequence)
                assertEquals(4L, store().transaction { sql, _ -> sql.historyLong("SELECT confirmed FROM history_state") })
                runner.sendStatus(2, Bundle().apply { putString("outbox_reopened","$nonce-${Process.myPid()}-$hash") })
            }
            else -> error("Unexpected history fixture phase")
        }
    }
}
