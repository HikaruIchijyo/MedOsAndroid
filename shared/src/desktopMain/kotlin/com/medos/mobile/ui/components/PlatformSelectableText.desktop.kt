package com.medos.mobile.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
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
import com.medos.mobile.ui.hasHighlightedWords

/**
 * Desktop has no Android ActionMode. We keep real Compose selection and add the same MedOS
 * actions through Compose's own text toolbar, anchored to the rectangle the platform reports.
 * As on Android, nothing is copied until the user picks Copy explicitly.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
actual fun PlatformSelectableText(
    text: AnnotatedString,
    modifier: Modifier,
    source: String,
    locator: String,
    style: TextStyle,
    onSelection: (TextSelection) -> Unit,
    maxLines: Int,
) {
    val clipboard: ClipboardManager = LocalClipboardManager.current
    val density = LocalDensity.current
    var menuOpen by remember { mutableStateOf(false) }
    var rectTop by remember { mutableStateOf(0f) }
    var rectLeft by remember { mutableStateOf(0f) }
    var copyRequested by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Compose cannot report a selection range; read the selected words via the platform's own copy
    // callback, then put the previous clipboard contents back for non-copy actions.
    fun capture(): String {
        val copy = copyRequested ?: return text.text
        val previous = runCatching { clipboard.getText()?.text }.getOrNull()
        val captured = runCatching {
            copy()
            clipboard.getText()?.text?.toString().orEmpty()
        }.getOrNull().orEmpty()
        if (previous != null) runCatching { clipboard.setText(AnnotatedString(previous)) }
        return captured.ifBlank { text.text }
    }

    val toolbar = remember(clipboard) {
        object : TextToolbar {
            override val status: TextToolbarStatus
                get() = if (menuOpen) TextToolbarStatus.Shown else TextToolbarStatus.Hidden

            override fun showMenu(
                rect: Rect,
                onCopyRequested: (() -> Unit)?,
                onPasteRequested: (() -> Unit)?,
                onCutRequested: (() -> Unit)?,
                onSelectAllRequested: (() -> Unit)?,
            ) {
                copyRequested = onCopyRequested
                rectTop = rect.top
                rectLeft = rect.left
                menuOpen = true
            }

            override fun hide() = Unit
        }
    }

    BoxWithConstraints(modifier) {
        CompositionLocalProvider(LocalTextToolbar provides toolbar) {
            SelectionContainer {
                Text(
                    text, style = style, maxLines = maxLines,
                    color = if (style.color != Color.Unspecified) style.color else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        // Compose reports no selection offsets; capture the words once when the menu opens so
        // "Remove highlight" appears only when those words actually carry a saved highlight.
        val selection = remember(menuOpen, copyRequested) { if (menuOpen) capture() else "" }
        val canRemoveHighlight = text.hasHighlightedWords(selection)
        val rows = if (canRemoveHighlight) 5 else 4
        val menuHeight = (rows * 40 + 8).dp
        val menuX = with(density) { rectLeft.toDp() }.coerceIn(0.dp, (maxWidth - 200.dp).coerceAtLeast(0.dp))
        val menuY = with(density) { rectTop.toDp() } - menuHeight - 4.dp
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, offset = DpOffset(menuX, menuY)) {
            DropdownMenuItem(text = { Text("Copy") }, onClick = {
                copyRequested?.invoke()
                menuOpen = false
            })
            DropdownMenuItem(text = { Text("Search in MedOS") }, onClick = {
                onSelection(TextSelection(SelectionAction.Search, capture(), -1, -1)); menuOpen = false
            })
            DropdownMenuItem(text = { Text("Highlight") }, onClick = {
                onSelection(TextSelection(SelectionAction.Highlight, capture(), -1, -1)); menuOpen = false
            })
            if (canRemoveHighlight) DropdownMenuItem(text = { Text("Remove highlight") }, onClick = {
                onSelection(TextSelection(SelectionAction.Unhighlight, capture(), -1, -1)); menuOpen = false
            })
            DropdownMenuItem(text = { Text("Add note") }, onClick = {
                onSelection(TextSelection(SelectionAction.Note, capture(), -1, -1)); menuOpen = false
            })
        }
    }
}
