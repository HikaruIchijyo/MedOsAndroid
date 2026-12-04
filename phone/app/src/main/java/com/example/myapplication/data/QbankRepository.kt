package com.example.myapplication.data

import com.example.myapplication.contentCredentials
import com.example.myapplication.crypto.ContentFailure
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.example.myapplication.data.AppLog as Log
import com.example.myapplication.crypto.UWorldCrypto
import java.util.Locale

object QbankRepository {
    private const val TAG = "QbankRepository"

    val banks = listOf(
        QbankBankInfo("step1", "USMLE Step 1", 0, false),
        QbankBankInfo("step2", "USMLE Step 2", 0, false),
        QbankBankInfo("step3", "USMLE Step 3", 0, false)
    )

    private fun bankLabel(key: String): String = when (key) {
        "step1" -> "USMLE Step 1"
        "step2" -> "USMLE Step 2"
        "step3" -> "USMLE Step 3"
        "amboss-step1" -> "AMBOSS Step 1"
        "amboss-step2" -> "AMBOSS Step 2 CK"
        "amboss-step3" -> "AMBOSS Step 3"
        "amboss-abim-2025" -> "AMBOSS Internal Medicine (ABIM) 2025"
        "uworld-abim-2026-march" -> "UWorld Internal Medicine (ABIM) 2026"
        else -> key.replace('-', ' ').split(' ').joinToString(" ") { w ->
            if (w.equals("nbme", true) || w.equals("cms", true)) w.uppercase() else w.replaceFirstChar { it.uppercase() }
        }
    }

    /** Dynamically discover every qbank present (UWorld + AMBOSS + any newer bank). */
    fun availableBanks(context: Context): List<QbankBankInfo> {
        val packs = DatabaseManager.discoverQbankPacks(context).associateBy { it.key }
        val keys = DatabaseManager.orderedQbankKeys(packs.keys).ifEmpty { banks.map { it.id } }
        return keys.map { key ->
            val db = DatabaseManager.getQbankDb(context, key)
            val count = db?.countQuestions().orZero()
            QbankBankInfo(key, packs[key]?.displayName ?: bankLabel(key), count, db != null && count > 0)
        }
    }

    fun subjects(context: Context, bank: String): List<Subject> {
        val db = DatabaseManager.getQbankDb(context, bank) ?: return emptyList()
        return db.querySubjects("Subjects").map { Subject(it.id, it.name, it.count) }
    }

    fun systems(context: Context, bank: String): List<System> {
        val db = DatabaseManager.getQbankDb(context, bank) ?: return emptyList()
        return db.querySubjects("Systems").map { System(it.id, it.name, it.count) }
    }

    /** Only IDs cross the setup boundary, even for all matching questions. */
    fun eligibleQuestionIds(
        context: Context,
        bank: String,
        subjectIds: Set<Int> = emptySet(),
        systemIds: Set<Int> = emptySet(),
        filter: StudyFilter = StudyFilter.ALL,
        progress: StudyProgress = StudyProgress(),
    ): List<Int> {
        val db = DatabaseManager.getQbankDb(context, bank) ?: return emptyList()
        val conditions = mutableListOf("(parentQId IS NULL OR parentQId = 0)")
        val args = mutableListOf<String>()
        fun membership(column: String, selected: Set<Int>) {
            if (selected.isEmpty()) return
            conditions += "(" + selected.joinToString(" OR ") {
                "(','||replace(coalesce($column,''),' ','')||',') LIKE ?"
            } + ")"
            args += selected.map { "%,$it,%" }
        }
        membership("subId", subjectIds)
        membership("sysId", systemIds)
        val ids = db.rawQuery("SELECT id FROM Questions WHERE ${conditions.joinToString(" AND ")} ORDER BY id", args.toTypedArray()).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getInt(0)) }
        }
        return filterStudyIds(ids, filter, progress)
    }

    /** Compatibility API: metadata only, no exclusions cap or filter-discarding fallback. */
    fun randomBlock(
        context: Context,
        bank: String,
        count: Int,
        subjectIds: Set<Int>,
        systemIds: Set<Int>,
        excludeIds: Set<Int> = emptySet()
    ): List<QbankQuestion> {
        require(count > 0) { "Question count must be positive" }
        return eligibleQuestionIds(context, bank, subjectIds, systemIds)
            .filterNot { it in excludeIds }.shuffled().take(count)
            .map { id -> QbankQuestion(bank, id, "", "", 0, 0, 0, null, null, null, null, null) }
    }

    fun findQuestion(context: Context, qid: Int, preferredBank: String? = null, includeExplanation: Boolean = true): Pair<String, QbankQuestion>? {
        val bankOrder = if (preferredBank.isNullOrBlank()) DatabaseManager.discoverQbankKeys(context).ifEmpty { banks.map { it.id } } else listOf(preferredBank)
        for (bank in bankOrder.distinct()) {
            question(context, bank, qid, includeExplanation)?.let { return bank to it }
        }
        return null
    }

    fun question(
        context: Context,
        bank: String,
        qid: Int,
        includeExplanation: Boolean = true,
        annotateReferences: Boolean = true
    ): QbankQuestion? {
        val db = DatabaseManager.getQbankDb(context, bank) ?: return null
        return db.rawQuery(
            """
            SELECT id,
                   NULL, NULL, NULL, NULL,
                   corrAns, subId, sysId, title, questionType, mediaName, otherMedias, parentQId
            FROM Questions
            WHERE id = ?
            LIMIT 1
            """.trimIndent(),
            arrayOf(qid.toString())
        ).use {
            it.readQuestions(
                context = context,
                db = db,
                bank = bank,
                includeBodies = true,
                includeExplanation = includeExplanation,
                annotateReferences = annotateReferences
            ).firstOrNull()
        }
    }

    fun answers(context: Context, bank: String, qid: Int): List<QbankAnswer> {
        val db = DatabaseManager.getQbankDb(context, bank) ?: return emptyList()
        val fallbackChoices = db.searchFallbacks(qid).choices
        return db.rawQuery(
            """
            SELECT id, qId, answerId, NULL, NULL, correctPercentage
            FROM Answers
            WHERE qId = ?
            ORDER BY answerId
            """.trimIndent(),
            arrayOf(qid.toString())
        ).use { cursor ->
            val answers = mutableListOf<QbankAnswer>()
            while (cursor.moveToNext()) {
                answers += QbankAnswer(
                    id = cursor.getInt(0),
                    qId = cursor.getInt(1),
                    answerId = cursor.getInt(2),
                    answerTextEnc = renderCell(
                        context = context,
                        bank = bank,
                        qid = qid,
                        db = db, table = "Answers", row = cursor.getInt(0), body = "answerText", prepared = "answer_html",
                        fallbackPlain = fallbackChoices.getOrNull(cursor.getInt(2) - 1),
                        annotateReferences = false
                    ),
                    correctPercentage = if (cursor.isNull(5)) null else cursor.getInt(5).takeIf { it in 0..100 }
                ).also { if (it.answerTextEnc.isBlank()) throw ContentFailure(com.example.myapplication.crypto.ContentCode.ABSENT) }
            }
            answers
        }
    }

    fun exhibitHtml(context: Context, bank: String, exhibitId: String, preferredQid: Int? = null): String? {
        if (!Regex("""\d{3,8}""").matches(exhibitId)) return null
        val db = DatabaseManager.getQbankDb(context, bank) ?: return null
        preferredQid?.let { qid ->
            extractExhibitFromQuestion(context, db, bank, qid, exhibitId)?.let { return it }
        }
        return try {
            db.rawQuery("SELECT id FROM Questions ORDER BY id", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val qid = cursor.getInt(0)
                    extractExhibitFromQuestion(context, db, bank, qid, exhibitId)?.let { return it }
                }
                null
            }
        } catch (failure: ContentFailure) { throw failure } catch (cancelled: java.util.concurrent.CancellationException) { throw cancelled } catch (e: Exception) {
            Log.w(TAG, "Unable to find QBank exhibit $exhibitId", e)
            null
        }
    }

    private data class TopicRow(val id: Int, val name: String, val count: Int)
    private data class SearchFallbacks(
        val stem: String = "",
        val explanation: String = "",
        val choices: List<String> = emptyList()
    )

    private fun SQLiteDatabase.querySubjects(table: String): List<TopicRow> {
        return try {
            rawQuery("SELECT id, name, count FROM $table WHERE count > 0 ORDER BY name", null).use { cursor ->
                val rows = mutableListOf<TopicRow>()
                while (cursor.moveToNext()) {
                    rows += TopicRow(cursor.getInt(0), cursor.getString(1).orEmpty(), cursor.getInt(2))
                }
                rows
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read $table", e)
            emptyList()
        }
    }

    private fun SQLiteDatabase.countQuestions(): Int {
        return try {
            rawQuery("SELECT COUNT(*) FROM Questions WHERE parentQId IS NULL OR parentQId = 0", null).use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }
        } catch (e: Exception) {
            0
        }
    }

    private fun Cursor.readQuestions(
        context: Context,
        db: SQLiteDatabase,
        bank: String,
        includeBodies: Boolean,
        includeExplanation: Boolean = true,
        annotateReferences: Boolean = true
    ): List<QbankQuestion> {
        val questions = mutableListOf<QbankQuestion>()
        while (moveToNext()) {
            val qid = getInt(0)
            val fallback = if (includeBodies) db.searchFallbacks(qid) else SearchFallbacks()
            questions += QbankQuestion(
                bank = bank,
                id = qid,
                questionEnc = if (includeBodies) {
                    renderCell(
                        context = context,
                        bank = bank,
                        qid = qid,
                        db = db, table = "Questions", row = qid, body = "question", prepared = "question_html",
                        fallbackPlain = fallback.stem,
                        annotateReferences = annotateReferences,
                        declaredMedia = stringOrNull(10)
                    ).also { if (it.isBlank()) throw ContentFailure(com.example.myapplication.crypto.ContentCode.ABSENT) }
                } else "",
                explanationEnc = if (includeBodies && includeExplanation) {
                    renderCell(
                        context = context,
                        bank = bank,
                        qid = qid,
                        db = db, table = "Questions", row = qid, body = "explanation", prepared = "explanation_html",
                        fallbackPlain = fallback.explanation,
                        annotateReferences = annotateReferences,
                        declaredMedia = stringOrNull(11)
                    )
                } else "",
                corrAns = if (isNull(5)) 0 else getInt(5),
                subId = if (isNull(6)) 0 else getInt(6),
                sysId = if (isNull(7)) 0 else getInt(7),
                title = getString(8),
                questionType = if (isNull(9)) null else getInt(9),
                mediaName = getString(10),
                otherMedias = getString(11),
                parentQId = if (isNull(12)) null else getInt(12)
            )
        }
        return questions
    }

    private fun Int?.orZero(): Int = this ?: 0

    private fun SQLiteDatabase.hasColumn(table: String, column: String): Boolean {
        return try {
            rawQuery("PRAGMA table_info($table)", null).use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIndex >= 0 && cursor.getString(nameIndex) == column) return true
                }
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun SQLiteDatabase.hasTable(table: String): Boolean {
        return try {
            rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1", arrayOf(table)).use {
                it.moveToFirst()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun SQLiteDatabase.searchFallbacks(qid: Int): SearchFallbacks {
        return try {
            if (hasTable("Search_content")) {
                val choices = mutableListOf<String>()
                var stem = ""
                var explanation = ""
                rawQuery(
                    """
                    SELECT c2type, c1content
                    FROM Search_content
                    WHERE c4contentId = ?
                    ORDER BY docid
                    """.trimIndent(),
                    arrayOf(qid.toString())
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        when (if (cursor.isNull(0)) -1 else cursor.getInt(0)) {
                            1 -> if (stem.isBlank()) stem = cleanText(cursor.getString(1).orEmpty())
                            2 -> if (explanation.isBlank()) explanation = cleanText(cursor.getString(1).orEmpty())
                            3 -> choices += cleanText(cursor.getString(1).orEmpty())
                        }
                    }
                }
                SearchFallbacks(stem, explanation, choices)
            } else {
                SearchFallbacks()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read QBank search fallbacks for $qid", e)
            SearchFallbacks()
        }
    }

    private fun extractExhibitFromQuestion(context: Context, db: SQLiteDatabase, bank: String, qid: Int, exhibitId: String): String? {
        for ((body, prepared) in listOf("question" to "question_html", "explanation" to "explanation_html")) {
            val source = renderCell(context, bank, qid, db, "Questions", qid, body, prepared, null, false)
            extractExhibitFragment(source, exhibitId)?.let { return annotateReferenceTerms(context, cleanHtml(it)) }
        }
        return null
    }

    private fun renderCell(context: Context, bank: String, qid: Int, db: SQLiteDatabase, table: String,
        row: Int, body: String, prepared: String, fallbackPlain: String?, annotateReferences: Boolean, declaredMedia: String? = null): String {
        val preferred = if (db.hasColumn(table, prepared)) db.contentCell(table, prepared, "id", row.toString()) else null
        val encrypted = if (preferred.isNullOrBlank()) db.contentCell(table, body, "id", row.toString()) else null
        val isAnswerText = table == "Answers" && body == "answerText"
        fun stripMarker(value: String?): String? =
            if (isAnswerText) value?.let { stripImportedAnswerMarker(it) } else value
        return renderUWorldHtml(
            context, bank, qid,
            stripMarker(preferred), stripMarker(encrypted), stripMarker(fallbackPlain),
            annotateReferences, declaredMedia
        )
    }

    private fun extractExhibitFragment(html: String, exhibitId: String): String? {
        val escaped = Regex.escape(exhibitId)
        val patterns = listOf(
            Regex("""(?is)<div\b[^>]*\bid=["']div_[tT]$escaped["'][^>]*>.*?</div>"""),
            Regex("""(?is)<table\b[^>]*\bid=["'][^"']*[tT]$escaped[^"']*["'][^>]*>.*?</table>""")
        )
        return patterns.firstNotNullOfOrNull { it.find(html)?.value }
    }

    private fun Cursor.stringOrNull(index: Int): String? {
        return if (index >= 0 && !isNull(index)) getString(index) else null
    }

    private fun renderUWorldHtml(
        context: Context,
        bank: String,
        qid: Int,
        preferredHtml: String?,
        encryptedHtml: String?,
        fallbackPlain: String?,
        annotateReferences: Boolean,
        declaredMedia: String? = null
    ): String {
        val selected = preferredHtml.takeIfNotBlank()
            ?: encryptedHtml.takeIfNotBlank()?.let { UWorldCrypto.decryptHtml(qid, it, (context as? MediaReadContext)?.reader?.credentials ?: context.contentCredentials()) }
            ?: fallbackPlain.takeIfNotBlank()?.let { escapeHtml(it).replace("\n", "<br>") }
            ?: ""
        val supplemental = supplementalQbankMediaNames(declaredMedia, selected).joinToString("") { name ->
            val safe = escapeHtml(name)
            when (name.substringAfterLast('.').lowercase(Locale.US)) {
                "mp4", "webm", "mov", "m4v" -> "<figure><video controls src=\"$safe\"></video></figure>"
                "mp3", "wav", "m4a", "ogg" -> "<figure><audio controls src=\"$safe\"></audio></figure>"
                else -> "<figure><img src=\"$safe\" alt=\"Supplemental figure\"></figure>"
            }
        }
        val cleaned = cleanHtml(rewriteMediaLinks(context, bank, qid, selected + supplemental))
        return if (annotateReferences) annotateReferenceTerms(context, cleaned) else cleaned
    }

    private fun String?.takeIfNotBlank(): String? {
        val value = this?.trim().orEmpty()
        return value.ifBlank { null }
    }

    private fun rewriteMediaLinks(context: Context, bank: String, qid: Int, value: String): String {
        if (value.isBlank()) return ""
        val mediaRegex = Regex(
            """(?i)(src|href)\s*=\s*(['"])(?:https?://[^'"]+/(?:webmedia|media|qbank/media/\d+)/|/qbank/media/\d+/|(?:\.\./)*media(?:-E)?/)?([^"'/?#]+\.(?:jpg|jpeg|png|gif|webp|svg|bmp|mp4|webm|mov|m4v|mp3|wav|m4a|ogg))(?:\?[^'"]*)?\2"""
        )
        var mediaIssue: String? = null
        val rewrittenMedia = mediaRegex.replace(value) { match ->
            val attr = match.groupValues[1]
            val quote = match.groupValues[2]
            val name = match.groupValues[3].substringAfterLast('/').substringAfterLast('\\')
            val local = try {
                DatabaseManager.resolveQbankMediaUrl(context, bank, qbankMediaCompatibilityName(bank, qid, name))
            } catch (failure: ContentFailure) {
                if (failure.code == com.example.myapplication.crypto.ContentCode.STALE) throw failure
                mediaIssue = failure.message
                null
            }
            if (local == null) "" else "$attr=$quote$local$quote"
        }
        val annotated = rewrittenMedia + mediaIssue?.let { "<p>$it <a href=\"medos-content://settings\">Content passwords</a></p>" }.orEmpty()
        return Regex("""(?i)(href)\s*=\s*(['"])(\d{3,8})\.html\2""").replace(annotated) { match ->
            "${match.groupValues[1]}=${match.groupValues[2]}/qbank/exhibit/${match.groupValues[3]}${match.groupValues[2]}"
        }
    }

    private fun cleanHtml(value: String): String {
        return value
            .replace(Regex("""(?is)<script\b[^>]*>.*?</script>"""), "")
            .replace(Regex("""(?is)<iframe\b[^>]*>.*?</iframe>"""), "")
            .replace(Regex("""(?is)\s+on[a-z]+\s*=\s*(['"]).*?\1"""), "")
            .replace(Regex("""(?is)\s+href\s*=\s*(['"])\s*javascript:[^'"]*\1"""), "")
    }

    private fun plainFromHtml(value: String): String {
        return cleanText(
            value
                .replace(Regex("""(?i)<br\s*/?>"""), "\n")
                .replace(Regex("""(?i)</(?:p|div|li|tr|table|ul|ol|h[1-6])>"""), "\n")
                .replace(Regex("""<[^>]+>"""), " ")
                .htmlUnescape()
        )
    }

    private fun cleanText(value: String): String {
        return value.replace(Regex("""\s+"""), " ").trim()
    }

    private fun escapeHtml(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
    }

    private fun String.htmlUnescape(): String {
        return this
            .replace("&nbsp;", " ")
            .replace("&#160;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
    }

    private fun annotateReferenceTerms(context: Context, html: String): String {
        if (html.isBlank()) return html
        val text = plainFromHtml(html)
        val terms = lookupReferenceTerms(context, candidateReferenceTerms(text))
            .filter { it.length >= 4 }
            .sortedWith(compareByDescending<String> { it.length }.thenBy { it.lowercase(Locale.US) })
            .take(28)
        if (terms.isEmpty()) return html
        return wrapReferenceTerms(html, terms)
    }

    private fun candidateReferenceTerms(text: String): Set<String> {
        val words = Regex("""[A-Za-z][A-Za-z0-9+\-']*""")
            .findAll(text)
            .map { it.value.trim('\'', '-', '+') }
            .filter { it.length >= 2 }
            .toList()
        val out = linkedSetOf<String>()
        val stop = setOf(
            "this", "that", "with", "from", "have", "been", "were", "their", "there",
            "patient", "patients", "question", "answer", "choice", "following", "which"
        )
        for (i in words.indices) {
            for (size in 5 downTo 1) {
                if (i + size > words.size) continue
                val phrase = words.subList(i, i + size).joinToString(" ")
                val key = phrase.lowercase(Locale.US)
                if (key.length < 4 || key in stop) continue
                if (size == 1 && (key.length < 5 || key in stop)) continue
                out += key
                if (out.size >= 600) return out
            }
        }
        return out
    }

    private fun lookupReferenceTerms(context: Context, candidates: Set<String>): List<String> {
        if (candidates.isEmpty()) return emptyList()
        val found = linkedSetOf<String>()
        fun queryTerms(db: SQLiteDatabase?, table: String, keyColumn: String, keys: Collection<String>) {
            if (db == null || keys.isEmpty() || found.size >= 80) return
            keys.chunked(350).forEach { chunk ->
                if (found.size >= 80) return@forEach
                val placeholders = chunk.joinToString(",") { "?" }
                runCatching {
                    db.rawQuery(
                        "SELECT term FROM $table WHERE $keyColumn IN ($placeholders) LIMIT 80",
                        chunk.toTypedArray()
                    ).use { cursor ->
                        while (cursor.moveToNext() && found.size < 80) {
                            cursor.getString(0)?.trim()?.takeIf { it.length >= 4 }?.let { found += it }
                        }
                    }
                }
            }
        }
        // `lookup.term_key` is the table's primary key, so this is index seeks instead of the
        // full scan `lower(term)` forced over ~100k rows (about 0.19 s per chunk on a desktop,
        // seconds on a phone — that scan was the pause before the explanation appeared).
        queryTerms(
            DatabaseManager.getReferenceLookupDb(context), "lookup", "term_key",
            candidates.map(::referenceTermKey).filter { it.isNotEmpty() }.distinct()
        )
        // `glossary` has idx_glossary_term_lower, so lower(term) is already an index lookup there.
        queryTerms(DatabaseManager.getGlossaryDb(context), "glossary", "lower(term)", candidates)
        return found.toList()
    }

    private fun wrapReferenceTerms(html: String, terms: List<String>): String {
        val pattern = Regex(
            """(?i)(?<![A-Za-z0-9])(${terms.joinToString("|") { Regex.escape(it) }})(?![A-Za-z0-9])"""
        )
        val pieces = Regex("""(<[^>]+>)""").split(html)
        val tags = Regex("""(<[^>]+>)""").findAll(html).map { it.value }.toList()
        val out = StringBuilder()
        var skip = false
        pieces.forEachIndexed { index, text ->
            if (!skip && text.isNotBlank()) {
                out.append(pattern.replace(text) { match ->
                    val term = match.value
                    """<span class="glossary medos-ref-term" title="${escapeHtml(term)}" data-term="${escapeHtml(term)}">$term</span>"""
                })
            } else {
                out.append(text)
            }
            val tag = tags.getOrNull(index) ?: return@forEachIndexed
            val lower = tag.lowercase(Locale.US)
            if (lower.startsWith("</a") || lower.startsWith("</script") || lower.startsWith("</style") || lower.startsWith("</span")) {
                out.append(tag)
                skip = false
            } else {
                if (lower.startsWith("<a") || lower.startsWith("<script") || lower.startsWith("<style") || lower.startsWith("<span")) {
                    skip = true
                }
                out.append(tag)
            }
        }
        return out.toString()
    }
}

/**
 * The form `reference_lookup` stores as `term_key` (its primary key): lowercase, every run of
 * non-alphanumerics folded to one space, trimmed. `candidateReferenceTerms` only emits lowercase
 * ASCII text (its words may contain `'`, `-` and `+`, which fold to spaces here), and the stored
 * key differs from this normalization for exactly the terms that contain non-ASCII characters —
 * none of which a candidate can equal. So keyed lookups return what the old `lower(term)` scan
 * returned, without scanning the ~100k-row table.
 */
internal fun referenceTermKey(term: String): String =
    term.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), " ").trim()
