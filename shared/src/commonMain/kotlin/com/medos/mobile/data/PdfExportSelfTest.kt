package com.medos.mobile.data

/** Structural checks for the dependency-free PDF writer — no files or Android APIs needed. */
object PdfExportSelfTest {

    fun sample(): PdfExport.Doc {
        val blocks = (1..120).map { n ->
            "Question $n: A patient asks about a procedure. (What should you do?)\n" +
                "Options:\n1. Discuss risks\n2. Refuse to answer\n" +
                "Correct: 1. Discuss risks\nExplanation: Respect autonomy and document the discussion."
        }
        return PdfExport.build("SampleVendor Ethics", blocks, "20261123-1200")
    }

    fun run(): String {
        val doc = sample()
        val pdf = doc.text
        check(pdf.startsWith("%PDF-1.4")) { "missing PDF header" }
        check(pdf.trimEnd().endsWith("%%EOF")) { "missing PDF trailer" }
        check(pdf.all { it.code in 32..126 || it == '\n' }) { "PDF must be pure ASCII" }
        val xref = pdf.substringAfterLast("startxref\n").substringBefore('\n').toIntOrNull()
            ?: error("no startxref offset")
        check(pdf.substring(xref).startsWith("xref")) { "startxref does not point at the xref table" }
        val declaredObjects = pdf.substringAfter("xref\n0 ").substringBefore('\n').toIntOrNull()
            ?: error("no xref size")
        val entries = pdf.substring(xref).split('\n').count { it.endsWith(" 00000 n ") }
        check(entries == declaredObjects - 1) { "xref has $entries objects but declares ${declaredObjects - 1}" }
        check(doc.pageCount >= 2) { "expected multiple pages for 120 blocks, got ${doc.pageCount}" }
        check(pdf.contains("/Type /Page")) { "no page objects" }
        check(pdf.contains("/BaseFont /Helvetica")) { "no font resource" }
        check(doc.fileName.endsWith(".pdf") && " " !in doc.fileName) { "bad file name" }
        return "pdf export self-test OK · ${doc.pageCount} pages · ${pdf.length / 1024} KB · ${doc.fileName}"
    }
}
