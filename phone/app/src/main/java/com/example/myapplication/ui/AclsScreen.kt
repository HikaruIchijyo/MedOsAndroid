package com.example.myapplication.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.example.myapplication.data.AclsAlgorithms
import java.io.File

enum class AclsBackTarget {
    MANUAL,
    ALGORITHM,
    APP;

    companion object {
        fun resolve(manualOpen: Boolean, algorithmOpen: Boolean): AclsBackTarget = when {
            manualOpen -> MANUAL
            algorithmOpen -> ALGORITHM
            else -> APP
        }
    }
}

/**
 * Top-level dispatcher for the Emergency/ACLS section — mirrors
 * components/acls/AclsHub.tsx. Switches between the hub landing screen and
 * whichever algorithm is open; back-navigation is handled internally so this
 * composable needs no onBack (consistent with the other top-level screens).
 */
@Composable
fun AclsScreen(
    initialAlgoId: String? = null,
    onClearInitialId: () -> Unit = {},
    onRunningStateChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var selectedAlgoId by remember { mutableStateOf(initialAlgoId?.takeIf { AclsAlgorithms.byId(it) != null }) }
    var openManual by remember { mutableStateOf<File?>(null) }

    DisposableEffect(Unit) {
        onDispose { onRunningStateChange(false) }
    }

    LaunchedEffect(initialAlgoId) {
        if (initialAlgoId != null) {
            selectedAlgoId = initialAlgoId
            onClearInitialId()
        }
    }

    val backTarget = AclsBackTarget.resolve(
        manualOpen = openManual != null,
        algorithmOpen = selectedAlgoId != null,
    )
    BackHandler(enabled = backTarget != AclsBackTarget.APP) {
        when (backTarget) {
            AclsBackTarget.MANUAL -> openManual = null
            AclsBackTarget.ALGORITHM -> selectedAlgoId = null
            AclsBackTarget.APP -> Unit
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        val manual = openManual
        val id = selectedAlgoId
        val algo = id?.let { AclsAlgorithms.byId(it) }
        when {
            manual != null -> AclsPdfScreen(
                file = manual,
                title = manualTitle(manual.name),
                onBack = { openManual = null },
                modifier = Modifier.fillMaxSize(),
            )
            algo == null -> AclsHubScreen(
                onOpen = { selectedAlgoId = it },
                onOpenManual = { openManual = it },
                modifier = Modifier.fillMaxSize(),
            )
            else -> AclsAlgorithmScreen(
                algo = algo,
                onBack = { selectedAlgoId = null },
                onOpenAlgo = { selectedAlgoId = it },
                onRunningStateChange = onRunningStateChange,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** "Advanced Cardiovascular Life Support Provider Manual …" → "ACLS Provider Manual (2025)". */
private fun manualTitle(fileName: String): String {
    val n = fileName.lowercase()
    return when {
        n.contains("advanced cardiovascular") -> "ACLS Provider Manual — AHA 2025"
        n.contains("basic life support") -> "BLS Provider Manual — AHA 2025"
        else -> fileName.removeSuffix(".pdf")
    }
}
