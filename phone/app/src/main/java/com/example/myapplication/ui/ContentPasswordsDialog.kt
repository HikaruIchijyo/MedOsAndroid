package com.example.myapplication.ui

import android.content.Context
import android.content.res.Configuration
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.myapplication.contentCredentials
import com.example.myapplication.crypto.*
import com.example.myapplication.data.ContentCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.CharBuffer

internal class ContentPasswordInput(context: Context) : EditText(context) {
    init {
        hint = "New password"
        contentDescription = "New content password"
        setSingleLine(true)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_DONE
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (android.os.Build.VERSION.SDK_INT >= 30) importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false
        isSaveFromParentEnabled = false
        setTextIsSelectable(false)
        isLongClickable = false
        filters = arrayOf(android.text.InputFilter.LengthFilter(ContentPayload.VALUE_MAX + 1))
    }
    override fun onTextContextMenuItem(id: Int): Boolean = false
    override fun onConfigurationChanged(newConfig: Configuration) {
        text.clear()
        super.onConfigurationChanged(newConfig)
    }
    fun takeBytes(): ByteArray {
        val chars = CharArray(length())
        return try {
            android.text.TextUtils.getChars(text, 0, length(), chars, 0)
            val bytes = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(chars))
            try {
                require(bytes.remaining() in 1..ContentPayload.VALUE_MAX)
                ByteArray(bytes.remaining()).also { bytes.get(it) }
            } finally { if (bytes.hasArray()) bytes.array().fill(0) }
        } finally { chars.fill('\u0000'); text.clear() }
    }
}

@Composable internal fun ContentPasswordAction() {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Content passwords") }
    if (open) ContentPasswordsDialog { open = false }
}

@Composable internal fun ContentPasswordsDialog(
    store: ContentCredentials = LocalContext.current.contentCredentials(),
    io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    onDismiss: () -> Unit,
) {
    val status by store.status.collectAsState()
    var loaded by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf<ContentField?>(null) }
    var remove by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    var snapshot by remember { mutableLongStateOf(0L) }
    var input by remember { mutableStateOf<ContentPasswordInput?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val close by rememberUpdatedState(onDismiss)
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) {
            input?.text?.clear()
            close()
        } }
        lifecycle.addObserver(observer)
        onDispose { input?.text?.clear(); lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(store) { withContext(Dispatchers.IO) { store.refresh() }; loaded = true }
    fun cancelEdit() {
        input?.text?.clear()
        field = null
        reset = false
        remove = false
        error = null
    }
    Dialog(onDismissRequest = { if (!saving) { if (field != null || reset) cancelEdit() else close() } },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Content passwords", style = MaterialTheme.typography.headlineSmall)
                Text("Shared on this Android installation. Enter the password for your pack after upgrading. The reader checks it when you reopen an item.")
                val selected = field
                when {
                    !loaded -> CircularProgressIndicator()
                    selected != null || reset -> {
                        Text(if (reset) "Reset all content settings on this device?" else selected!!.title)
                        if (remove) Text("Remove this password? Removing a legacy override lets the shared password apply.")
                        else if (!reset) {
                            if (selected in status.fields) Text("Replace the configured password?")
                            AndroidView(factory = { ContentPasswordInput(it).also { v -> input = v } },
                                onRelease = { it.text.clear(); input = null }, modifier = Modifier.fillMaxWidth())
                        }
                        Button(enabled = !saving, onClick = {
                            val bytes = try { if (!reset && !remove) input?.takeBytes() ?: return@Button else null }
                            catch (_: Exception) { error = "Enter a nonempty password of up to 4096 UTF-8 bytes."; return@Button }
                            val expected = snapshot
                            val confirmed: () -> Unit = if (reset) ({ store.reset(expected) })
                                else selected?.let { item -> ({ store.change(item, bytes, expected) }) }
                                    ?: run { bytes?.fill(0); return@Button }
                            saving = true
                            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                                try {
                                    withContext(io + kotlinx.coroutines.NonCancellable) { confirmed() }
                                    cancelEdit()
                                } catch (e: ContentFailure) { cancelEdit(); error = e.message }
                                finally { bytes?.fill(0); saving = false }
                            }
                        }) { Text(if (reset) "Confirm reset" else if (remove) "Confirm removal" else if (selected in status.fields) "Confirm replacement" else "Save password") }
                        TextButton(enabled = !saving, onClick = ::cancelEdit) { Text("Cancel") }
                    }
                    status.issue != null -> {
                        Text(ContentFailure(status.issue!!).message.orEmpty())
                        if (status.issue == ContentCode.RESET) Button(onClick = { snapshot = status.revision; reset = true }) { Text("Reset content settings on this device") }
                        TextButton(onClick = { scope.launch { withContext(Dispatchers.IO) { store.refresh() } } }) { Text("Retry") }
                    }
                    else -> {
                        Text("The library and QBank use their own legacy password first, then the shared password if their field is missing. Version 2 and UpToDate each use their own field.")
                        ContentField.entries.forEach { item ->
                            val present = item in status.fields
                            Text(item.title, style = MaterialTheme.typography.titleMedium)
                            Text(if (present) "Configured" else "Missing")
                            Row {
                                TextButton(onClick = { snapshot = status.revision; field = item; error = null }) { Text(if (present) "Replace" else "Add") }
                                if (present) TextButton(onClick = { snapshot = status.revision; remove = true; field = item; error = null }) { Text("Remove") }
                            }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (field == null && !reset) TextButton(onClick = { close() }) { Text("Done") }
            }
        }
    }
}

internal val LocalQbankLease = staticCompositionLocalOf<com.example.myapplication.data.QbankMediaLease?> { null }

@Composable internal fun rememberContentLease(context: Context, reader: Any? = null): com.example.myapplication.data.QbankMediaLease {
    val store = remember(context) { context.contentCredentials() }
    val status by store.status.collectAsState()
    val lease = remember(context, reader, status.revision) { store.lease(status.revision) }
    DisposableEffect(lease) { onDispose { lease.close() } }
    return lease
}
