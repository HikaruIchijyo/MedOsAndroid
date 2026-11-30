package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated fixtures only: never uses installed questions or progress. */
@RunWith(AndroidJUnit4::class)
class QbankPersistenceAndroidTest {
    private lateinit var context: Context
    private lateinit var root: File
    private lateinit var prefs: SharedPreferences

    @Before fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val suffix = "study-${java.lang.System.nanoTime()}"
        root = File(base.cacheDir, suffix).apply { mkdirs(); File(this, "data").mkdirs() }
        prefs = base.getSharedPreferences(suffix, Context.MODE_PRIVATE)
        context = object : ContextWrapper(base) {
            override fun getExternalFilesDir(type: String?): File = root
            override fun getFilesDir(): File = File(root, "internal").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
        }
        DatabaseManager.invalidateArtifactState()
    }

    @After fun tearDown() {
        DatabaseManager.invalidateArtifactState()
        prefs.edit().clear().commit()
        root.deleteRecursively()
    }

    @Test fun active_block_checkpoint_replaces_saved_index_and_adds_answers() {
        val original = session().put("currentIndex", 0)
        SessionStore.upsert(context, original)
        val updated = session().put("updatedAt", "2026-11-12T10:01:00Z")
            .put("currentIndex", 1).put("answers", JSONObject().put("0", 1))
        assertTrue(SessionStore.upsert(context, updated))
        val saved = SessionStore.loadAll(context).single()
        assertEquals(1, saved.optInt("currentIndex"))
        assertEquals(1, saved.getJSONObject("answers").getInt("0"))
        assertEquals("", saved.optString("completedAt"))
    }

    @Test fun large_blocks_keep_all_requested_questions_without_loading_bodies() {
        createBank()
        val block = QbankRepository.randomBlock(context, "nbme-fixture", 75, emptySet(), emptySet())
        assertEquals(75, block.size)
        assertTrue(block.all { it.questionEnc.isEmpty() && it.explanationEnc.isEmpty() })
    }

    @Test fun every_excluded_question_stays_excluded_past_the_old_500_limit() {
        createBank()
        val block = QbankRepository.randomBlock(context, "nbme-fixture", 90, emptySet(), emptySet(), (1..650).toSet())
        assertEquals((651..700).toSet(), block.map { it.id }.toSet())
    }

    @Test fun explicit_bank_lookup_does_not_fall_back_to_another_banks_numeric_id() {
        createBank("step2")
        assertNull(QbankRepository.findQuestion(context, 1, "missing-bank"))
    }

    @Test fun subject_system_and_state_filters_intersect_csv_memberships_exactly() {
        createBank()
        SQLiteDatabase.openDatabase(File(root, "data/qbank/nbme-fixture/nbme-fixture.db").path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("UPDATE Questions SET subId='99', sysId='99'")
            db.execSQL("UPDATE Questions SET subId='1',sysId='2' WHERE id=1")
            db.execSQL("UPDATE Questions SET subId='1,11',sysId='2,9' WHERE id=2")
            db.execSQL("UPDATE Questions SET subId='11',sysId='2' WHERE id=3")
            db.execSQL("UPDATE Questions SET subId='1',sysId='9' WHERE id=4")
        }
        assertEquals(listOf(1, 2), QbankRepository.eligibleQuestionIds(context, "nbme-fixture", setOf(1), setOf(2)))
        val progress = StudyProgress(answeredIds = setOf(1), incorrectIds = setOf(2), markedIds = setOf(4))
        assertEquals(listOf(2), QbankRepository.eligibleQuestionIds(context, "nbme-fixture", setOf(1), setOf(2), StudyFilter.INCORRECT, progress))
        assertTrue(QbankRepository.eligibleQuestionIds(context, "nbme-fixture", setOf(1), setOf(2), StudyFilter.MARKED, progress).isEmpty())
    }

    @Test fun creation_drafts_and_marks_never_become_answers_and_legacy_usage_is_preserved() {
        prefs.edit().putStringSet("used_qids_step2", (1..701).map(Int::toString).toSet()).commit()
        val fresh = StudySession("new", "step2", "exam", listOf(900, 901), "2026-11-12T10:00:00Z", "2026-11-12T10:00:00Z", drafts = mapOf(0 to 1), durationMs = 180_000, runningSinceMs = 1000)
        SessionStore.saveStudy(context, fresh, true)
        SessionStore.setMarked(context, "step2", 900, true)
        assertEquals(701, prefs.getStringSet("used_qids_step2", emptySet())!!.size)
        assertTrue(SessionStore.progress(context, "step2").answeredIds.isEmpty())
        assertEquals(setOf(900), SessionStore.progress(context, "step2").markedIds)
        assertEquals(1, SessionStore.activeStudy(context)!!.drafts[0])
        val answered = fresh.submit(0, StudyAnswer(1, 0, "2026-11-12T10:01:00Z")).navigate(1)
        SessionStore.saveStudy(context, answered, true)
        assertEquals(702, prefs.getStringSet("used_qids_step2", emptySet())!!.size)
        assertEquals(setOf(900), SessionStore.progress(context, "step2").answeredIds)
        assertEquals(setOf(900), SessionStore.progress(context, "step2").incorrectIds)
        assertTrue(SessionStore.progress(context, "step1").answeredIds.isEmpty())
        assertTrue(SessionStore.progress(context, "step1").markedIds.isEmpty())
        assertEquals(1, SessionStore.activeStudy(context)!!.currentIndex)
    }

    @Test fun peer_checkpoints_union_answers_and_never_reopen_completed_records() {
        val original = StudySession("merge", "step2", "tutor", listOf(1, 2), "2026-11-12T10:00:00Z", "2026-11-12T10:01:00Z",
            answers = mapOf(0 to StudyAnswer(1, 1, "2026-11-12T10:01:00Z")))
        SessionStore.saveStudy(context, original, true)
        val peer = original.copy(answers = mapOf(1 to StudyAnswer(0, 1, "2026-11-12T10:02:00Z")), updatedAt = "2026-11-12T10:02:00Z", currentIndex = 1)
        SessionStore.mergeFrom(context, JSONArray().put(StudySessionCodec.encode(peer)))
        val merged = SessionStore.activeStudy(context)!!
        assertEquals(setOf(0, 1), merged.answers.keys)
        assertEquals(1, merged.currentIndex)
        SessionStore.saveStudy(context, merged.finish("2026-11-12T10:03:00Z", 1000), false)
        SessionStore.mergeFrom(context, JSONArray().put(StudySessionCodec.encode(peer.copy(updatedAt = "2026-11-12T10:04:00Z"))))
        assertTrue(StudySessionCodec.decode(SessionStore.loadAll(context).single())!!.isCompleted)
        assertNull(SessionStore.activeStudy(context))
        val withoutMeta = StudySessionCodec.encode(original).put("updatedAt", "2026-11-12T10:05:00Z")
            .put("answers", JSONObject().put("0", 0)).put("answerMeta", JSONObject())
        val replacement = SessionStore.mergeRecord(StudySessionCodec.encode(original), withoutMeta)
        assertFalse(replacement.getJSONObject("answerMeta").has("0"))
        assertEquals(0, StudySessionCodec.decode(replacement)!!.answers[0]!!.choiceIndex)
    }

    @Test fun replacing_active_block_pauses_its_timer_and_keeps_it_in_history() {
        val prior = StudySession("prior", "step1", "exam", listOf(1), "2026-11-12T10:00:00Z", "2026-11-12T10:00:00Z", durationMs = 90_000, runningSinceMs = java.lang.System.currentTimeMillis() - 10_000)
        SessionStore.saveStudy(context, prior, true)
        SessionStore.saveStudy(context, prior.copy(id = "next", bank = "step2", runningSinceMs = java.lang.System.currentTimeMillis()), true)
        val paused = SessionStore.loadAll(context).mapNotNull(StudySessionCodec::decode).first { it.id == "prior" }
        assertEquals(0L, paused.runningSinceMs)
        assertTrue(paused.elapsedMs >= 10_000)
        assertFalse(paused.isCompleted)
        assertEquals("next", SessionStore.activeStudy(context)!!.id)
    }

    private fun session() = JSONObject().put("id", "fixture-session").put("db", "step2")
        .put("mode", "timed").put("createdAt", "2026-11-12T10:00:00Z")
        .put("updatedAt", "2026-11-12T10:00:00Z").put("completedAt", "")
        .put("questions", JSONArray().put(JSONObject().put("id", 1).put("correct", 2)))
        .put("answers", JSONObject()).put("answerMeta", JSONObject())

    private fun createBank(bank: String = "nbme-fixture") {
        val file = File(root, "data/qbank/$bank/$bank.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE Questions(id INTEGER PRIMARY KEY, question TEXT, explanation TEXT, corrAns INTEGER, subId TEXT, sysId TEXT, title TEXT, questionType INTEGER, mediaName TEXT, otherMedias TEXT, parentQId INTEGER)")
            db.beginTransaction()
            for (id in 1..700) db.execSQL("INSERT INTO Questions VALUES(?, '<p>Fixture stem</p>', '<p>Explanation</p>', 2, '1', '2', 'Fixture', 1, NULL, NULL, 0)", arrayOf(id))
            db.setTransactionSuccessful()
            db.endTransaction()
        }
        DatabaseManager.invalidateArtifactState()
    }
}
