package com.medos.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.*
import com.medos.mobile.saveMedOsFile
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.QBANK_INSTALL_HINT
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Muted(t: String, m: Modifier = Modifier) =
    Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

private data class WrongEntry(val bank: QuizBank, val question: QuizQuestion)

/**
 * Every question the user got wrong, with the option they actually picked, the correct option and
 * the source explanation. "Redo only these" feeds the same questions into the normal player as a
 * filtered block, so a second pass really does test just the misses. Clearing removes only the
 * wrong records; correct history and every other bank stay untouched.
 */
@Composable
fun IncorrectQuestionsScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val x = Med.extras
    val cs = MaterialTheme.colorScheme
    val progress = data.quizProgress
    val rd = LocalRepoData.current
    val banks = rd.quizBanks
    var filterBank by rememberSaveable { mutableIntStateOf(-1) } // -1 = all banks
    var confirmClear by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var exportNote by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Read the live progress map on every composition. A `remember(banks, revision)` snapshot froze
    // the wrong-id list at first composition, so a newly marked answer never appeared here while
    // the Q-Bank counter (which reads the live map) showed it — the mismatch the user reported.
    val wrongPairs = progress.allWrongIds()
    val wrongByBank = remember(wrongPairs, banks) {
        wrongPairs.groupBy({ it.first }, { it.second })
            .mapNotNull { (bankId, ids) -> banks.firstOrNull { it.id == bankId }?.let { it to ids } }
            .toMap()
    }
    val orphaned = wrongPairs.count { (bankId, _) -> banks.none { it.id == bankId } }
    // Wait for the bank list before reading questions. With an empty bank snapshot this screen used
    // to show "No incorrect answers saved" for a second, then quietly fill in once packs finished
    // loading — the async mismatch the user saw against the live Q-Bank counter.
    val ready = rd.loaded || banks.isNotEmpty()
    var entries by remember { mutableStateOf<List<WrongEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(repo, wrongByBank, ready) {
        if (!ready) {
            entries = emptyList()
            loading = true
            return@LaunchedEffect
        }
        loading = true
        val loaded = withContext(Dispatchers.IO) {
            val out = mutableListOf<WrongEntry>()
            for ((bank, ids) in wrongByBank) {
                val wanted = ids.toSet()
                repo.quizQuestions(bank.id, null, null, Int.MAX_VALUE)
                    .filter { it.id in wanted }
                    .forEach { out += WrongEntry(bank, it) }
            }
            out
        }
        entries = loaded
        loading = false
    }
    LaunchedEffect(wrongByBank) {
        if (filterBank != -1 && wrongByBank.none { it.key.id == filterBank }) filterBank = -1
    }
    val shown = if (filterBank == -1) entries else entries.filter { it.bank.id == filterBank }
    // Accuracy across the banks currently in scope, from the live progress counters.
    val scopeBanks = if (filterBank == -1) banks else banks.filter { it.id == filterBank }
    val answeredTotal = scopeBanks.sumOf { progress.answered(it.id) }
    val correctTotal = scopeBanks.sumOf { progress.correct(it.id) }
    val accuracy = if (answeredTotal == 0) 0 else correctTotal * 100 / answeredTotal

    fun redoOne(entry: WrongEntry) {
        data.activeQuizBankId = entry.bank.id
        data.activeQuizSubjectId = null
        data.activeQuizSystemId = null
        data.activeQuizQuestionId = null
        data.quizMixedSubjectIds = emptySet()
        data.quizRedoIds = listOf(entry.question.id)
        onOpen("question")
    }

    fun exportWrong() {
        exporting = true
        scope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching {
                    val stamp = exportStamp() + "-wrong"
                    var files = 0
                    var cards = 0
                    for ((bank, group) in shown.groupBy { it.bank }) {
                        val questions = group.map { it.question }
                        val deck = AnkiExport.build(bank.name, questions, stamp, onlyIds = questions.map { it.id }.toSet())
                        if (deck.noteCount == 0) continue
                        if (saveMedOsFile(deck.fileName, deck.text) != null) {
                            files++
                            cards += deck.noteCount
                        }
                    }
                    if (files == 0) "Nothing was written. Check storage access for the MedOs folder."
                    else "Saved $files wrong-answer deck${if (files == 1) "" else "s"} · $cards cards to the MedOs folder"
                }.getOrElse { "Export failed: ${it.message ?: "unknown error"}" }
            }
            exportNote = message
            data.log(LogLevel.Info, "Q-Bank", "Wrong-answer export · $message")
            exporting = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = listPadding(main = false, bottomBar = true),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                ScreenHeader(
                    "Incorrect answers",
                    when {
                        loading -> "Reading saved answers…"
                        entries.isEmpty() -> "Nothing to review yet"
                        else -> "${shown.size} question${if (shown.size == 1) "" else "s"} to review · $accuracy% accuracy"
                    },
                    onBack,
                ) {
                    TabBadge()
                    if (shown.isNotEmpty()) IconButton({ exportWrong() }, enabled = !exporting) {
                        Icon(Icons.Rounded.Download, "Export these wrong answers to Anki", tint = x.green.fg)
                    }
                    if (entries.isNotEmpty()) IconButton({ confirmClear = true }) {
                        Icon(Icons.Rounded.DeleteSweep, "Clear incorrect answers", tint = x.rose.fg)
                    }
                }
            }
            exportNote?.let { item { Muted(it, Modifier.padding(horizontal = 16.dp)) } }
            if (answeredTotal > 0) {
                item {
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Accuracy", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                Text("$accuracy%", style = MaterialTheme.typography.headlineSmall, color = x.green.fg, fontWeight = FontWeight.Bold)
                            }
                            MedProgress(accuracy / 100f, color = x.green.fg)
                            Muted("$answeredTotal answered · $correctTotal correct · ${answeredTotal - correctTotal} wrong")
                        }
                    }
                }
            }
            if (entries.isNotEmpty()) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ exportWrong() }, Modifier.weight(1f), enabled = !exporting) {
                            Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (exporting) "Exporting…" else "Export Anki")
                        }
                        OutlinedButton({ confirmClear = true }, Modifier.weight(1f)) {
                            Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(18.dp), tint = x.rose.fg)
                            Spacer(Modifier.width(6.dp))
                            Text("Clear wrong", color = x.rose.fg)
                        }
                    }
                }
            }
            if (entries.isEmpty()) {
                item {
                    MedCard {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (loading) "Loading incorrect answers" else "No incorrect answers saved",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (loading) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            } else {
                                Muted("Questions you answer incorrectly in any Q-Bank pack collect here with your answer, the correct one and the source explanation. $QBANK_INSTALL_HINT")
                                MedButton("Browse Q-Bank", { onOpen("qbank") }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Quiz)
                            }
                        }
                    }
                }
                if (orphaned > 0) item {
                    Muted("$orphaned saved answer${if (orphaned == 1) "" else "s"} belong to a Q-bank pack that is no longer installed, so the question text cannot be shown.")
                }
            } else {
                if (wrongByBank.size > 1) {
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                val on = filterBank == -1
                                FilterChip(
                                    selected = on, onClick = { filterBank = -1 },
                                    label = { Text("All banks · ${entries.size}") },
                                )
                            }
                            wrongByBank.keys.sortedBy { it.name }.forEach { bank ->
                                item {
                                    val on = filterBank == bank.id
                                    FilterChip(
                                        selected = on, onClick = { filterBank = bank.id },
                                        label = { Text(bank.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    )
                                }
                            }
                        }
                    }
                }
                items(shown.size) { i -> WrongCard(shown[i], progress) { redoOne(shown[i]) } }
            }
            if (orphaned > 0 && entries.isNotEmpty()) item {
                Muted("$orphaned saved answer${if (orphaned == 1) "" else "s"} belong to a Q-bank pack that is no longer installed and cannot be shown here.")
            }
            item { Muted("Answers, explanations and references are verbatim source rows. Verify against current guidelines before clinical use.") }
        }
        if (shown.isNotEmpty()) {
            BottomActions(Modifier.align(Alignment.BottomCenter)) {
                MedButton(
                    "Redo ${shown.size} wrong answer${if (shown.size == 1) "" else "s"} · ${if (filterBank == -1) "all banks" else banks.firstOrNull { it.id == filterBank }?.name ?: "bank"}",
                    {
                        val bankId = if (filterBank == -1) (shown.firstOrNull()?.bank?.id) else filterBank
                        if (bankId != null) {
                            data.activeQuizBankId = bankId
                            data.activeQuizSubjectId = null
                            data.activeQuizSystemId = null
                            data.activeQuizQuestionId = null
                            data.quizMixedSubjectIds = emptySet()
                            data.quizRedoIds = shown.filter { it.bank.id == bankId }.map { it.question.id }
                            onOpen("question")
                        }
                    },
                    Modifier.fillMaxWidth(), primary = true, icon = Icons.Rounded.Replay,
                )
            }
        }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear incorrect answers?") },
        text = {
            Text(
                "Removes all ${progress.allWrongIds().size} wrong-answer record${if (progress.allWrongIds().size == 1) "" else "s"} " +
                    "(${shown.size} shown here) on this device. Correct answers in the same bank stay in your progress.",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                progress.clearWrong()
                filterBank = -1
                confirmClear = false
            }) { Text("Clear", color = x.rose.fg) }
        },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel") } },
    )
}

@Composable
private fun WrongCard(entry: WrongEntry, progress: QuizProgress, onRedo: () -> Unit) {
    val x = Med.extras
    val cs = MaterialTheme.colorScheme
    val q = entry.question
    var showExplanation by remember { mutableStateOf(false) }
    var showRefs by remember { mutableStateOf(false) }
    val pickedId = progress.choice(entry.bank.id, q.id)
    val picked = pickedId?.let { id -> q.answers.firstOrNull { it.answerId == id }?.text }
    val correct = q.answers.firstOrNull { it.answerId == q.correctAnswerId }?.text.orEmpty()
        .ifBlank { "Not available in this pack" }
    MedCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(entry.bank.name, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                StatusBadge("Incorrect", x.rose.fg, x.rose.bg)
            }
            val locator = "incorrect:${entry.bank.id}:${q.id}"
            LongPressText(q.prompt, style = MaterialTheme.typography.bodyLarge,
                source = "Question", locator = locator)
            AnswerLine("Your answer", picked ?: "Not recorded", x.rose, cs)
            AnswerLine("Correct answer", correct, x.green, cs)
            // Source explanation and references stay collapsed behind chips so one miss does not
            // push every other card off screen. Nothing here is generated — both are verbatim rows.
            if (q.explanation.isNotBlank()) {
                FilterChip(
                    selected = showExplanation,
                    onClick = { showExplanation = !showExplanation },
                    label = { Text(if (showExplanation) "Hide explanation" else "Show explanation") },
                    leadingIcon = { Icon(Icons.Rounded.Description, null, Modifier.size(16.dp)) },
                )
                if (showExplanation) {
                    LongPressText(q.explanation,
                        style = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurfaceVariant),
                        source = "Explanation", locator = locator)
                }
            }
            if (q.refs.isNotEmpty()) {
                FilterChip(
                    selected = showRefs,
                    onClick = { showRefs = !showRefs },
                    label = { Text("References (${q.refs.size})") },
                    leadingIcon = { Icon(Icons.Rounded.MenuBook, null, Modifier.size(16.dp)) },
                )
                if (showRefs) {
                    Text(q.refs.joinToString("\n") { it.title }, style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant)
                }
            }
            TextButton(onClick = onRedo, modifier = Modifier.padding(0.dp)) {
                Icon(Icons.Rounded.Replay, null, Modifier.size(16.dp), tint = x.rose.fg)
                Spacer(Modifier.width(6.dp))
                Text("Redo this", color = x.rose.fg)
            }
        }
    }
}

@Composable
private fun AnswerLine(label: String, value: String, tone: com.medos.mobile.ui.theme.Tone, cs: ColorScheme) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(tone.bg).border(1.dp, tone.fg.copy(alpha = 0.35f), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = tone.fg)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface,
            maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}
