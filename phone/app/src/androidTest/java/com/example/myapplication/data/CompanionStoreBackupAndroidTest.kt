package com.example.myapplication.data

import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.os.UserManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Opt-in stages for the host driver, always in its own newly created Android user. */
class CompanionStoreBackupAndroidTest {
    @Test fun fullBackupStage() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val stage = args.getString("replicaBackupStage")
        assumeTrue(stage != null)
        val tag = requireNotNull(args.getString("replicaFixture"))
        require(tag.matches(Regex("[0-9a-f]{32}")))
        val context = instrumentation.targetContext
        check(!context.getSystemService(UserManager::class.java).isSystemUser)
        val alias = "medos.replica.fixture.$tag"
        fun credentials() = CompanionCredentials(context, keyAlias = alias)
        fun store() = CompanionStore(checkNotNull(credentials().capture()))
        fun legacyValue() = credentials().localContext().getSharedPreferences("medos_recents", 0).getString("entry", null)
        fun barrier(name: String) {
            instrumentation.sendStatus(2, Bundle().apply { putString("replica_barrier", "${name}_$tag") })
            check(CountDownLatch(1).await(90, TimeUnit.SECONDS)) { "Host did not terminate the fixture at its barrier" }
        }
        fun verifiedPair(owner: String, claim: Boolean = false): CompanionProfile {
            val codeFile = File(context.cacheDir, "replica-$tag-$owner")
            val code = codeFile.readText()
            check(codeFile.delete())
            val invitation = CompanionInvitation.parse(code)
            check(invitation.owner == owner && invitation.endpoint.startsWith("https://10.0.2.2:"))
            val pending = credentials()
            pending.checkPairing(companionNamespace(invitation.serverId, invitation.accountId), claim)
            val profile = CompanionTransport.pair(invitation, "Replica fixture")
            check(CompanionTransport.status(profile).getString("protocol") == "medos-companion-v1")
            pending.save(profile, claim)
            return profile
        }
        val value = StudyHighlight("uworld", "42", "article", "sample", "", "", 0, 6,
            HighlightColor.BLUE, HighlightStyle.UNDERLINE, "installed")
        val walValue = value.copy(note = "committed in WAL $tag")
        when (stage) {
            "initialize" -> {
                check(credentials().capture() == null)
                check(credentials().localContext().getSharedPreferences("medos_recents", 0).edit()
                    .putString("entry", "legacy-$tag").commit())
                val profile = verifiedPair("fixture@medos", claim = true)
                assertEquals("legacy-$tag", legacyValue())
                // Stop the real initializer immediately before publication, while the
                // canonical name is absent and its private initialization file exists.
                val guarded = object : ContextWrapper(context) {
                    override fun getDatabasePath(name: String): File {
                        check(name == "companion_highlights_${profile.namespace}.sqlite")
                        val destination = context.getDatabasePath(name)
                        return object : File(destination.path) {
                            override fun toPath(): java.nio.file.Path {
                                val pending = File(destination.path + ".initializing")
                                if (!destination.exists() && pending.length() > 0) barrier("INIT_READY")
                                return super.toPath()
                            }
                        }
                    }
                }
                val session = requireNotNull(CompanionCredentials(guarded, keyAlias = alias).capture())
                CompanionStore(session).checkpoint()
                error("Expected the host to kill the initializer before publishing")
            }
            "seed" -> {
                val profile = requireNotNull(credentials().load())
                val file = context.getDatabasePath("companion_highlights_${profile.namespace}.sqlite")
                check(!file.exists() && File(file.path + ".initializing").isFile)
                val db = store()
                db.startSnapshot(db.checkpoint(), "start")
                check(!File(file.path + ".initializing").exists())
                val event = HighlightRecordEvent(HighlightRecord("fixture", 1, 1, 1, false, value),
                    "desktop", UUID.randomUUID().toString())
                db.applySnapshotPage(db.checkpoint(), HighlightSnapshotPage(listOf(event), mapOf(HIGHLIGHT_DOMAIN to 1L),
                    1, true, "installed-tail"))
                val h=db.history(HighlightAdmission.verified(db.session))
                val conflict=HighlightConflictEvent(2,1,"other",UUID.nameUUIDFromBytes(tag.toByteArray()).toString(),"fixture",
                    HighlightConflictValue(HighlightMutation("fixture",1,0,false,value.copy(note="offered")),event.record,
                        HighlightConflictReason.REVISION))
                check(h.applyConflictsPage((h.workState() as EditResult.Ok).value,
                    historyWire(listOf(conflict),true,"independent",true)) is EditResult.Ok)
                check((h.pendingAck() as EditResult.Ok).value?.sequence==1L)
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE or
                    SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING).use { writer ->
                    writer.rawQuery("PRAGMA journal_mode", null).use { check(it.moveToFirst() && it.getString(0) == "wal") }
                    writer.rawQuery("PRAGMA wal_autocheckpoint=0", null).use { check(it.moveToFirst()) }
                    writer.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { check(it.moveToFirst() && it.getInt(0) == 0) }
                    writer.execSQL("UPDATE records SET value=? WHERE entity='fixture'", arrayOf(HighlightProtocol.encodeStoredValue(walValue)))
                    val wal = File(file.path + "-wal")
                    check(wal.length() > 32 && File(file.path + "-shm").isFile)
                    // The bare main file lacks our committed note. Restore must recover actual sidecar data.
                    val bare = File(context.cacheDir, "base-$tag.db")
                    file.copyTo(bare)
                    SQLiteDatabase.openDatabase(bare.path, null, SQLiteDatabase.OPEN_READONLY).use { original ->
                        original.rawQuery("SELECT value FROM records WHERE entity='fixture'", null).use {
                            check(it.moveToFirst() && HighlightProtocol.decodeStoredValue(it.getBlob(0)) == value)
                        }
                    }
                    barrier("WAL_READY")
                }
            }
            "restore" -> {
                assertNull(credentials().capture())
                assertNull(legacyValue())
                val restoredOwner = context.getSharedPreferences("medos_companion_ownership", 0)
                    .getString("legacy_owner", null)
                assertNotNull(restoredOwner)
                assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
                verifiedPair("other-fixture@medos")
                assertNull(legacyValue())
                assertTrue(store().listArticle("42").isEmpty())
                val profile = verifiedPair("fixture@medos")
                assertEquals(restoredOwner, profile.namespace)
                assertEquals("legacy-$tag", legacyValue())
                assertTrue(context.getDatabasePath("companion_highlights_${profile.namespace}.sqlite").isFile)
                val recovered = store()
                assertEquals(listOf(walValue), recovered.listArticle("42").map { it.record.value })
                assertNull(recovered.checkpoint().tailCursor)
                assertNull(recovered.checkpoint().snapshotCursor)
                val h=recovered.history(HighlightAdmission.verified(recovered.session))
                assertNull((h.pendingAck() as EditResult.Ok).value)
                val issue=(h.listHistoryIssues() as EditResult.Ok).value.single()
                val fact=(checkNotNull((h.readIssue(issue.id) as EditResult.Ok).value).evidence as HighlightConflictEvent)
                assertEquals("offered",fact.conflict.submitted.value?.note)
                assertEquals(value,fact.conflict.current?.value)
                assertEquals(3,recovered.transaction { sql,_ -> sql.version })
            }
            else -> error("Unknown fixture stage")
        }
    }
}
