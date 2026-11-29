package com.medos.mobile.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medos.mobile.PlatformBackHandler
import com.medos.mobile.data.*
import com.medos.mobile.data.packs.displayBankTitle
import com.medos.mobile.discoverLibraryFiles
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.QuizQuestionLoads
import com.medos.mobile.ui.questionSnapshotKey
import com.medos.mobile.ui.savedHighlights
import com.medos.mobile.rememberFileOpener
import com.medos.mobile.ui.highlightSaved
import com.medos.mobile.ui.rememberPackImage
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.sheets.SheetPage
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import com.medos.mobile.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlin.math.roundToInt

@Composable
private fun Muted(t: String, m: Modifier = Modifier) = Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun lazyPad(bottomBar: Boolean = false) = listPadding(main = false, bottomBar = bottomBar)

/** First-frame state of a question block: never claim "no questions" before the read finishes. */
private data class QuestionLoad(
    val loading: Boolean,
    val questions: List<QuizQuestion>,
    /** Rows painted from the last confirmed block while the real read is still running. */
    val provisional: Boolean = false,
) {
    val empty: Boolean get() = !loading && questions.isEmpty()

    companion object {
        val Loading = QuestionLoad(true, emptyList())
        val Empty = QuestionLoad(false, emptyList())
        fun provisional(questions: List<QuizQuestion>) = QuestionLoad(true, questions, true)
        fun ready(questions: List<QuizQuestion>) = QuestionLoad(false, questions)
    }
}

private fun mediaLabel(path: String): String = when {
    path.endsWith(".mp4", true) || path.endsWith(".mov", true) || path.endsWith(".webm", true) || path.endsWith(".mkv", true) -> "Video"
    path.endsWith(".mp3", true) || path.endsWith(".m4a", true) || path.endsWith(".wav", true) || path.endsWith(".ogg", true) -> "Audio"
    else -> "Media"
}

/**
 * Figures/media a question references, resolved against files inside the installed pack. Images
 * render inline; audio/video open in the system player. When the source HTML names media the pack
 * did not ship, say so inline rather than showing a silent blank. Nothing is fetched from network.
 */
@Composable
private fun QuestionFigures(images: List<String>, missing: Int = 0) {
    val shown = images.distinct().take(4)
    if (shown.isEmpty() && missing == 0) return
    val openFile = rememberFileOpener()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { path ->
            val bitmap = rememberPackImage(path, 1200)
            if (bitmap != null) {
                Image(
                    bitmap, contentDescription = "Figure from this question",
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Surface(
                    onClick = { openFile(path) },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(mediaLabel(path), style = MaterialTheme.typography.labelLarge)
                            Text(
                                path.substringAfterLast('/'),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        if (missing > 0) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.ImageNotSupported, null, Modifier.size(18.dp), tint = Med.extras.amber.fg)
                Text(
                    "$missing media item${if (missing == 1) "" else "s"} referenced by this question " +
                        "${if (missing == 1) "is" else "are"} not included in this pack.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Med.extras.amber.fg,
                )
            }
        }
    }
}

// ───────── Q-Bank question ─────────
/** Question player over the verbatim questions of the imported Q-bank packs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuestionScreen(
    repo: MedRepository, data: AppData, onBack: () -> Unit,
    onFinished: (Boolean) -> Unit = {},
) {
    val x = Med.extras
    val tone = x.amber
    val rd = LocalRepoData.current
    val bankId = data.activeQuizBankId
    val subjectId = data.activeQuizSubjectId
    val systemId = data.activeQuizSystemId
    val mixedIds = data.quizMixedSubjectIds
    val mixed = mixedIds.isNotEmpty()
    val bank = rd.quizBanks.firstOrNull { it.id == bankId }
    val bankTitle = bank?.let(::displayBankTitle)
    val subjectName = bank?.subjects?.firstOrNull { it.id == subjectId }?.name
    val tutor = data.activeQuizTutor

    var secs by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); secs++ } }

    // Read only this block, on IO. Decrypting the entire bank just to show 40 questions was the
    // 3–5 second wait before the first prompt: the repository now limits both the question rows
    // and the answers/refs it decrypts. The first page is published as soon as it lands, so the
    // player can show a prompt while later pages (or the redo id set) are still being read.
    val redoIds = data.quizRedoIds
    val blockSize = data.activeQuizBlockSize
    // Stable for a block across a provisional paint and its confirmed read, and across a re-import
    // that re-ids the bank. Every side effect below waits for the confirmed read, so a snapshot can
    // never open a tab, log a session or file an answer before the real rows are known.
    val subject = if (mixed) null else bank?.subjects?.firstOrNull { it.id == subjectId }
    val blockKey = questionSnapshotKey(
        bank, subject, bank?.family.orEmpty(), systemId, mixedIds, redoIds, blockSize,
    ).value()
    val loadState by produceState(QuestionLoad.Loading, repo, bankId, blockKey) {
        val mark = Diagnostics.mark()
        var landed = 0
        rd.questionSnapshot(blockKey)?.takeIf { it.isNotEmpty() }?.let {
            value = QuestionLoad.provisional(it)
        }
        val confirmed = ArrayList<QuizQuestion>()
        fun publishPage(page: List<QuizQuestion>) {
            if (page.isEmpty()) return
            if (landed == 0) {
                data.logEvent(
                    Diagnostics.Phase.NAV, "question_first_paint",
                    kv = Diagnostics.sanitizeKv("bank" to bankId, "questions" to (landed + page.size)),
                    durMs = Diagnostics.elapsedMs(mark),
                )
            }
            landed += page.size
            confirmed += page
            // The first confirmed page replaces provisional rows instead of appending to them.
            value = QuestionLoad.ready(confirmed.toList())
        }
        // The read still runs on IO. Pages publish as they land; only a confirmed page may replace
        // the snapshot, and no snapshot is kept unless the read confirms real rows.
        val loaded = when {
            bankId == null -> emptyList()
            redoIds != null -> QuizQuestionLoads.ids(repo, bankId, redoIds.toSet(), ::publishPage)
            else -> QuizQuestionLoads.block(
                repo, bankId,
                subjectId = if (mixed) null else subjectId,
                systemId = systemId,
                subjectIds = mixedIds.takeIf { it.isNotEmpty() },
                blockSize = blockSize,
                onPage = ::publishPage,
            )
        }
        if (loaded.isEmpty()) {
            if (landed == 0) {
                data.logEvent(
                    Diagnostics.Phase.NAV, "question_first_paint",
                    kv = Diagnostics.sanitizeKv("bank" to bankId, "questions" to 0),
                    durMs = Diagnostics.elapsedMs(mark),
                    out = Diagnostics.Out.WARN,
                    reason = if (bankId == null) Diagnostics.Reason.NO_PACK else Diagnostics.Reason.NONE,
                )
            }
            value = QuestionLoad.Empty
        } else {
            value = QuestionLoad.ready(loaded)
            rd.rememberQuestionSnapshot(blockKey, loaded)
        }
    }
    val questions = loadState.questions
    val loadingQuestions = loadState.loading
    val provisionalQuestions = loadState.provisional
    val total = questions.size
    LaunchedEffect(bankId, subjectId, blockKey, questions, loadingQuestions) {
        if (loadingQuestions) return@LaunchedEffect
        if (bankId == null || subjectId == null) {
            data.log(LogLevel.Warn, "Q-Bank", "Opened · no subject selected")
        } else if (questions.isEmpty()) {
            data.log(LogLevel.Warn, "Q-Bank", "Opened · subject $subjectId has no questions · pack may be missing or incomplete")
        } else {
            data.log(LogLevel.Info, "Q-Bank", "Opened · ${bank?.name ?: "bank"} · ${subjectName ?: "subject"} · ${questions.size} questions")
        }
    }
    // State is owned by the block identity, not by the question rows: provisional rows are replaced
    // by confirmed ones a moment later and must never wipe an answer given in the meantime.
    var idx by remember(blockKey) {
        mutableIntStateOf(
            data.activeQuizQuestionId?.let { id -> questions.indexOfFirst { it.id == id } }
                ?.takeIf { it >= 0 } ?: 0
        )
    }
    LaunchedEffect(blockKey, loadingQuestions, total) {
        if (loadingQuestions) return@LaunchedEffect
        if (total > 0 && idx >= total) idx = total - 1
        // A fresh block had no rows to resolve the saved question against when idx was created.
        if (idx == 0) {
            val resume = data.activeQuizQuestionId?.let { id -> questions.indexOfFirst { it.id == id } }
            if (resume != null && resume > 0) idx = resume
        }
    }
    // Answers of this block, kept while moving between questions so Previous shows what you chose.
    val chosen = remember(blockKey) { mutableStateMapOf<Int, Int>() }
    val submitted = remember(blockKey) { mutableStateMapOf<Int, Boolean>() }
    var finished by remember(blockKey) { mutableStateOf(false) }
    // Let the host know whether leaving is still "in progress". A completed block navigates back
    // without the leave-confirmation prompt; an unfinished one still asks.
    LaunchedEffect(finished) { onFinished(finished) }
    val flagged = remember(blockKey) { mutableStateMapOf<Int, Boolean>() }
    val showHint = remember(blockKey) { mutableStateMapOf<Int, Boolean>() }
    val explanationOpen = remember(blockKey) { mutableStateMapOf<Int, Boolean>() }
    var showNavigator by remember(blockKey) { mutableStateOf(false) }

    val q = questions.getOrNull(idx)
    // Peek is a real glossary definition for the question's own topic, never a generated guess.
    val peekDefinition by produceState<String?>(null, repo, q?.sourceId) {
        value = withContext(Dispatchers.IO) {
            q?.sourceId?.takeIf { it.isNotBlank() }?.let(repo::glossaryDefinition)
        }
    }
    LaunchedEffect(bankId, subjectId, q?.id, redoIds, loadingQuestions) {
        if (loadingQuestions) return@LaunchedEffect
        // A redo pass is a temporary filter, not a new session to resume later.
        if (bankId != null && q != null && redoIds == null) data.rememberQuizSession(bankId, subjectId, q.id)
    }
    // The block is a tab, named after its bank and subject, with the first prompt as its preview.
    val tabRoute = if (bankId == null) null else "question:$bankId:${subjectId ?: -1}"
    LaunchedEffect(tabRoute, total, bankTitle, subjectName, loadingQuestions) {
        val route = tabRoute ?: return@LaunchedEffect
        if (loadingQuestions) return@LaunchedEffect
        val first = questions.firstOrNull()?.prompt.orEmpty().replace(Regex("\\s+"), " ").trim().take(170)
        data.openTab(
            OpenTab(
                id = route,
                title = subjectName ?: "Question block",
                subtitle = listOfNotNull(bankTitle, "Q-Bank").joinToString(" · "),
                route = route,
                kind = OpenTab.KIND_QUESTION,
                preview = buildString {
                    append("$total questions")
                    if (first.isNotBlank()) { append(" · "); append(first) }
                },
            ),
        )
    }
    val sel = q?.let { chosen[it.id] }
    val isSubmitted = q?.let { submitted[it.id] == true } ?: false
    val correct = q?.correctAnswerId
    val answeredCount = submitted.size
    val sessionCorrect = submitted.keys.count { id -> questions.firstOrNull { it.id == id }?.correctAnswerId == chosen[id] }
    val last = total == 0 || idx >= total - 1

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(true), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                ScreenHeader(
                    when {
                        finished -> if (mixed) "Mixed · block complete" else "Block complete"
                        redoIds != null -> "Incorrect answers · redo"
                        loadingQuestions && total == 0 -> "Loading questions"
                        total == 0 -> "Question"
                        mixed -> "Mixed · ${idx + 1}/$total"
                        else -> "Question ${idx + 1} of $total"
                    },
                    listOfNotNull(bankTitle,
                        if (mixed) "Mixed · ${mixedIds.size} ${if (mixedIds.size == 1) "subject" else "subjects"}"
                        else subjectName,
                        if (finished) "$sessionCorrect of $answeredCount correct" else null,
                        )
                        .joinToString(" · "),
                    onBack,
                ) {
                    TabBadge()
                    if (!finished) {
                        StatusBadge("${pad2(secs / 60)}:${pad2(secs % 60)}", tone.fg, tone.bg)
                        // Tappable position opens the in-screen navigator sheet — no new route.
                        Box(
                            Modifier.clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                .clickable { showNavigator = true }.padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text("${idx + 1}/$total", style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                        }
                        IconButton({ q?.let { flagged[it.id] = flagged[it.id] != true } }) {
                            val on = q?.let { flagged[it.id] == true } == true
                            Icon(if (on) Icons.Rounded.Flag else Icons.Rounded.OutlinedFlag, "Flag question",
                                tint = if (on) x.rose.fg else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (finished) {
                item {
                    MedCard {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (answeredCount == 0) "No questions answered"
                                else "$sessionCorrect of $answeredCount correct (${sessionCorrect * 100 / answeredCount.coerceAtLeast(1)}%)",
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            MedProgress(
                                if (answeredCount == 0) 0f else sessionCorrect / answeredCount.toFloat(),
                                color = tone.fg,
                            )
                            Muted("Results are saved on this device. Correct answers and explanations are below.")
                        }
                    }
                }
                item { SectionLabel(if (mixed) "Review · Mixed · ${mixedIds.size} subjects" else "Review") }
                itemsIndexed(questions) { i, question ->
                    val picked = chosen[question.id]
                    val right = picked == question.correctAnswerId
                    val correctLetter = question.answers.indexOfFirst { it.answerId == question.correctAnswerId }
                        .let { if (it >= 0) ('A'.code + it).toChar().toString() else "–" }
                    MedCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Q${i + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                StatusBadge(
                                    when {
                                        picked == null -> "Skipped"
                                        right -> "Correct"
                                        else -> "Incorrect"
                                    },
                                    if (right) x.green.fg else x.rose.fg,
                                    if (right) x.green.bg else x.rose.bg,
                                )
                                Spacer(Modifier.weight(1f))
                                Muted("Answer $correctLetter")
                            }
                            Text(question.prompt, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            if (question.explanation.isNotBlank()) {
                                Muted(question.explanation)
                            }
                        }
                    }
                }
            } else {
                item {
                    val segments = minOf(total.coerceAtLeast(1), 40)
                    val filled = if (total == 0) 0 else ((idx + 1) * segments) / total
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        repeat(segments) { i ->
                            Box(
                                Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp))
                                    .background(if (i < filled) tone.fg else MaterialTheme.colorScheme.outlineVariant),
                            )
                        }
                    }
                }
                if (provisionalQuestions) item {
                    Text(
                        "Confirming question block…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (q?.sourceId?.isNotBlank() == true) item {
                    StatusBadge(q.sourceId.orEmpty(), tone.fg, tone.bg)
                }
                if (loadingQuestions && questions.isEmpty()) {
                    item {
                        MedCard {
                            Text("Loading questions…", Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else if (loadState.empty || q == null) {
                    item {
                        MedCard {
                            Text("No question is available for this subject. Go back and choose another one.",
                                Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else {
                    val qlocator = "question:$bankId:$subjectId:${q.id}"
                    item {
                        MedCard {
                            LongPressText(
                                highlightSaved(q.prompt, savedHighlights(data, qlocator), tone.fg),
                                Modifier.padding(16.dp), "Question", MaterialTheme.typography.bodyLarge,
                                locator = qlocator,
                            )
                        }
                    }
                    item { QuestionFigures(q.promptImages, q.missingMedia) }
                    // Peek shows one short definition from the installed glossary for this topic.
                    // With no glossary hit there is no button: nothing is invented for a peek.
                    val hasPeek = !peekDefinition.isNullOrBlank()
                    if (hasPeek) {
                        item {
                            TextButton(
                                onClick = { showHint[q.id] = showHint[q.id] != true },
                                modifier = Modifier.padding(horizontal = 4.dp),
                            ) {
                                Icon(Icons.Rounded.Lightbulb, null, Modifier.size(16.dp), tint = x.amber.fg)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (showHint[q.id] == true) "Hide definition" else "Peek definition",
                                    color = x.amber.fg,
                                )
                            }
                        }
                    }
                    if (hasPeek && showHint[q.id] == true) {
                        item {
                            MedCard {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Icon(Icons.Rounded.Lightbulb, null, Modifier.size(18.dp), tint = x.amber.fg)
                                        Text("Definition", style = MaterialTheme.typography.titleMedium, color = x.amber.fg)
                                    }
                                    LongPressText(
                                        highlightSaved(peekDefinition.orEmpty(), savedHighlights(data, qlocator), x.amber.fg),
                                        source = "Definition", style = MaterialTheme.typography.bodyMedium,
                                        locator = qlocator,
                                    )
                                }
                            }
                        }
                    }
                    itemsIndexed(q.answers) { i, a ->
                        // Timed mode reveals the answer only in the block review; showing the
                        // correct option right after submitting gives the feedback it promises not to.
                        val state = when {
                            !isSubmitted -> if (sel == a.answerId) 1 else 0
                            tutor -> when {
                                a.answerId == correct -> 2
                                sel == a.answerId -> 3
                                else -> 0
                            }
                            else -> if (sel == a.answerId) 1 else 0
                        }
                        OptionCard(
                            ('A'.code + i).toChar().toString(), a.text, state, tone,
                            percentage = if (isSubmitted && tutor) a.correctPercentage else null,
                        ) { if (!isSubmitted) chosen[q.id] = a.answerId }
                    }
                    if (isSubmitted) {
                        if (tutor) {
                            // Wrong answers open their explanation; correct ones stay collapsed until
                            // asked for. The choice is per question and never changes source content.
                            val open = explanationOpen[q.id] ?: (sel != correct)
                            item {
                                MedCard(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(if (sel == correct) "Correct" else "Incorrect",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = if (sel == correct) x.green.fg else x.rose.fg)
                                        TextButton(onClick = { explanationOpen[q.id] = !open }, modifier = Modifier.padding(0.dp)) {
                                            Text(if (open) "Hide explanation" else "Show explanation")
                                        }
                                        if (open) {
                                            LongPressText(
                                                highlightSaved(
                                                    if (q.explanation.isNotBlank()) q.explanation
                                                    else "This question has no explanation in the installed pack.",
                                                    savedHighlights(data, qlocator), tone.fg,
                                                ),
                                                source = "Explanation",
                                                style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                                                locator = qlocator,
                                            )
                                            if (q.explanationImages.isNotEmpty()) {
                                                QuestionFigures(q.explanationImages)
                                            }
                                        }
                                    }
                                }
                            }
                            if (q.refs.isNotEmpty()) item { SectionLabel("References") }
                            items(q.refs) { r ->
                                MedCard {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(r.title, style = MaterialTheme.typography.labelMedium)
                                        if (!r.link.isNullOrBlank()) Muted(r.link)
                                    }
                                }
                            }
                        } else {
                            item {
                                MedCard {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Answer recorded", style = MaterialTheme.typography.titleMedium)
                                        Muted("Timed mode hides the explanation until the block is finished.")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        BottomActions(Modifier.align(Alignment.BottomCenter)) {
            if (finished) {
                MedButton("Start again", {
                    chosen.clear(); submitted.clear(); finished = false; idx = 0; secs = 0
                }, Modifier.weight(1f))
                MedButton("Back to subjects", {
                    data.quizRedoIds = null
                    onBack()
                }, Modifier.weight(1f), primary = true)
            } else {
                MedButton("Previous", { if (idx > 0) idx-- }, Modifier.weight(1f), enabled = idx > 0)
                if (!isSubmitted) {
                    MedButton("Submit answer", {
                        if (q != null && sel != null) {
                            submitted[q.id] = true
                            val right = sel == q.correctAnswerId
                            // Never file an answer under bank 0: the Incorrect-answers screen only
                            // scans real banks, so such a row would be invisible everywhere.
                            if (bankId != null) data.quizProgress.record(bankId, q.id, right, sel)
                            data.log(LogLevel.Info, "Q-Bank", "Q${idx + 1} answered ${if (right) "correctly" else "incorrectly"}")
                        }
                    }, Modifier.weight(2f), primary = true, enabled = sel != null)
                } else {
                    MedButton(
                        if (last) "Finish block" else "Next (${idx + 2}/$total)",
                        { if (last) finished = true else idx++ },
                        Modifier.weight(2f), primary = true,
                    )
                }
            }
        }
        // In-screen question navigator. A tap jumps straight to a question; its number is tinted by
        // that question's state. This is a sheet inside the same route, never a new screen/feature.
        if (showNavigator) {
            ModalBottomSheet(
                onDismissRequest = { showNavigator = false },
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("Questions", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        LegendDot(x.green.fg, "Correct")
                        LegendDot(x.rose.fg, "Incorrect")
                        LegendDot(x.amber.fg, "Flagged")
                        LegendDot(MaterialTheme.colorScheme.outline, "Unanswered")
                    }
                    questions.mapIndexed { i, question -> i to question }.chunked(6).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (i, question) ->
                                val picked = chosen[question.id]
                                val submittedQ = submitted[question.id] == true
                                val isCorrect = submittedQ && picked == question.correctAnswerId
                                val isWrong = submittedQ && picked != null && picked != question.correctAnswerId
                                val isFlagged = flagged[question.id] == true
                                val bg = when {
                                    i == idx -> tone.fg
                                    isCorrect -> x.green.fg
                                    isWrong -> x.rose.fg
                                    isFlagged -> x.amber.fg
                                    else -> Color.Transparent
                                }
                                val fg = if (bg == Color.Transparent) MaterialTheme.colorScheme.onSurface
                                    else if (bg.luminance() > 0.5f) Color(0xFF0B1214) else Color.White
                                Box(
                                    Modifier.size(42.dp).clip(RoundedCornerShape(12.dp))
                                        .background(bg)
                                        .border(1.dp, if (i == idx) tone.fg else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                        .clickable { idx = i; showNavigator = false },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = fg, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun OptionCard(letter: String, text: String, state: Int, tone: Tone, percentage: Int? = null, onClick: () -> Unit) {
    // state: 0 idle, 1 selected, 2 correct, 3 wrong
    val cs = MaterialTheme.colorScheme
    val x = Med.extras
    val shape = MaterialTheme.shapes.large
    val accent = when (state) { 1 -> tone.fg; 2 -> x.green.fg; 3 -> x.rose.fg; else -> cs.outlineVariant }
    val on = state != 0
    val badge = RoundedCornerShape(9.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (on) accent.copy(alpha = 0.14f) else cs.surfaceContainerLow)
            .border(if (on) 1.5.dp else 1.dp, accent, shape).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(28.dp).clip(badge).background(if (on) accent else Color.Transparent).border(1.dp, accent, badge), contentAlignment = Alignment.Center) {
            val onAccent = if (accent.luminance() > 0.5f) Color(0xFF0B1214) else Color.White
            Text(letter, style = MaterialTheme.typography.labelLarge, color = if (on) onAccent else cs.onSurfaceVariant)
        }
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
        if (percentage != null) {
            Text("$percentage%", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        }
        when (state) {
            2 -> Icon(Icons.Rounded.CheckCircle, "Correct answer", Modifier.size(20.dp), tint = x.green.fg)
            3 -> Icon(Icons.Rounded.Cancel, "Incorrect answer", Modifier.size(20.dp), tint = x.rose.fg)
        }
    }
}

// ───────── Topic reader (dock, no nav bar) ─────────
/**
 * LazyColumn item index of a section's body in ReaderScreen: header (0), title (1),
 * document switcher (2), highlight field (3), then heading+body pairs. Section 0 has
 * no heading, so its body is item 4; each later section's body is 4 + 2*k.
 */
fun readerSectionItemIndex(k: Int): Int = 4 + 2 * k

/** The first real lines of a document, for its tab card: whitespace collapsed, never empty. */
private fun readerPreview(doc: ReaderDocument): String =
    doc.sections.asSequence().map { it.body }.firstOrNull { it.isNotBlank() }.orEmpty()
        .replace(Regex("\\s+"), " ").trim().take(220)

/**
 * Figures/media referenced by an article's own HTML, resolved to files inside the installed pack.
 * They live inside the section's body item so the outline's item-index jumps stay correct.
 */
@Composable
private fun ReaderFigures(paths: List<String>) {
    if (paths.isEmpty()) return
    val openFile = rememberFileOpener()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        paths.take(6).forEach { path ->
            val bitmap = rememberPackImage(path, 1600)
            if (bitmap != null) {
                Image(
                    bitmap, contentDescription = "Figure from this article",
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Surface(
                    onClick = { openFile(path) },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(mediaLabel(path), style = MaterialTheme.typography.labelLarge)
                            Text(
                                path.substringAfterLast('/'),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ReaderScreen(data: AppData, settings: AppSettings, vm: AppViewModel, repo: MedRepository, onSheet: (SheetPage) -> Unit, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val reader = data.reader
    val amber = Med.extras.amber.fg
    val scale = settings.readerScale
    val family = when (settings.readerFont) { ReaderFont.Sans -> FontFamily.Default; ReaderFont.Serif -> FontFamily.Serif; ReaderFont.Mono -> FontFamily.Monospace }
    val body = (15f * scale).sp; val line = (24f * scale).sp
    val list = rememberLazyListState()
    // Article bodies come from the imported packs; the list is only headers, the body loads on demand.
    val rd = LocalRepoData.current
    val docs = rd.documents
    val activeId = data.activeDocumentId ?: docs.firstOrNull()?.id
    // Parsing a topic's HTML is heavy: it runs on IO, and the header shows a quiet "Loading" until
    // it lands instead of blocking the whole screen. A v3 cache paints titles without sections, so
    // the read is retried whenever the live snapshot (or the later status scan) changes; keeping the
    // previous value avoids a blank flicker between attempts.
    val docState = remember { mutableStateOf<ReaderDocument?>(null) }
    val doc by docState
    val settled = remember { mutableStateOf(0) }
    LaunchedEffect(repo, activeId, rd.revision, rd.statusLoaded) {
        val id = activeId
        val found = withContext(Dispatchers.IO) { id?.let { repo.document(it) } }
        if (activeId == id) {
            docState.value = found
            settled.value++
        }
    }
    val topic = doc?.let { ContentItem(it.title, Source.UpToDate, "Topic", it.sections.firstOrNull()?.body.orEmpty(), route = "reader:${it.id}") }
    val bookmarked = topic?.let { data.isBookmarked(it.title) } ?: false
    val d = doc
    // The open document is a tab, with its live title and first lines on the switcher card.
    val tabId = activeId?.let { "reader:$it" }
    // Opening the tab, landing where it was left, and then tracking the scroll are one effect: the
    // list starts at the top, so saving the scroll before the document has loaded would overwrite
    // the saved position with zero. Waiting for the body also means the restore cannot scroll past
    // content that has not arrived yet.
    LaunchedEffect(tabId, doc) {
        val id = tabId ?: return@LaunchedEffect
        val loaded = doc ?: return@LaunchedEffect
        data.openTab(
            OpenTab(
                id = id,
                title = loaded.title,
                subtitle = loaded.subtitle.ifBlank { "Reader" },
                route = id,
                kind = OpenTab.KIND_READER,
                preview = readerPreview(loaded),
            ),
        )
        // Home's Recent list is the content actually opened, not a fixed sample.
        data.addRecent(
            ContentItem(
                title = loaded.title,
                source = Source.UpToDate,
                kind = "Topic",
                summary = loaded.subtitle,
                route = "reader:${loaded.id}",
            ),
        )
        // Land where this tab was left. A brand-new tab is at 0, which also resets the list when
        // the document is switched in place instead of through a route.
        if (settings.resumeScreens) data.tabFor(id)?.let { t -> list.scrollToItem(t.scrollIndex, t.scrollOffset) }
        else list.scrollToItem(0, 0)
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
            .collect { (i, o) ->
                data.tabScrolled(id, i, o)
                // Keep the outline's "you are here" honest while scrolling: the heading above the
                // first visible body is the section being read.
                val last = loaded.sections.lastIndex.coerceAtLeast(0)
                val k = (if (i <= 4) 0 else (i - 3) / 2).coerceIn(0, last)
                if (reader.section != k) reader.section = k
            }
    }
    val lastReaderLog = remember { mutableStateOf("") }
    LaunchedEffect(activeId, settled.value, rd.statusLoaded, d) {
        // Sanitised document id and section count only — a verbatim article title is content, not
        // diagnostics, and must never be copied into a log line. READER_MISSING is terminal only
        // after the status scan has landed AND a retry for the current snapshot has settled.
        val target = activeId?.let(Diagnostics::sanitizeFileName) ?: "-"
        val open = d
        val logKey = when {
            activeId == null -> "none"
            open != null -> "ok:${open.id}:${open.sections.size}"
            else -> "waiting:${activeId}:${rd.statusLoaded}:${settled.value}"
        }
        if (lastReaderLog.value == logKey) return@LaunchedEffect
        lastReaderLog.value = logKey
        when {
            activeId == null -> data.logEvent(
                Diagnostics.Phase.READER, "reader_open", out = Diagnostics.Out.WARN,
                reason = Diagnostics.Reason.READER_NO_DOC,
            )
            open != null -> data.logEvent(
                Diagnostics.Phase.READER, "reader_open", target = target,
                kv = Diagnostics.sanitizeKv("sections" to open.sections.size),
            )
            !rd.statusLoaded || settled.value == 0 -> data.logEvent(
                Diagnostics.Phase.READER, "reader_open", target = target,
                out = Diagnostics.Out.PENDING, reason = Diagnostics.Reason.NO_PACK,
            )
            else -> data.logEvent(
                Diagnostics.Phase.READER, "reader_open", target = target,
                out = Diagnostics.Out.FAIL, reason = Diagnostics.Reason.READER_MISSING,
            )
        }
    }
    LaunchedEffect(reader.jumpTo) { reader.jumpTo?.let { list.animateScrollToItem(it); reader.jumpTo = null } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), state = list, contentPadding = lazyPad(!reader.focusMode), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                ScreenHeader("Reader", doc?.subtitle ?: "Imported documents", onBack) {
                    TabBadge()
                    IconButton({ onSheet(SheetPage.ReaderTools) }) { Icon(Icons.Rounded.MoreVert, "Reader tools") }
                }
            }
            val d = doc
            if (d == null && activeId != null) {
                item {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Muted("Opening the topic…")
                    }
                }
            } else if (d == null) {
                item {
                    MedCard {
                        Text("No reader documents are on this device. Import a content pack in Settings › Modules.",
                            Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else {
                // Data titles may carry inline markup from the source; decode only the painted text.
                item { Text(inlineHtml(d.title), style = MaterialTheme.typography.headlineMedium.copy(fontSize = 25.sp, lineHeight = 31.sp), color = MaterialTheme.colorScheme.onSurface) }
                // Every topic on the device is one tap away; the picker is searchable because the
                // real packs hold thousands, far more than a chip row could ever show.
                item {
                    OutlinedButton({ onSheet(SheetPage.ReaderDocs) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Rounded.LibraryBooks, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Switch topic", Modifier.weight(1f), textAlign = TextAlign.Start)
                        Text("${docs.size} topics", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item { SearchField(reader.highlightTerm, { reader.highlightTerm = it }, "Highlight a word or phrase") }
                // Saved highlights are marked at their exact range; only the explicit find box
                // paints every occurrence of the term the user typed.
                val readerLocator = "reader:${data.activeDocumentId.orEmpty()}"
                val savedHere = savedHighlights(data, readerLocator, "Reader: ${d.title}")
                val findTerm = if (reader.highlighting && reader.highlightTerm.length >= 2) listOf(reader.highlightTerm) else emptyList()
                d.sections.forEachIndexed { k, section ->
                    if (k > 0) item { Text(section.heading, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface) }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Long-press any passage to copy it, search globally, highlight or note it.
                            LongPressText(
                                text = highlightSaved(section.body, savedHere, amber, findTerm),
                                source = "Reader: ${d.title}",
                                locator = "reader:${data.activeDocumentId.orEmpty()}",
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = body, lineHeight = line, fontFamily = family,
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                            )
                            ReaderFigures(section.images)
                        }
                    }
                }
            }
        }
        if (reader.focusMode) {
            FilledTonalIconButton({ reader.focusMode = false }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp), shape = RoundedCornerShape(13.dp)) { Icon(Icons.Rounded.CloseFullscreen, "Exit focus mode") }
        } else BottomDock(Modifier.align(Alignment.BottomCenter)) {
            DockButton(Icons.Rounded.Remove) { vm.setScale(scale - 0.1f) }
            Text("${(scale * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DockButton(Icons.Rounded.Add) { vm.setScale(scale + 0.1f) }
            DockDivider()
            DockButton(if (bookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, active = bookmarked) { topic?.let { data.toggleBookmark(it) } }
            // Swap the icon too, not just the tint: the slashed marker makes "off" obvious so the
            // toggle no longer looks identical whether highlighting is on or off.
            DockButton(if (reader.highlighting) Icons.Rounded.Highlight else Icons.Rounded.HighlightOff, active = reader.highlighting) { reader.highlighting = !reader.highlighting }
            DockButton(Icons.Rounded.Notes) { onOpen("notes") }
            DockDivider()
            DockButton(Icons.Rounded.Tune) { onSheet(SheetPage.ReaderTools) }
        }
    }
}

// ───────── Clinical ─────────

/** Shelf colours are keyed by the source id so an unknown pack still gets a stable tone. */
@Composable
private fun clinicalTone(source: ClinicalSource?) = when (source?.key) {
    "utd" -> Med.extras.green
    "amboss" -> Med.extras.teal
    "uworld" -> Med.extras.blue
    "drugs" -> Med.extras.violet
    else -> Med.extras.teal
}

/**
 * Clinical content from the installed packs in the mockup's two-pane shape: a system/topic list
 * on the left and the real article on the right. Every system and every row comes from the source's
 * own TOC (or, for drugs, its own class column). A pack that is not installed has no shelf here.
 */
@Composable
fun ClinicalScreen(
    repo: MedRepository, data: AppData, settings: AppSettings,
    vm: AppViewModel, onSheet: (SheetPage) -> Unit,
    onOpen: (String) -> Unit, onBack: (() -> Unit)?,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var tabKey by rememberSaveable { mutableStateOf<String?>(null) }
    var system by rememberSaveable { mutableStateOf<String?>(null) }
    var articleId by rememberSaveable { mutableStateOf<String?>(null) }
    // On a narrow screen the list and the article take turns; on a wide screen both are visible.
    var narrowOpen by rememberSaveable { mutableStateOf(false) }

    val rd = LocalRepoData.current
    val all = rd.clinicalArticles
    val bySource = remember(all) { all.groupBy { it.source } }
    // Every shelf comes from an installed pack; the allowlist is display-only, so no shelf is
    // invented. Shelves outside the five clinical sources (indexes, metadata, calculators) and
    // derived duplicates (e.g. "UpToDate P") are hidden from tabs at derivation time in the
    // repository (`visibleTab`); their articles, search hits and deep links remain in [all].
    val available = remember(bySource) { bySource.keys.filter { it.visibleTab }.sortedBy { it.label.lowercase() } }
    val tab = available.firstOrNull { it.key == tabKey } ?: available.firstOrNull()
    LaunchedEffect(available, tabKey) {
        if (tab == null || tab.key != tabKey) tabKey = tab?.key
    }

    val articles = tab?.let { bySource[it] }.orEmpty()
    val systems = remember(articles) {
        articles.asSequence().map { it.system }.distinct().sortedBy { it.lowercase() }.toList()
    }
    val needle = query.trim()
    val shown = remember(articles, system, needle) {
        when {
            needle.isNotBlank() -> articles.filter {
                it.title.contains(needle, true) || it.system.contains(needle, true) ||
                    it.subtitle.contains(needle, true)
            }
            system != null -> articles.filter { it.system == system }
            else -> articles
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
        val twoPane = maxWidth >= 600.dp
        // List first: never auto-paint the first article. An article is shown only after the user
        // picks one (or a deep link sets the reader route directly), so Back returns to the list
        // with its query/system/selection intact instead of falling straight through to exit.
        val selected = when {
            twoPane -> shown.firstOrNull { it.id == articleId }
            narrowOpen -> shown.firstOrNull { it.id == articleId }
            else -> null
        }
        val tone = clinicalTone(tab)

        PlatformBackHandler(enabled = narrowOpen || system != null || (twoPane && articleId != null)) {
            when {
                narrowOpen -> narrowOpen = false
                articleId != null -> articleId = null
                system != null -> system = null
                else -> onBack?.invoke()
            }
        }
        LaunchedEffect(selected?.id) {
            val id = selected?.id ?: return@LaunchedEffect
            if (id.startsWith("lib:") || id.startsWith("utd:")) data.activeDocumentId = id
        }
        LaunchedEffect(rd.loaded, available.size) {
            if (!rd.loaded) return@LaunchedEffect
            if (available.isEmpty()) {
                data.log(LogLevel.Warn, "Clinical", "Opened · no clinical packs installed · import a content pack in Settings › Modules")
            } else {
                data.log(LogLevel.Info, "Clinical", "Opened · ${available.size} stores · ${all.size} articles")
            }
        }

        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Clinical", "Verbatim content from your packs", onBack) { TabBadge() }
            if (!rd.loaded && available.isEmpty()) {
                SkeletonList(3)
                return@Column
            }
            if (available.isEmpty()) {
                MedCard(Modifier.padding(16.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("No clinical content installed", style = MaterialTheme.typography.titleMedium)
                        Muted("Import UpToDate, AMBOSS, UWorld or the drug reference in Settings › Modules. Each store appears here with its own systems.")
                    }
                }
                return@Column
            }

            // Only installed stores get a tab: a shelf with nothing behind it is hidden.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                available.forEach { source ->
                    val on = source == tab
                    val tabTone = clinicalTone(source)
                    Box(
                        Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(11.dp))
                            .background(if (on) tabTone.bg else Color.Transparent)
                            .border(if (on) 1.5.dp else 0.dp, if (on) tabTone.fg else Color.Transparent, RoundedCornerShape(11.dp))
                            .clickable {
                                if (source != tab) {
                                    tabKey = source.key; system = null; articleId = null
                                    narrowOpen = false; query = ""
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            source.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (on) tabTone.fg else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (twoPane) {
                Row(Modifier.fillMaxSize().weight(1f)) {
                    ClinicalArticleList(
                        modifier = Modifier.widthIn(min = 230.dp, max = 300.dp).fillMaxHeight(),
                        source = tab, articles = articles, systems = systems,
                        selectedSystem = system, query = query, onQuery = { query = it },
                        selectedId = selected?.id,
                        onSystem = { system = it; articleId = null },
                        onPick = { articleId = it.id },
                    )
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(topStart = 16.dp)),
                    ) {
                        ClinicalArticlePane(
                            modifier = Modifier.fillMaxSize(), repo = repo, data = data,
                            settings = settings, vm = vm, onSheet = onSheet, onOpen = onOpen,
                            article = selected, tone = tone,
                            onBack = { system = null; articleId = null; onBack?.invoke() },
                        )
                    }
                }
            } else if (narrowOpen && selected != null) {
                ClinicalArticlePane(
                    modifier = Modifier.fillMaxSize(), repo = repo, data = data,
                    settings = settings, vm = vm, onSheet = onSheet, onOpen = onOpen,
                    article = selected, tone = tone,
                    onBack = { narrowOpen = false },
                )
            } else {
                ClinicalArticleList(
                    modifier = Modifier.fillMaxSize(), source = tab, articles = articles,
                    systems = systems, selectedSystem = system, query = query,
                    onQuery = { query = it }, selectedId = null,
                    onSystem = { system = it; articleId = null },
                    onPick = { articleId = it.id; narrowOpen = true },
                )
            }
        }
    }
}

@Composable
private fun ClinicalArticleList(
    modifier: Modifier,
    source: ClinicalSource?,
    articles: List<ClinicalArticle>,
    systems: List<String>,
    selectedSystem: String?,
    query: String,
    onQuery: (String) -> Unit,
    selectedId: String?,
    onSystem: (String) -> Unit,
    onPick: (ClinicalArticle) -> Unit,
) {
    val tone = clinicalTone(source)
    val needle = query.trim()
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 16.dp + LocalBarLift.current),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { SearchField(query, onQuery, "Search ${source?.label ?: "content"}") }
        if (needle.isNotBlank()) {
            val hits = articles.filter {
                it.title.contains(needle, true) || it.system.contains(needle, true) ||
                    it.subtitle.contains(needle, true)
            }
            item {
                Text("${hits.size} matches for “$needle”", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(hits, key = { it.id }) { a ->
                ClinicalRow(a, tone, selected = a.id == selectedId) { onPick(a) }
            }
        } else if (selectedSystem == null) {
            item { SectionLabel("Systems") }
            items(systems, key = { it }) { name ->
                val count = articles.count { it.system == name }
                MedCard(onClick = { onSystem(name) }) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Folder, null, Modifier.size(20.dp), tint = tone.fg)
                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("$count", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.ArrowBack, null, Modifier.size(18.dp))
                    Text(selectedSystem, style = MaterialTheme.typography.titleSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            items(articles.filter { it.system == selectedSystem }, key = { it.id }) { a ->
                ClinicalRow(a, tone, selected = a.id == selectedId) { onPick(a) }
            }
        }
    }
}

@Composable
private fun ClinicalRow(article: ClinicalArticle, tone: Tone? = null, selected: Boolean, onClick: () -> Unit) {
    val accent = tone?.fg ?: clinicalTone(article.source).fg
    val shape = MaterialTheme.shapes.large
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) accent.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerLow)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) accent else MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            if (article.source == ClinicalSource.Drugs) Icons.Rounded.Medication else Icons.Rounded.Description,
            null, Modifier.size(18.dp), tint = accent,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Display-only cleanup: stored titles/routes/search keys stay verbatim.
            Text(inlineHtml(article.title), style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Muted(article.subtitle)
        }
    }
}

@Composable
private fun ClinicalArticlePane(
    modifier: Modifier,
    repo: MedRepository, data: AppData, settings: AppSettings, vm: AppViewModel,
    onSheet: (SheetPage) -> Unit, onOpen: (String) -> Unit,
    article: ClinicalArticle?, tone: Tone, onBack: () -> Unit,
) {
    if (article == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Muted("Choose an article from the list")
        }
        return
    }
    if (article.source == ClinicalSource.Drugs) {
        val rd = LocalRepoData.current
        val id = remember(article.id) { article.id.removePrefix("drug:").toIntOrNull() }
        val identity = remember(rd.drugs, id) { rd.drugs.firstOrNull { it.drugId == id } }
        // One targeted read per drug. No global realDrugs() load and no refresh gate: the cached
        // identity is enough for the header while the verbatim rules arrive on IO.
        val detail by produceState<RealDrug?>(null, rd, id) { value = id?.let { rd.drugDetail(it) } }
        val drug = detail ?: identity
        Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("DRUG REFERENCE", style = MaterialTheme.typography.labelSmall, color = tone.fg)
            Text(inlineHtml(article.title), style = MaterialTheme.typography.headlineSmall)
            Muted(article.system)
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${drug?.rules?.size ?: 0} dosing rules", style = MaterialTheme.typography.titleMedium)
                    if (drug != null) {
                        Muted("${drug.interactions.size} interactions · ${drug.renal.size} renal adjustments")
                        Muted("Source: ${drug.source}")
                    } else if (rd.loaded) {
                        Muted("The drug pack is no longer installed.")
                    }
                }
            }
            MedButton("Open full monograph", { onOpen(article.route) }, Modifier.fillMaxWidth(), primary = true)
        }
        return
    }
    Box(modifier) {
        ReaderScreen(
            data = data, settings = settings, vm = vm, repo = repo,
            onSheet = onSheet, onOpen = onOpen, onBack = onBack,
        )
    }
}

// ───────── Calculators ─────────
@Composable
fun CalculatorsScreen(data: AppData, onOpen: (String) -> Unit, onBack: (() -> Unit)?) {
    var query by rememberSaveable { mutableStateOf("") }
    val category = data.calculatorCategory
    val x = Med.extras
    val list = remember(query, category) {
        calculatorCatalog().filter { (category == null || it.category == category) && (it.title.contains(query.trim(), true) || it.subtitle.contains(query.trim(), true)) }
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = listPadding(main = onBack == null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Calculators", null, onBack) { TabBadge() } }
        item { SearchField(query, { query = it }, "Search calculators") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(category == null, { data.calculatorCategory = null }, { Text("All") }) }
                items(CalcCategory.entries) { c ->
                    FilterChip(category == c,
                        { data.calculatorCategory = if (category == c) null else c },
                        { Text(c.label) })
                }
            }
        }
        items(list) { c ->
            CalcCard(c.category.label.uppercase(), c.category.tone(), c.category.icon(), c.title, c.subtitle) { onOpen(if (c.title.startsWith("eGFR")) "egfr" else "calc:${c.title}") }
        }
    }
}

@Composable
private fun CalcCard(kind: String, tone: Tone, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, onClick: () -> Unit) {
    MedCard(onClick = onClick) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconChip(icon, tone, size = 44.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(kind, style = MaterialTheme.typography.labelSmall, color = tone.fg)
                Text(title, style = MaterialTheme.typography.titleMedium); Muted(sub)
            }
        }
    }
}

@Composable
fun EgfrScreen(data: AppData, onSheet: (SheetPage) -> Unit, onBack: () -> Unit) {
    val calc = data.calc
    val clipboard = LocalClipboardManager.current
    // Live result text is the tab's preview, so the switcher shows the number you were looking at.
    LaunchedEffect(calc.egfr, calc.female) {
        data.openTab(
            OpenTab(
                id = "egfr",
                title = "eGFR (CKD-EPI)",
                subtitle = "Calculator",
                route = "egfr",
                kind = OpenTab.KIND_CALCULATOR,
                preview = calc.resultText() ?: "CKD-EPI 2021 · enter age and serum creatinine",
            ),
        )
    }
    // eGFR is a built-in tool, not visited content — it must not appear in Home recents.
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(true), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { ScreenHeader("eGFR (CKD-EPI)", "CKD-EPI 2021 · serum creatinine", onBack) { TabBadge() } }
            item {
                // Full-width, one per line: a half-width creatinine field wrapped its unit label.
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(calc.age, { calc.age = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(), label = { Text("Age (years)") }, singleLine = true, shape = RoundedCornerShape(15.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(calc.creat, { calc.creat = it.filter { c -> c.isDigit() || c == '.' } }, Modifier.fillMaxWidth(), label = { Text(if (calc.si) "Creatinine (µmol/L)" else "Creatinine (mg/dL)") }, singleLine = true, shape = RoundedCornerShape(15.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
            }
            item {
                Muted("Sex is required by the CKD-EPI equation")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(calc.female == true, { calc.female = true }, { Text("Female") }); FilterChip(calc.female == false, { calc.female = false }, { Text("Male") }) }
            }
            item {
                MedCard(onClick = { onSheet(SheetPage.CalcResult) }) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Muted("Result · tap for details")
                        val v = calc.egfr
                        if (v == null) Text(
                            if (calc.female == null) "Enter age, creatinine and choose sex" else "Enter age and creatinine",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        else {
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("${v.roundToInt()}", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 44.sp, lineHeight = 48.sp))
                                Muted("mL/min/1.73 m²", Modifier.padding(bottom = 6.dp))
                            }
                            StatusBadge(calc.stage(v), Med.extras.green.fg, Med.extras.green.bg)
                        }
                    }
                }
            }
        }
        BottomDock(Modifier.align(Alignment.BottomCenter)) {
            DockButton(Icons.Rounded.RestartAlt, "Reset") { calc.reset() }
            DockButton(Icons.Rounded.ContentCopy, "Copy") { calc.resultText()?.let { clipboard.setText(AnnotatedString(it)) } }
            DockButton(Icons.Rounded.Insights, "Result", active = true) { onSheet(SheetPage.CalcResult) }
            DockDivider()
            DockButton(Icons.Rounded.SwapHoriz) { calc.toggleUnits() }
        }
    }
}

// ───────── Drugs ─────────
@Composable
fun DrugsScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val rd = LocalRepoData.current
    val drugs = rd.drugs
    // Sanford topics are no longer a tab here: they are Search-only and open in the reader with a
    // `reader:sanford:<id>` route. This screen stays a plain monograph list.
    LaunchedEffect(rd.loaded) {
        if (!rd.loaded) return@LaunchedEffect
        if (drugs.isEmpty()) {
            data.log(LogLevel.Warn, "Drugs", "Opened · no drug pack installed · import one in Settings › Modules")
        } else {
            data.log(LogLevel.Info, "Drugs", "Opened · ${drugs.size} drugs · ${drugs.sumOf { it.rules.size }} dosing rules")
        }
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Drugs", "Monographs, dosing and interactions", onBack) { TabBadge() } }
        item { SearchField(q, { q = it }, "Search drugs") }
        if (!rd.loaded && drugs.isEmpty()) {
            item { SkeletonList(3) }
        } else {
            items(drugs.filter { it.name.contains(q.trim(), true) }) { drug -> ItemCard(Icons.Rounded.Medication, Med.extras.violet, drug.name, drug.drugClass, { onOpen("drug:${drug.drugId}") }) }
        }
    }
}

@Composable
fun DrugScreen(
    repo: MedRepository, data: AppData, onBack: () -> Unit, onOpenDose: () -> Unit, onSheet: (SheetPage) -> Unit,
    drugId: Int? = null,
) {
    val tabs = listOf("Dosing", "Interactions", "Renal")
    var tab by remember { mutableStateOf(tabs[0]) }
    val x = Med.extras
    val rd = LocalRepoData.current
    val drugs = rd.drugs
    // A link must open exactly that drug; never fall back to the first monograph under its name.
    var selectedId by remember(drugs, drugId) {
        mutableStateOf(drugId ?: drugs.firstOrNull()?.drugId)
    }
    val identity = remember(drugs, selectedId) { drugs.firstOrNull { it.drugId == selectedId } }
    // Targeted, id-filtered read: opening one monograph no longer loads every drug and its rules.
    // The cached identity paints the header instantly while the verbatim rules land on IO.
    val detail by produceState<RealDrug?>(null, rd, selectedId) {
        value = selectedId?.let { rd.drugDetail(it) }
    }
    val drug = detail ?: identity
    val missing = drugId != null && rd.loaded && drugs.isNotEmpty() && identity == null && detail == null
    var population by remember { mutableStateOf(DosePopulation.Adult) }
    val rules = remember(drug, population) { drug?.let { rulesForPopulation(it, population) } ?: emptyList() }
    // Each monograph is a tab of its own; the searchable picker switches to another one.
    LaunchedEffect(drug?.drugId, missing) {
        if (missing) return@LaunchedEffect
        val d = drug ?: return@LaunchedEffect
        val first = d.rules.firstOrNull()
        data.openTab(
            OpenTab(
                id = "drug:${d.drugId}",
                title = d.name,
                subtitle = "Drug reference",
                route = "drug:${d.drugId}",
                kind = OpenTab.KIND_DRUG,
                preview = listOfNotNull(
                    d.drugClass.takeIf { it.isNotBlank() },
                    first?.indication?.takeIf { it.isNotBlank() },
                    if (d.rules.size > 1) "${d.rules.size} dosing rules" else null,
                    if (d.interactions.isNotEmpty()) "${d.interactions.size} interactions" else null,
                ).joinToString(" · "),
            ),
        )
        data.addRecent(ContentItem(d.name, Source.Drugs, "Drug", d.drugClass, route = "drug:${d.drugId}"))
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader(drug?.name ?: "Drug", drug?.drugClass ?: "", onBack) { TabBadge() } }
        if (drugs.isEmpty() && !rd.loaded) {
            // Cold start before identities paint: the header is quiet; no refresh popup.
        } else if (drugs.isEmpty()) {
            item {
                MedCard {
                    Text("No drug data is available on this device. Import the Drug reference pack in Settings › Modules.",
                        Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else if (missing) {
            item {
                MedCard {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("This drug is not in the installed pack", style = MaterialTheme.typography.titleMedium)
                        Muted("The link points at drug $drugId, which this pack does not contain. Pick another monograph below, or import a pack that includes it.")
                    }
                }
            }
            item { SectionLabel("Drugs in this pack") }
            item { SearchableDrugPicker(drugs = drugs, selectedId = null, onPick = { d -> selectedId = d.drugId }) }
        } else {
            item { SectionLabel("Drug") }
            item { SearchableDrugPicker(drugs = drugs, selectedId = selectedId, onPick = { d -> selectedId = d.drugId; tab = tabs[0] }) }
            item { SectionLabel("Population / dose basis") }
            item { Segmented(DosePopulation.entries, population, { it.label }, { population = it }) }
            item { Segmented(tabs, tab, { it }, { tab = it }) }
            when (tab) {
                "Dosing" -> items(rules) { r ->
                    val basis = when {
                        r.perKgLowMg != null -> "${r.perKgLowMg}${r.perKgHighMg?.takeIf { it > r.perKgLowMg }?.let { "–$it" } ?: ""} mg/kg · ${r.doseBasis ?: "basis not stated"}"
                        r.fixedMg != null -> "fixed ${formatMg(r.fixedMg)}" +
                            (r.fixedHighMg?.takeIf { it > r.fixedMg }?.let { "–${formatMg(it)}" } ?: "") +
                            (r.doseUnit.takeIf { it != "mg" }?.let { " $it" } ?: "")
                        else -> "dose from source"
                    }
                    val intv = r.intervalHours()
                    ItemCard(null, x.violet, r.indication,
                        listOfNotNull(basis, intv?.let { "every $it h" }, "source: ${r.sourceName ?: "unknown"}", r.reviewStatus, r.notes)
                            .joinToString(" · "))
                }
                "Interactions" -> items(drug?.interactions ?: emptyList()) { t -> ItemCard(Icons.Rounded.WarningAmber, x.amber, t) }
                else -> items(drug?.renal ?: emptyList()) { t ->
                    ItemCard(Icons.Rounded.MonitorHeart, x.blue, t.text,
                        listOfNotNull(t.crclMin?.let { "CrCl ≥ $it" }, t.crclMax?.let { "CrCl ≤ $it" }, t.factor?.let { "×$it dose" })
                            .joinToString(" ").ifBlank { "Renal adjustment from source" })
                }
            }
        }
    }
}

@Composable
fun ColorRow(title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    Row(
        Modifier.fillMaxWidth().clip(shape).background(tone.fg.copy(alpha = 0.16f)).border(1.dp, tone.fg.copy(alpha = 0.4f), shape).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        IconChip(icon, tone, size = 40.dp)
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Muted(sub) }
    }
}

// ───────── ACLS live code ─────────
/** One step of the arrest algorithm, as the "Next" list offers it. */
private enum class AclsStep { Shock, Cpr, Epi, Amio }

private data class AclsNext(val step: AclsStep, val title: String, val sub: String)

/**
 * What the algorithm calls for next, from the state the user has entered. The list used to be
 * three fixed cards ("Shock 200 J", "Epinephrine", "Amiodarone") whatever the rhythm or the number
 * of shocks, which is wrong for asystole and wrong after the first shock.
 */
private fun aclsNext(shockable: Boolean?, shocks: Int, epiCount: Int, epiAt: Int, sec: Int, amioCount: Int): List<AclsNext> {
    val epiSub = if (epiCount == 0) "IV/IO · repeat every 3-5 min" else {
        val since = if (epiAt >= 0) (sec - epiAt).coerceAtLeast(0) else 0
        "Last dose ${since}s ago · next in ${(180 - since).coerceAtLeast(0)}s"
    }
    return when (shockable) {
        null -> emptyList()
        false -> buildList {
            if (epiCount == 0) add(AclsNext(AclsStep.Epi, "Epinephrine 1 mg IV/IO", "Give as soon as access is available"))
            else add(AclsNext(AclsStep.Epi, "Epinephrine 1 mg IV/IO", epiSub))
            add(AclsNext(AclsStep.Cpr, "CPR 2 min · then rhythm check", "Asystole / PEA: keep compressions going"))
        }
        true -> buildList {
            if (shocks == 0) add(AclsNext(AclsStep.Shock, "Shock 200 J biphasic", "Then resume CPR immediately for 2 min"))
            else add(AclsNext(AclsStep.Cpr, "CPR 2 min · then rhythm check", "$shocks shock${if (shocks == 1) "" else "s"} delivered"))
            if (shocks >= 2) add(AclsNext(AclsStep.Epi, "Epinephrine 1 mg IV/IO", if (epiCount == 0) "After the 2nd shock · then every 3-5 min" else epiSub))
            if (shocks >= 3 && amioCount == 0) add(AclsNext(AclsStep.Amio, "Amiodarone 300 mg IV", "After the 3rd shock · second dose 150 mg"))
        }
    }
}

/** ACLS/BLS provider manuals the user already has on the device, plus any in the ACLS pack. */
@Composable
private fun rememberAclsManuals(repo: MedRepository): List<LibraryFile> {
    val packs = LocalPacks.current
    val store = packs?.store
    val booksFolder = packs?.importFolder?.trimEnd('/').let { medosRoot ->
        if (medosRoot.isNullOrBlank()) "" else "$medosRoot/books"
    }
    var manuals by remember { mutableStateOf<List<LibraryFile>>(emptyList()) }
    LaunchedEffect(booksFolder, packs, repo) {
        manuals = withContext(Dispatchers.IO) {
            val loose = if (booksFolder.isBlank()) emptyList() else discoverLibraryFiles(booksFolder)
            val inPack = store?.installed()?.filter { it.id == "acls" }?.flatMap { p ->
                repo.packFiles(p.id).filter { it.kind.isBook }.mapNotNull { f ->
                    store.file(p.id, f.path)?.let { abs -> LibraryFile(abs, f.name, f.bytes, f.kind, p.title) }
                }
            }.orEmpty()
            (loose + inPack)
                .filter { it.name.contains("acls", true) || it.name.contains("bls", true) }
                .distinctBy { it.path }
                .sortedBy { it.name.lowercase() }
        }
    }
    return manuals
}

@Composable
fun AclsScreen(data: AppData, repo: MedRepository, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val x = Med.extras
    val manuals = rememberAclsManuals(repo)
    var liveMode by rememberSaveable { mutableStateOf(false) }
    // 0 = all provider manuals; 1..3 = the three algorithm tabs from the desktop's ?algo= leaves.
    var algoTab by rememberSaveable { mutableIntStateOf(0) }

    // Code time comes from the wall clock, so backgrounding the app does not freeze the clock.
    // Mutable so End can zero the clock as well as the counters before the next code.
    var startedAt by rememberSaveable { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
    var sec by remember { mutableIntStateOf(0) }
    // 0 = not chosen, 1 = shockable, 2 = non-shockable; kept as an Int so it survives rotation.
    var rhythm by rememberSaveable { mutableIntStateOf(0) }
    var epiAt by rememberSaveable { mutableIntStateOf(-1) }
    var epiCount by rememberSaveable { mutableIntStateOf(0) }
    var amioCount by rememberSaveable { mutableIntStateOf(0) }
    var shocks by rememberSaveable { mutableIntStateOf(0) }
    val shockable: Boolean? = when (rhythm) { 1 -> true; 2 -> false; else -> null }

    // End (and "Back to manuals") reset the whole simulation and return to the manuals list inside
    // ACLS — they never leave the screen. Re-entering live mode therefore starts a fresh code with
    // a fresh clock, rhythm and drug/shock counts, not the previous run's state.
    fun resetSim() {
        liveMode = false
        algoTab = 0
        startedAt = Clock.System.now().toEpochMilliseconds()
        sec = 0
        rhythm = 0
        epiAt = -1
        epiCount = 0
        amioCount = 0
        shocks = 0
    }
    LaunchedEffect(startedAt, liveMode) {
        while (liveMode) {
            sec = ((Clock.System.now().toEpochMilliseconds() - startedAt) / 1000).toInt().coerceAtLeast(0)
            delay(250)
        }
    }
    val left = 120 - sec % 120
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(true), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { ScreenHeader("ACLS & BLS", "AHA provider manuals", onBack) }

            if (!liveMode) {
                item {
                    MedCard {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Provider manuals", style = MaterialTheme.typography.titleMedium)
                            Muted("The ACLS and BLS manuals installed on this device. Open one to read it in the app.")
                        }
                    }
                }
                item {
                    Segmented(listOf(0, 1, 2, 3), algoTab,
                        { if (it == 0) "Manuals" else AclsAlgorithm.entries[it - 1].label },
                        { algoTab = it })
                }
                if (algoTab == 0) {
                    if (manuals.isEmpty()) {
                        item {
                            ItemCard(Icons.Rounded.FolderOff, x.amber, "No ACLS/BLS manuals found",
                                "Copy the AHA ACLS and BLS PDFs into the MedOs › books folder, then reopen this screen")
                        }
                    } else {
                        items(manuals, key = { it.path }) { b ->
                            val label = if (b.name.contains("bls", true)) "BLS" else "ACLS"
                            LongPressItemCard(
                                if (b.kind == PackEntryKind.Pdf) Icons.Rounded.PictureAsPdf else Icons.Rounded.MenuBook,
                                if (label == "BLS") x.blue else x.rose,
                                b.name,
                                listOfNotNull(label, b.kind.label, b.source, sizeText(b.bytes)).joinToString(" · "),
                                onClick = { data.selectBook(b); onOpen("pdf") },
                            )
                        }
                    }
                } else {
                    val algorithm = AclsAlgorithm.entries[algoTab - 1]
                    val pdfs = aclsAlgorithmPdfs(manuals, algorithm)
                    item {
                        MedCard {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(algorithm.label, style = MaterialTheme.typography.titleMedium)
                                Muted(algorithm.subtitle)
                                Muted("Only PDFs already installed on this device are listed; no algorithm is generated here.")
                            }
                        }
                    }
                    if (pdfs.isEmpty()) {
                        item {
                            ItemCard(
                                Icons.Rounded.FolderOff, x.amber, "No ${algorithm.label} PDF found",
                                "Copy an AHA PDF whose filename contains " +
                                    algorithm.filenameTokens.joinToString(" / ") +
                                    " into the MedOs › books folder, or import an ACLS pack, then reopen this screen",
                            )
                        }
                    } else {
                        items(pdfs, key = { it.path }) { b ->
                            LongPressItemCard(
                                Icons.Rounded.PictureAsPdf, x.rose, b.name,
                                listOfNotNull("ACLS", b.kind.label, b.source, sizeText(b.bytes)).joinToString(" · "),
                                onClick = { data.selectBook(b); onOpen("pdf") },
                            )
                        }
                    }
                }
                item {
                    ItemCard(Icons.Rounded.Timer, x.rose, "Live code mode",
                        "Rhythm-based arrest clock and drug/shock prompts") { liveMode = true }
                }
            } else {
                item { ScreenHeader("ACLS", "Live code mode", onBack) { StatusBadge("Live", x.rose.fg, x.rose.bg) } }
                item {
                    MedCard {
                        Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Muted("Code time")
                            Text("${pad2(sec / 60)}:${pad2(sec % 60)}", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 52.sp, lineHeight = 56.sp), fontFamily = FontFamily.Monospace)
                            Muted("Cycle ${sec / 120 + 1} · rhythm check in ${left / 60}:${pad2(left % 60)}")
                            MedProgress(1f - left / 120f, color = x.rose.fg)
                        }
                    }
                }
                item { SectionLabel("Rhythm") }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MedButton("Shockable · VF / pVT", { rhythm = 1 }, Modifier.weight(1f), primary = shockable == true)
                        MedButton("Non-shockable", { rhythm = 2 }, Modifier.weight(1f), primary = shockable == false)
                    }
                }
                item { SectionLabel("Next") }
                if (shockable == null) {
                    item {
                        MedCard {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Choose the rhythm", style = MaterialTheme.typography.titleMedium)
                                Muted("The next step depends on whether the rhythm is shockable.")
                            }
                        }
                    }
                }
                val next = aclsNext(shockable, shocks, epiCount, epiAt, sec, amioCount).take(3)
                items(next, key = { it.step }) { a ->
                    val (icon, tone) = when (a.step) {
                        AclsStep.Shock -> Icons.Rounded.Bolt to x.amber
                        AclsStep.Cpr -> Icons.Rounded.FavoriteBorder to x.rose
                        AclsStep.Epi -> Icons.Rounded.Vaccines to x.rose
                        AclsStep.Amio -> Icons.Rounded.Medication to x.violet
                    }
                    val act: (() -> Unit)? = when (a.step) {
                        AclsStep.Shock -> ({ shocks++ })
                        AclsStep.Epi -> ({ epiAt = sec; epiCount++ })
                        AclsStep.Amio -> ({ amioCount++ })
                        AclsStep.Cpr -> null
                    }
                    ItemCard(icon, tone, a.title, a.sub, act)
                }
                item { TextButton(::resetSim) { Text("Back to manuals") } }
            }
        }
        if (liveMode) {
            BottomActions(Modifier.align(Alignment.BottomCenter)) {
                MedButton("Epi · $epiCount", { epiAt = sec; epiCount++ }, Modifier.weight(1f), icon = Icons.Rounded.Vaccines)
                MedButton("Shock · $shocks", { shocks++ }, Modifier.weight(1f), icon = Icons.Rounded.Bolt)
                MedButton("End", ::resetSim, Modifier.weight(0.7f))
            }
        }
    }
}

// ───────── Diseases / Glossary ─────────
/**
 * The real Disease section: conditions and aliases read verbatim from the installed
 * `cliniccons_disease_reference` pack, not a hand-written list or generic reader docs (plan B2).
 * Tapping a condition opens its full overview, clinical synthesis, treatment pearls and algorithms
 * in the reader. Without that pack the screen says so instead of inventing content.
 */
@Composable
fun DiseasesScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit) {
    var q by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<ReaderDocument>>(emptyList()) }
    val total = LocalRepoData.current.documents.count { it.id.startsWith("disease:") }
    // Search the disease DB (including its aliases) off the UI thread, 160 ms after the last key.
    LaunchedEffect(q, repo) {
        delay(160)
        entries = withContext(Dispatchers.IO) { repo.diseaseDocuments(q) }
    }
    LaunchedEffect(Unit) {
        if (total == 0) {
            data.log(LogLevel.Warn, "Diseases", "Opened · no disease reference · import cliniccons_disease_reference in Settings › Modules")
        } else {
            data.log(LogLevel.Info, "Diseases", "Opened · $total conditions")
        }
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Diseases", "Conditions from your reference · $total", onBack) }
        item { SearchField(q, { q = it }, "Search conditions or aliases") }
        items(entries) { d ->
            ItemCard(Icons.Rounded.MonitorHeart, Med.extras.blue, d.title, d.subtitle, {
                data.activeDocumentId = d.id
                onOpen("reader")
            })
        }
        if (entries.isEmpty()) item {
            Muted(
                if (q.isBlank()) "No disease reference is installed. Import the disease reference pack in Settings › Modules."
                else "No condition matches “${q.trim()}”.",
                Modifier.padding(16.dp),
            )
        }
    }
}

/**
 * Shared list for the two deep-link-only readers (DDx and Pathways). Every row is a real topic from
 * an installed database; a device without that database is gated out of the feature and, if opened
 * by an old link, simply sees the honest empty state. The list is the landing screen — the reader is
 * never opened automatically. A tap uses the explicit `reader:<id>` route and asks the shell to push
 * it instead of opening a tab, so Back returns here with the query and scroll position intact.
 */
@Composable
private fun TopicReaderList(
    title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone,
    searchHint: String, emptyHint: String, sourceKey: Any,
    source: (String) -> List<ReaderDocument>,
    data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit,
) {
    // Keep the search and scroll position when a topic is opened and Back returns here. The explicit
    // reader:<id> route carries the document id; no shared selection is set here, so a stale
    // activeDocumentId cannot show the wrong topic. Deep links still open a topic directly.
    var q by rememberSaveable(sourceKey) { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<ReaderDocument>>(emptyList()) }
    val listState = rememberLazyListState()
    var firstVisible by rememberSaveable(sourceKey) { mutableIntStateOf(0) }
    var restored by remember { mutableStateOf(false) }
    LaunchedEffect(listState.firstVisibleItemIndex) { firstVisible = listState.firstVisibleItemIndex }
    LaunchedEffect(q, sourceKey) {
        delay(160)
        entries = withContext(Dispatchers.IO) { source(q) }
    }
    LaunchedEffect(entries.size) {
        if (!restored && entries.isNotEmpty() && firstVisible > 0) {
            listState.scrollToItem(firstVisible)
            restored = true
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(), state = listState,
        contentPadding = lazyPad(), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { ScreenHeader(title, subtitle, onBack) }
        item { SearchField(q, { q = it }, searchHint) }
        items(entries, key = { it.id }) { d ->
            ItemCard(icon, tone, d.title, d.subtitle) {
                // Explicit topic route + forced push: the shell sets activeDocumentId from the
                // route and Back lands on this list even with browser tabs on.
                data.forcePushNextRoute = true
                onOpen("reader:${d.id}")
            }
        }
        if (entries.isEmpty()) item {
            Muted(if (q.isBlank()) emptyHint else "No topic matches “${q.trim()}”.", Modifier.padding(16.dp))
        }
    }
}

/** DDx topics from an installed `ddx.v1` pack, with no locally authored differentials. */
@Composable
fun DdxScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit) {
    TopicReaderList(
        title = "DDx", subtitle = "Differentials from your installed packs",
        icon = Icons.Rounded.Science, tone = Med.extras.blue,
        searchHint = "Search differentials", emptyHint = "No DDx pack is installed. Import a DDx library pack in Settings › Modules.",
        sourceKey = repo, source = { repo.ddxTopics(it) }, data = data, onOpen = onOpen, onBack = onBack,
    )
}

/** Pathway topics from an installed pathways database, read verbatim with its own graph JSON. */
@Composable
fun PathwaysScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onBack: () -> Unit) {
    TopicReaderList(
        title = "Pathways", subtitle = "Pathways from your installed packs",
        icon = Icons.Rounded.AccountTree, tone = Med.extras.blue,
        searchHint = "Search pathways", emptyHint = "No pathways database is installed. Import a pathways library pack in Settings › Modules.",
        sourceKey = repo, source = { repo.pathwayTopics(it) }, data = data, onOpen = onOpen, onBack = onBack,
    )
}

@Composable
fun GlossaryScreen(repo: MedRepository, data: AppData, onBack: () -> Unit, initialQuery: String = "") {
    var q by remember(initialQuery) { mutableStateOf(initialQuery) }
    // FTS over hundreds of thousands of terms: 160 ms after the last keystroke, on IO.
    var entries by remember { mutableStateOf<List<GlossaryEntry>>(emptyList()) }
    LaunchedEffect(q, repo) {
        delay(160)
        entries = withContext(Dispatchers.IO) { repo.searchGlossary(q) }
    }
    val total = LocalRepoData.current.glossaryCount
    LaunchedEffect(Unit) {
        if (total == 0) {
            data.log(LogLevel.Warn, "Glossary", "Opened · no glossary pack installed · import one in Settings › Modules")
        } else {
            data.log(LogLevel.Info, "Glossary", "Opened · $total terms")
        }
    }
    val groups = entries.groupBy { it.term.firstOrNull()?.uppercaseChar() ?: '#' }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = lazyPad(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { ScreenHeader("Glossary", "Abbreviations and definitions · $total terms", onBack) }
        item { SearchField(q, { q = it }, "Search terms") }
        if (entries.isEmpty()) item {
            Muted(
                if (total == 0 && q.isBlank()) "No glossary pack is installed. Import the glossary pack in Settings › Modules."
                else "No terms match “${q.trim()}”.",
                Modifier.padding(16.dp),
            )
        }
        groups.forEach { (letter, group) ->
            item { SectionLabel(letter.toString()) }
            item {
                MedCard {
                    group.forEachIndexed { i, entry ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(entry.term, Modifier.width(64.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            val glocator = "glossary:${entry.term}"
                            LongPressText(
                                highlightSaved(entry.definition, savedHighlights(data, glocator), Med.extras.green.fg),
                                Modifier.weight(1f), "Glossary: ${entry.term}", MaterialTheme.typography.bodyMedium,
                                locator = glocator,
                            )
                        }
                        if (i < group.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}
