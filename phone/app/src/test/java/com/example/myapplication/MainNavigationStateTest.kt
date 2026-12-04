package com.example.myapplication

import com.example.myapplication.ui.BottomNavItem
import com.example.myapplication.ui.Screen
import com.example.myapplication.ui.isPrimaryDestination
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
    fun default_destination_is_qbank() {
        assertEquals(Screen.Qbank, MainNavigationState().currentScreen)
        assertEquals(Screen.Qbank, MainNavigationState.restore(emptyList()).currentScreen)
    }

    @Test
    fun secondary_destinations_hide_primary_navigation() {
        assertTrue(shouldShowPrimaryNavigation(false, false, currentScreen = Screen.Home))
        assertTrue(shouldShowPrimaryNavigation(false, false, currentScreen = Screen.Qbank))
        assertFalse(shouldShowPrimaryNavigation(false, false, currentScreen = Screen.Settings))
        assertFalse(shouldShowPrimaryNavigation(false, false, currentScreen = Screen.Storage))
        assertFalse(shouldShowPrimaryNavigation(false, false, currentScreen = Screen.Calculators))
    }

    @Test
    fun only_the_five_primaries_are_primary_destinations() {
        assertEquals(5, Screen.entries.count(::isPrimaryDestination))
        assertFalse(isPrimaryDestination(Screen.Settings))
        assertFalse(isPrimaryDestination(Screen.Logs))
    }

    @Test
    fun logs_is_a_secondary_destination() {
        assertFalse(isPrimaryDestination(Screen.Logs))
        assertFalse(shouldShowPrimaryNavigation(false, false, currentScreen = Screen.Logs))
        assertTrue(
            isMainNavigationItemSelected(
                item = BottomNavItem.More,
                currentScreen = Screen.Logs,
                compact = true,
            ),
        )
    }

    @Test
    fun logs_restores_from_a_saved_name() {
        assertEquals(Screen.Logs, MainNavigationState.restore(listOf(Screen.Logs.name)).currentScreen)
    }

    @Test
    fun storage_name_still_restores() {
        assertEquals(Screen.Storage, MainNavigationState.restore(listOf("Storage")).currentScreen)
        assertEquals(Screen.Logs, MainNavigationState.restore(listOf("Logs", "Storage")).currentScreen)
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
        assertEquals(listOf(Screen.Qbank, Screen.Search), restored.screenHistory)
        assertEquals("amboss-42", restoredTargets.ambossDocId)
        assertEquals(Screen.Search, restored.navigateBack().currentScreen)
    }

    @Test
    fun navigation_restore_falls_back_safely_for_unknown_screen_names() {
        val restored = MainNavigationState.restore(
            listOf("FutureDestination", Screen.Search.name, "RemovedReader", Screen.Home.name),
        )

        assertEquals(Screen.Qbank, restored.currentScreen)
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
