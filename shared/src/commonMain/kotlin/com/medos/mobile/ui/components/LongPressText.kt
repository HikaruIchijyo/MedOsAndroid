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
import androidx.compose.ui.platform.LocalDensity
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
 * The menu is anchored to the exact selection rectangle Android reports to [TextToolbar.showMenu]:
 * it opens just above the words the user actually selected, never at a fixed screen position.
 * Compose has no public API to read a selection range, so when an action is chosen we ask the
 * platform for a copy of the current selection and read it straight back. Crucially this happens
 * only after an explicit tap — long-pressing alone never touches the clipboard. Non-copy actions
 * restore the previous clipboard contents afterwards.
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
    val density = LocalDensity.current

    var menuOpen by remember { mutableStateOf(false) }
    var anchorTop by remember { mutableStateOf(0f) }   // px, top of the reported selection rect
    var anchorLeft by remember { mutableStateOf(0f) }  // px, left of the reported selection rect
    var copySelection by remember { mutableStateOf<(() -> Unit)?>(null) }
    var selected by remember { mutableStateOf(plain) }
    var noteOpen by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }

    // Nothing is copied here. We only remember how to copy the live selection and where it is, so
    // the menu can appear above it and an explicit action can act on exactly those words.
    val toolbar = remember(clipboard) {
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
                copySelection = onCopyRequested
                anchorTop = rect.top
                anchorLeft = rect.left
                menuOpen = true
            }

            override fun hide() { /* the menu owns when it closes */ }
        }
    }

    // Read the selected words on demand. The platform "copy" callback is the only public way to get
    // the exact selection in Compose 1.7; the original clipboard is put back for non-copy actions.
    fun capture(): String {
        val copy = copySelection ?: return plain
        val previous = runCatching { clipboard.getText()?.text }.getOrNull()
        val captured = runCatching {
            copy()
            clipboard.getText()?.text?.toString().orEmpty()
        }.getOrNull().orEmpty()
        if (previous != null) runCatching { clipboard.setText(AnnotatedString(previous)) }
        return captured.ifBlank { plain }
    }

    BoxWithConstraints(modifier) {
        // Place the menu above the selection's top edge, horizontally aligned with its first word.
        // Four rows is the tallest menu; keeping a little gap avoids covering the highlighted text.
        val rows = if (actions != null) 4 else 1
        val menuHeight = (rows * 48 + 8).dp
        val menuX = with(density) { anchorLeft.toDp() }.coerceIn(0.dp, (maxWidth - 220.dp).coerceAtLeast(0.dp))
        val menuY = with(density) { anchorTop.toDp() } - menuHeight - 4.dp

        CompositionLocalProvider(LocalTextToolbar provides toolbar) {
            SelectionContainer {
                Text(text, style = style)
            }
        }

        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, offset = DpOffset(menuX, menuY)) {
            DropdownMenuItem(
                text = { Text("Copy") },
                onClick = {
                    val copy = copySelection
                    if (copy != null) runCatching { copy() } else clipboard.setText(AnnotatedString(selected))
                    menuOpen = false
                },
            )
            if (actions != null) {
                DropdownMenuItem(
                    text = { Text("Search globally") },
                    // Use only the selected text — no quotes, prefixes or the surrounding passage.
                    onClick = { actions.onSearch(capture()); menuOpen = false },
                )
                DropdownMenuItem(
                    text = { Text("Highlight") },
                    onClick = {
                        val words = capture()
                        selected = words
                        actions.onHighlight(words, source, locator ?: source)
                        menuOpen = false
                    },
                )
                DropdownMenuItem(
                    text = { Text("Add note") },
                    onClick = { selected = capture(); note = ""; noteOpen = true; menuOpen = false },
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
