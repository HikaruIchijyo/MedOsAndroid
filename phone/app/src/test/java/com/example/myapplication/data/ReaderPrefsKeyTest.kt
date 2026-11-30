package com.example.myapplication.data

import com.example.myapplication.ui.ReaderPositionRestoreQueue
import com.example.myapplication.ui.ReaderHeightSettlementDecision
import com.example.myapplication.ui.ReaderHeightSettlementPolicy
import com.example.myapplication.ui.ReaderHeightProbeRetryScheduler
import com.example.myapplication.ui.readerPendingMediaJavascript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.mozilla.javascript.Context

class ReaderPrefsKeyTest {
    @Test
    fun equal_raw_ids_from_different_sources_use_distinct_preference_keys() {
        val utd = ReaderPositionKey(ReaderSource.UTD, "42")
        val amboss = ReaderPositionKey(ReaderSource.AMBOSS, "42")

        assertNotEquals(utd.preferenceKey, amboss.preferenceKey)
    }

    @Test
    fun restored_position_is_clamped_to_the_document_scroll_range() {
        assertEquals(0, clampReaderPosition(savedPosition = -12, maxScrollY = 800))
        assertEquals(420, clampReaderPosition(savedPosition = 420, maxScrollY = 800))
        assertEquals(800, clampReaderPosition(savedPosition = 1_200, maxScrollY = 800))
        assertEquals(0, clampReaderPosition(savedPosition = 25, maxScrollY = -1))
    }

    @Test
    fun restore_is_consumed_once_by_the_matching_loaded_document() {
        val queue = ReaderPositionRestoreQueue()
        queue.arm(documentToken = "new-page", savedPosition = 1_200)

        assertEquals(
            null,
            queue.consumeWhenReady(
                documentToken = "stale-page",
                maxScrollY = 800,
                rangeStable = true,
            ),
        )
        assertEquals(
            800,
            queue.consumeWhenReady(
                documentToken = "new-page",
                maxScrollY = 800,
                rangeStable = true,
            ),
        )
        assertEquals(
            null,
            queue.consumeWhenReady(
                documentToken = "new-page",
                maxScrollY = 800,
                rangeStable = true,
            ),
        )
    }

    @Test
    fun dynamic_range_does_not_consume_restore_until_saved_offset_is_reachable() {
        val queue = ReaderPositionRestoreQueue()
        queue.arm(documentToken = "article", savedPosition = 1_200)

        assertEquals(
            null,
            queue.consumeWhenReady(
                documentToken = "article",
                maxScrollY = 0,
                rangeStable = false,
            ),
        )
        assertEquals(
            null,
            queue.consumeWhenReady(
                documentToken = "article",
                maxScrollY = 640,
                rangeStable = false,
            ),
        )
        assertEquals(
            1_200,
            queue.consumeWhenReady(
                documentToken = "article",
                maxScrollY = 1_600,
                rangeStable = false,
            ),
        )
    }

    @Test
    fun settled_short_document_clamps_and_consumes_restore() {
        val queue = ReaderPositionRestoreQueue()
        queue.arm(documentToken = "short-article", savedPosition = 1_200)

        assertEquals(
            480,
            queue.consumeWhenReady(
                documentToken = "short-article",
                maxScrollY = 480,
                rangeStable = true,
            ),
        )
        assertEquals(
            null,
            queue.consumeWhenReady(
                documentToken = "short-article",
                maxScrollY = 1_200,
                rangeStable = true,
            ),
        )
    }

    @Test
    fun exhausted_probe_budget_cannot_force_settlement_before_time_floor() {
        val policy = ReaderHeightSettlementPolicy(
            startedAtMs = 10_000,
            minForcedSettleElapsedMs = 1_200,
            maxProbes = 2,
        )

        assertEquals(
            ReaderHeightSettlementDecision.RETRY,
            policy.observe(heightPx = 900, mediaPending = true, nowMs = 10_000),
        )
        assertEquals(
            ReaderHeightSettlementDecision.RETRY,
            policy.observe(heightPx = 900, mediaPending = true, nowMs = 11_199),
        )
    }

    @Test
    fun pending_media_force_settles_once_at_time_floor() {
        val policy = ReaderHeightSettlementPolicy(
            startedAtMs = 10_000,
            minForcedSettleElapsedMs = 1_200,
            maxProbes = 2,
        )

        assertEquals(
            ReaderHeightSettlementDecision.RETRY,
            policy.observe(heightPx = 900, mediaPending = true, nowMs = 10_000),
        )
        assertEquals(
            ReaderHeightSettlementDecision.SETTLE,
            policy.observe(heightPx = 900, mediaPending = true, nowMs = 11_200),
        )
        assertEquals(
            ReaderHeightSettlementDecision.IGNORE,
            policy.observe(heightPx = 1_400, mediaPending = false, nowMs = 11_300),
        )
    }

    @Test
    fun repeated_media_free_height_settles_before_time_floor() {
        val policy = ReaderHeightSettlementPolicy(
            startedAtMs = 10_000,
            minForcedSettleElapsedMs = 1_200,
            maxProbes = 12,
        )

        assertEquals(
            ReaderHeightSettlementDecision.RETRY,
            policy.observe(heightPx = 900, mediaPending = false, nowMs = 10_000),
        )
        assertEquals(
            ReaderHeightSettlementDecision.SETTLE,
            policy.observe(heightPx = 900, mediaPending = false, nowMs = 10_075),
        )
    }

    @Test
    fun height_change_stays_pending_until_a_followup_probe_is_stable() {
        val policy = ReaderHeightSettlementPolicy(
            startedAtMs = 10_000,
            minForcedSettleElapsedMs = 1_200,
            maxProbes = 12,
        )

        assertEquals(
            ReaderHeightSettlementDecision.RETRY,
            policy.observe(heightPx = 900, mediaPending = false, nowMs = 10_000),
        )
        assertEquals(
            ReaderHeightSettlementDecision.RETRY,
            policy.observe(heightPx = 1_200, mediaPending = false, nowMs = 10_075),
        )
        assertEquals(
            ReaderHeightSettlementDecision.SETTLE,
            policy.observe(heightPx = 1_200, mediaPending = false, nowMs = 10_150),
        )
    }

    @Test
    fun pending_media_script_waits_for_images_and_audio_video_metadata_or_error() {
        assertEquals(true, hasPendingMedia("{ tagName: 'IMG', complete: false }"))
        assertEquals(false, hasPendingMedia("{ tagName: 'IMG', complete: true }"))
        assertEquals(true, hasPendingMedia("{ tagName: 'VIDEO', readyState: 0, error: null }"))
        assertEquals(true, hasPendingMedia("{ tagName: 'AUDIO', readyState: 0, error: null }"))
        assertEquals(false, hasPendingMedia("{ tagName: 'VIDEO', readyState: 1, error: null }"))
        assertEquals(false, hasPendingMedia("{ tagName: 'AUDIO', readyState: 0, error: { code: 4 } }"))
    }

    @Test
    fun cancelled_height_probe_retry_cannot_run_after_a_new_document_is_scheduled() {
        val scheduler = ReaderHeightProbeRetryScheduler(delayMs = 80L)
        val posted = mutableListOf<Runnable>()
        val removed = mutableListOf<Runnable>()
        val evaluatedTokens = mutableListOf<String>()
        val postDelayed = { runnable: Runnable, delayMs: Long ->
            assertEquals(80L, delayMs)
            posted += runnable
        }
        val removeCallbacks = { runnable: Runnable -> removed += runnable }

        scheduler.schedule("old-page", postDelayed, removeCallbacks, evaluatedTokens::add)
        scheduler.schedule("old-page", postDelayed, removeCallbacks, evaluatedTokens::add)
        assertEquals(1, posted.size)

        scheduler.cancel(removeCallbacks)
        scheduler.schedule("new-page", postDelayed, removeCallbacks, evaluatedTokens::add)
        posted[0].run()
        posted[1].run()

        assertEquals(listOf(posted[0]), removed)
        assertEquals(listOf("new-page"), evaluatedTokens)
    }

    private fun hasPendingMedia(mediaLiteral: String): Boolean {
        val context = Context.enter()
        return try {
            val scope = context.initStandardObjects()
            val result = context.evaluateString(
                scope,
                """
                    var __medosTestMedia = [$mediaLiteral];
                    var document = {
                        querySelectorAll: function(selector) {
                            if (selector !== 'img, video, audio') {
                                throw new Error('Unexpected media selector: ' + selector);
                            }
                            return __medosTestMedia;
                        }
                    };
                    ${readerPendingMediaJavascript()}
                    hasPendingMedia();
                """.trimIndent(),
                "reader-pending-media-test",
                1,
                null,
            )
            Context.toBoolean(result)
        } finally {
            Context.exit()
        }
    }
}
