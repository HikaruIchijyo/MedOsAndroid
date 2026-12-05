package com.example.myapplication.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.myapplication.ui.theme.*

private enum class ClinicalTab { UTD, AMBOSS, UWORLD_LIB, DRUGS }

internal fun clinicalSourceTabsVisible(readerActive: Boolean, readerImmersive: Boolean): Boolean =
    !readerActive && !readerImmersive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClinicalScreen(
    // Deep-link targets — only one will be non-null at a time
    initialUtdTopicId:  String?,
    initialAmbossDocId: String?,
    initialDrugId:      String?,
    onTermClicked: (String) -> Unit,
    onLinkClicked: (String) -> Unit,
    onImmersiveChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    // Infer which tab to open based on which deep-link was set
    val startTab = when {
        initialAmbossDocId != null -> ClinicalTab.AMBOSS
        initialDrugId != null      -> ClinicalTab.DRUGS
        else                       -> ClinicalTab.UTD   // UTD preferred by default
    }
    var selectedTab by remember(startTab) { mutableStateOf(startTab) }
    var readerImmersive by remember { mutableStateOf(false) }
    var readerActive by remember { mutableStateOf(false) }
    val currentOnImmersiveChange by rememberUpdatedState(onImmersiveChange)

    LaunchedEffect(selectedTab) {
        readerImmersive = false
        readerActive = false
    }
    LaunchedEffect(readerActive, readerImmersive) {
        currentOnImmersiveChange(readerActive || readerImmersive)
    }
    DisposableEffect(Unit) {
        onDispose { currentOnImmersiveChange(false) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(appBg)
    ) {
        if (clinicalSourceTabsVisible(readerActive, readerImmersive)) {
            val tabs = listOf(
                Triple(ClinicalTab.UTD, "UpToDate", "clinical-tab-utd"),
                Triple(ClinicalTab.AMBOSS, "AMBOSS", "clinical-tab-amboss"),
                Triple(ClinicalTab.UWORLD_LIB, "UWorld", "clinical-tab-uworld"),
                Triple(ClinicalTab.DRUGS, "Drugs", "clinical-tab-drugs"),
            )
            MedosTopBarCard(testTag = "clinical-source-tabs") {
                TabRow(
                    selectedTabIndex = tabs.indexOfFirst { it.first == selectedTab },
                    containerColor = appCard,
                    contentColor = MaterialTheme.colorScheme.primary,
                    divider = {},
                ) {
                    tabs.forEach { (tab, label, tag) ->
                        Tab(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            modifier = Modifier.heightIn(min = 48.dp).testTag(tag).semantics {
                                stateDescription = if (selectedTab == tab) "$label selected" else "$label not selected"
                            },
                            selectedContentColor = MaterialTheme.colorScheme.primary,
                            unselectedContentColor = appTextSecondary,
                        ) {
                            Text(label, style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selectedTab == tab) FontWeight.SemiBold else FontWeight.Normal,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 14.dp))
                        }
                    }
                }
            }
        }

        // ── Content pane ─────────────────────────────────────────────────────
        AnimatedContent(
            targetState = selectedTab,
            label = "clinical_tab",
            modifier = Modifier.fillMaxSize()
        ) { tab ->
            when (tab) {
                ClinicalTab.UTD -> UtdScreen(
                    initialTopicId = initialUtdTopicId,
                    onTermClicked  = onTermClicked,
                    onLinkClicked  = onLinkClicked,
                    onImmersiveChange = {
                        if (tab == selectedTab) readerImmersive = it
                    },
                    onReaderActiveChange = { if (tab == selectedTab) readerActive = it },
                    modifier       = Modifier.fillMaxSize()
                )
                ClinicalTab.AMBOSS -> AmbossScreen(
                    initialDocId   = initialAmbossDocId,
                    onTermClicked  = onTermClicked,
                    onLinkClicked  = onLinkClicked,
                    onReaderActiveChange = { if (tab == selectedTab) readerActive = it },
                    modifier       = Modifier.fillMaxSize()
                )
                ClinicalTab.UWORLD_LIB -> UworldLibraryScreen(
                    initialDocId   = null,
                    onTermClicked  = onTermClicked,
                    onLinkClicked  = onLinkClicked,
                    onReaderActiveChange = { if (tab == selectedTab) readerActive = it },
                    modifier       = Modifier.fillMaxSize()
                )
                ClinicalTab.DRUGS -> DrugsScreen(
                    initialDrugId = initialDrugId,
                    onLinkClicked = onLinkClicked,
                    onReaderActiveChange = { if (tab == selectedTab) readerActive = it },
                    modifier      = Modifier.fillMaxSize()
                )
            }
        }
    }
}
