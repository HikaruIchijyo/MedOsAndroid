package com.example.myapplication.data

import java.text.Normalizer
import java.util.Locale

/**
 * The single rendered-article contract.  The outline only contains anchors that
 * this preparation pass put in [html], so reader navigation cannot target a
 * made-up id.
 */
data class PreparedArticle(
    val html: String,
    val outline: List<ArticleOutlineItem>,
    /** Local resource root used when rendering this exact prepared document. */
    val baseUrl: String = "",
)

/**
 * Adds stable ids to semantic HTML headings while preserving clinical article text.
 *
 * This intentionally edits only heading start tags and unresolved source metadata
 * placeholders. Paragraph and clinical assertion text is otherwise returned
 * exactly as supplied; decoded text is used solely for the display outline and
 * for deterministic slug generation.
 */
class ArticleHtmlProcessor {
    fun prepare(rawHtml: String): PreparedArticle {
        if (rawHtml.isEmpty()) return PreparedArticle(rawHtml, emptyList())
        val displayHtml = replaceUnresolvedMetadataTokens(rawHtml)

        val claimedHeadingIds = linkedSetOf<String>()
        val outline = mutableListOf<ArticleOutlineItem>()
        val originalAnchorOffsets = (idAttribute.findAll(displayHtml) + nameAttribute.findAll(displayHtml))
            .mapNotNull { match -> attributeValue(match).takeIf { it.isNotEmpty() }?.let { it to match.range.first } }
            .groupBy({ it.first }, { it.second })
        val candidates = (htmlHeadings.findAll(displayHtml).map {
            HeadingCandidate("h${it.groupValues[1]}", it.groupValues[2], it.groupValues[3], it.range, hasClosingTag = false)
        } + paragraphCandidates.findAll(displayHtml).filter { "headinganchor" in classTokens(it.groupValues[1]) }.map {
            HeadingCandidate("p", it.groupValues[1], it.groupValues[2], it.range, hasClosingTag = true)
        } + sourceClassCandidates.findAll(displayHtml).filter {
            classTokens(it.groupValues[2]).any { className -> className in sourceHeadingClasses } ||
                headingRole(it.groupValues[2])
        }.map {
            HeadingCandidate(it.groupValues[1].lowercase(Locale.ROOT), it.groupValues[2], it.groupValues[3], it.range, hasClosingTag = true)
        }).sortedBy { it.range.first }

        var cursor = 0
        val prepared = buildString {
            for (candidate in candidates) {
                if (candidate.range.first < cursor) continue
                append(displayHtml.substring(cursor, candidate.range.first))
                val semantic = semanticHeading(candidate)
                if (semantic == null) {
                    append(displayHtml.substring(candidate.range))
                } else {
                    val suppliedMatch = idAttribute.find(candidate.attributes) ?: nameAttribute.find(candidate.attributes)
                    val suppliedId = suppliedMatch?.let(::attributeValue).orEmpty()
                    val suppliedOffset = suppliedMatch?.let { candidate.range.first + displayHtml.substring(candidate.range).indexOf(it.value) }
                    val anchorId = when {
                        suppliedId.isNotBlank() && suppliedId !in claimedHeadingIds &&
                            originalAnchorOffsets[suppliedId]?.firstOrNull() == suppliedOffset -> suppliedId
                        else -> uniqueSlug(semantic.title, originalAnchorOffsets.keys + claimedHeadingIds)
                    }
                    claimedHeadingIds += anchorId
                    outline += ArticleOutlineItem(id = anchorId, title = semantic.title, level = semantic.level)
                    val actualId = idAttribute.find(candidate.attributes)?.let(::attributeValue).orEmpty()
                    val attributesWithId = if (actualId == anchorId && actualId.isNotBlank()) candidate.attributes
                    else idAttribute.replace(candidate.attributes, "").trimEnd() + " id=\"$anchorId\""
                    val presentationAttributes = withPresentationClasses(candidate, attributesWithId, semantic)
                    val accessibleAttributes = withHeadingSemantics(candidate, presentationAttributes, semantic)
                    append("<${candidate.tag}$accessibleAttributes>${prepareHeadingInnerHtml(candidate, semantic)}")
                    if (candidate.hasClosingTag) append("</${candidate.tag}>")
                }
                cursor = candidate.range.last + 1
            }
            append(displayHtml.substring(cursor))
        }
        return PreparedArticle(prepared, outline)
    }

    private fun replaceUnresolvedMetadataTokens(rawHtml: String): String {
        var cursor = 0
        return buildString(rawHtml.length) {
            while (cursor < rawHtml.length) {
                val tagStart = findNextHtmlTagStart(rawHtml, cursor)
                if (tagStart < 0) {
                    append(metadataPlaceholder.replace(rawHtml.substring(cursor), missingMetadataCopy))
                    break
                }
                append(metadataPlaceholder.replace(rawHtml.substring(cursor, tagStart), missingMetadataCopy))
                val tagEnd = findHtmlTagEnd(rawHtml, tagStart)
                if (tagEnd < 0) {
                    append(metadataPlaceholder.replace(rawHtml.substring(tagStart), missingMetadataCopy))
                    break
                }
                val tag = rawHtml.substring(tagStart, tagEnd + 1)
                append(tag)
                cursor = tagEnd + 1

                val rawTextName = rawTextElementName(tag) ?: continue
                val closingStart = rawTextClosings.getValue(rawTextName).find(rawHtml, cursor)?.range?.first
                if (closingStart == null) {
                    append(rawHtml.substring(cursor))
                    cursor = rawHtml.length
                } else {
                    append(rawHtml.substring(cursor, closingStart))
                    cursor = closingStart
                }
            }
        }
    }

    private fun findNextHtmlTagStart(html: String, fromIndex: Int): Int {
        var candidate = html.indexOf('<', fromIndex)
        while (candidate >= 0) {
            val next = html.getOrNull(candidate + 1)
            if (next != null && (next.isLetter() || next == '/' || next == '!' || next == '?')) {
                return candidate
            }
            candidate = html.indexOf('<', candidate + 1)
        }
        return -1
    }

    private fun findHtmlTagEnd(html: String, tagStart: Int): Int {
        val specialTerminator = when {
            html.startsWith("<!--", tagStart) -> "-->"
            html.startsWith("<![CDATA[", tagStart) -> "]]>"
            html.startsWith("<?", tagStart) -> "?>"
            else -> null
        }
        if (specialTerminator != null) {
            val start = tagStart + if (specialTerminator == "-->") 4 else 2
            val terminatorStart = html.indexOf(specialTerminator, start)
            return if (terminatorStart < 0) -1 else terminatorStart + specialTerminator.lastIndex
        }

        var quote: Char? = null
        for (index in tagStart + 1 until html.length) {
            val character = html[index]
            if (quote != null) {
                if (character == quote) quote = null
            } else when (character) {
                '\'', '"' -> quote = character
                '>' -> return index
            }
        }
        return -1
    }

    private fun rawTextElementName(tag: String): String? {
        if (tag.trimEnd().endsWith("/>") || tag.length < 3) return null
        val body = tag.drop(1).trimStart()
        if (body.startsWith('/') || body.startsWith('!') || body.startsWith('?')) return null
        return body.takeWhile { it.isLetterOrDigit() || it == '-' }
            .lowercase(Locale.ROOT)
            .takeIf { it in rawTextElements }
    }

    private fun semanticHeading(candidate: HeadingCandidate): SemanticHeading? {
        val classes = classTokens(candidate.attributes)
        return when {
            candidate.tag.startsWith("h") -> {
                val rawTitle = headingText(candidate.innerHtml)
                rawTitle.takeIf { it.isNotBlank() }?.let {
                    SemanticHeading(humanizeAllCapsHeading(it), it, candidate.tag.drop(1).toInt().coerceIn(1, 6))
                }
            }
            candidate.tag == "p" && "headinganchor" in classes -> {
                val span = headingAnchorSpan.find(candidate.innerHtml)
                    ?.takeIf { match ->
                        classTokens(match.groupValues[1]).any { it.matches(headingClass) } ||
                            headingRole(match.groupValues[1])
                    }
                    ?: return null
                val rawTitle = headingText(span.groupValues[2])
                val spanClasses = classTokens(span.groupValues[1])
                val level = ariaLevelAttribute.find(span.groupValues[1])
                    ?.let(::attributeValue)
                    ?.toIntOrNull()
                    ?.coerceIn(1, 6)
                    ?: spanClasses.firstNotNullOfOrNull { headingClass.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
                    ?: 2
                val tailText = headingText(candidate.innerHtml.substring(span.range.last + 1))
                    .replace(Regex("^[\\s—–-]+"), "")
                    .trim()
                rawTitle.takeIf { it.isNotBlank() }?.let {
                    SemanticHeading(humanizeAllCapsHeading(it), it, level, inlineLead = tailText.isNotBlank())
                }
            }
            candidate.tag in sourceHeadingTags && headingRole(candidate.attributes) -> {
                val rawTitle = headingText(candidate.innerHtml)
                rawTitle.takeIf { it.isNotBlank() }?.let {
                    val level = ariaLevelAttribute.find(candidate.attributes)
                        ?.let(::attributeValue)
                        ?.toIntOrNull()
                        ?.coerceIn(1, 6)
                        ?: 2
                    SemanticHeading(humanizeAllCapsHeading(it), it, level)
                }
            }
            candidate.tag in sourceHeadingTags && classes.any { it in sourceHeadingClasses } -> {
                val rawTitle = headingText(candidate.innerHtml)
                rawTitle.takeIf { it.isNotBlank() }?.let {
                    SemanticHeading(humanizeAllCapsHeading(it), it, if ("h1" in classes) 1 else 2)
                }
            }
            else -> null
        }
    }

    private fun attributeValue(match: MatchResult): String =
        match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty().trim()

    private fun classTokens(attributes: String): Set<String> =
        classAttribute.find(attributes)?.let(::attributeValue)
            ?.lowercase(Locale.ROOT)
            ?.split(Regex("\\s+"))
            ?.filter { it.isNotBlank() }
            ?.toSet()
            .orEmpty()

    private fun headingRole(attributes: String): Boolean =
        roleAttribute.find(attributes)
            ?.let(::attributeValue)
            ?.trim()
            ?.equals("heading", ignoreCase = true)
            ?: false

    private fun withHeadingSemantics(
        candidate: HeadingCandidate,
        attributes: String,
        semantic: SemanticHeading,
    ): String {
        if (candidate.tag.matches(Regex("h[1-6]"))) return attributes
        // UpToDate lead paragraphs contain a correctly scoped heading span and
        // the whole clinical paragraph. Marking the parent as a heading would
        // make TalkBack announce the entire paragraph as one heading.
        if (candidate.tag == "p" && semantic.inlineLead) return attributes
        return withHeadingSemantics(attributes, semantic.level)
    }

    private fun withHeadingSemantics(attributes: String, level: Int): String {
        var accessible = attributes
        if (!headingRole(accessible)) {
            accessible = if (roleAttribute.containsMatchIn(accessible)) {
                roleAttribute.replace(accessible, " role=\"heading\"")
            } else {
                "$accessible role=\"heading\""
            }
        }
        val existingLevel = ariaLevelAttribute.find(accessible)?.let(::attributeValue)?.toIntOrNull()
        accessible = when {
            existingLevel == level -> accessible
            ariaLevelAttribute.containsMatchIn(accessible) -> ariaLevelAttribute.replace(accessible, " aria-level=\"$level\"")
            else -> "$accessible aria-level=\"$level\""
        }
        return accessible
    }

    private fun withPresentationClasses(
        candidate: HeadingCandidate,
        attributes: String,
        semantic: SemanticHeading,
    ): String {
        if (candidate.tag != "p" || "headinganchor" !in classTokens(attributes)) return attributes
        val kind = if (semantic.inlineLead) "medos-lead-paragraph" else "medos-section-heading"
        return addClasses(attributes, kind, "medos-heading-level-${semantic.level}")
    }

    private fun prepareHeadingInnerHtml(candidate: HeadingCandidate, semantic: SemanticHeading): String {
        if (candidate.tag != "p" || "headinganchor" !in classTokens(candidate.attributes)) {
            return humanizeHeadingHtml(candidate.innerHtml, semantic.rawTitle)
        }
        val span = headingAnchorSpan.find(candidate.innerHtml) ?: return candidate.innerHtml
        var spanAttributes = addClasses(span.groupValues[1], "medos-heading-label")
        spanAttributes = withHeadingSemantics(spanAttributes, semantic.level)
        val headingHtml = humanizeHeadingHtml(span.groupValues[2], semantic.rawTitle)
        return buildString(candidate.innerHtml.length + 80) {
            append(candidate.innerHtml.substring(0, span.range.first))
            append("<span").append(spanAttributes).append('>').append(headingHtml).append("</span>")
            append(candidate.innerHtml.substring(span.range.last + 1))
        }
    }

    private fun addClasses(attributes: String, vararg additions: String): String {
        val existingMatch = classAttribute.find(attributes)
        val merged = buildList {
            addAll(existingMatch?.let(::attributeValue)?.split(Regex("\\s+"))?.filter(String::isNotBlank).orEmpty())
            additions.filterTo(this) { it.isNotBlank() && it !in this }
        }.joinToString(" ")
        return if (existingMatch == null) "$attributes class=\"$merged\""
        else classAttribute.replaceFirst(attributes, " class=\"$merged\"")
    }

    private data class HeadingCandidate(
        val tag: String,
        val attributes: String,
        val innerHtml: String,
        val range: IntRange,
        val hasClosingTag: Boolean,
    )

    private data class SemanticHeading(
        val title: String,
        val rawTitle: String,
        val level: Int,
        val inlineLead: Boolean = false,
    )

    private fun uniqueSlug(title: String, usedIds: Set<String>): String {
        val base = slug(title).ifBlank { "section" }
        var candidate = base
        var suffix = 2
        while (candidate in usedIds) candidate = "$base-${suffix++}"
        return candidate
    }

    private fun slug(value: String): String {
        val ascii = Normalizer.normalize(decodeEntities(value), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
        return ascii
            .replace(Regex("[^\\p{L}\\p{N}]+"), "-")
            .trim('-')
    }

    private fun headingText(innerHtml: String): String =
        decodeEntities(innerHtml.replace(Regex("(?is)<[^>]*>"), " "))
            .replace(Regex("\\s+"), " ")
            .trim()

    /**
     * Only presentation heading text is changed.  Tags, entities, and all body
     * text remain untouched; six-plus-letter words avoid most medical acronyms.
     */
    private fun humanizeHeadingHtml(innerHtml: String, displayTitle: String): String {
        if (displayTitle.any(Char::isLowerCase)) return innerHtml
        val markupOrEntity = Regex("(?is)<[^>]*>|&[^;]+;")
        var cursor = 0
        return buildString {
            for (match in markupOrEntity.findAll(innerHtml)) {
                append(humanizeHeadingText(innerHtml.substring(cursor, match.range.first)))
                append(match.value)
                cursor = match.range.last + 1
            }
            append(humanizeHeadingText(innerHtml.substring(cursor)))
        }
    }

    private fun humanizeHeadingText(value: String): String = humanizeUppercaseWords(value)

    /** Keep short clinical abbreviations (HIV, COPD, PaCO2) untouched. */
    private fun humanizeAllCapsHeading(title: String): String {
        if (title.length < 4 || title.any(Char::isLowerCase)) return title
        return humanizeUppercaseWords(title)
    }

    private fun humanizeUppercaseWords(value: String): String {
        val firstWordStart = uppercaseWord.find(value)?.range?.first
        return uppercaseWord.replace(value) { match ->
            val token = match.value
            when {
                token in lowercaseHeadingWords && match.range.first != firstWordStart -> token.lowercase(Locale.ROOT)
                token in lowercaseHeadingWords -> token.lowercase(Locale.ROOT)
                    .replaceFirstChar { it.titlecase(Locale.ROOT) }
                token in preservedUppercaseWords || token.length <= 4 ||
                    token.any(Char::isDigit) || token.contains('-') -> token
                else -> token.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
        }
    }

    private fun decodeEntities(value: String): String = entity.replace(value) { match ->
        val token = match.groupValues[1]
        when {
            token.startsWith("#x", true) -> token.drop(2).toIntOrNull(16)?.let(::codePointString)
            token.startsWith("#") -> token.drop(1).toIntOrNull()?.let(::codePointString)
            else -> namedEntities[token.lowercase(Locale.ROOT)]
        } ?: match.value
    }

    private fun codePointString(value: Int): String? =
        value.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) }

    private companion object {
        val htmlHeadings = Regex(
            """(?is)<h([1-6])\b([^>]*)>(.*?)(?=</h\1\s*>|<(?:h[1-6]|p|div|section|article|ul|ol|table|figure|blockquote)\b|$)"""
        )
        // UpToDate frequently emits self-closing spacer paragraphs (`<p/>`) before a
        // real heading. Do not let one become the opening tag for the next `</p>`.
        val paragraphCandidates = Regex("""(?is)<p\b(?![^>]*?/\s*>)([^>]*)>(.*?)</p\s*>""")
        val sourceClassCandidates = Regex("""(?is)<(div|span)\b([^>]*)>(.*?)</\1\s*>""")
        val idAttribute = Regex("""(?is)(?:^|\s)id\s*=\s*(?:\"([^\"]*)\"|'([^']*)'|([^\s\"'=<>`]+))""")
        val nameAttribute = Regex("""(?is)(?:^|\s)name\s*=\s*(?:\"([^\"]*)\"|'([^']*)'|([^\s\"'=<>`]+))""")
        val classAttribute = Regex("""(?is)(?:^|\s)class\s*=\s*(?:\"([^\"]*)\"|'([^']*)'|([^\s\"'=<>`]+))""")
        val roleAttribute = Regex("""(?is)(?:^|\s)role\s*=\s*(?:\"([^\"]*)\"|'([^']*)'|([^\s\"'=<>`]+))""")
        val ariaLevelAttribute = Regex("""(?is)(?:^|\s)aria-level\s*=\s*(?:\"([^\"]*)\"|'([^']*)'|([^\s\"'=<>`]+))""")
        val headingAnchorSpan = Regex("""(?is)<span\b([^>]*)>(.*?)</span\s*>""")
        val headingClass = Regex("h([1-6])", RegexOption.IGNORE_CASE)
        val sourceHeadingTags = setOf("div", "span")
        val sourceHeadingClasses = setOf("article-body-header", "article-body-headers", "heading", "section-title")
        val entity = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[A-Za-z][A-Za-z0-9]+);")
        val metadataPlaceholder = Regex("\\$[A-Za-z][A-Za-z0-9_-]*\\$")
        const val missingMetadataCopy = "not available in this local edition"
        val rawTextElements = setOf("script", "style")
        val rawTextClosings = mapOf(
            "script" to Regex("(?is)</\\s*script\\b"),
            "style" to Regex("(?is)</\\s*style\\b"),
        )
        val namedEntities = mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
            "ndash" to "–", "mdash" to "—", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’",
        )
        val preservedUppercaseWords = setOf("COVID", "SARS", "MERS", "AIDS", "ARDS")
        val lowercaseHeadingWords = setOf(
            "A", "AN", "AND", "AS", "AT", "BY", "FOR", "FROM", "IN", "INTO", "OF", "ON", "OR",
            "THE", "TO", "VERSUS", "VIA", "WITH", "WITHOUT",
        )
        val uppercaseWord = Regex("[A-Z][A-Z0-9-]*")
    }
}

/** Combines installed drug sections into one scrollable, outline-addressable document. */
class DrugDocumentAssembler(
    private val processor: ArticleHtmlProcessor = ArticleHtmlProcessor(),
) {
    fun combine(
        title: String,
        sections: List<DrugSectionContent>,
        baseUrl: String,
    ): PreparedArticle {
        val document = buildString {
            append("<article class=\"medos-drug-monograph\">")
            append("<header class=\"medos-drug-header\"><h1 class=\"medos-drug-title\">")
            append(escapeHtml(title))
            append("</h1></header>")
            sections.forEach { section ->
                val body = section.html?.takeIf { it.isNotBlank() }?.let(::sanitizeDrugHtml)
                    ?: section.text?.takeIf { it.isNotBlank() }?.let(::textAsHtml)
                    ?: return@forEach
                val heading = section.title.trim().takeIf { it.isNotEmpty() } ?: return@forEach
                append("<section class=\"medos-drug-section\"><h2>")
                append(escapeHtml(heading))
                append("</h2>")
                append(body)
                append("</section>")
            }
            append("</article>")
        }
        val prepared = processor.prepare(document)
        return prepared.copy(baseUrl = baseUrl)
    }

    private fun textAsHtml(text: String): String =
        "<p>${escapeHtml(text).replace("\n", "<br>")}</p>"

    /**
     * Local drug databases are content, not executable code. The reader's
     * WebView exposes AndroidBridge, so strip executable elements and unsafe
     * attributes before their markup enters the document while retaining the
     * clinical structure and relative media that offline packs use.
     */
    private fun sanitizeDrugHtml(raw: String): String {
        val out = StringBuilder(raw.length)
        var cursor = 0
        while (cursor < raw.length) {
            val next = raw.indexOf('<', cursor)
            if (next < 0) {
                out.append(raw.substring(cursor))
                break
            }
            out.append(raw.substring(cursor, next))
            val nextChar = raw.getOrNull(next + 1)
            if (nextChar == null || !(nextChar.isLetter() || nextChar == '/' || nextChar == '!')) {
                out.append("&lt;")
                cursor = next + 1
                continue
            }
            val end = findTagEnd(raw, next + 1)
            if (end < 0) {
                out.append("&lt;")
                cursor = next + 1
                continue
            }
            appendAllowedTag(raw.substring(next + 1, end), out)
            cursor = end + 1
        }
        return out.toString()
    }

    private fun findTagEnd(raw: String, start: Int): Int {
        var quote: Char? = null
        for (index in start until raw.length) {
            val character = raw[index]
            if (quote != null) {
                if (character == quote) quote = null
            } else when (character) {
                '\'', '"' -> quote = character
                '>' -> return index
            }
        }
        return -1
    }

    private fun appendAllowedTag(rawTag: String, out: StringBuilder) {
        val token = rawTag.trim()
        if (token.startsWith("!") || token.startsWith("?")) return
        val closing = token.startsWith('/')
        val content = if (closing) token.drop(1).trim() else token
        val nameMatch = tagName.matchAt(content, 0) ?: return
        val name = nameMatch.value.lowercase(Locale.ROOT)
        if (name !in allowedTags) return
        val remainder = content.drop(nameMatch.value.length)
        // A slash before an attribute (for example img/onerror=...) is malformed
        // and is never reinterpreted as a safe image tag.
        if (!closing && remainder.trimStart().startsWith('/') && !remainder.trimStart().startsWith("/>")) return
        if (closing) {
            out.append("</").append(name).append('>')
            return
        }
        out.append('<').append(name)
        attribute.findAll(remainder).forEach { match ->
            val attributeName = match.groupValues[1].lowercase(Locale.ROOT)
            val value = match.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()
            if (!isAllowedAttribute(name, attributeName, value)) return@forEach
            out.append(' ').append(attributeName).append("=\"").append(escapeAttribute(value)).append('"')
        }
        if (token.endsWith('/')) out.append(" />") else out.append('>')
    }

    private fun isAllowedAttribute(tag: String, attribute: String, value: String): Boolean {
        if (attribute.startsWith("on") || attribute in setOf("style", "srcdoc", "srcset")) return false
        if (attribute == "id" && normalizedUrl(value).startsWith("__medos")) return false
        if (attribute in globalAttributes || attribute.startsWith("aria-") || attribute.startsWith("data-")) return true
        return when (attribute) {
            "href" -> tag == "a" && isSafeHref(value)
            "src" -> tag == "img" && isSafeResourceUrl(value)
            "alt", "width", "height", "loading" -> tag == "img"
            "colspan", "rowspan", "scope" -> tag in tableTags
            else -> false
        }
    }

    private fun isSafeHref(value: String): Boolean {
        val normalized = normalizedUrl(value)
        if (normalized.startsWith('#')) return true
        if (normalized.startsWith("//")) return false
        val scheme = urlScheme.find(normalized)?.groupValues?.getOrNull(1)
        return scheme == null || scheme == "http" || scheme == "https"
    }

    private fun isSafeResourceUrl(value: String): Boolean {
        val normalized = normalizedUrl(value)
        if (normalized.startsWith("data:image/")) {
            return normalized.startsWith("data:image/png") || normalized.startsWith("data:image/jpeg") ||
                normalized.startsWith("data:image/jpg") || normalized.startsWith("data:image/gif") ||
                normalized.startsWith("data:image/webp") || normalized.startsWith("data:image/bmp")
        }
        if (normalized.startsWith("//") || urlScheme.containsMatchIn(normalized)) return false
        return normalized.isNotBlank()
    }

    private fun normalizedUrl(rawValue: String): String = percentEncoding.replace(
        decodeUrlEntities(rawValue),
    ) { match ->
        match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value
    }
            .replace(Regex("[\\s\\u0000-\\u001F\\u007F]+"), "")
            .lowercase(Locale.ROOT)

    private fun decodeUrlEntities(value: String): String = entityReference.replace(value) { match ->
        val token = match.groupValues[1]
        when {
            token.startsWith("#x", true) -> token.drop(2).toIntOrNull(16)?.let(::codePointString)
            token.startsWith("#") -> token.drop(1).toIntOrNull()?.let(::codePointString)
            else -> urlNamedEntities[token.lowercase(Locale.ROOT)]
        } ?: match.value
    }

    private fun codePointString(value: Int): String? =
        value.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) }

    private fun escapeHtml(value: String): String = buildString(value.length) {
        value.forEach { character ->
            append(
                when (character) {
                    '&' -> "&amp;"
                    '<' -> "&lt;"
                    '>' -> "&gt;"
                    '\"' -> "&quot;"
                    '\'' -> "&#39;"
                    else -> character
                },
            )
        }
    }

    private fun escapeAttribute(value: String): String = buildString(value.length) {
        var index = 0
        while (index < value.length) {
            if (value[index] == '&') {
                val entity = entityReference.matchAt(value, index)
                if (entity != null) {
                    append(entity.value)
                    index += entity.value.length
                    continue
                }
            }
            append(
                when (val character = value[index]) {
                    '&' -> "&amp;"
                    '"' -> "&quot;"
                    '<' -> "&lt;"
                    else -> character
                },
            )
            index++
        }
    }

    private companion object {
        val tagName = Regex("[A-Za-z][A-Za-z0-9-]*")
        val attribute = Regex("""(?is)([A-Za-z_:][A-Za-z0-9:_.-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>`]+))""")
        val entityReference = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[A-Za-z][A-Za-z0-9]+);")
        val percentEncoding = Regex("%([0-9a-fA-F]{2})")
        val urlScheme = Regex("^([a-z][a-z0-9+.-]*):", RegexOption.IGNORE_CASE)
        val urlNamedEntities = mapOf("tab" to "\t", "newline" to "\n", "colon" to ":", "amp" to "&")
        val allowedTags = setOf("p", "strong", "b", "em", "i", "u", "br", "ul", "ol", "li", "table", "thead", "tbody", "tfoot", "tr", "th", "td", "caption", "h1", "h2", "h3", "h4", "h5", "h6", "div", "span", "section", "article", "header", "blockquote", "pre", "code", "hr", "img", "a", "figure", "figcaption", "dl", "dt", "dd", "sup", "sub")
        val globalAttributes = setOf("id", "class", "title", "role")
        val tableTags = setOf("table", "thead", "tbody", "tfoot", "tr", "th", "td")
    }
}
