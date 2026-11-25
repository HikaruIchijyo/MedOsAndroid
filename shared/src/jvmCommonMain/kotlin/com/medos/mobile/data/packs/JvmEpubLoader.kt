package com.medos.mobile.data.packs

import com.medos.mobile.data.EpubBook
import com.medos.mobile.data.EpubChapter
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Small, dependency-free EPUB reader for the JVM targets (phone and desktop).
 *
 * EPUB is a zip of XML/HTML. We read only `container.xml`, the OPF package document and the XHTML
 * files named by its spine — never styles, fonts, images or media — and turn each document into
 * plain text with paragraph breaks. That is enough for the in-app reader's chapters, search and
 * exact-range highlights, and it works entirely offline on files the user already owns.
 *
 * DRM-protected books are not cracked: if the spine documents are encrypted or missing, we return
 * null and the screen says so instead of showing an empty book.
 */
object JvmEpubLoader {

    fun load(path: String): EpubBook? = runCatching {
        val file = File(path)
        if (!file.isFile) return null
        ZipFile(file).use { zip ->
            // One case-insensitive lookup table for the whole book: without it every spine document
            // rescanned all zip entries, which made large EPUBs slow to open.
            val byName = zip.entries().toList().associateBy { it.name.lowercase() }
            val container = zip.read("META-INF/container.xml", byName) ?: return null
            val opfPath = attribute(tagAttributes(container, "rootfile"), "full-path") ?: return null
            val opf = zip.read(opfPath, byName) ?: return null

            val title = Regex("<dc:title[^>]*>([\\s\\S]*?)</dc:title>", RegexOption.IGNORE_CASE)
                .find(opf)?.groupValues?.get(1)?.let(::cleanText)?.takeIf { it.isNotBlank() }
                ?: file.name.substringBeforeLast('.')

            val manifest = HashMap<String, String>()
            Regex("<item\\b([^>]*?)/?>", RegexOption.IGNORE_CASE).findAll(opf).forEach { m ->
                val attrs = m.groupValues[1]
                val id = attribute(attrs, "id")
                val href = attribute(attrs, "href")
                    ?: attribute(attrs, "full-path") // some old OPF files use full-path here
                if (!id.isNullOrBlank() && !href.isNullOrBlank()) manifest[id] = href
            }

            val spine = Regex("<itemref\\b([^>]*?)/?>", RegexOption.IGNORE_CASE)
                .findAll(opf).mapNotNull { attribute(it.groupValues[1], "idref") }.toList()
            val ids = spine.filter { manifest.containsKey(it) }.ifEmpty { manifest.keys.toList() }
            val base = opfPath.substringBeforeLast('/', "")

            val chapters = ArrayList<EpubChapter>(ids.size)
            ids.forEachIndexed { index, id ->
                val href = manifest[id] ?: return@forEachIndexed
                val entryPath = resolve(base, href)
                val html = zip.read(entryPath, byName) ?: return@forEachIndexed
                val text = htmlToText(html)
                if (text.isBlank()) return@forEachIndexed
                val chapterTitle = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)?.let(::cleanText)?.takeIf { it.isNotBlank() }
                    ?: "Chapter ${index + 1}"
                chapters += EpubChapter(chapterTitle, text)
            }
            if (chapters.isEmpty()) return null
            EpubBook(title, chapters)
        }
    }.getOrNull()

    private fun ZipFile.read(entry: String, byName: Map<String, ZipEntry>): String? {
        val found = getEntry(entry) ?: byName[entry.lowercase()] ?: return null
        return runCatching { getInputStream(found).use { it.readBytes().decodeToString() } }.getOrNull()
    }

    /** OPF hrefs are relative to the package document, and may climb with `..`. */
    private fun resolve(base: String, href: String): String {
        var path = if (href.startsWith("/")) href.trimStart('/') else if (base.isBlank()) href else "$base/$href"
        while (path.contains("/../")) {
            val i = path.indexOf("/../")
            val left = path.substring(0, i)
            path = (left.substringBeforeLast('/') + path.substring(i + 3)).trimStart('/')
        }
        if (path.startsWith("../")) path = path.removePrefix("../")
        return path.substringBefore('#').substringBefore('?')
    }

    private fun tagAttributes(xml: String, tag: String): String =
        Regex("<$tag\\b([^>]*?)/?>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1).orEmpty()

    private fun attribute(attrs: String, name: String): String? =
        Regex("\\b$name\\s*=\\s*([\"'])(.*?)\\1", RegexOption.IGNORE_CASE)
            .find(attrs)?.groupValues?.get(2)?.trim()

    /** Turn one XHTML document into readable text, keeping paragraph and heading breaks. */
    private fun htmlToText(html: String): String {
        var s = html
        s = Regex("<(script|style|head)\\b[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE).replace(s, " ")
        s = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE).replace(s, "\n")
        s = Regex("</?(p|div|h[1-6]|li|blockquote|tr|section)\\b[^>]*>", RegexOption.IGNORE_CASE).replace(s, "\n")
        s = Regex("<[^>]+>").replace(s, " ")
        s = decodeEntities(s)
        return s.split(Regex("\\n"))
            .map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim() }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
            .trim()
    }

    private fun cleanText(raw: String): String = decodeEntities(Regex("<[^>]+>").replace(raw, " "))
        .replace(Regex("\\s+"), " ").trim()

    private fun decodeEntities(s: String): String = s
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
        .replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&#39;", "'").replace("&#x27;", "'")
        .replace(Regex("&#(\\d+);")) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null && code in 32..0x10ffff) Char(code).toString() else m.value
        }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { m ->
            val code = m.groupValues[1].toIntOrNull(16)
            if (code != null && code in 32..0x10ffff) Char(code).toString() else m.value
        }
}
