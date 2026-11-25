package com.medos.mobile.data

/**
 * One question bank: a single question database inside an installed pack.
 *
 * A pack can hold several banks (AMBOSS ships one per exam, NBME one per form), so a bank is
 * never inferred from the pack alone: [packId] plus the database file it was read from identify
 * it. [subjects] and [systems] are the source's own tables, verbatim.
 */
data class QuizBank(
    val id: Int,
    val name: String,
    val packId: String,
    /** Questions in this bank, counted from its own Questions table. */
    val questionCount: Int,
    val subjects: List<QuizSubject> = emptyList(),
    val systems: List<QuizSystem> = emptyList(),
    /**
     * Coarse family derived from the pack's own title (NBME, UWorld, AMBOSS, Mehlman, …), used as
     * the first picker level so many per-exam banks group under one source. Never hard-coded.
     */
    val family: String = "",
    /** Pack-relative path of this bank's database — the stable part of a recents identity. */
    val rel: String = "",
    /** Path-derived subject/subcategory token, verbatim from the source path; blank when none. */
    val subjectToken: String = "",
    /** Pack-relative path of a pack-supplied icon image beside this bank's database, when present. */
    val iconPath: String? = null,
    /**
     * True when the pack was converted from a source the user imported, even if it reuses a known
     * family id such as `medos-qbanks`. Lane assignment reads this origin instead of guessing from
     * the family label, so an imported NBME bank never lands in Core Qbanks.
     */
    val external: Boolean = false,
    /**
     * Stable identity of the source database this bank came from — never the install folder or pack
     * id. Several packs/folders can belong to one source; External grouping uses this id so one
     * source (e.g. "Medical Database") shows as a single group with its vendors beneath it.
     */
    val sourceId: String = "",
    /** The source's own title, used verbatim as the External group label. */
    val sourceTitle: String = "",
) {
    /** The bank's own subjects that actually hold imported questions. */
    val usableSubjects: List<QuizSubject> get() = subjects.filter { it.questionCount > 0 }
}

/**
 * A subject inside a bank. [id] is the bank's own subject id (`Questions.subId`), and
 * [sourceCount] is the count the source declares, kept so the UI can show an incomplete import.
 */
data class QuizSubject(
    val id: Int,
    val name: String,
    val sourceCount: Int,
    val questionCount: Int,
    /** Bank this subject belongs to; subject ids repeat across banks. */
    val bankId: Int = 0,
)

/** An organ system / exam section inside a bank, used as an optional block filter. */
data class QuizSystem(val id: Int, val name: String, val questionCount: Int)

/**
 * The stable identity of a Q-Bank recent, resolved to the *current* numeric ids at tap time. A
 * re-import can renumber banks and subjects; the path-derived key cannot, so recents survive it.
 */
data class QuizRecentResolution(
    val bankId: Int, val subjectId: Int,
    val family: String, val bankName: String, val subjectName: String,
)

/** Build and resolve path-derived keys for Q-Bank recents (see `AppData.addRecent`). */
object QuizRecent {
    const val PREFIX = "qb|"
    private const val SEP = "|"

    /** PREFIX + pack id + source path + subject token + subject name + family, all from the source. */
    fun key(bank: QuizBank, subject: QuizSubject?, family: String): String =
        PREFIX + listOf(bank.packId, bank.rel, bank.subjectToken, subject?.name.orEmpty(), family)
            .joinToString(SEP)

    private fun parts(key: String): List<String> =
        if (key.startsWith(PREFIX)) key.removePrefix(PREFIX).split(SEP) else emptyList()

    /** Family token carried by a key, usable for preselection even when the bank itself is gone. */
    fun familyOf(key: String): String = parts(key).getOrNull(4).orEmpty()

    fun isQuizKey(key: String): Boolean = key.startsWith(PREFIX)
}

/**
 * Resolve a path-derived recent key against the banks that are installed *now*. Scoring prefers an
 * exact pack/path match but tolerates a re-import that changed the pack id, as long as the source
 * path and subject still line up. Never returns a subject with zero questions.
 */
fun List<QuizBank>.resolveQuizRecent(key: String): QuizRecentResolution? {
    val p = if (key.startsWith(QuizRecent.PREFIX)) key.removePrefix(QuizRecent.PREFIX).split("|") else return null
    if (p.size < 5) return null
    val (packId, rel, subjectToken, subjectName, family) = p
    val ranked = map { bank ->
        var score = 0
        if (bank.packId == packId) score += 4
        if (rel.isNotBlank() && bank.rel == rel) score += 4
        else if (rel.isNotBlank() && bank.rel.substringAfterLast('/') == rel.substringAfterLast('/')) score += 2
        if (subjectToken.isNotBlank() && bank.subjectToken.equals(subjectToken, true)) score += 2
        if (family.isNotBlank() && bank.family.equals(family, true)) score += 1
        bank to score
    }.filter { it.second >= 4 }.sortedByDescending { it.second }
    for ((bank, _) in ranked) {
        val subject = bank.usableSubjects.firstOrNull { it.name == subjectName }
            ?: bank.usableSubjects.firstOrNull { it.name.equals(subjectName, true) }
            ?: continue
        return QuizRecentResolution(bank.id, subject.id, bank.family.ifBlank { family }, bank.name, subject.name)
    }
    return null
}

/** Resolve a legacy `question:<bankId>:<subjectId>` route whose ids still exist. */
fun List<QuizBank>.resolveLegacyQuestionRoute(route: String): QuizRecentResolution? {
    val p = route.removePrefix("question:").split(":")
    val bankId = p.getOrNull(0)?.toIntOrNull() ?: return null
    val subjectId = p.getOrNull(1)?.toIntOrNull() ?: return null
    val bank = firstOrNull { it.id == bankId } ?: return null
    val subject = bank.usableSubjects.firstOrNull { it.id == subjectId } ?: return null
    return QuizRecentResolution(bank.id, subject.id, bank.family, bank.name, subject.name)
}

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
    /** A nudge toward the topic, never the answer. From the pack's hint column when it has one,
     * otherwise derived from the real title/difficulty fields. Null when the pack offers nothing. */
    val hint: String? = null,
    /** How the source cells were decoded: plain, legacy, v2, or failed. */
    val scheme: String = "plain",
    /** Resolved absolute image paths referenced by the prompt HTML, in source order. */
    val promptImages: List<String> = emptyList(),
    /** Resolved absolute image paths referenced by the explanation HTML, in source order. */
    val explanationImages: List<String> = emptyList(),
    /** Image refs in this question whose files are not present in the installed pack. */
    val missingMedia: Int = 0,
)

/**
 * Source rows keep the `medos-plain:` HTML marker verbatim. Render it as readable text at display
 * time; the stored data is never altered.
 */
fun quizDisplayText(raw: String?): String {
    if (raw == null) return ""
    if (raw.startsWith("medos-undecipherable:")) return "This question's text could not be decrypted from the installed pack."
    val markup = if (raw.startsWith("medos-plain:")) raw.removePrefix("medos-plain:") else raw
    // One sanitiser for every HTML surface: it removes <script>/<style>/comments (so raw CSS never
    // leaks), decodes entities before stripping tags (so encoded <i> never shows literally) and
    // keeps block boundaries as newlines.
    return htmlToText(markup)
}
