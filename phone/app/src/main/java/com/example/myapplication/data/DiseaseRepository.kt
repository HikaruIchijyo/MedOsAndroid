package com.example.myapplication.data

import android.content.Context
import com.example.myapplication.data.AppLog as Log
import org.json.JSONArray

/** Assembled Clinic Consult disease page: title + reader HTML (images use bare filenames
 *  resolved against the cliniccons image dir via the WebView baseUrl). */
data class DiseasePage(val title: String, val html: String)

/**
 * Reads the Clinic Consult disease reference (`cliniccons_disease_reference.sqlite`,
 * source "diseases") and builds a dark-reader HTML page — mirrors the desktop
 * cliniccons_reader disease-detail assembly (content_preview + clinical synthesis /
 * treatment pearls bullet points + algorithm image figures).
 */
object DiseaseRepository {
    private const val TAG = "DiseaseRepository"

    private fun jsonStringList(value: String?): List<String> {
        if (value.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(value)
            (0 until arr.length()).mapNotNull { arr.optString(it, "").trim().ifBlank { null } }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private data class DiseaseImage(val filename: String, val title: String)

    private fun parseImages(value: String?): List<DiseaseImage> {
        if (value.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(value)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val fn = o.optString("filename", "")
                    .substringAfterLast('/').substringAfterLast('\\').trim()
                if (fn.isEmpty()) return@mapNotNull null
                val t = o.optString("title", "").ifBlank { fn.substringBeforeLast('.').replace('_', ' ') }
                DiseaseImage(fn, t)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun getDiseasePage(context: Context, diseaseName: String): DiseasePage? {
        val name = diseaseName.trim()
        if (name.isEmpty()) return null
        val db = DatabaseManager.getDiseaseRefDb(context) ?: return null
        return try {
            // diseases holds the text; images live on the linked algorithm rows
            // (disease_algorithms.images_json), joined by document_id.
            var docId: String? = null
            var title = name
            var preview = ""
            var synthesis = emptyList<String>()
            var pearls = emptyList<String>()
            db.rawQuery(
                """
                SELECT document_id, disease_name, content_preview,
                       clinical_synthesis_json, treatment_pearls_json
                FROM diseases WHERE lower(disease_name) = lower(?) LIMIT 1
                """.trimIndent(),
                arrayOf(name)
            ).use { c ->
                if (!c.moveToFirst()) return null
                fun col(n: String): String? =
                    c.getColumnIndex(n).let { if (it >= 0 && !c.isNull(it)) c.getString(it) else null }
                docId = col("document_id")
                title = col("disease_name") ?: name
                preview = col("content_preview")?.trim().orEmpty()
                synthesis = jsonStringList(col("clinical_synthesis_json"))
                pearls = jsonStringList(col("treatment_pearls_json"))
            }

            val images = LinkedHashMap<String, DiseaseImage>()
            if (docId != null) {
                db.rawQuery(
                    "SELECT images_json FROM disease_algorithms WHERE disease_document_id = ? ORDER BY match_score DESC",
                    arrayOf(docId)
                ).use { c ->
                    while (c.moveToNext()) {
                        if (c.isNull(0)) continue
                        for (img in parseImages(c.getString(0))) images.putIfAbsent(img.filename, img)
                    }
                }
            }
            DiseasePage(title, buildHtml(title, preview, synthesis, pearls, images.values.toList()))
        } catch (e: Exception) {
            Log.w(TAG, "disease page failed for $name", e)
            null
        }
    }

    private fun esc(s: String) =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun buildHtml(
        title: String,
        preview: String,
        synthesis: List<String>,
        pearls: List<String>,
        images: List<DiseaseImage>
    ): String {
        val sb = StringBuilder()
        sb.append("<h1>").append(esc(title)).append("</h1>")
        if (preview.isNotEmpty()) sb.append("<p>").append(esc(preview)).append("</p>")
        if (synthesis.isNotEmpty()) {
            sb.append("<section><h2>Clinical synthesis</h2><ul>")
            synthesis.forEach { sb.append("<li>").append(esc(it)).append("</li>") }
            sb.append("</ul></section>")
        }
        if (pearls.isNotEmpty()) {
            sb.append("<section><h2>Treatment pearls</h2><ul>")
            pearls.forEach { sb.append("<li>").append(esc(it)).append("</li>") }
            sb.append("</ul></section>")
        }
        images.forEach { img ->
            sb.append("<figure><img src=\"").append(esc(img.filename))
                .append("\" alt=\"").append(esc(img.title)).append("\">")
                .append("<figcaption>").append(esc(img.title)).append("</figcaption></figure>")
        }
        if (synthesis.isEmpty() && pearls.isEmpty() && preview.isEmpty() && images.isEmpty()) {
            sb.append("<p>No reference content available for this entry.</p>")
        }
        return sb.toString()
    }
}
