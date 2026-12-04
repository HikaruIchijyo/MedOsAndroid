package com.example.myapplication.ui

import com.example.myapplication.data.QbankBankInfo
import com.example.myapplication.data.StudyFilter
import com.example.myapplication.data.StudyProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QbankUiStateTest {
    private fun bank(
        id: String,
        label: String = id,
        questionCount: Int = 10,
        available: Boolean = true,
    ) = QbankBankInfo(id = id, label = label, questionCount = questionCount, available = available)

    @Test
    fun header_names_the_question_and_keeps_the_existing_position_wording() {
        val header = qbankHeaderState(
            questionNumber = 1,
            totalQuestions = 1,
            reviewing = false,
            answeredCount = 0,
            correctCount = 0,
        )

        assertEquals("Question 1 of 1", header.position)
        assertEquals("Tutor · 0 answered", header.detail)
        assertEquals(1f, header.fraction!!, 0.0001f)
        assertFalse(header.reviewing)
    }

    @Test
    fun header_shows_the_timer_only_when_one_is_running() {
        assertEquals(
            "0:45",
            qbankHeaderState(3, 20, reviewing = false, answeredCount = 2, correctCount = 1, remainingSeconds = 45).detail,
        )
        assertEquals(
            "Tutor · 2 answered",
            qbankHeaderState(3, 20, reviewing = false, answeredCount = 2, correctCount = 1).detail,
        )
    }

    @Test
    fun header_reports_the_review_score_and_clamps_the_position() {
        val header = qbankHeaderState(
            questionNumber = 9,
            totalQuestions = 3,
            reviewing = true,
            answeredCount = 3,
            correctCount = 2,
        )

        assertEquals("Review 3 of 3", header.position)
        assertEquals("2 correct · 3 answered", header.detail)
        assertEquals(1f, header.fraction!!, 0.0001f)
        assertTrue(header.reviewing)
    }

    @Test
    fun header_has_no_progress_when_a_review_has_nothing_visible() {
        val header = qbankHeaderState(
            questionNumber = 0,
            totalQuestions = 0,
            reviewing = true,
            answeredCount = 0,
            correctCount = 0,
        )

        assertEquals("Review", header.position)
        assertEquals("Nothing answered", header.detail)
        assertNull(header.fraction)
    }

    @Test
    fun clock_never_shows_negative_time_and_pads_seconds() {
        assertEquals("0:00", formatQbankClock(-4))
        assertEquals("0:05", formatQbankClock(5))
        assertEquals("1:30", formatQbankClock(90))
    }

    @Test
    fun start_is_disabled_with_a_plain_reason_while_counts_are_loading() {
        val state = qbankStartState(count = 40, eligible = 200, busy = true)

        assertFalse(state.enabled)
        assertEquals("Checking matching questions…", state.reason)
    }

    @Test
    fun start_explains_an_empty_selection() {
        val state = qbankStartState(count = null, eligible = 0, busy = false)

        assertFalse(state.enabled)
        assertEquals("No questions match this selection", state.reason)
    }

    @Test
    fun start_rejects_a_count_outside_the_eligible_range() {
        assertFalse(qbankStartState(count = null, eligible = 20, busy = false).enabled)
        assertFalse(qbankStartState(count = 0, eligible = 20, busy = false).enabled)
        assertFalse(qbankStartState(count = 21, eligible = 20, busy = false).enabled)
        assertEquals(
            "Choose between 1 and 20 questions",
            qbankStartState(count = 21, eligible = 20, busy = false).reason,
        )
    }

    @Test
    fun start_names_the_block_size_when_it_can_run() {
        val state = qbankStartState(count = 20, eligible = 20, busy = false)

        assertTrue(state.enabled)
        assertEquals("Start 20 questions", state.label)
        assertNull(state.reason)
    }

    @Test
    fun primary_action_explains_why_it_cannot_submit_yet() {
        val state = qbankQuizActionState(
            submitted = false,
            selected = false,
            submitting = false,
            questionNumber = 1,
            totalQuestions = 10,
            readOnly = false,
        )

        assertFalse(state.primaryEnabled)
        assertEquals("Submit", state.primaryLabel)
        assertEquals("Select an answer first", state.primaryReason)
        assertTrue(state.skipVisible)
        assertFalse(state.previousEnabled)
    }

    @Test
    fun primary_action_enables_once_an_answer_is_selected() {
        val state = qbankQuizActionState(
            submitted = false,
            selected = true,
            submitting = false,
            questionNumber = 2,
            totalQuestions = 10,
            readOnly = false,
        )

        assertTrue(state.primaryEnabled)
        assertNull(state.primaryReason)
        assertTrue(state.previousEnabled)
    }

    @Test
    fun primary_action_walks_from_submit_to_next_to_finish() {
        val next = qbankQuizActionState(true, selected = true, submitting = false, questionNumber = 1, totalQuestions = 10, readOnly = false)
        val finish = qbankQuizActionState(true, selected = true, submitting = false, questionNumber = 10, totalQuestions = 10, readOnly = false)

        assertEquals("Next", next.primaryLabel)
        assertFalse(next.skipVisible)
        assertEquals("Finish", finish.primaryLabel)
    }

    @Test
    fun primary_action_waits_while_an_answer_is_saved() {
        val state = qbankQuizActionState(true, selected = true, submitting = true, questionNumber = 1, totalQuestions = 10, readOnly = false)

        assertFalse(state.primaryEnabled)
        assertEquals("Saving your answer…", state.primaryReason)
        assertFalse(state.previousEnabled)
    }

    @Test
    fun answers_stay_neutral_until_feedback_is_revealed() {
        val correct = qbankAnswerState(index = 1, answerId = 2, correctAnswerId = 2, selectedAnswerId = 2, revealed = false)
        val wrong = qbankAnswerState(index = 0, answerId = 1, correctAnswerId = 2, selectedAnswerId = 1, revealed = false)

        assertTrue(correct.correct)
        assertTrue(correct.selected)
        assertFalse(correct.highlightCorrect)
        assertFalse(wrong.highlightWrong)
        assertEquals("Choice B, selected", correct.description)
    }

    @Test
    fun revealed_answers_mark_the_correct_choice_and_the_wrong_pick() {
        val correct = qbankAnswerState(index = 1, answerId = 2, correctAnswerId = 2, selectedAnswerId = 2, revealed = true)
        val wrong = qbankAnswerState(index = 0, answerId = 1, correctAnswerId = 2, selectedAnswerId = 1, revealed = true)

        assertTrue(correct.highlightCorrect)
        assertEquals("Choice B, selected, correct answer", correct.description)
        assertTrue(wrong.highlightWrong)
        assertFalse(wrong.highlightCorrect)
    }

    @Test
    fun answer_letters_do_not_run_into_symbols_past_the_alphabet() {
        val state = qbankAnswerState(index = 30, answerId = 1, correctAnswerId = 2, selectedAnswerId = null, revealed = false)

        assertEquals("Choice ?", state.description)
    }

    @Test
    fun result_state_scores_the_answered_questions_only() {
        val state = qbankResultState(totalQuestions = 10, answeredCount = 4, correctCount = 3)

        assertEquals(75, state.percent)
        assertEquals("75% correct", state.headline)
        assertEquals("3 of 4 answered correctly · 6 unanswered", state.detail)
    }

    @Test
    fun result_state_avoids_dividing_by_zero_for_an_empty_block() {
        val state = qbankResultState(totalQuestions = 0, answeredCount = 0, correctCount = 0)

        assertEquals(0, state.percent)
        assertEquals("Nothing to score", state.headline)
        assertEquals("0 of 0 answered correctly", state.detail)
    }

    @Test
    fun family_key_uses_first_dash_token() {
        assertEquals("amboss", qbankFamilyId("amboss-step1"))
        assertEquals("uworld", qbankFamilyId("uworld-abim-2026-march"))
        assertEquals("nbme", qbankFamilyId("nbme-cbse"))
        assertEquals("alpha", qbankFamilyId("ALPHA-2"))
    }

    @Test
    fun family_key_without_dash_is_the_whole_id() {
        assertEquals("step1", qbankFamilyId("step1"))
        assertEquals("beta_extra", qbankFamilyId("beta_extra"))
    }

    @Test
    fun blank_bank_id_falls_back_to_bank() {
        assertEquals("bank", qbankFamilyId(""))
        assertEquals("bank", qbankFamilyId("   "))
    }

    @Test
    fun sibling_banks_share_a_family() {
        val grouped = groupQbankFamilies(
            listOf(bank("amboss-step2"), bank("amboss-step1")),
        )

        assertEquals(1, grouped.size)
        assertEquals("amboss", grouped.single().id)
        assertEquals(listOf("amboss-step1", "amboss-step2"), grouped.single().banks.map { it.id })
    }

    // ── Label-driven families ────────────────────────────────────────────────

    @Test
    fun banks_sharing_a_first_word_form_one_family() {
        val grouped = groupQbankFamilies(
            listOf(bank("alpha-1", "Alpha One"), bank("alpha-2", "Alpha Two")),
        )

        assertEquals(1, grouped.size)
        assertEquals("alpha", grouped.single().id)
        assertEquals("Alpha", grouped.single().label)
        assertEquals(listOf("alpha-1", "alpha-2"), grouped.single().banks.map { it.id })
    }

    @Test
    fun family_label_keeps_the_writers_casing() {
        val grouped = groupQbankFamilies(
            listOf(bank("alpha-1", "ALPHA One"), bank("alpha-2", "alpha Two")),
        )

        assertEquals("alpha", grouped.single().id)
        assertEquals("ALPHA", grouped.single().label)
    }

    @Test
    fun single_bank_keeps_its_id_key_and_full_label() {
        val grouped = groupQbankFamilies(listOf(bank("set-b", "Beta Two")))

        assertEquals("set", grouped.single().id)
        assertEquals("Beta Two", grouped.single().label)
    }

    @Test
    fun stop_words_and_id_only_labels_fall_back_to_the_id() {
        val step = groupQbankFamilies(listOf(bank("basics-step1", "Step 1 Basics")))
        assertEquals("basics", step.single().id)
        assertEquals("Step 1 Basics", step.single().label)

        val idOnly = groupQbankFamilies(listOf(bank("alpha", "alpha")))
        assertEquals("alpha", idOnly.single().id)
        assertEquals("alpha", idOnly.single().label)
    }

    @Test
    fun unrelated_first_words_never_merge() {
        val grouped = groupQbankFamilies(
            listOf(bank("uworld-abim", "UWorld ABIM"), bank("amboss-step1", "AMBOSS Step 1")),
        )

        assertEquals(2, grouped.size)
        assertEquals(listOf("UWorld ABIM", "AMBOSS Step 1"), grouped.map { it.label })
    }

    @Test
    fun fcps_regression_grouping() {
        val grouped = groupQbankFamilies(
            listOf(
                bank("fcpsethics", "FCPS Ethics & Pathology"),
                bank("fcpspathology", "FCPS Pathology"),
            ),
        )

        assertEquals(1, grouped.size)
        assertEquals("fcps", grouped.single().id)
        assertEquals("FCPS", grouped.single().label)
    }

    @Test
    fun search_matches_the_shared_family_word() {
        val banks = listOf(
            bank("fcpsethics", "FCPS Ethics & Pathology"),
            bank("fcpspathology", "FCPS Pathology"),
        )

        assertEquals(
            listOf("fcpsethics", "fcpspathology"),
            searchQbankBanks(banks, "fcps").map { it.id },
        )
    }

    @Test
    fun child_label_strips_family_word_and_step() {
        assertEquals(
            "Ethics & Pathology",
            qbankChildLabel("FCPS Ethics & Pathology", "FCPS"),
        )
    }

    @Test
    fun child_label_keeps_step_when_stripping_leaves_one_char() {
        assertEquals("Step 1", qbankChildLabel("USMLE Step 1", "USMLE"))
    }

    @Test
    fun child_label_falls_back_to_the_full_label() {
        assertEquals("FCPS", qbankChildLabel("FCPS", "FCPS"))
    }

    // ── Auto-open rule ───────────────────────────────────────────────────────

    @Test
    fun single_available_bank_offers_auto_open() {
        val banks = listOf(bank("amboss-step1"))

        assertEquals(
            "amboss-step1",
            qbankAutoOpenBankId(banks, false, false, false, false),
        )
    }

    @Test
    fun auto_open_skipped_when_bank_count_is_not_one() {
        val banks = listOf(bank("amboss-step1"), bank("amboss-step2"))

        assertNull(qbankAutoOpenBankId(banks, false, false, false, false))
        assertNull(qbankAutoOpenBankId(emptyList(), false, false, false, false))
    }

    @Test
    fun auto_open_skipped_when_the_only_bank_is_unavailable() {
        val banks = listOf(bank("amboss-step1", available = false))

        assertNull(qbankAutoOpenBankId(banks, false, false, false, false))
    }

    @Test
    fun auto_open_skipped_with_session_history_or_deep_link() {
        val banks = listOf(bank("amboss-step1"))

        assertNull(qbankAutoOpenBankId(banks, hasActiveSession = true, false, false, false))
        assertNull(qbankAutoOpenBankId(banks, false, hasHistory = true, false, false))
        assertNull(qbankAutoOpenBankId(banks, false, false, hasPendingDeepLink = true, false))
    }

    @Test
    fun auto_open_skipped_after_first_time() {
        val banks = listOf(bank("amboss-step1"))

        assertNull(qbankAutoOpenBankId(banks, false, false, false, alreadyAutoOpened = true))
    }

    @Test
    fun single_bank_family_opens_detail_directly() {
        assertEquals("amboss-step1", qbankSingleBankId(listOf(bank("amboss-step1"))))
        assertNull(qbankSingleBankId(listOf(bank("amboss-step1"), bank("amboss-step2"))))
        assertNull(qbankSingleBankId(emptyList()))
    }

    // ── Back from a one-bank family ──────────────────────────────────────────

    @Test
    fun one_bank_family_back_clears_the_family_route() {
        assertEquals(QbankBackTarget.Home, qbankBackTarget(0))
        assertEquals(QbankBackTarget.Home, qbankBackTarget(1))
    }

    @Test
    fun multi_bank_family_back_keeps_the_family_route() {
        assertEquals(QbankBackTarget.Family, qbankBackTarget(2))
        assertEquals(QbankBackTarget.Family, qbankBackTarget(4))
    }

    // ── Dot window ───────────────────────────────────────────────────────────

    @Test
    fun dot_window_returns_all_at_twenty() {
        val window = qbankDotWindow(current = 7, total = 20)

        assertEquals(0, window.startIndex)
        assertEquals(20, window.endIndex)
        assertEquals(7, window.current)
        assertEquals(20, window.total)
        assertFalse(window.windowed)
    }

    @Test
    fun dot_window_is_twenty_wide_above_twenty() {
        val window = qbankDotWindow(current = 30, total = 60)

        assertEquals(19, window.startIndex)
        assertEquals(39, window.endIndex)
        assertEquals(30, window.current)
        assertEquals(60, window.total)
        assertTrue(window.windowed)
    }

    @Test
    fun dot_window_clamps_at_start_and_end() {
        assertEquals(0, qbankDotWindow(current = 1, total = 60).startIndex)
        assertEquals(20, qbankDotWindow(current = 1, total = 60).endIndex)
        assertEquals(40, qbankDotWindow(current = 60, total = 60).startIndex)
        assertEquals(60, qbankDotWindow(current = 60, total = 60).endIndex)
    }

    @Test
    fun dot_window_handles_empty_and_single() {
        val empty = qbankDotWindow(current = 0, total = 0)
        assertEquals(0, empty.startIndex)
        assertEquals(0, empty.endIndex)
        assertEquals(0, empty.current)
        assertFalse(empty.windowed)

        val single = qbankDotWindow(current = 1, total = 1)
        assertEquals(1, single.endIndex)
        assertEquals(1, single.current)
        assertFalse(single.windowed)
    }

    @Test
    fun family_label_uses_common_prefix_when_banks_share_one() {
        val banks = listOf(
            bank("alpha-1", "Alpha Set 1"),
            bank("alpha-2", "Alpha Set 2"),
        )

        assertEquals("Alpha", qbankFamilyLabel("alpha", banks))
    }

    @Test
    fun family_label_falls_back_to_prettified_id_when_prefix_is_not_shared() {
        val banks = listOf(
            bank("mixed-1", "First Collection"),
            bank("mixed-2", "Second Collection"),
        )

        assertEquals("Mixed", qbankFamilyLabel("mixed", banks))
    }

    @Test
    fun grouping_preserves_first_seen_family_order_and_sorts_banks() {
        val grouped = groupQbankFamilies(
            listOf(
                bank("beta-2", "Beta Two", available = false),
                bank("alpha-1", "Alpha One"),
                bank("beta-1", "Beta One"),
                bank("alpha-2", "Alpha Two"),
            ),
        )

        assertEquals(listOf("beta", "alpha"), grouped.map { it.id })
        assertEquals(listOf("Beta One", "Beta Two"), grouped[0].banks.map { it.label })
        assertEquals(listOf("Alpha One", "Alpha Two"), grouped[1].banks.map { it.label })
    }

    @Test
    fun grouping_keeps_unavailable_banks_after_available_in_same_family() {
        val grouped = groupQbankFamilies(
            listOf(
                bank("alpha-1", "Zulu", available = true),
                bank("alpha-2", "Aardvark", available = false),
                bank("alpha-3", "Alpha", available = true),
            ),
        )

        assertEquals(listOf("Alpha", "Zulu", "Aardvark"), grouped.single().banks.map { it.label })
        assertFalse(grouped.single().banks.last().available)
    }

    @Test
    fun search_matches_label_id_and_family_label_ignoring_case() {
        val banks = listOf(
            bank("alpha-1", "Alpha One"),
            bank("beta-1", "Beta One"),
            bank("gamma-1", "Gamma One"),
        )

        assertEquals(listOf("alpha-1"), searchQbankBanks(banks, "alpha one").map { it.id })
        assertEquals(listOf("beta-1"), searchQbankBanks(banks, "BETA-1").map { it.id })
        assertEquals(listOf("gamma-1"), searchQbankBanks(banks, "gamma").map { it.id })
    }

    @Test
    fun search_ignores_blank_query_and_returns_empty_for_no_match() {
        val banks = listOf(bank("alpha-1"), bank("beta-1"))

        assertEquals(banks, searchQbankBanks(banks, "   "))
        assertTrue(searchQbankBanks(banks, "zzz").isEmpty())
    }

    @Test
    fun question_count_label_handles_singular_plural_and_zero() {
        assertEquals("1 question", qbankQuestionCountLabel(1))
        assertEquals("0 questions", qbankQuestionCountLabel(0))
        assertEquals("12 questions", qbankQuestionCountLabel(12))
    }

    @Test
    fun bank_count_label_handles_singular_plural_and_zero() {
        assertEquals("1 bank", qbankBankCountLabel(1))
        assertEquals("0 banks", qbankBankCountLabel(0))
        assertEquals("12 banks", qbankBankCountLabel(12))
    }

    @Test
    fun home_subtitle_sums_installed_banks_only_and_uses_plain_digits() {
        val banks = listOf(
            bank("alpha-1", "Alpha One", questionCount = 1200, available = true),
            bank("beta-1", "Beta One", questionCount = 999, available = false),
        )

        assertEquals("1200 questions across 1 bank", qbankHomeSubtitle(banks))
        assertEquals(
            "2000 questions across 2 banks",
            qbankHomeSubtitle(
                listOf(
                    bank("alpha-1", "Alpha One", questionCount = 1200, available = true),
                    bank("alpha-2", "Alpha Two", questionCount = 800, available = true),
                    bank("beta-1", "Beta One", questionCount = 999, available = false),
                ),
            ),
        )
    }

    @Test
    fun home_subtitle_with_no_installed_banks_says_so() {
        assertEquals("No questions installed", qbankHomeSubtitle(emptyList()))
        assertEquals(
            "No questions installed",
            qbankHomeSubtitle(listOf(bank("alpha-1", questionCount = 1200, available = false))),
        )
    }

    @Test
    fun selected_ids_label_clamps_both_numbers() {
        assertEquals("3 of 5 selected", qbankSelectedIdsLabel(3, 5))
        assertEquals("5 of 5 selected", qbankSelectedIdsLabel(9, 5))
        assertEquals("0 of 0 selected", qbankSelectedIdsLabel(-1, 0))
    }

    @Test
    fun matching_label_clamps_eligible_to_total() {
        assertEquals("3 of 20 matching questions", qbankMatchingLabel(3, 20))
        assertEquals("20 of 20 matching questions", qbankMatchingLabel(30, 20))
        assertEquals("0 of 0 matching questions", qbankMatchingLabel(0, 0))
    }

    @Test
    fun empty_prompt_names_the_filter_to_try() {
        assertEquals(
            "Nothing is unanswered here. Try All or Incorrect.",
            qbankEmptyPrompt(StudyFilter.UNANSWERED, topicsSelected = false),
        )
        assertEquals(
            "Nothing is marked incorrect yet. Try Unanswered or All.",
            qbankEmptyPrompt(StudyFilter.INCORRECT, topicsSelected = false),
        )
        assertEquals(
            "Nothing is marked yet. Try Unanswered or All.",
            qbankEmptyPrompt(StudyFilter.MARKED, topicsSelected = false),
        )
        assertEquals(
            "No questions match these topics. Clear a topic or try All.",
            qbankEmptyPrompt(StudyFilter.ALL, topicsSelected = true),
        )
        assertEquals(
            "No questions match this selection. Try another filter.",
            qbankEmptyPrompt(StudyFilter.RANDOM, topicsSelected = false),
        )
    }

    @Test
    fun stats_reports_zero_for_an_empty_bank() {
        val stats = qbankStats(0, StudyProgress())

        assertEquals(0, stats.questions)
        assertEquals(0, stats.used)
        assertEquals(0, stats.correct)
        assertEquals(0f, stats.usedFraction, 0.0001f)
        assertEquals(0, stats.usedPercent)
    }

    @Test
    fun stats_adds_answered_and_legacy_usage() {
        val stats = qbankStats(
            questionCount = 10,
            progress = StudyProgress(
                answeredIds = setOf(1, 2, 3),
                incorrectIds = setOf(1),
                legacyUsedIds = setOf(4, 5),
            ),
        )

        assertEquals(10, stats.questions)
        assertEquals(5, stats.used)
        assertEquals(2, stats.correct)
        assertEquals(0.5f, stats.usedFraction, 0.0001f)
        assertEquals(50, stats.usedPercent)
    }

    @Test
    fun stats_clamps_used_to_the_installed_total() {
        val stats = qbankStats(
            questionCount = 3,
            progress = StudyProgress(
                answeredIds = setOf(1, 2),
                legacyUsedIds = setOf(3, 4, 5),
            ),
        )

        assertEquals(3, stats.used)
        assertEquals(1f, stats.usedFraction, 0.0001f)
        assertEquals(100, stats.usedPercent)
    }

    @Test
    fun stats_clamps_correct_when_incorrect_exceeds_answered() {
        val stats = qbankStats(
            questionCount = 10,
            progress = StudyProgress(
                answeredIds = setOf(1, 2),
                incorrectIds = setOf(1, 2, 3, 4),
            ),
        )

        assertEquals(0, stats.correct)
    }

    @Test
    fun stats_fraction_is_zero_for_zero_questions_and_within_range() {
        val empty = qbankStats(0, StudyProgress(answeredIds = setOf(1, 2)))
        val partial = qbankStats(4, StudyProgress(answeredIds = setOf(1)))

        assertEquals(0f, empty.usedFraction, 0.0001f)
        assertEquals(0, empty.used)
        assertEquals(0.25f, partial.usedFraction, 0.0001f)
        assertTrue(partial.usedFraction in 0f..1f)
    }

    @Test
    fun row_shows_no_progress_for_a_different_bank() {
        val state = qbankBankRowState(
            bank = bank("beta-1", "Beta One", questionCount = 10),
            progress = StudyProgress(answeredIds = setOf(1, 2)),
            progressBank = "alpha-1",
        )

        assertFalse(state.showProgress)
        assertNull(state.progressLabel)
        assertTrue(state.enabled)
    }

    @Test
    fun row_shows_used_and_percent_for_the_loaded_bank() {
        val state = qbankBankRowState(
            bank = bank("beta-1", "Beta One", questionCount = 3),
            progress = StudyProgress(answeredIds = setOf(1, 2), incorrectIds = setOf(2)),
            progressBank = "beta-1",
        )

        assertTrue(state.showProgress)
        assertEquals("2 used · 50% correct", state.progressLabel)
        assertEquals(2f / 3f, state.usedFraction, 0.0001f)
    }

    @Test
    fun row_legacy_only_usage_has_no_percent() {
        val state = qbankBankRowState(
            bank = bank("alpha-1", "Alpha One", questionCount = 5),
            progress = StudyProgress(legacyUsedIds = setOf(1, 2)),
            progressBank = "alpha-1",
        )

        assertTrue(state.showProgress)
        assertEquals("2 used · legacy usage", state.progressLabel)
        assertFalse(state.progressLabel!!.contains("%"))
    }

    @Test
    fun row_clamps_used_above_the_total() {
        val state = qbankBankRowState(
            bank = bank("alpha-1", "Alpha One", questionCount = 3),
            progress = StudyProgress(
                answeredIds = setOf(1, 2),
                legacyUsedIds = setOf(3, 4, 5),
            ),
            progressBank = "alpha-1",
        )

        assertEquals(1f, state.usedFraction, 0.0001f)
        assertEquals("3 used · 100% correct", state.progressLabel)
    }

    @Test
    fun row_unavailable_bank_is_disabled_and_says_not_installed() {
        val state = qbankBankRowState(
            bank = bank("beta-1", "Beta One", questionCount = 10, available = false),
            progress = StudyProgress(answeredIds = setOf(1, 2)),
            progressBank = "beta-1",
        )

        assertFalse(state.enabled)
        assertFalse(state.showProgress)
        assertNull(state.progressLabel)
        assertEquals("Not installed — import the pack in Storage", state.subtitle)
    }

    @Test
    fun row_singular_question_count() {
        val state = qbankBankRowState(
            bank = bank("alpha-1", "Alpha One", questionCount = 1),
            progress = StudyProgress(),
            progressBank = "alpha-1",
        )

        assertEquals("1 question", state.countLabel)
        assertEquals("1 question", state.subtitle)
    }

    @Test
    fun clamp_count_defaults_to_all_up_to_forty() {
        assertEquals(3, qbankClampCount(0, 3))
        assertEquals(40, qbankClampCount(0, 120))
        assertEquals(0, qbankClampCount(0, 0))
    }

    @Test
    fun clamp_count_keeps_a_valid_value_and_caps_it() {
        assertEquals(5, qbankClampCount(5, 20))
        assertEquals(20, qbankClampCount(30, 20))
        assertEquals(1, qbankClampCount(1, 1))
    }

    @Test
    fun step_value_rejects_bad_input_and_clamps_to_eligible() {
        assertNull(qbankStepValue("", 40))
        assertNull(qbankStepValue("abc", 40))
        assertNull(qbankStepValue("0", 40))
        assertNull(qbankStepValue("-3", 40))
        assertNull(qbankStepValue("5", 0))
        assertEquals(15, qbankStepValue("15", 40))
        assertEquals(20, qbankStepValue(" 20 ", 40))
        assertEquals(40, qbankStepValue("120", 40))
    }

    @Test
    fun count_step_clamps_both_edges_and_honours_step() {
        assertEquals(1, countStep(current = 1, eligible = 20, delta = -1))
        assertEquals(20, countStep(current = 20, eligible = 20, delta = 1))
        assertEquals(20, countStep(current = 10, eligible = 20, delta = 1))
        assertEquals(5, countStep(current = 10, eligible = 100, delta = -1, step = 5))
        assertEquals(10, countStep(current = 10, eligible = 20, delta = 0))
        assertEquals(10, countStep(current = 10, eligible = 20, delta = 1, step = 0))
        assertEquals(0, countStep(current = 5, eligible = 0, delta = 1))
    }

    @Test
    fun quiz_action_state_uses_submit_next_finish_and_disable_reasons() {
        val submit = qbankQuizActionState(
            submitted = false,
            selected = false,
            submitting = false,
            questionNumber = 1,
            totalQuestions = 3,
            readOnly = false,
        )
        assertEquals(QbankPrimaryAction.Submit, submit.primaryAction)
        assertEquals("Submit", submit.primaryLabel)
        assertFalse(submit.primaryEnabled)
        assertEquals("Select an answer first", submit.primaryReason)
        assertTrue(submit.skipVisible)

        val next = qbankQuizActionState(
            submitted = true,
            selected = true,
            submitting = false,
            questionNumber = 2,
            totalQuestions = 3,
            readOnly = false,
        )
        assertEquals(QbankPrimaryAction.Next, next.primaryAction)
        assertEquals("Next", next.primaryLabel)
        assertTrue(next.primaryEnabled)
        assertNull(next.primaryReason)
        assertFalse(next.skipVisible)

        val finish = qbankQuizActionState(
            submitted = true,
            selected = true,
            submitting = false,
            questionNumber = 3,
            totalQuestions = 3,
            readOnly = false,
        )
        assertEquals(QbankPrimaryAction.Finish, finish.primaryAction)
        assertEquals("Finish", finish.primaryLabel)
        assertTrue(finish.primaryEnabled)
        assertFalse(finish.skipVisible)
    }

    @Test
    fun review_mode_finish_is_still_finish() {
        val review = qbankQuizActionState(
            submitted = true,
            selected = true,
            submitting = false,
            questionNumber = 3,
            totalQuestions = 3,
            readOnly = true,
        )
        assertEquals(QbankPrimaryAction.Finish, review.primaryAction)
        assertEquals("Finish", review.primaryLabel)
        assertTrue(review.primaryEnabled)
    }
}
