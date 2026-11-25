package com.medos.mobile.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle

/**
 * Actions a long-press on any text can offer. Provided once by the shell so every screen can use
 * [LongPressText] without threading callbacks through the whole UI tree.
 */
data class TextActions(
    val onSearch: (String) -> Unit,
    val onHighlight: (text: String, source: String, locator: String, start: Int, end: Int) -> Unit,
    val onUnhighlight: (text: String, source: String, locator: String) -> Unit,
    val onNote: (source: String, note: String) -> Unit,
)

/** What the user chose from a selection menu, with the exact character range they selected. */
data class TextSelection(
    val action: SelectionAction,
    val text: String,
    val start: Int,
    val end: Int,
)

enum class SelectionAction { Copy, Search, Highlight, Unhighlight, Note }

val LocalTextActions = staticCompositionLocalOf<TextActions?> { null }

/**
 * Platform text view with real selection.
 *
 * On Android this is a native `TextView` whose ActionMode toolbar is Android's own floating menu,
 * anchored by the system just above the selected words. MedOS actions are added into that same
 * menu; the built-in Copy / Select all / Share stay where the user expects them. Nothing is ever
 * copied implicitly and the menu is dismissed by tapping anywhere else — both were long-standing
 * complaints with our old hand-anchored Compose popup.
 *
 * On desktop there is no native Android ActionMode, so the platform actual offers the same actions
 * through Compose's own selection toolbar.
 */
@Composable
expect fun PlatformSelectableText(
    text: AnnotatedString,
    modifier: Modifier,
    source: String,
    locator: String,
    style: TextStyle,
    onSelection: (TextSelection) -> Unit,
    maxLines: Int = Int.MAX_VALUE,
)

/**
 * Readable text with a selection menu: Copy, Search globally, Highlight, Unhighlight and Add note.
 *
 * The menu itself is owned by [PlatformSelectableText]; this shared wrapper only turns the chosen
 * action into an app action and hosts the "Add note" dialog. [offsetBase] shifts selection offsets
 * from a text slice back into the document the locator points at (0 for whole documents). Desktop
 * reports -1 offsets; those stay -1 so the anchor fallback keeps working.
 */
@Composable
fun LongPressText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    source: String = "Text",
    style: TextStyle = LocalTextStyle.current,
    locator: String? = null,
    maxLines: Int = Int.MAX_VALUE,
    offsetBase: Int = 0,
) {
    val actions = LocalTextActions.current
    var noteFor by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    val place = locator?.takeIf { it.isNotBlank() } ?: source
    fun documentOffset(value: Int) = if (value >= 0) value + offsetBase else value

    PlatformSelectableText(
        text = text,
        modifier = modifier,
        source = source,
        locator = place,
        style = style,
        maxLines = maxLines,
        onSelection = { chosen ->
            when (chosen.action) {
                SelectionAction.Copy -> Unit // handled natively by the platform's Copy item
                SelectionAction.Search -> actions?.onSearch(chosen.text)
                SelectionAction.Highlight -> actions?.onHighlight(
                    chosen.text, source, place, documentOffset(chosen.start), documentOffset(chosen.end),
                )
                SelectionAction.Unhighlight -> actions?.onUnhighlight(chosen.text, source, place)
                SelectionAction.Note -> { noteFor = chosen.text; note = "" }
            }
        },
    )

    if (noteFor != null) {
        AlertDialog(
            onDismissRequest = { noteFor = null },
            title = { Text("Add note") },
            text = {
                Column {
                    Text(noteFor!!.take(180), style = MaterialTheme.typography.bodySmall)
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
                    noteFor = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ noteFor = null }) { Text("Cancel") } },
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
    maxLines: Int = Int.MAX_VALUE,
) = LongPressText(AnnotatedString(text), modifier, source, style, locator, maxLines)
