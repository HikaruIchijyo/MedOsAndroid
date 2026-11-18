package com.medos.mobile.ui.components

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * Swipe-from-left-edge to go back. Complements the platform back button/gesture so no screen is
 * a dead end. Shared by phone and wide-window layouts; harmless on desktop where there is no
 * stack gesture to consume.
 */
@Composable
fun Modifier.edgeSwipeBack(enabled: Boolean, onBack: () -> Unit): Modifier {
    if (!enabled) return this
    val density = LocalDensity.current
    val edgePx = with(density) { 28.dp.toPx() }
    val thresholdPx = with(density) { 90.dp.toPx() }
    return pointerInput(edgePx, thresholdPx, onBack) {
        var armed = false
        var travelled = 0f
        detectHorizontalDragGestures(
            onDragStart = { offset ->
                armed = offset.x <= edgePx
                travelled = 0f
            },
            onHorizontalDrag = { change, amount ->
                if (armed) {
                    change.consume()
                    travelled += amount
                }
            },
            onDragEnd = { if (armed && travelled >= thresholdPx) onBack() },
            onDragCancel = { armed = false },
        )
    }
}
