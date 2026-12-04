package com.example.myapplication.ui

import com.example.myapplication.data.QbankBankInfo
import com.example.myapplication.data.StudyFilter
import com.example.myapplication.data.StudyProgress
import kotlin.math.roundToInt

/**
 * Android-free presentation state for the question-bank screen.
 *
 * The screen owns sessions, SQLite and coroutines; these helpers only turn plain counts into the
 * labels, progress and disabled reasons the UI shows. Keeping them here means the rules can be
 * unit-tested on the host JVM without Compose or a device.
 */

internal const val QbankDefaultBlockSize = 40

internal data class QbankFamilyGroup(
    val id: String,
    val label: String,
    val banks: List<QbankBankInfo>,
) {
    val availableCount: Int get() = banks.count { it.available }
    val questionCount: Int get() = banks.sumOf { it.questionCount.coerceAtLeast(0) }
}

internal fun qbankFamilyId(bankId: String): String {
    val key = bankId.trim().lowercase()
    if (key.isEmpty()) return "bank"
    return if ('-' in key) key.substringBefore('-') else key
}

private val QBANK_FAMILY_STOP_WORDS = setOf("step", "part", "block", "the")
private val QBANK_CHILD_QUALIFIERS = setOf("step", "part", "block")

/**
 * Family word for a bank, or null when the label has no usable first word.
 * Pure and data-driven: no exam or product name appears here.
 */
internal fun qbankFamilyWord(bank: QbankBankInfo): String? {
    val label = bank.label.trim()
    if (label.isEmpty()) return null
    val normalizedLabel = label.lowercase().filter(Char::isLetterOrDigit)
    val normalizedId = bank.id.trim().lowercase().filter(Char::isLetterOrDigit)
    // Only a one-token label can be "merely the id in another casing" (e.g. the test
    // default `bank("amboss-step2")`). A real pack label such as "FCPS Pathology" also
    // normalises to its id, but it is still a label worth grouping on.
    if (!label.contains(Regex("\\s")) && normalizedLabel == normalizedId) return null
    val first = label.split(Regex("\\s+")).first()
    val word = first.lowercase().filter(Char::isLetterOrDigit)
    return word.takeIf { it.length >= 2 && it !in QBANK_FAMILY_STOP_WORDS }
}

/** Family key per bank id; banks sharing a usable first word share a key. */
internal fun qbankFamilyIds(banks: List<QbankBankInfo>): Map<String, String> {
    val byWord = banks.groupBy(::qbankFamilyWord)
    return buildMap {
        byWord.forEach { (word, members) ->
            val shared = word != null && members.size > 1
            members.forEach { bank ->
                put(bank.id, if (shared) word else qbankFamilyId(bank.id))
            }
        }
    }
}

/** Row label inside a family card; the full label stays for accessibility. */
internal fun qbankChildLabel(label: String, familyLabel: String): String {
    val full = label.trim()
    var child = full
    if (familyLabel.isNotBlank() && child.startsWith(familyLabel, ignoreCase = true)) {
        child = child.substring(familyLabel.length)
            .trimStart(' ', '-', '_', ':', '/', '|', '·')
    }
    val withoutFamily = child.ifEmpty { full }
    val token = withoutFamily.split(Regex("\\s+")).first()
    val withoutQualifier =
        if (token.lowercase() in QBANK_CHILD_QUALIFIERS && token.length < withoutFamily.length) {
            withoutFamily.substring(token.length)
                .trimStart(' ', '-', '_', ':', '/', '|', '·')
        } else withoutFamily
    return withoutQualifier.takeIf { it.length >= 2 }
        ?: withoutFamily.takeIf { it.length >= 2 }
        ?: full
}

/** Bank detail should open directly when a family contains exactly one bank. */
internal fun qbankSingleBankId(banks: List<QbankBankInfo>): String? =
    banks.singleOrNull()?.id

/** Where back goes from a bank detail that was reached through a family. */
internal enum class QbankBackTarget { Home, Family }

/**
 * Back from a one-bank family returns to the QBank home; a multi-bank family keeps its
 * bank list, so back never lands on a one-item card.
 */
internal fun qbankBackTarget(familyBankCount: Int): QbankBackTarget =
    if (familyBankCount <= 1) QbankBackTarget.Home else QbankBackTarget.Family

/**
 * Auto-open only when the whole catalog has exactly one available bank and nothing else
 * is in flight. Returns the bank id to open, or null.
 */
internal fun qbankAutoOpenBankId(
    banks: List<QbankBankInfo>,
    hasActiveSession: Boolean,
    hasHistory: Boolean,
    hasPendingDeepLink: Boolean,
    alreadyAutoOpened: Boolean,
): String? {
    if (alreadyAutoOpened || hasActiveSession || hasHistory || hasPendingDeepLink) return null
    val available = banks.filter { it.available }
    return available.singleOrNull()?.id
}

internal data class QbankDotWindow(
    val startIndex: Int, // 0-based inclusive
    val endIndex: Int, // 0-based exclusive
    val total: Int,
    val current: Int, // 1-based
    val windowed: Boolean,
)

/** All dots up to 20; above 20, a 20-dot window centred on the current question. */
internal fun qbankDotWindow(current: Int, total: Int, window: Int = 20): QbankDotWindow {
    val safeTotal = total.coerceAtLeast(0)
    val safeWindow = window.coerceAtLeast(1)
    val safeCurrent = if (safeTotal == 0) 0 else current.coerceIn(1, safeTotal)
    if (safeTotal <= safeWindow) {
        return QbankDotWindow(0, safeTotal, safeTotal, safeCurrent, windowed = false)
    }
    val half = safeWindow / 2
    val start = (safeCurrent - 1 - half).coerceIn(0, safeTotal - safeWindow)
    return QbankDotWindow(start, start + safeWindow, safeTotal, safeCurrent, windowed = true)
}

internal fun qbankFamilyLabel(familyId: String, banks: List<QbankBankInfo>): String {
    if (banks.isEmpty()) return qbankPrettifyFamilyId(familyId)
    if (banks.size == 1) return banks.first().label
    banks.firstOrNull()?.let(::qbankFamilyWord)?.let { word ->
        if (word == familyId) return banks.first().label.trim().split(Regex("\\s+")).first()
    }
    val common = qbankCommonLabelPrefix(banks.map { it.label })
    if (common.length >= 3) return common
    return qbankPrettifyFamilyId(familyId)
}

internal fun qbankPrettifyFamilyId(familyId: String): String {
    val words = familyId.trim().split(Regex("[^A-Za-z0-9]+")).filter { it.isNotBlank() }
    if (words.isEmpty()) return "Questions"
    return words.joinToString(" ") { word ->
        word.replaceFirstChar { c -> if (c.isLowerCase()) c.titlecase() else c.toString() }
    }
}

internal fun qbankCommonLabelPrefix(labels: List<String>): String {
    val cleaned = labels.map { it.trim() }.filter { it.isNotEmpty() }
    if (cleaned.isEmpty()) return ""
    var prefix = cleaned.first()
    for (label in cleaned.drop(1)) {
        while (prefix.isNotEmpty() && !label.startsWith(prefix, ignoreCase = true)) {
            prefix = prefix.dropLast(1)
        }
    }
    val trimmed = prefix.trimEnd(' ', '-', '_', ':', '/', '|')
    if (trimmed.length < 3) return ""
    val boundary = cleaned.all { label ->
        label.length == trimmed.length || label.getOrNull(trimmed.length)?.let { !it.isLetterOrDigit() } == true
    }
    return if (boundary) trimmed else {
        val wordBoundary = trimmed.lastIndexOf(' ')
        if (wordBoundary >= 3) trimmed.substring(0, wordBoundary).trimEnd() else ""
    }
}

internal fun groupQbankFamilies(banks: List<QbankBankInfo>): List<QbankFamilyGroup> {
    val keys = qbankFamilyIds(banks)
    val grouped = linkedMapOf<String, MutableList<QbankBankInfo>>()
    banks.forEach { bank -> grouped.getOrPut(keys.getValue(bank.id)) { mutableListOf() }.add(bank) }
    return grouped.map { (familyId, members) ->
        val sorted = members.sortedWith(
            compareByDescending<QbankBankInfo> { it.available }
                .thenBy { it.label.lowercase() }
                .thenBy { it.id }
        )
        QbankFamilyGroup(familyId, qbankFamilyLabel(familyId, sorted), sorted)
    }
}

internal fun searchQbankBanks(banks: List<QbankBankInfo>, query: String): List<QbankBankInfo> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return banks
    val keys = qbankFamilyIds(banks)
    val familyLabels = groupQbankFamilies(banks).associate { it.id to it.label.lowercase() }
    return banks.filter { bank ->
        bank.label.lowercase().contains(needle) ||
            bank.id.lowercase().contains(needle) ||
            familyLabels[keys.getValue(bank.id)]?.contains(needle) == true
    }
}

internal fun qbankQuestionCountLabel(count: Int): String {
    val safe = count.coerceAtLeast(0)
    return if (safe == 1) "1 question" else "$safe questions"
}

internal fun qbankBankCountLabel(count: Int): String {
    val safe = count.coerceAtLeast(0)
    return if (safe == 1) "1 bank" else "$safe banks"
}

internal fun qbankHomeSubtitle(banks: List<QbankBankInfo>): String {
    val installed = banks.filter { it.available }
    if (installed.isEmpty()) return "No questions installed"
    val questions = installed.sumOf { it.questionCount.coerceAtLeast(0) }
    return "$questions questions across ${qbankBankCountLabel(installed.size)}"
}

internal fun qbankSelectedIdsLabel(selected: Int, total: Int): String {
    val safeTotal = total.coerceAtLeast(0)
    val safeSelected = selected.coerceIn(0, safeTotal)
    return "$safeSelected of $safeTotal selected"
}

internal fun qbankMatchingLabel(eligible: Int, total: Int): String {
    val safeTotal = total.coerceAtLeast(0)
    val safeEligible = eligible.coerceIn(0, safeTotal)
    return "$safeEligible of $safeTotal matching questions"
}

internal fun qbankEmptyPrompt(filter: StudyFilter, topicsSelected: Boolean): String = when {
    filter == StudyFilter.UNANSWERED -> "Nothing is unanswered here. Try All or Incorrect."
    filter == StudyFilter.INCORRECT -> "Nothing is marked incorrect yet. Try Unanswered or All."
    filter == StudyFilter.MARKED -> "Nothing is marked yet. Try Unanswered or All."
    topicsSelected -> "No questions match these topics. Clear a topic or try All."
    else -> "No questions match this selection. Try another filter."
}

internal data class QbankStats(
    val questions: Int,
    val used: Int,
    val correct: Int,
    val usedFraction: Float,
) {
    val usedPercent: Int
        get() = if (questions == 0) 0 else ((used * 100f) / questions).roundToInt()
}

internal fun qbankStats(questionCount: Int, progress: StudyProgress): QbankStats {
    val total = questionCount.coerceAtLeast(0)
    val answered = progress.answeredIds.size.coerceAtLeast(0)
    val used = (answered + progress.legacyUsedIds.size).coerceIn(0, total)
    val correct = (answered - progress.incorrectIds.size).coerceIn(0, answered)
    val fraction = if (total == 0) 0f else (used.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    return QbankStats(total, used, correct, fraction)
}

internal data class QbankBankRowState(
    val title: String,
    val countLabel: String,
    val subtitle: String,
    val enabled: Boolean,
    val showProgress: Boolean,
    val usedFraction: Float,
    val progressLabel: String?,
)

internal fun qbankBankRowState(
    bank: QbankBankInfo,
    progress: StudyProgress,
    progressBank: String,
): QbankBankRowState {
    val total = bank.questionCount.coerceAtLeast(0)
    val answered = progress.answeredIds.size.coerceAtLeast(0)
    val used = (answered + progress.legacyUsedIds.size).coerceIn(0, total)
    val correct = (answered - progress.incorrectIds.size).coerceIn(0, answered)
    val percent = if (answered == 0) null else ((correct * 100f) / answered).roundToInt()
    val show = bank.available && bank.id == progressBank && used > 0
    val label = when {
        !show -> null
        percent != null -> "$used used · $percent% correct"
        else -> "$used used · legacy usage"
    }
    return QbankBankRowState(
        title = bank.label,
        countLabel = qbankQuestionCountLabel(total),
        subtitle = if (bank.available) qbankQuestionCountLabel(total)
        else "Not installed — import the pack in Storage",
        enabled = bank.available,
        showProgress = show,
        usedFraction = if (total == 0) 0f else (used.toFloat() / total).coerceIn(0f, 1f),
        progressLabel = label,
    )
}

internal fun qbankClampCount(count: Int, eligible: Int): Int = when {
    eligible <= 0 -> 0
    count <= 0 -> eligible.coerceAtMost(QbankDefaultBlockSize)
    else -> count.coerceIn(1, eligible)
}

internal fun qbankStepValue(raw: String, eligible: Int): Int? {
    if (eligible <= 0) return null
    val parsed = raw.trim().toIntOrNull() ?: return null
    if (parsed <= 0) return null
    return parsed.coerceAtMost(eligible)
}

internal fun countStep(current: Int, eligible: Int, delta: Int, step: Int = 10): Int {
    if (eligible <= 0) return 0
    val base = current.coerceIn(1, eligible)
    if (delta == 0 || step == 0) return base
    return (base + delta * step).coerceIn(1, eligible)
}

internal data class QbankHeaderState(
    /** "Question 3 of 20", "Review 2 of 8" or "Review" when there is nothing to review. */
    val position: String,
    /** Timer, tutor answered-count or the review score line. */
    val detail: String,
    /** 0f..1f for the progress bar, or null when the block has no visible questions. */
    val fraction: Float?,
    val reviewing: Boolean,
)

internal fun qbankHeaderState(
    questionNumber: Int,
    totalQuestions: Int,
    reviewing: Boolean,
    answeredCount: Int,
    correctCount: Int,
    remainingSeconds: Int? = null,
): QbankHeaderState {
    val total = totalQuestions.coerceAtLeast(0)
    val number = if (total == 0) 0 else questionNumber.coerceIn(1, total)
    val position = when {
        total == 0 -> "Review"
        reviewing -> "Review $number of $total"
        else -> "Question $number of $total"
    }
    val detail = when {
        total == 0 -> "Nothing answered"
        reviewing -> "$correctCount correct · $answeredCount answered"
        remainingSeconds != null -> formatQbankClock(remainingSeconds)
        else -> "Tutor · $answeredCount answered"
    }
    val fraction = if (total == 0) null else number.toFloat() / total.toFloat()
    return QbankHeaderState(position, detail, fraction, reviewing)
}

internal fun formatQbankClock(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    return "%d:%02d".format(safe / 60, safe % 60)
}

internal data class QbankStartState(
    val enabled: Boolean,
    val label: String,
    /** Plain explanation shown while the start action is unavailable. */
    val reason: String?,
)

internal fun qbankStartState(count: Int?, eligible: Int, busy: Boolean): QbankStartState = when {
    busy -> QbankStartState(false, "Start block", "Checking matching questions…")
    eligible <= 0 -> QbankStartState(false, "Start block", "No questions match this selection")
    count == null || count <= 0 -> QbankStartState(
        false,
        "Start block",
        "Choose between 1 and $eligible questions",
    )
    count > eligible -> QbankStartState(
        false,
        "Start block",
        "Choose between 1 and $eligible questions",
    )
    else -> QbankStartState(true, "Start $count questions", null)
}

internal enum class QbankPrimaryAction { Submit, Next, Finish }

internal data class QbankQuizActionState(
    val previousEnabled: Boolean,
    val primaryAction: QbankPrimaryAction,
    val primaryLabel: String,
    val primaryEnabled: Boolean,
    /** Plain explanation shown while the primary action is unavailable. */
    val primaryReason: String?,
    val skipVisible: Boolean,
)

internal fun qbankQuizActionState(
    submitted: Boolean,
    selected: Boolean,
    submitting: Boolean,
    questionNumber: Int,
    totalQuestions: Int,
    readOnly: Boolean,
): QbankQuizActionState {
    val primaryAction = when {
        !submitted -> QbankPrimaryAction.Submit
        questionNumber >= totalQuestions.coerceAtLeast(1) -> QbankPrimaryAction.Finish
        else -> QbankPrimaryAction.Next
    }
    val primaryLabel = when (primaryAction) {
        QbankPrimaryAction.Submit -> "Submit"
        QbankPrimaryAction.Finish -> "Finish"
        QbankPrimaryAction.Next -> "Next"
    }
    val reason = when {
        submitting -> "Saving your answer…"
        !submitted && !selected -> "Select an answer first"
        readOnly && submitted -> null
        else -> null
    }
    return QbankQuizActionState(
        previousEnabled = questionNumber > 1 && !submitting,
        primaryAction = primaryAction,
        primaryLabel = primaryLabel,
        primaryEnabled = !submitting && (submitted || selected),
        primaryReason = reason,
        skipVisible = !submitted,
    )
}

internal data class QbankAnswerState(
    val correct: Boolean,
    val selected: Boolean,
    /** Revealed correctness may only be true when feedback is allowed. */
    val highlightCorrect: Boolean,
    val highlightWrong: Boolean,
    val description: String,
)

internal fun qbankAnswerState(
    index: Int,
    answerId: Int,
    correctAnswerId: Int,
    selectedAnswerId: Int?,
    revealed: Boolean,
): QbankAnswerState {
    val selected = answerId == selectedAnswerId
    val correct = answerId == correctAnswerId
    val letter = if (index in 0..25) ('A' + index).toString() else "?"
    val description = buildString {
        append("Choice ")
        append(letter)
        if (selected) append(", selected")
        if (revealed && correct) append(", correct answer")
    }
    return QbankAnswerState(
        correct = correct,
        selected = selected,
        highlightCorrect = revealed && correct,
        highlightWrong = revealed && selected && !correct,
        description = description,
    )
}

internal data class QbankResultState(
    val percent: Int,
    val headline: String,
    val detail: String,
)

internal fun qbankResultState(
    totalQuestions: Int,
    answeredCount: Int,
    correctCount: Int,
): QbankResultState {
    val total = totalQuestions.coerceAtLeast(0)
    val answered = answeredCount.coerceIn(0, total)
    val correct = correctCount.coerceIn(0, answered)
    val percent = if (answered == 0) 0 else ((correct * 100f) / answered).roundToInt()
    val headline = if (answered == 0) "Nothing to score" else "$percent% correct"
    val unanswered = (total - answered).coerceAtLeast(0)
    val detail = buildString {
        append("$correct of $answered answered correctly")
        if (unanswered > 0) append(" · $unanswered unanswered")
    }
    return QbankResultState(percent, headline, detail)
}
