package com.example.myapplication.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudySessionCodecAndroidTest {
    @Test fun desktop_round_trip_keeps_indexed_choices_timer_drafts_and_unanswered_ids() {
        val original = StudySession("id", "nbme", "timed", listOf(91, 92, 93), "created", "updated",
            currentIndex = 2, answers = mapOf(0 to StudyAnswer(2, 1, "answered")), drafts = mapOf(2 to 0),
            durationMs = 270_000, elapsedMs = 10_000, runningSinceMs = 500, markedIds = setOf(93))
        val json = StudySessionCodec.encode(original)
        assertEquals("exam", json.getString("mode"))
        assertEquals(2, json.getJSONObject("answers").getInt("0"))
        assertEquals(91, json.getJSONObject("answerMeta").getJSONObject("0").getInt("qid"))
        assertEquals("", json.getJSONObject("filters").getString("query"))
        assertEquals(2, json.getInt("current"))
        assertFalse(json.getJSONObject("revealed").has("0"))
        assertEquals(0, json.getJSONArray("questions").getJSONObject(0).getJSONArray("choices").length())
        assertEquals(0, json.getJSONArray("questions").getJSONObject(0).getJSONArray("media").length())
        assertEquals(original.copy(mode = "exam"), StudySessionCodec.decode(json))
    }

    @Test fun legacy_desktop_answer_without_meta_uses_question_correct_and_resumes_first_unanswered() {
        val json = JSONObject().put("id", "legacy").put("db", "amboss2").put("createdAt", "old")
            .put("questions", JSONArray().put(JSONObject().put("id", 7).put("correct", 2)).put(JSONObject().put("id", 8)))
            .put("answers", JSONObject().put("0", 1))
        val state = StudySessionCodec.decode(json)!!
        assertEquals("amboss-step2", state.bank)
        assertEquals(1, state.currentIndex)
        assertEquals(1, state.correctCount)
        assertEquals(listOf(7, 8), state.questionIds)
        json.put("customDesktopField", "keep").getJSONArray("questions").getJSONObject(0)
            .put("stem", "Rich original stem").put("choices", JSONArray().put("A").put("B"))
        val export = StudySessionCodec.forDesktopExport(json)!!
        assertEquals("", export.getJSONObject("filters").getString("query"))
        assertEquals(1, export.getInt("current"))
        assertEquals("keep", export.getString("customDesktopField"))
        assertEquals("Rich original stem", export.getJSONArray("questions").getJSONObject(0).getString("stem"))
        assertEquals(2, export.getJSONArray("questions").getJSONObject(0).getJSONArray("choices").length())
        assertFalse(json.has("filters"))
    }

    @Test fun invalid_question_position_is_not_dropped_and_shifted_to_another_answer() {
        val malformed = JSONObject().put("id", "bad").put("db", "step2")
            .put("questions", JSONArray().put(JSONObject().put("id", 1)).put(JSONObject()))
        assertNull(StudySessionCodec.decode(malformed))
    }

    @Test fun desktop_cursor_and_paused_timer_override_stale_phone_snapshot() {
        val json = StudySessionCodec.encode(StudySession("sync", "step2", "exam", listOf(1, 2, 3),
            "2026-11-12T10:00:00Z", "2026-11-12T10:00:00Z", durationMs = 270_000, runningSinceMs = 1000))
        json.put("updatedAt", "2026-11-12T10:01:00Z").put("current", 2)
            .put("examTotalSec", 270).put("timeRemainingSec", 210).put("examPaused", true)
            .put("marked", JSONObject().put("2", true))
        val imported = StudySessionCodec.decode(json)!!
        assertEquals(2, imported.currentIndex)
        assertEquals(60_000L, imported.elapsedMs)
        assertEquals(0L, imported.runningSinceMs)
        assertEquals(setOf(3), imported.markedIds)
        assertEquals(210_000L, imported.remainingMs(99_999_999))
    }
}
