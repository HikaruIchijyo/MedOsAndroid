package com.medos.mobile.ui.components

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.viewinterop.AndroidView
import com.medos.mobile.ui.hasHighlightIn

private const val ID_SEARCH = 10001
private const val ID_HIGHLIGHT = 10002
private const val ID_UNHIGHLIGHT = 10003
private const val ID_NOTE = 10004

/** Turn the background/colour spans MedOS paints for highlights into real Android spans. */
private fun AnnotatedString.toSpanned(): Spanned {
    val spannable = SpannableString(this.text)
    spanStyles.forEach { range ->
        val span = range.item
        if (span.background != Color.Unspecified) {
            spannable.setSpan(
                BackgroundColorSpan(span.background.toArgb()),
                range.start, range.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        if (span.color != Color.Unspecified) {
            spannable.setSpan(
                ForegroundColorSpan(span.color.toArgb()),
                range.start, range.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }
    return spannable
}

/**
 * Android: a native selectable `TextView` with MedOS actions injected into the system's own
 * floating selection toolbar. Android anchors the menu above the selection and dismisses it when
 * the user taps elsewhere, so the "menu way too low" and "can't cancel a copy" problems disappear.
 * Copy happens only through the built-in Copy item; no selection ever writes to the clipboard on
 * its own.
 */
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
    // The factory runs once; keep the callback in a stable holder so recompositions never leave
    // the platform view holding a stale lambda.
    val handler = androidx.compose.runtime.remember { SelectionHandler() }
    handler.onSelection = onSelection
    // The native view's ActionMode lives past this composition; keep the live text with it so
    // highlight changes on recomposition are visible to the selection actions.
    handler.text = text

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            // A fresh native view has no spans yet, even if this handler already saw the same text
            // in an earlier composition. Force the first update to populate it.
            handler.lastText = null
            val tv = SelectionAwareTextView(ctx).apply {
                setTextIsSelectable(true)
                // Isolate our ActionMode from the host Activity's own callback (if any) by keeping
                // the reference alive for as long as this view is attached.
                tag = handler
                // Re-evaluate "Remove highlight" as the user drags the selection handles.
                onSelectionListener = { _, _ -> handler.actionMode?.invalidate() }
            }
            tv.setCustomSelectionActionModeCallback(object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                    handler.actionMode = mode
                    // Android's standard Copy / Select all / Share are already in [menu]. We add
                    // MedOS actions into that same toolbar rather than building a second popup.
                    menu.add(Menu.NONE, ID_SEARCH, 100, "Search in MedOS")
                    menu.add(Menu.NONE, ID_HIGHLIGHT, 101, "Highlight")
                    menu.add(Menu.NONE, ID_UNHIGHLIGHT, 102, "Remove highlight")
                    menu.add(Menu.NONE, ID_NOTE, 103, "Add note")
                    return true
                }

                override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                    // Only offer removal when the selected characters really carry a highlight.
                    menu.findItem(ID_UNHIGHLIGHT)?.isVisible =
                        handler.text.hasHighlightIn(tv.selectionStart, tv.selectionEnd)
                    return true
                }

                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                    val start = tv.selectionStart.coerceAtLeast(0)
                    val current = handler.text
                    val end = tv.selectionEnd.coerceAtMost(current.length)
                    if (start >= end) return false
                    val selected = current.text.substring(start, end)
                    val action = when (item.itemId) {
                        ID_SEARCH -> SelectionAction.Search
                        ID_HIGHLIGHT -> SelectionAction.Highlight
                        ID_UNHIGHLIGHT -> SelectionAction.Unhighlight
                        ID_NOTE -> SelectionAction.Note
                        else -> return false // let Android handle Copy / Select all / Share
                    }
                    handler.onSelection(TextSelection(action, selected, start, end))
                    mode.finish()
                    return true
                }

                override fun onDestroyActionMode(mode: ActionMode) {
                    handler.actionMode = null
                }
            })
            tv
        },
        update = { tv ->
            // Reassigning a multi-page chapter's text on every recomposition resets selection and
            // re-lays out thousands of spans. Only touch the view when the content actually changes.
            if (handler.lastText != text) {
                tv.text = text.toSpanned()
                handler.lastText = text
                handler.text = text
            }
            // Card previews still truncate; a bounded native TextView ellipsises exactly like the
            // Compose Text it replaces, so adding selection does not grow the card.
            if (handler.lastMaxLines != maxLines) {
                tv.maxLines = maxLines
                tv.ellipsize = if (maxLines == Int.MAX_VALUE) null else TextUtils.TruncateAt.END
                handler.lastMaxLines = maxLines
            }
            if (style.fontSize.isSpecified && handler.lastTextSize != style.fontSize.value) {
                tv.textSize = style.fontSize.value
                handler.lastTextSize = style.fontSize.value
            }
            if (style.color != Color.Unspecified && handler.lastColor != style.color) {
                tv.setTextColor(style.color.toArgb())
                handler.lastColor = style.color
            }
            val bold = (style.fontWeight?.weight ?: FontWeight.Normal.weight) >= FontWeight.Bold.weight
            val italic = style.fontStyle == FontStyle.Italic
            val face = when {
                bold && italic -> Typeface.BOLD_ITALIC
                bold -> Typeface.BOLD
                italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            val family = when (style.fontFamily) {
                FontFamily.Monospace -> Typeface.MONOSPACE
                FontFamily.Serif -> Typeface.SERIF
                FontFamily.SansSerif -> Typeface.SANS_SERIF
                else -> Typeface.DEFAULT
            }
            if (handler.lastFace != family || handler.lastFaceStyle != face) {
                tv.setTypeface(family, face)
                handler.lastFace = family
                handler.lastFaceStyle = face
            }
            val gravity = when (style.textAlign) {
                TextAlign.Center -> Gravity.CENTER
                TextAlign.End, TextAlign.Right -> Gravity.END
                else -> Gravity.START
            }
            if (handler.lastGravity != gravity) {
                tv.gravity = gravity
                handler.lastGravity = gravity
            }
            if (handler.lastLineSpacing != 1.15f) {
                tv.setLineSpacing(0f, 1.15f)
                handler.lastLineSpacing = 1.15f
            }
        },
    )
}

/** Stable holder for the action callback and the live ActionMode, captured by the native view. */
private class SelectionHandler {
    var onSelection: (TextSelection) -> Unit = {}
    var text: AnnotatedString = AnnotatedString("")
    var actionMode: ActionMode? = null
    var lastText: AnnotatedString? = null
    var lastMaxLines = -1
    var lastTextSize = -1f
    var lastColor: Color? = null
    var lastFace: Typeface? = null
    var lastFaceStyle = -1
    var lastGravity = -1
    var lastLineSpacing = -1f
}

/** TextView that reports selection moves so the toolbar can hide "Remove highlight" again. */
private class SelectionAwareTextView(ctx: Context) : TextView(ctx) {
    var onSelectionListener: ((Int, Int) -> Unit)? = null

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onSelectionListener?.invoke(selStart, selEnd)
    }
}
