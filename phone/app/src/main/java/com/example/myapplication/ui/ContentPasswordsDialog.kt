package com.example.myapplication.ui

import android.content.Context
import android.content.res.Configuration
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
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
import com.example.myapplication.data.AppSettings
import com.example.myapplication.data.ContentCredentials
import com.example.myapplication.ui.theme.appCardBorder
import com.example.myapplication.ui.theme.appCardInset
import com.example.myapplication.ui.theme.appOnSurface
import com.example.myapplication.ui.theme.appTextSecondary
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
    val iconStyle = AppSettings.iconStyle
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
    var helpExpanded by rememberSaveable { mutableStateOf(false) }

    fun submit(bytes: ByteArray?) {
        val expected = snapshot
        val item = field
        val confirmed: () -> Unit = if (reset) ({ store.reset(expected) })
            else item?.let { f -> ({ store.change(f, bytes, expected) }) }
                ?: run { bytes?.fill(0); return }
        saving = true
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                withContext(io + kotlinx.coroutines.NonCancellable) { confirmed() }
                cancelEdit()
            } catch (e: ContentFailure) { cancelEdit(); error = e.message }
            finally { bytes?.fill(0); saving = false }
        }
    }

    val inputTextColor = appOnSurface
    val inputHintColor = appTextSecondary

    Dialog(onDismissRequest = { if (!saving) { if (field != null || reset) cancelEdit() else close() } },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn, usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(0.96f)
        ) {
            Column(
                Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp)
                    .testTag("content-passwords-dialog"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MedosCard {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Content passwords", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Shared on this Android installation. Password is checked when you reopen an item.",
                            color = appTextSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                val selected = field
                when {
                    !loaded -> CircularProgressIndicator()
                    reset -> {
                        MedosCard(testTag = "content-password-editor") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Reset content settings on this device", style = MaterialTheme.typography.titleLarge)
                                Text("Reset all content settings on this device?")
                                Button(
                                    enabled = !saving,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("content-password-reset"),
                                    onClick = { submit(null) }
                                ) { Text("Confirm reset") }
                                TextButton(
                                    enabled = !saving,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("content-password-cancel"),
                                    onClick = ::cancelEdit
                                ) { Text("Cancel") }
                            }
                        }
                    }
                    selected != null -> {
                        MedosCard(testTag = "content-password-editor") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(selected.title, style = MaterialTheme.typography.titleLarge)
                                if (remove) {
                                    Text("Remove this password? Removing a legacy override lets the shared password apply.")
                                } else {
                                    Text(
                                        if (selected in status.fields) "Replace the configured password?"
                                        else "Choose a password for this item.",
                                        color = appTextSecondary
                                    )
                                    AndroidView(
                                        factory = { context ->
                                            ContentPasswordInput(context).also { v ->
                                                v.setTextColor(inputTextColor.toArgb())
                                                v.setHintTextColor(inputHintColor.toArgb())
                                                input = v
                                            }
                                        },
                                        update = { v ->
                                            v.setTextColor(inputTextColor.toArgb())
                                            v.setHintTextColor(inputHintColor.toArgb())
                                        },
                                        onRelease = { it.text.clear(); input = null },
                                        modifier = Modifier.fillMaxWidth().testTag("content-password-input")
                                    )
                                }
                                Button(
                                    enabled = !saving,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("content-password-save"),
                                    onClick = {
                                        val bytes = try {
                                            if (!remove) input?.takeBytes() ?: return@Button else null
                                        } catch (_: Exception) {
                                            error = "Enter a nonempty password of up to 4096 UTF-8 bytes."
                                            return@Button
                                        }
                                        submit(bytes)
                                    }
                                ) {
                                    Text(
                                        when {
                                            remove -> "Confirm removal"
                                            selected in status.fields -> "Confirm replacement"
                                            else -> "Save password"
                                        }
                                    )
                                }
                                if (!remove && selected in status.fields) {
                                    TextButton(
                                        enabled = !saving,
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("content-password-remove"),
                                        onClick = { input?.text?.clear(); remove = true }
                                    ) { Text("Remove") }
                                }
                                TextButton(
                                    enabled = !saving,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("content-password-cancel"),
                                    onClick = ::cancelEdit
                                ) { Text("Cancel") }
                            }
                        }
                    }
                    status.issue != null -> {
                        MedosCard {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(ContentFailure(status.issue!!).message.orEmpty())
                                if (status.issue == ContentCode.RESET) {
                                    Button(
                                        onClick = { snapshot = status.revision; reset = true },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("content-password-reset")
                                    ) { Text("Reset content settings on this device") }
                                }
                                TextButton(
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    onClick = { scope.launch { withContext(Dispatchers.IO) { store.refresh() } } }
                                ) { Text("Retry") }
                            }
                        }
                    }
                    else -> {
                        MedosCard {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = { helpExpanded = !helpExpanded },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("content-password-help")
                                ) {
                                    Text("How it works")
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        medosIcon(if (helpExpanded) MedosIcon.Collapse else MedosIcon.Expand, iconStyle),
                                        contentDescription = null
                                    )
                                }
                                if (helpExpanded) {
                                    Text(
                                        "Library/QBank use their own legacy password first, then the shared password. Version 2 and UpToDate use their own fields.",
                                        color = appTextSecondary,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                        ContentField.entries.forEach { item ->
                            val present = item in status.fields
                            val slug = item.name.lowercase()
                            MedosCard(
                                testTag = "content-password-row-$slug",
                                onClick = if (saving) null else ({
                                    snapshot = status.revision
                                    field = item
                                    remove = false
                                    error = null
                                })
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(item.title, style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            contentFieldHint(item),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = appTextSecondary
                                        )
                                    }
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = appCardInset,
                                        border = BorderStroke(1.dp, appCardBorder),
                                        modifier = Modifier.testTag("content-password-state-$slug")
                                    ) {
                                        Text(
                                            if (present) "Set" else "Not set",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (present) appOnSurface else appTextSecondary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                    TextButton(
                                        enabled = !saving,
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("content-password-action-$slug"),
                                        onClick = {
                                            snapshot = status.revision
                                            field = item
                                            remove = false
                                            error = null
                                        }
                                    ) { Text(if (present) "Replace" else "Set password") }
                                }
                            }
                        }
                    }
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("content-password-error"))
                }
                if (field == null && !reset && loaded) {
                    TextButton(
                        onClick = { close() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("content-password-done")
                    ) { Text("Done") }
                }
            }
        }
    }
}

private fun contentFieldHint(field: ContentField): String {
    val uses = ContentNeed.entries.filter { it.select(setOf(field)) == field }
    return if (uses.isEmpty()) "" else "Used by " + uses.joinToString(", ") { it.title }
}

internal val LocalQbankLease = staticCompositionLocalOf<com.example.myapplication.data.QbankMediaLease?> { null }

@Composable internal fun rememberContentLease(context: Context, reader: Any? = null): com.example.myapplication.data.QbankMediaLease {
    val store = remember(context) { context.contentCredentials() }
    val status by store.status.collectAsState()
    val lease = remember(context, reader, status.revision) { store.lease(status.revision) }
    DisposableEffect(lease) { onDispose { lease.close() } }
    return lease
}
