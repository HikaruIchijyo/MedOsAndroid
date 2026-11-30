package com.example.myapplication.data

import org.json.JSONArray
import org.json.JSONObject

/** One section in the currently open article's outline (Introduction, Diagnosis, …). */
data class ArticleOutlineItem(
    val id: String,
    val title: String,
    val level: Int = 1
) {
    /** Prepared articles use [anchorId]; legacy callers retain the primary `id` API. */
    val anchorId: String get() = id
}

object ArticleOutline {
    /** Prepared articles already establish the rendered anchor contract. */
    fun fromPreparedArticle(article: PreparedArticle): List<ArticleOutlineItem> = article.outline

    /** Parse UpToDate `outlineHtml` into section jump targets. */
    fun fromUtdOutlineHtml(outlineHtml: String?): List<ArticleOutlineItem> {
        if (outlineHtml.isNullOrBlank()) return emptyList()
        val out = LinkedHashMap<String, ArticleOutlineItem>()
        // Prefer explicit section ids from appAction / hash links.
        val linkRe = Regex(
            """(?is)<a\b[^>]*href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>"""
        )
        for (m in linkRe.findAll(outlineHtml)) {
            val href = m.groupValues[1]
                .replace("&quot;", "\"")
                .replace("&amp;", "&")
                .replace("&#39;", "'")
            val title = stripTags(m.groupValues[2])
            if (title.isBlank()) continue
            val section = sectionFromHref(href) ?: continue
            out.putIfAbsent(section, ArticleOutlineItem(section, title, 1))
        }
        return out.values.toList()
    }

    /** Compatibility path: the same preparation pass supplies rendered IDs and the outline. */
    fun fromHtmlHeadings(html: String?): List<ArticleOutlineItem> =
        html?.takeIf { it.isNotBlank() }?.let { ArticleHtmlProcessor().prepare(it).outline }.orEmpty()

    fun parseUtdActionPayload(raw: String): JSONObject? {
        val cleaned = raw.trim()
            .removePrefix("medos-utd://")
            .let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
        return runCatching { JSONObject(cleaned) }.getOrNull()
    }

    /** Decode uptodateappaction://… or javascript:appAction(…) into a JSON payload. */
    fun parseUtdLink(url: String): JSONObject? {
        val href = url.trim()
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
            .replace("&#39;", "'")
        when {
            href.startsWith("medos-utd://") -> return parseUtdActionPayload(href)
            href.startsWith("uptodateappaction", ignoreCase = true) -> {
                val payload = href.substringAfter("//")
                val decoded = runCatching {
                    java.net.URLDecoder.decode(payload, "UTF-8")
                }.getOrDefault(payload)
                return runCatching { JSONObject(decoded) }.getOrNull()
            }
            href.startsWith("javascript:", ignoreCase = true) -> {
                val m = Regex("""appAction\s*\((.+)\)\s*;?\s*$""", RegexOption.IGNORE_CASE)
                    .find(href) ?: return null
                var arg = m.groupValues[1].trim()
                if (arg.endsWith(";")) arg = arg.dropLast(1).trim()
                return runCatching { JSONObject(arg) }.getOrNull()
            }
            else -> return null
        }
    }

    fun topicIdFromAction(data: JSONObject): Int? {
        val meta = data.optJSONObject("meta")
        val assetType = meta?.optString("assetType").orEmpty().lowercase()
        if (assetType != "topic" || !meta?.optString("assetComponent").isNullOrBlank()) return null
        val fromMeta = meta?.opt("topicId")?.toString()?.toIntOrNull()
        if (fromMeta != null) return fromMeta
        val entries = data.opt("data")
        if (entries is JSONArray && entries.length() > 0) {
            val first = entries.optJSONObject(0)
            return first?.opt("id")?.toString()?.toIntOrNull()
                ?: first?.opt("topicId")?.toString()?.toIntOrNull()
        }
        return null
    }

    fun graphicIdFromAction(data: JSONObject): String? {
        val meta = data.optJSONObject("meta")
        val assetType = meta?.optString("assetType").orEmpty().lowercase()
        if (assetType != "graphic") return null
        meta?.opt("graphicId")?.toString()?.takeIf { it.all(Char::isDigit) }?.let { return it }
        val entries = data.opt("data")
        if (entries is JSONArray && entries.length() > 0) {
            val first = entries.optJSONObject(0)
            first?.opt("id")?.toString()?.takeIf { it.all(Char::isDigit) }?.let { return it }
            first?.opt("graphicId")?.toString()?.takeIf { it.all(Char::isDigit) }?.let { return it }
        }
        return null
    }

    fun sectionFromAction(data: JSONObject): String? =
        data.optJSONObject("meta")?.optString("section")?.takeIf { it.isNotBlank() }
            ?: data.optJSONArray("data")?.optJSONObject(0)?.optString("section")?.takeIf { it.isNotBlank() }

    private fun sectionFromHref(href: String): String? {
        if (href.startsWith("#")) return href.drop(1).takeIf { it.isNotBlank() }
        parseUtdLink(href)?.let { sectionFromAction(it) }?.let { return it }
        Regex("""(?:section|anchor|id)\s*[:=]\s*["']?([A-Za-z0-9_-]+)""")
            .find(href)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    private fun stripTags(html: String): String =
        html.replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace(Regex("""\s+"""), " ")
            .trim()
}
