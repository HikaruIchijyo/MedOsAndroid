package com.medos.mobile.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/**
 * Actions a long-press on any text can offer. Provided once by the shell so every screen can use
 * [LongPressText] without threading callbacks through the whole UI tree.
 */
data class TextActions(
    val onSearch: (String) -> Unit,
    val onHighlight: (text: String, source: String, locator: String) -> Unit,
    val onNote: (source: String, note: String) -> Unit,
)

val LocalTextActions = staticCompositionLocalOf<TextActions?> { null }

/**
 * Readable text with a selection menu: Copy, Search globally, Highlight and Add note.
 *
 * The actions always act on the text the user actually selected, not the first N characters of the
 * passage. Compose 1.7 has no public API to read the selection range, so we intercept the platform
 * [TextToolbar]: when a selection appears, the toolbar runs the system "copy" action, which puts
 * exactly the selected text on the clipboard, and we read it straight back. The stock selection
 * menu is replaced with ours, so there is a single toolbar and no duplicate system menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LongPressText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    source: String = "Text",
    style: TextStyle = LocalTextStyle.current,
    locator: String? = null,
) {
    val plain = text.text
    val clipboard: ClipboardManager = LocalClipboardManager.current
    val actions = LocalTextActions.current
    var menuOpen by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf("") }
    var noteOpen by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }

    // Our toolbar captures the selected text by triggering the platform copy callback, then reads
    // it back from the clipboard. hide() is deliberately inert: the DropdownMenu owns when our menu
    // closes, and clearing it here would make it vanish the instant selection loses focus.
    val toolbar = remember(clipboard, plain) {
        object : TextToolbar {
            override val status: TextToolbarStatus
                get() = if (menuOpen) TextToolbarStatus.Shown else TextToolbarStatus.Hidden

            override fun showMenu(
                rect: androidx.compose.ui.geometry.Rect,
                onCopyRequested: (() -> Unit)?,
                onPasteRequested: (() -> Unit)?,
                onCutRequested: (() -> Unit)?,
                onSelectAllRequested: (() -> Unit)?,
            ) {
                var captured = ""
                if (onCopyRequested != null) {
                    runCatching {
                        onCopyRequested()
                        captured = clipboard.getText()?.text.orEmpty()
                    }
                }
                selected = captured.ifBlank { plain }
                menuOpen = true
            }

            override fun hide() { /* the dropdown closes itself */ }
        }
    }

    BoxWithConstraints(modifier) {
        // In landscape the screen is short, so anchor the four-item menu above the passage; in
        // portrait there is room below it, which is the natural reading position.
        val landscape = maxWidth > maxHeight
        val menuOffset = if (landscape) DpOffset(0.dp, (-208).dp) else DpOffset.Zero

        CompositionLocalProvider(LocalTextToolbar provides toolbar) {
            SelectionContainer {
                Text(text, style = style)
            }
        }

        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, offset = menuOffset) {
            DropdownMenuItem(
                text = { Text("Copy") },
                onClick = { clipboard.setText(AnnotatedString(selected)); menuOpen = false },
            )
            if (actions != null) {
                DropdownMenuItem(
                    text = { Text("Search globally") },
                    // Use only the selected text — no quotes, prefixes or the surrounding passage.
                    onClick = {
                        clipboard.setText(AnnotatedString(selected))
                        actions.onSearch(selected)
                        menuOpen = false
                    },
                )
                DropdownMenuItem(
                    text = { Text("Highlight") },
                    onClick = { actions.onHighlight(selected, source, locator ?: source); menuOpen = false },
                )
                DropdownMenuItem(
                    text = { Text("Add note") },
                    onClick = { note = ""; noteOpen = true; menuOpen = false },
                )
            }
        }
    }

    if (noteOpen) {
        AlertDialog(
            onDismissRequest = { noteOpen = false },
            title = { Text("Add note") },
            text = {
                Column {
                    Text(selected.take(180), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        note, { note = it },
                        label = { Text("Your note") },
                        minLines = 3, maxLines = 6,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (note.isNotBlank()) actions?.onNote(source, note)
                    noteOpen = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ noteOpen = false }) { Text("Cancel") } },
        )
    }
}

/** Plain-string convenience over the annotated version. */
@Composable
fun LongPressText(
    text: String,
    modifier: Modifier = Modifier,
    source: String = "Text",
    style: TextStyle = LocalTextStyle.current,
    locator: String? = null,
) = LongPressText(AnnotatedString(text), modifier, source, style, locator)
