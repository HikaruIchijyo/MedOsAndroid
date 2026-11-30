package com.example.myapplication

import com.example.myapplication.ui.BottomNavItem
import com.example.myapplication.ui.Screen
import com.example.myapplication.data.SearchSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainNavigationStateTest {
    @Test
    fun primary_navigation_is_hidden_for_either_reader_immersive_or_a_running_acls_code() {
        assertTrue(shouldShowPrimaryNavigation(readerImmersive = false, aclsCodeRunning = false))
        assertFalse(shouldShowPrimaryNavigation(readerImmersive = true, aclsCodeRunning = false))
        assertFalse(shouldShowPrimaryNavigation(readerImmersive = false, aclsCodeRunning = true))
        assertFalse(shouldShowPrimaryNavigation(readerImmersive = true, aclsCodeRunning = true))
        assertFalse(shouldShowPrimaryNavigation(readerImmersive = false, aclsCodeRunning = false, qbankActive = true))
    }

    @Test
    fun navigation_state_round_trip_restores_the_reader_to_search_back_path() {
        val reader = MainNavigationState()
            .navigateTo(Screen.Search)
            .navigateTo(Screen.Clinical)
        val targets = MainReaderTargets(ambossDocId = "amboss-42")

        val restored = MainNavigationState.restore(reader.savedNames())
        val restoredTargets = MainReaderTargets.restore(targets.savedValues())

        assertEquals(Screen.Clinical, restored.currentScreen)
        assertEquals(listOf(Screen.Home, Screen.Search), restored.screenHistory)
        assertEquals("amboss-42", restoredTargets.ambossDocId)
        assertEquals(Screen.Search, restored.navigateBack().currentScreen)
    }

    @Test
    fun navigation_restore_falls_back_safely_for_unknown_screen_names() {
        val restored = MainNavigationState.restore(
            listOf("FutureDestination", Screen.Search.name, "RemovedReader", Screen.Home.name),
        )

        assertEquals(Screen.Home, restored.currentScreen)
        assertEquals(listOf(Screen.Search, Screen.Home), restored.screenHistory)
    }

    @Test
    fun selecting_a_clinical_search_result_clears_stale_sibling_reader_targets() {
        val targets = MainReaderTargets(
            ambossDocId = "old-amboss",
            utdTopicId = "old-utd",
            drugId = "old-drug",
        )

        targets.selectClinical(SearchSource.UTD, "new-utd")

        assertNull(targets.ambossDocId)
        assertEquals("new-utd", targets.utdTopicId)
        assertNull(targets.drugId)
    }

    @Test
    fun calculator_consumption_clears_the_hoisted_deep_link_after_the_child_saves_it() {
        val targets = MainReaderTargets(calculatorId = "sofa")

        targets.acknowledgeCalculatorOpened()

        assertNull(targets.calculatorId)
        assertNull(MainReaderTargets.restore(targets.savedValues()).calculatorId)
    }

    @Test
    fun compact_primary_navigation_keeps_qbank_directly_accessible_and_calculators_in_more() {
        val compact = mainNavigationItems(wide = false)
        val expanded = mainNavigationItems(wide = true)

        assertEquals(
            listOf(
                BottomNavItem.Home,
                BottomNavItem.Search,
                BottomNavItem.Qbank,
                BottomNavItem.Clinical,
                BottomNavItem.More,
            ),
            compact,
        )
        assertEquals(5, expanded.size)
        assertTrue(BottomNavItem.Qbank in expanded)
        assertFalse(
            isMainNavigationItemSelected(
                item = BottomNavItem.More,
                currentScreen = Screen.Qbank,
                compact = true,
            ),
        )
        assertFalse(
            isMainNavigationItemSelected(
                item = BottomNavItem.More,
                currentScreen = Screen.Qbank,
                compact = false,
            ),
        )
        assertTrue(isMainNavigationItemSelected(BottomNavItem.More, Screen.Calculators, compact = true))
        assertTrue(isMainNavigationItemSelected(BottomNavItem.Qbank, Screen.Qbank, compact = true))
    }
}
