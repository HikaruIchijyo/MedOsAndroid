package com.medos.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import com.medos.mobile.data.Diagnostics
import com.medos.mobile.loadPackImageScaled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Decode a pack image off the UI thread and remember it for [path] and [maxDimension].
 *
 * A null or unreadable path yields null. Changing either key clears the old bitmap and cancels the
 * previous decode, so a recycled list row never paints another row's figure while waiting.
 */
@Composable
fun rememberPackImage(path: String?, maxDimension: Int): ImageBitmap? {
    val bitmap = remember(path, maxDimension) { mutableStateOf<ImageBitmap?>(null) }
    val report = LocalUiDiagnostics.current
    LaunchedEffect(path, maxDimension) {
        val target = path ?: run {
            bitmap.value = null
            return@LaunchedEffect
        }
        val mark = Diagnostics.mark()
        val decoded = withContext(Dispatchers.IO) { loadPackImageScaled(target, maxDimension) }
        if (isActive) {
            bitmap.value = decoded
            report(
                UiDiagnostic(
                    phase = Diagnostics.Phase.MODULE, event = "image_decode",
                    target = Diagnostics.sanitizeRelPath(target),
                    kv = Diagnostics.sanitizeKv("max" to maxDimension, "decoded" to (decoded != null)),
                    durMs = Diagnostics.elapsedMs(mark),
                    out = if (decoded != null) Diagnostics.Out.OK else Diagnostics.Out.WARN,
                ),
            )
        }
    }
    return bitmap.value
}
