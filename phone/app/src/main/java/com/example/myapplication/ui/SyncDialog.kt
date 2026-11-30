package com.example.myapplication.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.myapplication.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

interface PhoneConnectionGateway {
    fun profile(): CompanionProfile?
    suspend fun pair(code: String, name: String, claimExisting: Boolean): CompanionProfile
    fun check(profile: CompanionProfile)
    fun disconnect()
}

private class LocalPhoneConnection(private val context: Context) : PhoneConnectionGateway {
    private val credentials = CompanionCredentials(context)
    override fun profile() = credentials.load()
    override suspend fun pair(code: String, name: String, claimExisting: Boolean): CompanionProfile {
        val invite = CompanionInvitation.parse(code)
        credentials.checkPairing(companionNamespace(invite.serverId, invite.accountId), claimExisting)
        val paired = withContext(Dispatchers.IO) { CompanionTransport.pair(invite, name) }
        // Return to the composing coroutine before publishing. Disposing the UI
        // cancels this return even when the blocking TLS request finishes later.
        credentials.save(paired, claimExisting)
        return paired
    }
    override fun check(profile: CompanionProfile) { CompanionTransport.status(profile) }
    override fun disconnect() { credentials.clear() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncDialog(onDismiss: () -> Unit, gateway: PhoneConnectionGateway? = null) {
    val context = LocalContext.current
    val connection = remember(context, gateway) { gateway ?: LocalPhoneConnection(context) }
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf<CompanionProfile?>(null) }
    var code by remember { mutableStateOf("") } // Pairing secrets are not instance state.
    var deviceName by remember { mutableStateOf("Android phone") }
    var claimExisting by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    val invitation = remember(code) { runCatching { CompanionInvitation.parse(code) }.getOrNull() }

    LaunchedEffect(connection) {
        try { profile = withContext(Dispatchers.IO) { connection.profile() } }
        catch (failure: Exception) { status = failure.message ?: "Pair again to restore this connection."; error = true }
        finally { running = false }
    }
    fun runOperation(operation: suspend () -> Unit) {
        running = true; error = false; status = ""
        scope.launch {
            try { operation() }
            catch (failure: Exception) {
                error = true
                status = if (failure is javax.net.ssl.SSLException) "The desktop identity could not be verified. Check the desktop and create a new pairing code."
                    else failure.message ?: "Connection failed. Keep both devices on the same Wi-Fi and try again."
            } finally { running = false }
        }
    }

    ModalBottomSheet(onDismissRequest = { if (!running) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding()
            .padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Laptop connection", style = MaterialTheme.typography.headlineSmall)
            Text("On your desktop, open Settings â†’ Android connection. Connect both devices to the same Wi-Fi and paste the pairing code here.")
            profile?.let { paired ->
                Text("Connected to ${paired.owner}", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = { runOperation {
                    withContext(Dispatchers.IO) { connection.check(paired) }
                    status = "Secure desktop connection verified."
                } }, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text("Check connection") }
            }
            OutlinedTextField(code, { code = it; error = false }, Modifier.fillMaxWidth(),
                label = { Text("Pairing code") }, minLines = 2, maxLines = 4, enabled = !running,
                supportingText = { Text("Codes expire in three minutes and can be used once.") })
            invitation?.let { Text("Account: ${it.owner}", style = MaterialTheme.typography.titleSmall) }
            OutlinedTextField(deviceName, { deviceName = it.take(80) }, Modifier.fillMaxWidth(),
                label = { Text("Phone name") }, singleLine = true, enabled = !running)
            Row(Modifier.fillMaxWidth()) {
                Checkbox(claimExisting, { claimExisting = it }, enabled = !running, modifier = Modifier.testTag("claim-existing"))
                Text("Assign this phoneâ€™s original study data to this account. Leave off to keep it separate.", Modifier.padding(top = 10.dp))
            }
            Button(onClick = { runOperation {
                val paired = connection.pair(code, deviceName, claimExisting)
                profile = paired; code = ""; claimExisting = false
                status = "Paired with ${paired.owner}. Your accountâ€™s local study data is ready."
            } }, enabled = !running && invitation != null && deviceName.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                if (running) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)) }
                Text("Pair phone")
            }
            if (status.isNotBlank()) Text(status, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (profile != null) TextButton(onClick = { runOperation {
                connection.disconnect()
                profile = null; status = "Disconnected. Study data is retained for its account."
            } }, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text("Disconnect this account") }
            TextButton(onClick = onDismiss, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text("Done") }
        }
    }
}
