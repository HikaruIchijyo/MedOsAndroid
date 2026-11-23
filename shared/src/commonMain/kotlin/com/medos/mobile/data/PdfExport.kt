package com.medos.mobile.data

/**
 * A tiny dependency-free PDF writer for exporting question banks.
 *
 * It emits a minimal PDF 1.4 document with one Helvetica text page per ~50 lines. Everything written
 * is ASCII (unsupported characters become `?`), so Java/Kotlin string length equals byte offset and
 * the cross-reference table can be built without a binary layer. This runs unchanged on Android and
 * desktop; the resulting file is opened by any PDF reader.
 *
 * It is a text export, not a layout engine: no images, fonts or colours are embedded.
 */
object PdfExport {

    data class Doc(val fileName: String, val text: String, val pageCount: Int)

    private const val WIDTH = 90      // characters per line at 11 pt on A4
    private const val LINES_PER_PAGE = 50
    private const val LEFT = 50
    private const val TOP = 800
    private const val LEADING = 14

    /** [blocks] are preformatted question/answer sections; a blank line is inserted between them. */
    fun build(title: String, blocks: List<String>, stamp: String): Doc {
        val lines = ArrayList<String>()
        lines += title.take(WIDTH)
        lines += "Exported from MedOS · verify against current guidelines before clinical use."
        lines += ""
        blocks.forEachIndexed { i, block ->
            if (i > 0) lines += ""
            lines += wrap(block)
        }

        val pages = lines.chunked(LINES_PER_PAGE).ifEmpty { listOf(emptyList()) }
        val objects = LinkedHashMap<Int, String>()
        val kids = pages.indices.map { 3 + it * 2 }
        objects[1] = "<< /Type /Catalog /Pages 2 0 R >>"
        objects[2] = "<< /Type /Pages /Kids [${kids.joinToString(" ") { "$it 0 R" }}] /Count ${pages.size} >>"
        val fontObj = 3 + pages.size * 2
        pages.forEachIndexed { i, pageLines ->
            val pageObj = 3 + i * 2
            val contentObj = pageObj + 1
            objects[pageObj] =
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] " +
                    "/Resources << /Font << /F1 $fontObj 0 R >> >> /Contents $contentObj 0 R >>"
            val content = buildString {
                append("BT\n/F1 11 Tf\n$LEFT $TOP Td\n$LEADING TL\n")
                pageLines.forEach { line -> append("(").append(escape(line)).append(") Tj\nT*\n") }
                append("ET\n")
            }
            objects[contentObj] = "<< /Length ${content.length} >>\nstream\n${content}endstream"
        }
        objects[fontObj] = "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"

        val out = StringBuilder("%PDF-1.4\n")
        val offsets = LinkedHashMap<Int, Int>()
        for (n in 1..fontObj) {
            offsets[n] = out.length
            out.append(n).append(" 0 obj\n").append(objects[n]).append("\nendobj\n")
        }
        val xrefAt = out.length
        out.append("xref\n0 ${fontObj + 1}\n0000000000 65535 f \n")
        for (n in 1..fontObj) out.append("%010d 00000 n \n".format(offsets[n]))
        out.append("trailer\n<< /Size ${fontObj + 1} /Root 1 0 R >>\nstartxref\n$xrefAt\n%%EOF\n")

        return Doc(
            fileName = "MedOS-Questions-${tag(title)}-${tag(stamp)}.pdf",
            text = out.toString(),
            pageCount = pages.size,
        )
    }

    private fun wrap(block: String): List<String> {
        val out = ArrayList<String>()
        for (raw in block.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            var line = raw.replace('\t', ' ').trim()
            if (line.isEmpty()) {
                out += ""
                continue
            }
            while (line.length > WIDTH) {
                val cut = line.lastIndexOf(' ', WIDTH).takeIf { it > WIDTH / 2 } ?: WIDTH
                out += line.substring(0, cut).trimEnd()
                line = line.substring(cut).trimStart()
            }
            out += line
        }
        return out
    }

    private fun escape(raw: String): String = buildString {
        for (c in raw) when (c) {
            '\\' -> append("\\\\")
            '(' -> append("\\(")
            ')' -> append("\\)")
            else -> append(if (c.code in 32..126) c else '?')
        }
    }

    private fun tag(raw: String): String = raw.lowercase()
        .replace(Regex("[^a-z0-9]+"), "_").trim('_').take(40).ifEmpty { "export" }
}
