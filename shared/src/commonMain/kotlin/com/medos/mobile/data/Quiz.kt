package com.medos.mobile.data

/** A real MKSAP subject. [sourceCount] is the whole bank; [bundledCount] is our verbatim subset. */
data class QuizSubject(val id: Int, val name: String, val sourceCount: Int, val bundledCount: Int)

data class QuizAnswer(val answerId: Int, val text: String, val correctPercentage: Int?)

data class QuizRef(val title: String, val link: String?)

/** One complete verbatim question with its answers, source explanation and references. */
data class QuizQuestion(
    val id: Int,
    val subjectId: Int,
    val sourceId: String?,
    val sourceKind: String?,
    val prompt: String,
    val explanation: String,
    val correctAnswerId: Int,
    val answers: List<QuizAnswer>,
    val refs: List<QuizRef>,
)

/**
 * Bundled rows keep the source's `medos-plain:` HTML marker verbatim. Render it as readable
 * text at display time; the stored data is never altered.
 */
fun quizDisplayText(raw: String?): String {
    if (raw == null) return ""
    var s = if (raw.startsWith("medos-plain:")) raw.removePrefix("medos-plain:") else raw
    s = s.replace(Regex("(?i)</?(p|div|tr|table|ul|ol|li|h[1-6]|br|thead|tbody|td|th)\\b[^>]*>"), "\n")
    s = s.replace(Regex("<[^>]*>"), "")
    s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
        .replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&#39;", "'").replace("&#x27;", "'")
    s = s.replace(Regex("&#x([0-9a-fA-F]+);")) { m -> m.groupValues[1].toInt(16).toChar().toString() }
    s = s.replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toInt().toChar().toString() }
    return s.replace(Regex("[ \t]+"), " ")
        .replace(Regex("\\n[ \\t]*\\n(?:[ \\t]*\\n)+"), "\n\n")
        .trim()
}
