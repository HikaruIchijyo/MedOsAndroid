package com.medos.mobile.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.*
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.QBANK_INSTALL_HINT
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Flashcards are the spaced-repetition view of questions the user has already answered: due cards
 * come from [QuizProgress], never from a fabricated deck. A correct answer pushes the card out by
 * doubling its interval; a wrong answer (including "Again") is due immediately, so it comes back
 * on the next review. Marking is the same `record()` call the Q-Bank player uses, so the two screens
 * never disagree.
 */
@Composable
fun FlashcardsScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val x = Med.extras
    val progress = data.quizProgress
    val banks = LocalRepoData.current.quizBanks
    var bankFilter by rememberSaveable { mutableIntStateOf(-1) } // -1 = all banks
    var revealed by remember { mutableStateOf(false) }
    var questions by remember { mutableStateOf<List<QuizQuestion>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    // Re-read the live schedule on every composition: recording a card changes `dueIds` immediately.
    val due: List<Pair<Int, Int>> = if (bankFilter == -1) progress.allDueIds() else progress.dueIds(bankFilter).map { bankFilter to it }
    val dueByBank: Map<Int, List<Int>> = due.groupBy({ it.first }, { it.second })

    LaunchedEffect(repo, dueByBank) {
        loading = true
        val loaded = withContext(Dispatchers.IO) {
            val out = mutableListOf<QuizQuestion>()
            for ((bankId, ids) in dueByBank) {
                val wanted = ids.toSet()
                out += repo.quizQuestions(bankId, null, null, Int.MAX_VALUE).filter { it.id in wanted }
            }
            out
        }
        questions = loaded
        loading = false
        revealed = false
    }

    val current = questions.firstOrNull()
    SubScreen("Flashcards", "${due.size} card${if (due.size == 1) "" else "s"} due for review", onBack) {
        item {
            Section("Bank") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChipRow("All banks", bankFilter == -1) { bankFilter = -1 }
                    }
                    items(banks) { b ->
                        FilterChipRow(b.name, bankFilter == b.id) { bankFilter = b.id }
                    }
                }
            }
        }
        when {
            loading -> item { MedCard { Text("Loading due cards…", Modifier.padding(18.dp)) } }
            current == null -> item {
                EmptyState(
                    Icons.Rounded.Layers, x.violet, "Nothing due right now",
                    (if (progress.totalAnswered == 0)
                        "Answer questions in the Q-Bank first; your wrong answers become flashcards here."
                    else "Come back when your cards are due, or answer more questions in the Q-Bank.") +
                        " $QBANK_INSTALL_HINT",
                )
            }
            else -> {
                val bankName = banks.firstOrNull { it.id == due.firstOrNull()?.first }?.name ?: "Q-Bank"
                val correctText = current.answers.firstOrNull { it.answerId == current.correctAnswerId }?.text.orEmpty()
                item {
                    MedCard {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(bankName.uppercase(), style = MaterialTheme.typography.labelSmall, color = x.violet.fg)
                            Text(quizDisplayText(current.prompt), style = MaterialTheme.typography.bodyLarge)
                            if (revealed) {
                                Divider()
                                Text("Answer", style = MaterialTheme.typography.labelMedium, color = x.green.fg)
                                Text(correctText.ifBlank { "No answer text in this pack." }, style = MaterialTheme.typography.bodyLarge)
                                if (current.explanation.isNotBlank()) {
                                    Text(quizDisplayText(current.explanation), style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                if (!revealed) {
                    item { MedButton("Show answer", { revealed = true }, Modifier.fillMaxWidth(), primary = true, icon = Icons.Rounded.Visibility) }
                } else {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MedButton("Again", {
                                progress.record(bankIdFor(due, current.id, banks), current.id, false)
                                questions = questions.drop(1); revealed = false
                            }, Modifier.weight(1f), icon = Icons.Rounded.Replay)
                            MedButton("Got it", {
                                progress.record(bankIdFor(due, current.id, banks), current.id, true)
                                questions = questions.drop(1); revealed = false
                            }, Modifier.weight(1f), primary = true, icon = Icons.Rounded.Check)
                        }
                    }
                }
                item {
                    TextButton(onClick = {
                        val pair = due.firstOrNull { it.second == current.id } ?: return@TextButton
                        onOpen("question:${pair.first}:0:${current.id}")
                    }) { Text("Open full question") }
                }
            }
        }
    }
}

/** The bank a due card belongs to, resolved from the current due list before it changes. */
private fun bankIdFor(due: List<Pair<Int, Int>>, questionId: Int, banks: List<QuizBank>): Int =
    due.firstOrNull { it.second == questionId }?.first
        ?: banks.firstOrNull { it.id != 0 }?.id ?: 0

@Composable
private fun FilterChipRow(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected, onClick, { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) })
}

/**
 * Study statistics computed from the same progress map: attempts, accuracy, streak and a per-bank
 * comparison. No data is invented — a bank with no answers shows a zero bar, not a guess.
 */
@Composable
fun StatsScreen(data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val x = Med.extras
    val progress = data.quizProgress
    val banks = LocalRepoData.current.quizBanks
    val stats = progress.bankStats()
    SubScreen("Study stats", "Progress from your own answers", onBack) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard("Answered", progress.totalAnswered.toString(), x.blue, Modifier.weight(1f))
                StatCard("Accuracy", "${(progress.accuracy * 100).toInt()}%", x.green, Modifier.weight(1f))
                StatCard("Streak", "${progress.streakDays()} d", x.amber, Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard("Due now", progress.allDueIds().size.toString(), x.violet, Modifier.weight(1f))
                StatCard("Banks studied", stats.size.toString(), x.teal, Modifier.weight(1f))
                StatCard("Wrong", (progress.totalAnswered - progress.totalCorrect).toString(), x.rose, Modifier.weight(1f))
            }
        }
        item { SectionLabel("By bank") }
        if (stats.isEmpty()) {
            item {
                EmptyState(
                    Icons.Rounded.BarChart, x.blue, "No answers yet",
                    "Answer questions in the Q-Bank to see your accuracy here. $QBANK_INSTALL_HINT",
                )
            }
        } else items(stats) { (bankId, answered, correct) ->
            val bank = banks.firstOrNull { it.id == bankId }
            val label = bank?.name ?: "Bank $bankId"
            MedCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("$correct/$answered", style = MaterialTheme.typography.labelMedium, color = x.teal.fg)
                    }
                    MedProgress(if (answered == 0) 0f else correct.toFloat() / answered, color = x.green.fg)
                    Text("${(if (answered == 0) 0f else correct.toFloat() / answered * 100).toInt()}% correct",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Section("Study tools") {
                ItemCard(Icons.Rounded.Layers, x.violet, "Flashcards", "Review cards that are due", { onOpen("flashcards") })
                ItemCard(Icons.Rounded.Quiz, x.rose, "Incorrect answers", "Re-do only the questions you missed", { onOpen("incorrect") })
            }
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, tone: Tone, modifier: Modifier = Modifier) {
    MedCard(modifier) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, color = tone.fg)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
