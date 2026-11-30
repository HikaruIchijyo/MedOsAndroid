package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardedSearchNavigationTest {
    @Test
    fun incoming_search_resolver_accepts_process_text_and_medos_search_deep_links_only() {
        assertEquals(
            "septic shock",
            IncomingSearchRequest.resolve(
                action = "android.intent.action.PROCESS_TEXT",
                processText = "  septic shock  ",
                deepLinkQuery = null,
            ),
        )
        assertEquals(
            "atrial fibrillation",
            IncomingSearchRequest.resolve(
                action = "android.intent.action.VIEW",
                processText = null,
                deepLinkQuery = "  atrial fibrillation ",
            ),
        )
        assertNull(
            IncomingSearchRequest.resolve(
                action = "android.intent.action.SEND",
                processText = "epinephrine",
                deepLinkQuery = "epinephrine",
            ),
        )
        assertNull(
            IncomingSearchRequest.resolve(
                action = "android.intent.action.VIEW",
                processText = null,
                deepLinkQuery = " ",
            ),
        )
    }

    @Test
    fun incoming_process_text_is_queued_for_confirmation_during_a_live_code() {
        val transition = GuardedSearchNavigation.receive(
            state = GuardedSearchState(),
            rawQuery = "  septic shock  ",
            aclsCodeRunning = true,
        )

        assertEquals("septic shock", transition.state.queuedQuery)
        assertTrue(transition.state.confirmationVisible)
        assertNull(transition.openQuery)
    }

    @Test
    fun keep_code_retains_the_query_until_the_running_code_ends() {
        val received = GuardedSearchNavigation.receive(GuardedSearchState(), "sepsis", aclsCodeRunning = true)
        val kept = GuardedSearchNavigation.keepCode(received.state)
        val whileRunning = GuardedSearchNavigation.onRunningChanged(kept, aclsCodeRunning = true)
        val afterEnd = GuardedSearchNavigation.onRunningChanged(whileRunning.state, aclsCodeRunning = false)

        assertEquals("sepsis", kept.queuedQuery)
        assertFalse(kept.confirmationVisible)
        assertNull(whileRunning.openQuery)
        assertEquals("sepsis", afterEnd.openQuery)
        assertNull(afterEnd.state.queuedQuery)
    }

    @Test
    fun explicit_leave_opens_the_current_selected_text_and_clears_only_the_queue() {
        val received = GuardedSearchNavigation.receive(GuardedSearchState(), "atrial fibrillation", aclsCodeRunning = true)
        val leave = GuardedSearchNavigation.leaveAndOpen(received.state)

        assertEquals("atrial fibrillation", leave.openQuery)
        assertEquals(GuardedSearchState(), leave.state)
    }

    @Test
    fun process_text_opens_immediately_when_no_code_is_running() {
        val transition = GuardedSearchNavigation.receive(GuardedSearchState(), "  asthma  ", aclsCodeRunning = false)

        assertEquals("asthma", transition.openQuery)
        assertEquals(GuardedSearchState(), transition.state)
    }
}
