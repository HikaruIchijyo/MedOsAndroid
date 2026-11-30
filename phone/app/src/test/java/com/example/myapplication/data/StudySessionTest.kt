package com.example.myapplication.data

import org.junit.Assert.*
import org.junit.Test

class StudySessionTest {
    private fun block(mode: String = "tutor") = StudySession(
        id = "block", bank = "nbme", mode = mode, questionIds = listOf(10, 20, 30),
        createdAt = "2026-11-12T10:00:00Z", updatedAt = "2026-11-12T10:00:00Z",
        durationMs = if (mode == "timed") 270_000L else 0L, runningSinceMs = 1_000L,
    )

    @Test fun opening_and_navigating_do_not_answer_questions() {
        val state = block().navigate(2)
        assertTrue(state.answers.isEmpty())
        assertEquals(2, state.currentIndex)
    }

    @Test fun submitted_answer_is_restored_when_revisiting_and_unanswered_is_not_invented() {
        val state = block().submit(0, StudyAnswer(1, 2, "2026-11-12T10:01:00Z"))
            .navigate(2).navigate(0)
        assertEquals(1, state.answers[0]?.choiceIndex)
        assertFalse(state.answers.containsKey(2))
        assertEquals(0, state.correctCount)
    }

    @Test fun timed_feedback_stays_hidden_until_block_completion() {
        val state = block("timed").submit(0, StudyAnswer(1, 1, "now"))
        assertFalse(state.revealFeedback(0))
        assertTrue(state.finish("done", 8_000).revealFeedback(0))
        assertTrue(block().submit(0, StudyAnswer(1, 1, "now")).revealFeedback(0))
    }

    @Test fun timer_accounts_for_background_and_saved_pause_without_drift() {
        val state = block("timed")
        assertEquals(260_000L, state.remainingMs(11_000))
        val paused = state.pause(11_000)
        assertEquals(260_000L, paused.remainingMs(999_000))
        val resumed = paused.resume(1_000_000)
        assertEquals(255_000L, resumed.remainingMs(1_005_000))
    }

    @Test fun saved_timed_block_can_expire_after_process_death_and_never_go_negative() {
        assertEquals(0L, block("timed").remainingMs(999_000))
        assertEquals(270_000L, block("timed").remainingMs(0))
    }

    @Test fun completed_review_never_accepts_new_answers_or_reopens_timer() {
        val done = block("timed").finish("done", 11_000)
        assertEquals(done, done.submit(0, StudyAnswer(1, 1, "later")))
        assertEquals(done, done.resume(99_000))
    }

    @Test fun all_custom_counts_are_honest_and_filters_are_bank_qualified() {
        assertEquals(701, requestedStudyCount("", true, 701))
        assertEquals(120, requestedStudyCount("120", false, 701))
        assertNull(requestedStudyCount("702", false, 701))
        assertNull(requestedStudyCount("0", false, 701))
        val progress = StudyProgress(answeredIds = setOf(1, 600), incorrectIds = setOf(600), markedIds = setOf(9))
        assertEquals(listOf(2, 9), filterStudyIds(listOf(1, 2, 9, 600), StudyFilter.UNANSWERED, progress))
        assertEquals(listOf(600), filterStudyIds(listOf(1, 2, 9, 600), StudyFilter.INCORRECT, progress))
        assertEquals(listOf(9), filterStudyIds(listOf(1, 2, 9, 600), StudyFilter.MARKED, progress))
        assertTrue(filterStudyIds(listOf(1, 2), StudyFilter.MARKED, progress).isEmpty())
    }
}
