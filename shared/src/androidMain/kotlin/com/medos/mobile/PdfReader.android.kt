package com.medos.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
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

actual fun preloadPdfPages(path: String, page: Int, count: Int) = PdfDocuments.preload(path, page, count)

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
 * One renderer per open PDF, shared by every page on screen. Continuous mode composes several
 * pages at once; opening the whole file (and allocating a full-size bitmap) per page was the
 * stutter between pages. Page bitmaps are cached, and rendering runs off the main thread.
 */
private object PdfDocuments {
    private data class OpenDoc(val parcel: ParcelFileDescriptor, val renderer: PdfRenderer)

    private val lock = Any()
    private val docs = LinkedHashMap<String, OpenDoc>(4, 0.75f, true)
    private val pageCounts = HashMap<String, Int>()
    private val bitmaps = LinkedHashMap<String, Bitmap>()
    private val preloading = HashSet<String>()

    /** Render the current page and the next few in the background, one time each. */
    fun preload(path: String, from: Int, count: Int) {
        val wanted = synchronized(lock) {
            (from.coerceAtLeast(0)..(from + count).coerceAtMost(Int.MAX_VALUE))
                .map { "$path#$it" }
                .filterNot { bitmaps.containsKey(it) || preloading.contains(it) }
                .also { preloading.addAll(it) }
        }
        if (wanted.isEmpty()) return
        Thread {
            wanted.forEach { key ->
                val p = key.substringAfterLast('#').toIntOrNull() ?: return@forEach
                render(path, p)
            }
            synchronized(lock) { preloading.removeAll(wanted) }
        }.apply { isDaemon = true }.start()
    }

    /** Bitmap for one page, rendered synchronously on the caller's (background) thread. */
    fun render(path: String, page: Int): Bitmap? {
        synchronized(lock) {
            val key = "$path#$page"
            bitmaps[key]?.let { return it }
            val doc = open(path) ?: return null
            return try {
                val index = page.coerceIn(0, doc.renderer.pageCount - 1)
                val pg = doc.renderer.openPage(index)
                // Cap the long edge so a poster-sized page does not allocate a 100 MB bitmap. 1800 px
                // is still sharper than a phone screen at the fit-to-width size used by the reader.
                val scale = min(2f, 1800f / max(pg.width, pg.height).coerceAtLeast(1))
                val bmp = Bitmap.createBitmap(
                    (pg.width * scale).toInt().coerceAtLeast(1),
                    (pg.height * scale).toInt().coerceAtLeast(1),
                    Bitmap.Config.ARGB_8888,
                )
                bmp.eraseColor(Color.WHITE)
                pg.render(bmp, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                pg.close()
                bitmaps[key] = bmp
                while (bitmaps.size > 4) bitmaps.remove(bitmaps.keys.first())
                bmp
            } catch (e: Exception) {
                null
            }
        }
    }

    fun pageCount(path: String): Int = synchronized(lock) {
        pageCounts[path] ?: open(path)?.let { pageCounts[path] ?: 0 } ?: 0
    }

    private fun open(path: String): OpenDoc? {
        docs[path]?.let { return it }
        return try {
            val pfd = ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
            val r = PdfRenderer(pfd)
            val doc = OpenDoc(pfd, r)
            docs[path] = doc
            pageCounts[path] = r.pageCount
            // Keep only a few files open; the rest reopen on demand.
            while (docs.size > 4) {
                val eldest = docs.entries.first()
                runCatching { eldest.value.renderer.close() }
                runCatching { eldest.value.parcel.close() }
                docs.remove(eldest.key)
            }
            doc
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * Renders PDF pages with the platform PdfRenderer. Supports pinch zoom, drag to pan, drag-to-
 * highlight when [highlightMode] is on, and tap-a-highlight to remove it. In continuous mode the
 * view refuses ordinary touches so the parent list keeps the vertical drag: pages scroll smoothly
 * instead of each page fighting the list.
 */
private class PdfPageView(context: Context) : View(context) {
    private var bitmap: Bitmap? = null
    private var pageCount = -1
    private var pageW = 1
    private var pageH = 1
    private var path = ""
    private var page = -1
    private var zoom = 1f
    private var highlights: List<PdfHighlight> = emptyList()
    private var highlightMode = false
    private var color = 0x55FFC107L
    private var parentScrolls = false

    private var panX = 0f
    private var panY = 0f
    private var selStart: PointF? = null
    private var selEnd: PointF? = null
    private var last = PointF()
    private var down = PointF()
    private var moved = false
    private var generation = 0
    private var destroyed = false

    var onPageCount: (Int) -> Unit = {}
    var onZoom: (Float) -> Unit = {}
    var onAddHighlight: (PdfHighlight) -> Unit = {}
    var onRemoveHighlight: (String) -> Unit = {}
    var onError: (String) -> Unit = {}

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val next = (zoom * detector.scaleFactor).coerceIn(0.5f, 3f)
            onZoom(next)
            return true
        }
    })

    fun bind(
        newPath: String, newPage: Int, newZoom: Float, newHighlights: List<PdfHighlight>,
        newMode: Boolean, newColor: Long, scrollsParent: Boolean,
    ) {
        // Compose calls update on every recomposition (including each page change in continuous
        // mode). Re-binding an unchanged page invalidated it and repainted a full-screen bitmap
        // for no reason; that was a large part of the scroll stutter.
        if (newPath == path && newPage == page && newZoom == zoom &&
            newHighlights == highlights && newMode == highlightMode &&
            newColor == color && scrollsParent == parentScrolls) return
        highlights = newHighlights
        highlightMode = newMode
        color = newColor
        parentScrolls = scrollsParent
        zoom = newZoom
        if (newPath != path || newPage != page) {
            path = newPath
            page = newPage.coerceAtLeast(0)
            loadPage()
        } else {
            invalidate()
        }
    }

    private fun loadPage() {
        val expected = ++generation
        val wantedPath = path
        val wantedPage = page
        bitmap = null
        panX = 0f
        panY = 0f
        selStart = null
        selEnd = null
        invalidate()
        Thread {
            val bmp = PdfDocuments.render(wantedPath, wantedPage)
            val count = PdfDocuments.pageCount(wantedPath)
            post {
                if (destroyed || expected != generation || path != wantedPath || page != wantedPage) return@post
                if (bmp == null) {
                    onError("Could not open this PDF. The file may be damaged or password-protected.")
                    return@post
                }
                bitmap = bmp
                pageW = bmp.width
                pageH = bmp.height
                if (count > 0 && count != pageCount) {
                    pageCount = count
                    onPageCount(count)
                }
                invalidate()
            }
        }.apply { isDaemon = true }.start()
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

    private fun hitHighlight(x: Float, y: Float): PdfHighlight? {
        val r = pageRect()
        return highlights.firstOrNull { h ->
            h.page == page &&
                x >= r.left + h.x * r.width() && x <= r.left + (h.x + h.w) * r.width() &&
                y >= r.top + h.y * r.height() && y <= r.top + (h.y + h.h) * r.height()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        val r = pageRect()
        canvas.drawBitmap(bmp, null, r, imagePaint)
        for (h in highlights) {
            if (h.page != page) continue
            val rect = RectF(
                r.left + h.x * r.width(), r.top + h.y * r.height(),
                r.left + (h.x + h.w) * r.width(), r.top + (h.y + h.h) * r.height(),
            )
            fillPaint.color = h.color.toInt()
            canvas.drawRect(rect, fillPaint)
        }
        val s = selStart
        val e = selEnd
        if (s != null && e != null) {
            val rect = RectF(min(s.x, e.x), min(s.y, e.y), max(s.x, e.x), max(s.y, e.y))
            fillPaint.color = (color.toInt() and 0x00FFFFFF) or 0x55000000
            canvas.drawRect(rect, fillPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // In continuous mode the parent list owns vertical scroll. Highlight mode takes over this
        // page so dragging can create/extend a selection without the list stealing the gesture.
        if (parentScrolls && !highlightMode) return false
        if (!parentScrolls) scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                down.set(event.x, event.y)
                last.set(event.x, event.y)
                moved = false
                if (parentScrolls && highlightMode) parent.requestDisallowInterceptTouchEvent(true)
                if (highlightMode) {
                    selStart = PointF(event.x, event.y)
                    selEnd = PointF(event.x, event.y)
                }
                performClick()
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!parentScrolls && scaleDetector.isInProgress) return true
                val dx = event.x - last.x
                val dy = event.y - last.y
                if (kotlin.math.abs(event.x - down.x) > 8 || kotlin.math.abs(event.y - down.y) > 8) moved = true
                if (highlightMode && selStart != null) {
                    if (moved && parentScrolls) parent.requestDisallowInterceptTouchEvent(true)
                    selEnd = PointF(event.x, event.y)
                } else if (!parentScrolls) {
                    panX += dx
                    panY += dy
                }
                last.set(event.x, event.y)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (parentScrolls) parent.requestDisallowInterceptTouchEvent(false)
                if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    selStart = null; selEnd = null; invalidate(); return true
                }
                if (!parentScrolls && scaleDetector.isInProgress) return true
                val s = selStart
                val e = selEnd
                if (highlightMode && s != null && e != null) {
                    if (!moved) {
                        hitHighlight(event.x, event.y)?.let { onRemoveHighlight(it.id) }
                    } else {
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
                    }
                    selStart = null; selEnd = null
                } else if (!moved) {
                    hitHighlight(event.x, event.y)?.let { onRemoveHighlight(it.id) }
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
        destroyed = true
        generation++
        bitmap = null
        super.onDetachedFromWindow()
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
    parentScrolls: Boolean,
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
            view.bind(path, page, zoom, highlights, highlightMode, highlightColor, parentScrolls)
        },
    )
}
