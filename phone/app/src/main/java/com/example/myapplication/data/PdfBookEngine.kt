package com.example.myapplication.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import com.example.myapplication.data.AppLog as Log
import android.util.LruCache
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.Bookmark
import kotlinx.coroutines.isActive
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal const val MAX_RENDERED_BITMAP_PIXELS = 12_000_000L
private const val MAX_RENDERED_BITMAP_EDGE = 6_000

internal fun boundedPdfBitmapSize(pageWidth: Int, pageHeight: Int, targetWidth: Int): Pair<Int, Int>? {
    if (pageWidth <= 0 || pageHeight <= 0 || targetWidth <= 0) return null
    val requestedWidth = targetWidth.coerceIn(320, 3_400).toDouble()
    val requestedHeight = requestedWidth * pageHeight.toDouble() / pageWidth.toDouble()
    if (!requestedHeight.isFinite() || requestedHeight <= 0.0) return null
    val pixelScale = sqrt(MAX_RENDERED_BITMAP_PIXELS / (requestedWidth * requestedHeight))
    val scale = min(1.0, min(MAX_RENDERED_BITMAP_EDGE / requestedWidth, MAX_RENDERED_BITMAP_EDGE / requestedHeight))
        .let { min(it, pixelScale) }
    val width = (requestedWidth * scale).toInt().coerceAtLeast(1)
    val height = (requestedHeight * scale).toInt().coerceAtLeast(1)
        .coerceAtMost((MAX_RENDERED_BITMAP_PIXELS / width).toInt().coerceAtLeast(1))
    return width to height
}

internal fun clampedPdfRegion(
    region: PdfRegionPoints,
    pageWidth: Int,
    pageHeight: Int,
): PdfRegionPoints? {
    if (pageWidth <= 0 || pageHeight <= 0) return null
    if (!region.x0.isFinite() || !region.y0.isFinite() || !region.x1.isFinite() || !region.y1.isFinite()) return null
    if (region.x0 < 0f || region.y0 < 0f || region.x1 <= region.x0 || region.y1 <= region.y0) return null
    val clamped = PdfRegionPoints(
        x0 = region.x0.coerceIn(0f, pageWidth.toFloat()),
        y0 = region.y0.coerceIn(0f, pageHeight.toFloat()),
        x1 = region.x1.coerceIn(0f, pageWidth.toFloat()),
        y1 = region.y1.coerceIn(0f, pageHeight.toFloat()),
    )
    return clamped.takeIf { it.x1 - it.x0 >= 1f && it.y1 - it.y0 >= 1f }
}

/** One entry of the PDF's own outline (bookmarks), flattened with depth. */
data class PdfOutlineEntry(val title: String, val page: Int, val depth: Int)

/** One in-book search hit: page + char range (for highlighting) + context snippet. */
data class PdfSearchMatch(val page: Int, val charIndex: Int, val length: Int, val snippet: String)

/**
 * Pdfium-backed book engine: page rendering, text extraction, full-book search,
 * match-highlight geometry and the embedded outline. Replaces the platform
 * PdfRenderer, which exposes no text layer at all (so search/copy were impossible).
 *
 * All methods are blocking — call them from Dispatchers.IO. The underlying library
 * serializes native access internally, so one engine can serve concurrent readers.
 */
class PdfBookEngine private constructor(
    private val fd: ParcelFileDescriptor,
    private val document: PdfDocument,
    val pageCount: Int
) : Closeable {

    private val pageSizes = HashMap<Int, Pair<Int, Int>>()          // page → (w, h) in PDF points
    private val textCache = LruCache<Int, String>(48)               // page → extracted text
    private val closed = AtomicBoolean(false)

    /** Page size in PDF points, cached (needed to keep aspect ratio before rendering). */
    fun pageSizePoints(index: Int): Pair<Int, Int> {
        if (closed.get() || index !in 0 until pageCount) return 612 to 792
        synchronized(pageSizes) { pageSizes[index]?.let { return it } }
        val size = runCatching {
            document.openPage(index)?.use { page ->
                page.getPageWidthPoint() to page.getPageHeightPoint()
            }
        }.getOrNull() ?: (612 to 792)
        synchronized(pageSizes) { pageSizes[index] = size }
        return size
    }

    /** Renders page [index] at [targetWidth] px wide (aspect-correct height). */
    fun renderPage(index: Int, targetWidth: Int): Bitmap? {
        if (closed.get() || targetWidth <= 0 || index !in 0 until pageCount) return null
        var allocated: Bitmap? = null
        return runCatching {
            val (pw, ph) = pageSizePoints(index)
            if (pw <= 0 || ph <= 0) return null
            val (width, height) = boundedPdfBitmapSize(pw, ph, targetWidth) ?: return null
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { allocated = it }
            document.openPage(index)?.use { page ->
                page.renderPageBitmap(bitmap, 0, 0, width, height)
            } ?: error("PDF page $index could not be opened")
            allocated = null
            bitmap
        }.onFailure { Log.e(TAG, "renderPage($index) failed", it) }.getOrNull().also {
            allocated?.takeUnless(Bitmap::isRecycled)?.recycle()
        }
    }

    /**
     * Renders a PDF-point crop of page [index] (First Aid region snippets).
     * Coordinates match the desktop PyMuPDF index (`x0,y0,x1,y1` in page space).
     */
    fun renderPageRegion(
        index: Int,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        targetWidth: Int
    ): Bitmap? {
        if (closed.get() || index !in 0 until pageCount || targetWidth <= 0) return null
        if (!x0.isFinite() || !y0.isFinite() || !x1.isFinite() || !y1.isFinite()) return null
        if (x0 < 0f || y0 < 0f || x1 <= x0 || y1 <= y0) return null
        val (pw, ph) = pageSizePoints(index)
        if (pw <= 0 || ph <= 0) return null
        val region = clampedPdfRegion(PdfRegionPoints(x0, y0, x1, y1), pw, ph) ?: return null
        val left = region.x0
        val top = region.y0
        val right = region.x1
        val bottom = region.y1
        val regionW = (right - left).coerceAtLeast(1f)
        // Render the full page at a scale that makes the crop ≈ targetWidth.
        val pageTargetW = ((pw / regionW) * targetWidth.coerceIn(280, 1600))
            .roundToInt()
            .coerceIn(480, 3400)
        val full = renderPage(index, pageTargetW) ?: return null
        val sx = full.width / pw.toFloat()
        val sy = full.height / ph.toFloat()
        val cropL = (left * sx).roundToInt().coerceIn(0, full.width - 1)
        val cropT = (top * sy).roundToInt().coerceIn(0, full.height - 1)
        val cropR = (right * sx).roundToInt().coerceIn(cropL + 1, full.width)
        val cropB = (bottom * sy).roundToInt().coerceIn(cropT + 1, full.height)
        return runCatching {
            Bitmap.createBitmap(full, cropL, cropT, cropR - cropL, cropB - cropT)
        }.onFailure {
            Log.e(TAG, "renderPageRegion($index) failed", it)
        }.getOrNull().also {
            if (it !== full) full.recycle()
        }
    }

    /** Full text of page [index] (cached). Empty string for image-only pages. */
    fun pageText(index: Int): String {
        if (closed.get() || index !in 0 until pageCount) return ""
        textCache.get(index)?.let { return it }
        val text = runCatching {
            document.openPage(index)?.use { page ->
                page.openTextPage().use { tp ->
                    val count = tp.textPageCountChars()
                    if (count > 0) tp.textPageGetText(0, count) ?: "" else ""
                }
            } ?: ""
        }.getOrDefault("")
        textCache.put(index, text)
        return text
    }

    /**
     * Case-insensitive full-book search. Emits matches progressively via [onMatch]
     * (already ordered by page) and reports scan progress via [onProgress].
     * Honors coroutine cancellation between pages. Stops after [maxMatches].
     */
    suspend fun search(
        query: String,
        maxMatches: Int = 400,
        onProgress: (scannedPages: Int) -> Unit = {},
        onMatch: (PdfSearchMatch) -> Unit
    ) {
        val needle = query.trim().lowercase()
        if (needle.length < 2) return
        var found = 0
        for (pageIndex in 0 until pageCount) {
            if (!coroutineContext.isActive || found >= maxMatches) return
            val text = pageText(pageIndex)
            if (text.isNotEmpty()) {
                val lower = text.lowercase()
                var at = lower.indexOf(needle)
                while (at >= 0 && found < maxMatches) {
                    val from = (at - 44).coerceAtLeast(0)
                    val to = (at + needle.length + 44).coerceAtMost(text.length)
                    val snippet = buildString {
                        if (from > 0) append("…")
                        append(text.substring(from, to).replace(Regex("\\s+"), " ").trim())
                        if (to < text.length) append("…")
                    }
                    onMatch(PdfSearchMatch(pageIndex, at, needle.length, snippet))
                    found++
                    at = lower.indexOf(needle, at + needle.length)
                }
            }
            if (pageIndex % 8 == 0) onProgress(pageIndex + 1)
        }
        onProgress(pageCount)
    }

    /**
     * Bounding boxes of a match, normalized to 0..1 of the page so the UI can
     * scale them onto however large the page bitmap is drawn.
     */
    fun matchRects(pageIndex: Int, charIndex: Int, length: Int): List<RectF> {
        if (closed.get() || pageIndex !in 0 until pageCount || charIndex < 0 || length <= 0) return emptyList()
        return runCatching {
            document.openPage(pageIndex)?.use { page ->
                // Any moderate device size works — we normalize right after mapping.
                val devW = 1000
                val devH = (pageSizePoints(pageIndex).let { (w, h) -> h.toFloat() / w * devW }).roundToInt()
                page.openTextPage().use { tp ->
                    val rectCount = tp.textPageCountRects(charIndex, length)
                    (0 until rectCount).mapNotNull { i ->
                        val r = tp.textPageGetRect(i) ?: return@mapNotNull null
                        val dev = page.mapRectToDevice(0, 0, devW, devH, 0, r)
                        RectF(
                            dev.left / devW.toFloat(),
                            dev.top / devH.toFloat(),
                            dev.right / devW.toFloat(),
                            dev.bottom / devH.toFloat()
                        )
                    }
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    /** The PDF's own bookmark outline, flattened (max depth 6). */
    fun outline(): List<PdfOutlineEntry> {
        if (closed.get()) return emptyList()
        val out = mutableListOf<PdfOutlineEntry>()
        fun walk(nodes: List<Bookmark>, depth: Int) {
            if (depth > 6) return
            nodes.forEach { b ->
                val title = b.title?.trim().orEmpty()
                if (title.isNotEmpty()) {
                    out.add(PdfOutlineEntry(title, (b.pageIdx + 1).toInt().coerceAtLeast(1), depth))
                }
                walk(b.children, depth + 1)
            }
        }
        runCatching { walk(document.getTableOfContents(), 0) }
            .onFailure { Log.e(TAG, "outline() failed", it) }
        return out
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { document.close() }
        runCatching { fd.close() }
        synchronized(pageSizes) { pageSizes.clear() }
        textCache.evictAll()
    }

    companion object {
        private const val TAG = "PdfBookEngine"

        fun open(context: Context, file: File): PdfBookEngine? {
            if (!file.isFile || !file.canRead()) return null
            var descriptor: ParcelFileDescriptor? = null
            var document: PdfDocument? = null
            return runCatching {
                descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                document = PdfiumCore(context.applicationContext).newDocument(descriptor!!)
                val count = document!!.getPageCount()
                require(count > 0) { "PDF has no readable pages" }
                PdfBookEngine(descriptor!!, document!!, count).also {
                    descriptor = null
                    document = null
                }
            }.onFailure { Log.e(TAG, "Failed to open ${file.name}", it) }.getOrNull().also {
                if (it == null) {
                    runCatching { document?.close() }
                    runCatching { descriptor?.close() }
                }
            }
        }
    }
}
