package com.medos.mobile.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.GlbScene
import com.medos.mobile.data.GlbTriangle
import com.medos.mobile.data.parseGlb
import com.medos.mobile.readBytesFile
import com.medos.mobile.rememberFileOpener
import com.medos.mobile.ui.components.BottomDock
import com.medos.mobile.ui.components.DockButton
import com.medos.mobile.ui.components.DockDivider
import com.medos.mobile.ui.components.ScreenHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private data class Projected(val path: Path, val depth: Float, val color: Long)

/**
 * A real in-app viewer for the atlas GLBs. The model is parsed from its binary file and drawn as a
 * shaded triangle mesh with Compose Canvas — no WebView, no network and no external app required.
 * Dense models are subsampled to keep dragging smooth; drag rotates, pinch zooms.
 */
@Composable
fun GlbViewerScreen(name: String, path: String, onBack: () -> Unit) {
    var scene by remember(path) { mutableStateOf<GlbScene?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var rotX by remember(path) { mutableFloatStateOf(-0.15f) }
    var rotY by remember(path) { mutableFloatStateOf(0.4f) }
    var zoom by remember(path) { mutableFloatStateOf(1f) }
    var wire by remember(path) { mutableStateOf(false) }
    val openExternal = rememberFileOpener()

    LaunchedEffect(path) {
        val bytes = withContext(Dispatchers.IO) { readBytesFile(path) }
        if (bytes == null) {
            error = "The GLB file is not on this device right now — the anatomy pack may have been removed."
        } else {
            val parsed = withContext(Dispatchers.Default) { parseGlb(bytes) }
            if (parsed == null) error = "This model could not be read as a glTF 2.0 GLB file."
            else scene = parsed
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(name, "3D model · in-app viewer", onBack)
            Box(
                Modifier.fillMaxSize().weight(1f)
                    .pointerInput(path) {
                        detectTransformGestures { _, pan, zoomChange, _ ->
                            rotY += pan.x * 0.009f
                            rotX = (rotX + pan.y * 0.009f).coerceIn(-1.5f, 1.5f)
                            zoom = (zoom * zoomChange).coerceIn(0.35f, 5f)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val current = scene
                when {
                    error != null -> Text(
                        error!!, Modifier.padding(32.dp), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    current == null -> Text(
                        "Loading model…", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> Canvas(Modifier.fillMaxSize()) { drawModel(current, rotX, rotY, zoom, wire) }
                }
            }
        }
        BottomDock(Modifier.align(Alignment.BottomCenter)) {
            DockButton(Icons.Rounded.RestartAlt, "Reset view") {
                rotX = -0.15f; rotY = 0.4f; zoom = 1f
            }
            DockButton(Icons.Rounded.GridOn, "Wireframe", active = wire) { wire = !wire }
            DockDivider()
            IconButton({ openExternal(path) }) {
                Icon(Icons.Rounded.OpenInNew, "Open with another app")
            }
        }
    }
}

/** Draw the shaded triangle soup: rotate, project, depth-sort, paint. */
private fun DrawScope.drawModel(
    scene: GlbScene, rotX: Float, rotY: Float, zoom: Float, wire: Boolean,
) {
    val w = size.width
    val h = size.height
    val cx = scene.center[0]; val cy = scene.center[1]; val cz = scene.center[2]
    val cosY = cos(rotY); val sinY = sin(rotY)
    val cosX = cos(rotX); val sinX = sin(rotX)
    val scale = (min(w, h) / (scene.radius * 2.6f)) * zoom
    val camZ = scene.radius * 3f

    val projected = ArrayList<Projected>(scene.triangles.size)
    scene.triangles.forEach { tri ->
        project(tri, cx, cy, cz, cosX, sinX, cosY, sinY, w, h, scale, camZ)?.let { projected += it }
    }
    // Farther first (smaller camera-space z), so near faces paint over them.
    projected.sortBy { it.depth }
    projected.forEach { p ->
        val c = Color(p.color)
        val painted = if (wire) c.copy(alpha = 0.9f) else c
        drawPath(p.path, painted, style = if (wire) Stroke(width = 0.7f) else Fill)
    }
}

private fun project(
    tri: GlbTriangle, cx: Float, cy: Float, cz: Float,
    cosX: Float, sinX: Float, cosY: Float, sinY: Float,
    w: Float, h: Float, scale: Float, camZ: Float,
): Projected? {
    // Rotate all three vertices into camera space, then project to the screen.
    val rx = FloatArray(3); val ry = FloatArray(3); val rz = FloatArray(3)
    val sx = FloatArray(3); val sy = FloatArray(3)
    var depth = 0f
    for (k in 0..2) {
        val x = tri.p[k * 3] - cx
        val y = tri.p[k * 3 + 1] - cy
        val z = tri.p[k * 3 + 2] - cz
        val x1 = cosY * x + sinY * z
        val z1 = -sinY * x + cosY * z
        val y2 = cosX * y - sinX * z1
        val z2 = sinX * y + cosX * z1
        val persp = camZ / max(0.15f, camZ - z2)
        rx[k] = x1; ry[k] = y2; rz[k] = z2
        sx[k] = w / 2f + x1 * scale * persp
        sy[k] = h / 2f - y2 * scale * persp
        depth += z2
    }
    // Face normal from the rotated 3D edges; two-sided so flipped winding still gets lit.
    val e1x = rx[1] - rx[0]; val e1y = ry[1] - ry[0]; val e1z = rz[1] - rz[0]
    val e2x = rx[2] - rx[0]; val e2y = ry[2] - ry[0]; val e2z = rz[2] - rz[0]
    var nx = e1y * e2z - e1z * e2y
    var ny = e1z * e2x - e1x * e2z
    var nz = e1x * e2y - e1y * e2x
    val len = sqrt(nx * nx + ny * ny + nz * nz)
    val base = Color(tri.color)
    var shade = 0.85f
    if (len > 0.000001f) {
        nx /= len; ny /= len; nz /= len
        // Light from above, in front of the viewer (positive camera-space z is nearer).
        val lx = 0.35f; val ly = 0.6f; val lz = 0.72f
        shade = 0.32f + 0.68f * abs(nx * lx + ny * ly + nz * lz)
    }
    val r = (base.red * shade * 255).toInt().coerceIn(0, 255)
    val g = (base.green * shade * 255).toInt().coerceIn(0, 255)
    val b = (base.blue * shade * 255).toInt().coerceIn(0, 255)
    val painted = (0xFFL shl 24) or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
    val path = Path().apply {
        moveTo(sx[0], sy[0]); lineTo(sx[1], sy[1]); lineTo(sx[2], sy[2]); close()
    }
    return Projected(path, depth / 3f, painted)
}
