package com.medos.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Let the sheet's own content scroll before the enclosing bottom sheet moves. Material 3's sheet
 * consumes drags to resize itself; without this connection a swipe down over a long card shrinks the
 * sheet instead of scrolling the card. At either edge the drag is left unconsumed so the sheet can
 * still expand, collapse and dismiss as usual.
 */
private class ContentFirstScroll(private val state: ScrollableState) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.Drag || available.y == 0f) return Offset.Zero
        // Nested scroll deltas are in screen pixels; a scrollable state moves forward on the
        // opposite sign. Returning the consumed amount in screen pixels keeps the sheet from also
        // acting on the same gesture.
        val consumed = state.dispatchRawDelta(-available.y)
        // At a scroll edge nothing is consumed: reuse the shared zero instead of allocating an
        // Offset on every frame of the first drag.
        return if (consumed == 0f) Offset.Zero else Offset(0f, -consumed)
    }
}

/** One connection per scrollable state, reused by every drag frame. */
@Composable
private fun rememberContentFirstScroll(state: ScrollableState): ContentFirstScroll =
    remember(state) { ContentFirstScroll(state) }

/** Scrollable body shared by every sheet page. */
@Composable
fun SheetColumn(content: @Composable ColumnScope.() -> Unit) {
    val state = rememberScrollState()
    val connection = rememberContentFirstScroll(state)
    Column(
        Modifier.fillMaxWidth().nestedScroll(connection).verticalScroll(state)
            .padding(horizontal = 20.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
    )
}

/**
 * Lazy version of [SheetColumn] for long sheets. Eager Columns compose every card before the first
 * frame, which makes a sheet with many tiles stall on its first scroll. Lazy rows compose only what
 * is on screen; keys keep them stable as packs and counts change underneath.
 */
@Composable
fun SheetList(state: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) {
    val connection = rememberContentFirstScroll(state)
    LazyColumn(
        Modifier.fillMaxWidth().nestedScroll(connection).padding(horizontal = 20.dp).padding(bottom = 24.dp),
        state = state,
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
    )
}

/**
 * Keeps a log list open at its newest (bottom) line. The item count alone stops changing once the
 * log cap is reached, so follow the newest entry too — but leave a reader who scrolled up alone.
 */
@Composable
fun FollowLatestLogs(state: LazyListState, size: Int, last: Any?) {
    val newest = rememberUpdatedState(Pair(size, last))
    LaunchedEffect(Unit) {
        snapshotFlow { Pair(newest.value, state.layoutInfo.totalItemsCount) }.collect { pair ->
            val count = pair.second
            if (count == 0) return@collect
            val lastVisible = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            if (lastVisible == null || lastVisible >= count - 3) state.scrollToItem(count - 1)
        }
    }
}

@Composable
fun SheetHeader(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onBack, Modifier.offset(x = (-8).dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        actions()
    }
}

@Composable
fun SheetHandle() = Box(
    Modifier.padding(top = 12.dp, bottom = 8.dp).width(36.dp).height(4.dp).clip(CircleShape)
        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
)

@Composable
fun StatusBadge(text: String, fg: Color, bg: Color) {
    Text(
        text.uppercase(), Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 9.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelSmall, color = fg,
    )
}
