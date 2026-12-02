package com.example.myapplication.data

/** Android-independent study state. Question bodies belong to the current page only. */
data class StudyAnswer(val choiceIndex: Int, val correctIndex: Int, val answeredAt: String)

data class StudyFilters(
    val subject: String = "", val systemGroup: String = "", val system: String = "",
    val query: String = "", val tag: String = "", val sort: String = "random",
    val subjectIds: Set<Int> = emptySet(), val systemIds: Set<Int> = emptySet(),
    val subjectNames: List<String> = emptyList(), val systemNames: List<String> = emptyList(),
    val pool: String = "all", val imagesOnly: Boolean = false,
)

data class StudySession(
    val id: String,
    val bank: String,
    val mode: String,
    val questionIds: List<Int>,
    val createdAt: String,
    val updatedAt: String,
    val completedAt: String = "",
    val currentIndex: Int = 0,
    val answers: Map<Int, StudyAnswer> = emptyMap(),
    val drafts: Map<Int, Int> = emptyMap(),
    val durationMs: Long = 0L,
    val elapsedMs: Long = 0L,
    val runningSinceMs: Long = 0L,
    val markedIds: Set<Int> = emptySet(),
    val filters: StudyFilters = StudyFilters(),
) {
    val isCompleted: Boolean get() = completedAt.isNotBlank()
    val isTimed: Boolean get() = mode == "timed" || mode == "exam"
    val correctCount: Int get() = answers.values.count { it.correctIndex >= 0 && it.choiceIndex == it.correctIndex }
    fun navigate(index: Int) = copy(currentIndex = index.coerceIn(0, (questionIds.size - 1).coerceAtLeast(0)))
    fun submit(index: Int, answer: StudyAnswer): StudySession =
        if (isCompleted || index !in questionIds.indices || answer.choiceIndex < 0) this
        else copy(answers = answers + (index to answer), drafts = drafts - index, updatedAt = answer.answeredAt)
    fun revealFeedback(index: Int) = isCompleted || (!isTimed && index in answers)
    /**
     * Indices this session should display. A completed block is a review of what was answered, so
     * unanswered questions stay hidden instead of exposing their answers. An unfinished block
     * keeps every question so the user can keep working through it.
     */
    fun visibleIndices(): List<Int> =
        if (!isCompleted) questionIds.indices.toList()
        else questionIds.indices.filter { it in answers }

    /** Maps an index to the question shown in its place; nearest answered question in review. */
    fun visibleIndex(index: Int = currentIndex): Int {
        val visible = visibleIndices()
        if (visible.isEmpty()) return 0
        if (index in visible) return index
        return visible.firstOrNull { it >= index } ?: visible.last()
    }

    /** 1-based position inside [visibleIndices], or 0 when a review has nothing to show. */
    fun visibleNumber(index: Int = currentIndex): Int {
        val visible = visibleIndices()
        if (visible.isEmpty()) return 0
        return visible.indexOf(visibleIndex(index)) + 1
    }

    fun previousVisibleIndex(index: Int = currentIndex): Int? {
        val visible = visibleIndices()
        val position = visible.indexOf(visibleIndex(index))
        return if (position > 0) visible[position - 1] else null
    }

    fun nextVisibleIndex(index: Int = currentIndex): Int? {
        val visible = visibleIndices()
        val position = visible.indexOf(visibleIndex(index))
        return if (position in 0 until visible.lastIndex) visible[position + 1] else null
    }

    fun totalElapsedMs(nowMs: Long): Long = elapsedMs + if (runningSinceMs > 0L) (nowMs - runningSinceMs).coerceAtLeast(0L) else 0L
    fun remainingMs(nowMs: Long): Long = (durationMs - totalElapsedMs(nowMs)).coerceAtLeast(0L)
    fun pause(nowMs: Long) = copy(elapsedMs = totalElapsedMs(nowMs), runningSinceMs = 0L)
    fun resume(nowMs: Long) = if (isCompleted || runningSinceMs > 0L) this else copy(runningSinceMs = nowMs)
    fun finish(at: String, nowMs: Long) = if (isCompleted) this else pause(nowMs).copy(completedAt = at, updatedAt = at)
}

enum class StudyFilter(val label: String) {
    RANDOM("Random"), UNANSWERED("Unanswered"), INCORRECT("Incorrect"), MARKED("Marked"), ALL("All")
}

data class StudyProgress(
    val answeredIds: Set<Int> = emptySet(),
    val incorrectIds: Set<Int> = emptySet(),
    val markedIds: Set<Int> = emptySet(),
    /** Preserved historic usage has no reliable answer/correctness information. */
    val legacyUsedIds: Set<Int> = emptySet(),
    val unqualifiedMarkCount: Int = 0,
)

fun filterStudyIds(ids: List<Int>, filter: StudyFilter, progress: StudyProgress): List<Int> = ids.filter {
    when (filter) {
        StudyFilter.RANDOM, StudyFilter.ALL -> true
        StudyFilter.UNANSWERED -> it !in progress.answeredIds
        StudyFilter.INCORRECT -> it in progress.incorrectIds
        StudyFilter.MARKED -> it in progress.markedIds
    }
}

/** Reject unavailable quantities instead of silently creating a different block. */
fun requestedStudyCount(raw: String, all: Boolean, eligible: Int): Int? =
    (if (all) eligible else raw.trim().toIntOrNull())?.takeIf { it > 0 && it <= eligible }

fun phoneStudyBankKey(key: String): String = when (key) {
    "amboss1" -> "amboss-step1"
    "amboss2" -> "amboss-step2"
    "amboss3" -> "amboss-step3"
    else -> key
}
