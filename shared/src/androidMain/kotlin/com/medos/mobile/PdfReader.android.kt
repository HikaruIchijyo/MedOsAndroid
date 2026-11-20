package com.medos.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.medos.mobile.data.PdfHighlight
import com.medos.mobile.data.decodePdfHighlights
import com.medos.mobile.data.encodePdfHighlights
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

actual fun loadPdfHighlights(key: String): List<PdfHighlight> {
    val dir = File(android.os.Environment.getExternalStorageDirectory(), "MedOs/pdf-notes")
    val raw = runCatching { File(dir, "$key.json").readText() }.getOrNull() ?: return emptyList()
    return decodePdfHighlights(raw)
}

actual fun savePdfHighlights(key: String, highlights: List<PdfHighlight>) {
    runCatching {
        val dir = File(android.os.Environment.getExternalStorageDirectory(), "MedOs/pdf-notes").apply { mkdirs() }
        File(dir, "$key.json").writeText(encodePdfHighlights(highlights))
    }
}

/**
 * Renders PDF pages with the platform PdfRenderer. Supports pinch zoom, drag to pan, long-press-free
 * drag-to-highlight when [highlightMode] is on, and tap-a-highlight to remove it. Coordinates are
 * normalised so notes survive zoom, resize and page changes.
 */
private class PdfPageView(context: Context) : View(context) {
    private var renderer: PdfRenderer? = null
    private var parcel: ParcelFileDescriptor? = null
    private var bitmap: Bitmap? = null
    private var pageCount = 0
    private var pageW = 1
    private var pageH = 1
    private var path = ""
    private var page = 0
    private var zoom = 1f
    private var highlights: List<PdfHighlight> = emptyList()
    private var highlightMode = false
    private var color = 0x55FFC107L

    private var panX = 0f
    private var panY = 0f
    private var selStart: PointF? = null
    private var selEnd: PointF? = null
    private var last = PointF()
    private var down = PointF()
    private var moved = false

    var onPageCount: (Int) -> Unit = {}
    var onZoom: (Float) -> Unit = {}
    var onAddHighlight: (PdfHighlight) -> Unit = {}
    var onRemoveHighlight: (String) -> Unit = {}
    var onError: (String) -> Unit = {}

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val next = (zoom * detector.scaleFactor).coerceIn(0.5f, 6f)
            onZoom(next)
            return true
        }
    })

    fun bind(
        newPath: String, newPage: Int, newZoom: Float, newHighlights: List<PdfHighlight>,
        newMode: Boolean, newColor: Long,
    ) {
        val pathChanged = newPath != path
        val pageChanged = newPage != page
        highlights = newHighlights
        highlightMode = newMode
        color = newColor
        if (newZoom != zoom) {
            // Keep the point under the centre stable when zoom changes from the toolbar.
            zoom = newZoom
        }
        if (pathChanged || pageChanged) {
            page = newPage.coerceAtLeast(0)
            render(newPath, pathChanged)
        }
        invalidate()
    }

    private fun render(newPath: String, reopen: Boolean) {
        try {
            if (reopen || renderer == null) {
                renderer?.close()
                parcel?.close()
                val pfd = ParcelFileDescriptor.open(File(newPath), ParcelFileDescriptor.MODE_READ_ONLY)
                parcel = pfd
                renderer = PdfRenderer(pfd)
                path = newPath
                pageCount = renderer!!.pageCount
                onPageCount(pageCount)
            }
            val r = renderer!!
            val idx = page.coerceIn(0, pageCount - 1)
            val pg = r.openPage(idx)
            pageW = pg.width
            pageH = pg.height
            // Render at 2x so zooming up to ~2x stays sharp without a re-render every frame.
            val scale = 2f
            bitmap?.recycle()
            bitmap = Bitmap.createBitmap(pageW * 2, pageH * 2, Bitmap.Config.ARGB_8888)
            bitmap!!.eraseColor(Color.WHITE)
            val m = Matrix().apply { setScale(scale, scale) }
            pg.render(bitmap!!, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            pg.close()
            panX = 0f
            panY = 0f
        } catch (e: Exception) {
            onError("Could not open this PDF: ${e.message}")
        }
    }

    private fun pageRect(): RectF {
        val fit = min(width.toFloat() / pageW, height.toFloat() / pageH) * 0.94f
        val s = fit * zoom
        val w = pageW * s
        val h = pageH * s
        val l = (width - w) / 2f + panX
        val t = (height - h) / 2f + panY
        return RectF(l, t, l + w, t + h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        val r = pageRect()
        canvas.drawBitmap(bmp, null, r, imagePaint)
        // Existing highlights.
        for (h in highlights.filter { it.page == page }) {
            val rect = RectF(
                r.left + h.x * r.width(), r.top + h.y * r.height(),
                r.left + (h.x + h.w) * r.width(), r.top + (h.y + h.h) * r.height(),
            )
            fillPaint.color = h.color.toInt()
            canvas.drawRect(rect, fillPaint)
        }
        // Live selection being dragged.
        val s = selStart
        val e = selEnd
        if (s != null && e != null) {
            val rect = RectF(min(s.x, e.x), min(s.y, e.y), max(s.x, e.x), max(s.y, e.y))
            fillPaint.color = color.toInt()
            canvas.drawRect(rect, fillPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                down.set(event.x, event.y)
                last.set(event.x, event.y)
                moved = false
                if (highlightMode && !scaleDetector.isInProgress) {
                    selStart = PointF(event.x, event.y)
                    selEnd = PointF(event.x, event.y)
                    invalidate()
                }
                performClick()
            }
            MotionEvent.ACTION_MOVE -> {
                if (scaleDetector.isInProgress) return true
                val dx = event.x - last.x
                val dy = event.y - last.y
                if (kotlin.math.abs(event.x - down.x) > 6 || kotlin.math.abs(event.y - down.y) > 6) moved = true
                if (highlightMode && selStart != null) {
                    selEnd = PointF(event.x, event.y)
                } else {
                    panX += dx
                    panY += dy
                }
                last.set(event.x, event.y)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    selStart = null; selEnd = null; invalidate(); return true
                }
                if (scaleDetector.isInProgress) return true
                val s = selStart
                val e = selEnd
                if (highlightMode && s != null && e != null) {
                    val r = pageRect()
                    val x0 = ((min(s.x, e.x) - r.left) / r.width()).coerceIn(0f, 1f)
                    val y0 = ((min(s.y, e.y) - r.top) / r.height()).coerceIn(0f, 1f)
                    val x1 = ((max(s.x, e.x) - r.left) / r.width()).coerceIn(0f, 1f)
                    val y1 = ((max(s.y, e.y) - r.top) / r.height()).coerceIn(0f, 1f)
                    val w = x1 - x0
                    val h = y1 - y0
                    if (w > 0.004f && h > 0.002f) {
                        onAddHighlight(
                            PdfHighlight(
                                id = UUID.randomUUID().toString(), page = page,
                                x = x0, y = y0, w = w, h = h, color = color,
                            ),
                        )
                    }
                    selStart = null; selEnd = null
                } else if (!moved) {
                    // Tap an existing highlight to remove it.
                    val r = pageRect()
                    val hit = highlights.firstOrNull { h ->
                        h.page == page &&
                            event.x in r.left + h.x * r.width()..r.left + (h.x + h.w) * r.width() &&
                            event.y in r.top + h.y * r.height()..r.top + (h.y + h.h) * r.height()
                    }
                    if (hit != null) onRemoveHighlight(hit.id)
                }
                invalidate()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        renderer?.close()
        parcel?.close()
        renderer = null
        parcel = null
        bitmap?.recycle()
        bitmap = null
    }
}

@Composable
actual fun PdfPageCanvas(
    path: String,
    page: Int,
    zoom: Float,
    highlights: List<PdfHighlight>,
    highlightMode: Boolean,
    highlightColor: Long,
    onPageCount: (Int) -> Unit,
    onZoom: (Float) -> Unit,
    onAddHighlight: (PdfHighlight) -> Unit,
    onRemoveHighlight: (String) -> Unit,
    onError: (String) -> Unit,
    modifier: androidx.compose.ui.Modifier,
) {
    val context = LocalContext.current
    AndroidView(
        modifier = modifier,
        factory = { ctx -> PdfPageView(ctx) },
        update = { view ->
            view.onPageCount = onPageCount
            view.onZoom = onZoom
            view.onAddHighlight = onAddHighlight
            view.onRemoveHighlight = onRemoveHighlight
            view.onError = onError
            view.bind(path, page, zoom, highlights, highlightMode, highlightColor)
        },
    )
}
