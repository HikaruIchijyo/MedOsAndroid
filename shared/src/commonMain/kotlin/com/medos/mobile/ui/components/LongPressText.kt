package com.medos.mobile.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle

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
 * Readable text with a long-press menu: Copy, Search globally, Highlight and Add note. Copy works
 * with just the clipboard; the other actions use [LocalTextActions] when the shell provided them.
 * The whole point is that the user can act on any passage without leaving what they are reading.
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
    val clipboard = LocalClipboardManager.current
    val actions = LocalTextActions.current
    var menu by remember { mutableStateOf(false) }
    var noteOpen by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }

    Column(modifier) {
        SelectionContainer {
            Text(
                text,
                style = style,
                modifier = Modifier.combinedClickable(
                    onClick = {},
                    onLongClick = { if (plain.isNotBlank()) menu = true },
                ),
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Copy") },
                onClick = { clipboard.setText(AnnotatedString(plain)); menu = false },
            )
            if (actions != null) {
                DropdownMenuItem(
                    text = { Text("Search globally") },
                    onClick = { actions.onSearch(plain.take(120)); menu = false },
                )
                DropdownMenuItem(
                    text = { Text("Highlight") },
                    onClick = { actions.onHighlight(plain.take(120), source, locator ?: source); menu = false },
                )
                DropdownMenuItem(
                    text = { Text("Add note") },
                    onClick = { note = ""; noteOpen = true; menu = false },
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
                    Text(plain.take(180), style = MaterialTheme.typography.bodySmall)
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
