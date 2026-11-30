package com.example.myapplication.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.myapplication.data.CompanionAccounts
import com.example.myapplication.data.CompanionCredentials
import com.example.myapplication.data.CompanionProfile
import com.example.myapplication.data.ReaderPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class LoadedAccount(val profile: CompanionProfile?, val error: String? = null)

/** An account change replaces remembered UI. Delayed work keeps its original Context. */
@Composable
fun CompanionAccountHost(
    loadProfile: suspend (Context) -> CompanionProfile? = { CompanionCredentials(it).load() },
    content: @Composable () -> Unit,
) {
    val base = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    val preferences = remember(base) { base.getSharedPreferences("medos_companion_secure", Context.MODE_PRIVATE) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "profile") revision++ }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    key(base, revision) {
        val loaded by produceState<LoadedAccount?>(null, revision, base) {
            value = withContext(Dispatchers.IO) {
                try { LoadedAccount(loadProfile(base)) }
                catch (error: Exception) { LoadedAccount(null, error.message ?: "Reconnect your desktop to open this account.") }
            }
        }
        when {
            loaded == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            loaded?.error != null -> {
                val recovery = remember(base) { CompanionCredentials(base).recoveryContext() }
                val context = recovery ?: base
                var reconnect by remember { mutableStateOf(false) }
                var resume by remember { mutableStateOf(false) }
                CompositionLocalProvider(LocalContext provides context) {
                    val active = recovery?.let { com.example.myapplication.data.AclsStore.loadAnyActive(it) }
                    val algorithm = active?.let { com.example.myapplication.data.AclsAlgorithms.byId(it.algoId) }
                    if (resume && algorithm != null) {
                        AclsAlgorithmScreen(algorithm, onBack = { resume = false }, onOpenAlgo = { resume = false })
                    } else {
                        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                            Text(loaded!!.error!!)
                            if (algorithm != null) Button(onClick = { resume = true }) { Text("Resume active ACLS code") }
                            Button(onClick = { reconnect = true }) { Text("Reconnect desktop") }
                        }
                        if (reconnect) SyncDialog(onDismiss = { reconnect = false })
                    }
                }
            }
            else -> {
                val namespace = loaded?.profile?.namespace
                val context = remember(base, namespace, revision) { CompanionAccounts.context(base, namespace) }
                key(namespace) {
                    LaunchedEffect(context) { ReaderPrefs.init(context) }
                    CompositionLocalProvider(LocalContext provides context) { content() }
                }
            }
        }
    }
}
