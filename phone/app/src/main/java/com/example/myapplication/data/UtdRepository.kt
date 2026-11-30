package com.example.myapplication.data

import android.content.Context
import com.example.myapplication.contentCredentials
import com.example.myapplication.crypto.*
import com.example.myapplication.crypto.UtdCrypto
import org.json.JSONObject

/**
 * Loads UpToDate topic content and graphics, decrypting on-device from the
 * encrypted `utdasset.sqlite` (`topic_asset` / `graphic_asset`) when the large
 * pre-decrypted `utdasset_decrypted.sqlite` is not shipped.
 *
 * Mirrors `app/backend/utd_reader.py`: topics come from `topic_content`/`topic_asset`
 * as JSON with a `bodyHtml` field; graphics from `graphic_asset` as JSON with an
 * `imageHtml` plus an optional `base64Image` bitmap.
 */
object UtdRepository {
    /** Returns the topic_content JSON string for a topic, or null if unavailable. */
    fun topicContentJson(context: Context, topicId: Int, access: ContentAccess = context.contentCredentials()): String? {
        val id = topicId.toString()
        val prepared = DatabaseManager.getUtdDb(context)?.contentCell("topic_content", "content", "id", id)
        if (!prepared.isNullOrBlank()) return validateTopic(prepared, ContentCode.FORMAT)
        val payload = DatabaseManager.getUtdAssetDb(context)?.contentCell("topic_asset", "payload", "id", id)
        return UtdCrypto.decryptText(id, payload, access)?.let { validateTopic(it, ContentCode.UNUSABLE) }
    }

    private fun validateTopic(value: String, failure: ContentCode): String {
        if (com.example.myapplication.ui.parseUtdTopic(value)?.html.isNullOrBlank())
            throw ContentFailure(failure, ContentNeed.UTD)
        return value
    }

    data class UtdGraphic(
        val title: String,
        val html: String,
        /** Full-resolution embedded bitmap, rendered by the native pinch/zoom viewer. */
        val imageUrl: String? = null,
        val caption: String = "",
    )

    /** Decrypts one graphic_asset row to responsive HTML or a native-viewer bitmap. */
    fun graphic(context: Context, graphicId: String, access: ContentAccess = context.contentCredentials()): UtdGraphic? {
        val payload = DatabaseManager.getUtdAssetDb(context)?.contentCell("graphic_asset", "payload", "id", graphicId)
        val json = UtdCrypto.decryptText(graphicId, payload, access) ?: return null

        return try {
            parseUtdGraphicJson(json, graphicId)
        } catch (privateFailure: ContentFailure) { throw privateFailure } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
            throw ContentFailure(ContentCode.UNUSABLE, ContentNeed.UTD)
        }
    }
}

/** Pure graphic-payload conversion, kept testable without opening Android SQLite. */
internal fun parseUtdGraphicJson(json: String, graphicId: String): UtdRepository.UtdGraphic {
    val obj = JSONObject(json)
    val info = obj.optJSONObject("graphicInfo")
    val title = info?.optString("displayName")?.takeIf { it.isNotBlank() }
        ?: info?.optString("title")?.takeIf { it.isNotBlank() }
        ?: "UpToDate graphic"
    val html = sequenceOf("imageHtml", "imagehtml")
        .map(obj::optString)
        .firstOrNull(String::isNotBlank)
        .orEmpty()
    val rawImage = sequenceOf("base64Image", "base64image", "image")
        .map(obj::optString)
        .firstOrNull(String::isNotBlank)
        ?.trim()
    if (html.isBlank() && rawImage.isNullOrBlank()) throw ContentFailure(ContentCode.UNUSABLE, ContentNeed.UTD)
    return assembleUtdGraphic(
        graphicId = graphicId,
        displayTitle = title,
        sourceTitle = info?.optString("title").orEmpty(),
        html = html,
        rawImage = rawImage,
    )
}

internal fun assembleUtdGraphic(
    graphicId: String,
    displayTitle: String,
    sourceTitle: String,
    html: String,
    rawImage: String?,
): UtdRepository.UtdGraphic {
    val imageUrl = rawImage?.let { encoded ->
        if (encoded.startsWith("data:image/", ignoreCase = true)) encoded
        else "data:${utdGraphicMime(encoded)};base64,$encoded"
    }
    val css = "<style>.graphic,.figure,.cntnt{width:auto!important;max-width:100%!important}" +
        ".graphic img,.figure img{max-width:100%!important;width:auto!important;height:auto!important}</style>"
    return UtdRepository.UtdGraphic(
        title = displayTitle.ifBlank { "UpToDate graphic" },
        html = css + html.ifBlank { "<p>Graphic $graphicId</p>" },
        imageUrl = imageUrl,
        caption = if (imageUrl == null) "" else utdGraphicCaption(html, sourceTitle),
    )
}

private fun utdGraphicMime(encoded: String): String = when {
    encoded.startsWith("/9j/") -> "image/jpeg"
    encoded.startsWith("iVBOR") -> "image/png"
    encoded.startsWith("R0lGOD") -> "image/gif"
    encoded.startsWith("UklGR") -> "image/webp"
    else -> "image/jpeg"
}

private fun utdGraphicCaption(html: String, sourceTitle: String): String {
    val lines = html
        .replace(Regex("(?is)<(?:script|style)\\b[^>]*>.*?</(?:script|style)\\s*>"), "")
        .replace(Regex("(?is)<img\\b[^>]*>"), "")
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</(?:div|p|li|figcaption|caption|h[1-6])\\s*>"), "\n")
        .replace(Regex("(?is)<[^>]+>"), " ")
        .let(::decodeUtdGraphicEntities)
        .lines()
        .map { it.replace(Regex("\\s+"), " ").trim() }
        .filter(String::isNotBlank)
        .toMutableList()
    if (lines.firstOrNull()?.equals(sourceTitle.trim(), ignoreCase = true) == true) lines.removeAt(0)
    return lines.joinToString("\n").take(2_400)
}

private fun decodeUtdGraphicEntities(raw: String): String =
    Regex("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos|nbsp);", RegexOption.IGNORE_CASE)
        .replace(raw) { match ->
            when (val token = match.groupValues[1].lowercase()) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                "nbsp" -> " "
                else -> {
                    val codePoint = if (token.startsWith("#x")) token.drop(2).toIntOrNull(16)
                    else token.drop(1).toIntOrNull()
                    codePoint?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) }
                        ?: match.value
                }
            }
        }
