package com.medos.mobile.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medos.mobile.PlatformBackHandler
import com.medos.mobile.data.*
import com.medos.mobile.data.packs.qbankFamilies
import com.medos.mobile.loadPackImage
import com.medos.mobile.saveMedOsFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone

@Composable
private fun Muted(t: String, m: Modifier = Modifier) =
    Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * A pack-supplied Q-Bank icon when the source shipped one beside its database, otherwise the
 * semantic fallback. The path is pack-relative, so it is resolved through the installed pack store.
 */
@Composable
private fun BankIcon(packId: String, iconPath: String?, fallback: ImageVector, tone: Tone) {
    val packs = LocalPacks.current
    val absolute = remember(packs, packId, iconPath) {
        iconPath?.let { packs?.store?.file(packId, it) }
    }
    val bitmap = remember(absolute) { absolute?.let { loadPackImage(it) } }
    if (bitmap != null) {
        Image(
            bitmap, contentDescription = null,
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentScale = ContentScale.Fit,
        )
    } else {
        IconChip(fallback, tone, size = 40.dp)
    }
}

/**
 * Q-Bank in three steps: pick a bank, pick a subject inside it, then answer a block.
 *
 * The steps are driven by [AppData.activeQuizBankId] / [AppData.activeQuizSubjectId] rather than
 * by a local counter, so coming back from the player lands on the subject you started, and a
 * process death does not drop you at the bank list again.
 */
@Composable
fun QBankScreen(repo: MedRepository, data: AppData, onOpen: (String) -> Unit, onBack: (() -> Unit)? = null) {
    val x = Med.extras
    val tone = x.amber
    val rd = LocalRepoData.current
    val banks = rd.quizBanks
    val bank = banks.firstOrNull { it.id == data.activeQuizBankId }
    var query by rememberSaveable { mutableStateOf("") }
    var subjectQuery by rememberSaveable { mutableStateOf("") }
    // First picker level. Saved state keeps the chosen source across a process death; a source
    // whose pack was uninstalled is dropped so we never show an empty family.
    var family by rememberSaveable { mutableStateOf<String?>(null) }
    val families = remember(banks) { qbankFamilies(banks) }

    // A stale recent falls back here with a preselected family; consume that one-shot hint.
    LaunchedEffect(Unit) {
        data.activeQuizFamily?.let { hint ->
            if (family == null) family = hint
            data.activeQuizFamily = null
        }
    }

    LaunchedEffect(families) {
        if (family != null && family !in families) family = null
    }

    LaunchedEffect(rd.loaded) {
        if (!rd.loaded) return@LaunchedEffect
        if (banks.isEmpty()) {
            data.log(LogLevel.Warn, "Q-Bank", "Opened · no Q-bank pack installed · import one in Settings › Modules")
        } else {
            data.log(LogLevel.Info, "Q-Bank", "Opened · ${banks.size} bank(s) · ${rd.quizQuestionCount} questions")
        }
    }

    val leaveBank = {
        data.activeQuizBankId = null
        data.activeQuizSubjectId = null
        data.activeQuizSystemId = null
        subjectQuery = ""
    }

    // Back walks subjects → banks → sources, then leaves Q-Bank to the parent.
    PlatformBackHandler(enabled = bank != null || family != null) {
        if (bank != null) leaveBank() else family = null
    }

    if (bank == null) {
        if (family == null || families.isEmpty()) {
            FamilyPicker(
                families = families, banks = banks, loading = !rd.loaded,
                query = query, onQuery = { query = it },
                progress = data.quizProgress, resume = data.quizResume, onBack = onBack,
                onResume = { saved ->
                    data.activeQuizBankId = saved.bankId
                    data.activeQuizSubjectId = saved.subjectId
                    data.activeQuizQuestionId = saved.questionId
                    data.activeQuizSystemId = null
                    data.activeQuizTutor = saved.tutor
                    data.activeQuizBlockSize = saved.blockSize
                    data.quizRedoIds = null
                    onOpen("question")
                },
                onIncorrect = { onOpen("incorrect") },
                onPick = { picked -> family = picked; query = "" },
            )
        } else {
            BankPicker(
                family = family!!, banks = banks.filter { it.family == family },
                repo = repo, data = data,
                loading = !rd.loaded, query = query, onQuery = { query = it },
                progress = data.quizProgress,
                onBack = { family = null; query = "" },
                onPick = { picked ->
                    data.activeQuizBankId = picked.id
                    data.activeQuizSubjectId = null
                    data.activeQuizSystemId = null
                    query = ""
                    data.log(LogLevel.Info, "Q-Bank", "Bank · ${picked.name} · ${picked.usableSubjects.size} subjects · ${picked.questionCount} questions")
                },
            )
        }
    } else {
        SubjectPicker(
            bank = bank, data = data, query = subjectQuery, onQuery = { subjectQuery = it },
            onBack = leaveBank,
            onStart = { subject, systemId ->
                data.activeQuizSubjectId = subject.id
                data.activeQuizSystemId = systemId
                data.activeQuizQuestionId = null
                data.quizRedoIds = null
                data.rememberQuizSession(bank.id, subject.id)
                // With a system chosen the block is that system's questions, not the whole subject's.
                val system = systemId?.let { id -> bank.systems.firstOrNull { it.id == id } }
                val available = system?.questionCount ?: subject.questionCount
                val take = if (data.activeQuizBlockSize == -1) available
                else data.activeQuizBlockSize.coerceAtMost(available)
                data.log(
                    LogLevel.Info, "Q-Bank",
                    "Started $take questions · ${bank.name} · ${subject.name}" +
                        (system?.let { " · ${it.name}" } ?: "") +
                        " · ${if (data.activeQuizTutor) "tutor" else "timed"}",
                )
                data.addRecent(
                    ContentItem(
                        title = listOfNotNull(bank.name, subject.name, system?.name).joinToString(" · "),
                        source = Source.QBank,
                        kind = "Question block",
                        summary = "$take questions · ${if (data.activeQuizTutor) "tutor" else "timed"}",
                        route = "question:${bank.id}:${subject.id}",
                        // Path-derived identity survives a re-import that renumbers banks/subjects.
                        targetKey = QuizRecent.key(bank, subject, bank.family),
                    ),
                )
                onOpen("question")
            },
        )
    }
}

/**
 * The one-tap way back into the block the user was answering, above the provider list.
 * Bank/subject names are nullable on purpose: a saved session whose pack was uninstalled still
 * gets a Resume card, labelled from the saved ids, instead of silently disappearing.
 */
@Composable
private fun ResumeCard(bankName: String?, subjectName: String?, resume: QuizResume, answered: Int, onClick: () -> Unit) {
    val tone = Med.extras.amber
    MedCard(onClick = onClick) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Rounded.PlayCircle, null, Modifier.size(24.dp), tint = tone.fg)
                Text("Resume session", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                listOfNotNull(bankName, subjectName).joinToString(" · ").ifBlank { "Your saved session" },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Muted(
                buildString {
                    append("${resume.blockSize.takeIf { it > 0 } ?: "All"} questions")
                    append(" · ${if (resume.tutor) "tutor" else "timed"}")
                    if (answered > 0) append(" · $answered answered in this bank")
                },
            )
        }
    }
}

// ───────── Step 0: sources / families ─────────

/**
 * The top level groups the many per-exam banks by their source family — NBME's assessment forms,
 * UWorld's steps, Mehlman's books — so a flat wall of 60 banks becomes a short list of sources.
 */
@Composable
private fun FamilyPicker(
    families: List<String>, banks: List<QuizBank>, loading: Boolean,
    query: String, onQuery: (String) -> Unit, progress: QuizProgress,
    resume: QuizResume?, onBack: (() -> Unit)?,
    onResume: (QuizResume) -> Unit, onIncorrect: () -> Unit, onPick: (String) -> Unit,
) {
    val x = Med.extras
    val tone = x.amber
    val needle = query.trim()
    val shown = remember(families, banks, needle) {
        if (needle.isEmpty()) families
        else families.filter { f ->
            f.contains(needle, true) || banks.any { it.family == f && it.name.contains(needle, true) }
        }
    }
    val totalQuestions = banks.sumOf { it.questionCount }
    val answered = banks.sumOf { progress.answered(it.id) }
    // Count the same rows the Incorrect-answers screen can actually show, so the card's number and
    // the review list never disagree.
    val wrong = progress.allWrongIds().count { (bankId, _) -> banks.any { it.id == bankId } }
    val resumeBank = resume?.let { saved -> banks.firstOrNull { it.id == saved.bankId } }
    val resumeSubject = resumeBank?.usableSubjects?.firstOrNull { it.id == resume?.subjectId }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = listPadding(main = onBack == null),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ScreenHeader(
                "Q-Bank",
                if (families.isEmpty()) "Questions from your imported packs"
                else "${families.size} providers · ${banks.size} banks · ${thousands(totalQuestions)} questions",
                onBack,
            ) {
                TabBadge()
                if (answered > 0) StatusBadge("$answered answered", tone.fg, tone.bg)
            }
        }
        // A saved session always gets its Resume card, even if its pack was removed: the label
        // then falls back to the saved ids so the user knows what they are reopening.
        if (resume != null) {
            item {
                ResumeCard(
                    bankName = resumeBank?.name,
                    subjectName = resumeSubject?.name,
                    resume = resume,
                    answered = resumeBank?.let { progress.answered(it.id) } ?: 0,
                ) { onResume(resume) }
            }
        }
        if (wrong > 0) {
            item {
                MedCard(onClick = onIncorrect) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconChip(Icons.Rounded.ErrorOutline, x.rose, size = 40.dp)
                            Column(Modifier.weight(1f)) {
                                Text("Incorrect answers", style = MaterialTheme.typography.titleMedium)
                                Muted("$wrong to review · see your answer and redo just these")
                            }
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (loading && families.isEmpty()) {
            item { SkeletonList(3) }
        } else if (families.isEmpty()) {
            item {
                MedCard {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No question bank is installed", style = MaterialTheme.typography.titleMedium)
                        Muted("Import a Q-bank pack in Settings › Modules. Questions, answers, explanations and references are copied verbatim from the source.")
                    }
                }
            }
        } else {
            item { SearchField(query, onQuery, "Search sources and banks") }
            if (shown.isEmpty()) {
                item { Muted("No source matches “$needle”.", Modifier.padding(16.dp)) }
            }
            items(shown, key = { it }) { f ->
                FamilyCard(f, banks.filter { it.family == f }, progress) { onPick(f) }
            }
        }
        item { Muted("Questions, answers, explanations and references are verbatim source rows. Verify against current guidelines before clinical use.") }
    }
}

@Composable
private fun FamilyCard(family: String, banks: List<QuizBank>, progress: QuizProgress, onClick: () -> Unit) {
    val x = Med.extras
    val tone = x.amber
    val total = banks.sumOf { it.questionCount }
    val subjects = banks.sumOf { it.subjects.size }
    val answered = banks.sumOf { progress.answered(it.id) }
    val correct = banks.sumOf { progress.correct(it.id) }
    MedCard(onClick = onClick) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BankIcon(
                    banks.firstOrNull()?.packId.orEmpty(), banks.firstOrNull()?.iconPath,
                    Icons.Rounded.AccountTree, tone,
                )
                Column(Modifier.weight(1f)) {
                    Text(family, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Muted("${banks.size} banks · $subjects subjects · $total questions")
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (answered > 0) {
                MedProgress(answered.toFloat() / total.coerceAtLeast(1), Modifier.padding(top = 4.dp), tone.fg)
                Muted("$answered answered · $correct correct (${(correct * 100 / answered.coerceAtLeast(1))}%)")
            }
        }
    }
}

// ───────── Step 1: banks ─────────

@Composable
private fun BankPicker(
    family: String, banks: List<QuizBank>, repo: MedRepository, data: AppData,
    loading: Boolean, query: String, onQuery: (String) -> Unit,
    progress: QuizProgress, onBack: (() -> Unit)?, onPick: (QuizBank) -> Unit,
) {
    val x = Med.extras
    val tone = x.amber
    val needle = query.trim()
    val shown = remember(banks, needle) {
        if (needle.isEmpty()) banks
        else banks.filter { b ->
            b.name.contains(needle, true) || b.subjects.any { it.name.contains(needle, true) }
        }
    }
    val totalQuestions = banks.sumOf { it.questionCount }
    val answered = banks.sumOf { progress.answered(it.id) }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = listPadding(main = onBack == null),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ScreenHeader(
                family,
                if (banks.isEmpty()) "Questions from your imported packs"
                else "${banks.size} banks · $totalQuestions questions",
                onBack,
            ) {
                TabBadge()
                if (answered > 0) StatusBadge("$answered answered", tone.fg, tone.bg)
            }
        }
        if (loading && banks.isEmpty()) {
            item { SkeletonList(3) }
        } else if (banks.isEmpty()) {
            item {
                MedCard {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No question bank is installed", style = MaterialTheme.typography.titleMedium)
                        Muted("Import a Q-bank pack in Settings › Modules. Questions, answers, explanations and references are copied verbatim from the source.")
                    }
                }
            }
        } else {
            item { SearchField(query, onQuery, "Search banks and subjects") }
            if (shown.isEmpty()) {
                item { Muted("No bank or subject matches “$needle”.", Modifier.padding(16.dp)) }
            }
            items(shown, key = { it.id }) { b ->
                BankCard(b, progress, { onPick(b) })
            }
        }
        if (banks.isNotEmpty()) item { ExportCard(repo, data, banks) }
        item { Muted("Questions, answers, explanations and references are verbatim source rows. Verify against current guidelines before clinical use.") }
    }
}

/** One printable question block for the PDF export. */
private fun pdfQuestionBlock(q: QuizQuestion): String {
    val answers = q.answers.sortedBy { it.answerId }
    val options = answers.joinToString("\n") { "  ${it.answerId}. ${it.text}" }
    val correct = answers.firstOrNull { it.answerId == q.correctAnswerId }
    return buildList {
        add("Question ${q.id}: ${q.prompt}")
        if (options.isNotBlank()) { add("Options:"); add(options) }
        add("Correct: ${correct?.text ?: "not marked in source"}")
        q.explanation.takeIf { it.isNotBlank() }?.let { add("Explanation: $it") }
        q.hint?.takeIf { it.isNotBlank() }?.let { add("Hint: $it") }
    }.joinToString("\n")
}

internal fun exportStamp(): String {
    val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    val p = { n: Int -> n.toString().padStart(2, '0') }
    return "${now.year}${p(now.monthNumber)}${p(now.dayOfMonth)}-${p(now.hour)}${p(now.minute)}"
}

/**
 * Export every bank in this family as Anki decks and printable PDFs, one file per bank. Files land
 * in the shared MedOs folder next to backups, so they can be picked up from a computer or shared.
 * Nothing leaves the device until the user moves the file themselves.
 */
@Composable
private fun ExportCard(repo: MedRepository, data: AppData, banks: List<QuizBank>) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val count = banks.size
    MedCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Export questions", style = MaterialTheme.typography.titleMedium)
            Muted("One file per bank in the MedOs folder. Anki: File › Import, note type Basic, Tab separator, Allow HTML. PDFs open in any reader.")

            fun runExport(kind: String, export: (QuizBank, List<QuizQuestion>, String) -> Pair<String, String>?) {
                busy = true
                scope.launch {
                    val message = withContext(Dispatchers.IO) {
                        runCatching {
                            val stamp = exportStamp()
                            var files = 0
                            var notes = 0
                            for (bank in banks) {
                                val questions = repo.quizQuestions(bank.id, limit = Int.MAX_VALUE)
                                val out = export(bank, questions, stamp) ?: continue
                                if (saveMedOsFile(out.first, out.second) != null) {
                                    files++
                                    notes += questions.size
                                }
                            }
                            if (files == 0) "Nothing was written. Check storage access for the MedOs folder."
                            else "Saved $files $kind file${if (files == 1) "" else "s"} · $notes questions to the MedOs folder"
                        }.getOrElse { "Export failed: ${it.message ?: "unknown error"}" }
                    }
                    note = message
                    data.log(LogLevel.Info, "Q-Bank", "$kind export · $message")
                    busy = false
                }
            }

            MedButton("Export $count bank${if (count == 1) "" else "s"} to Anki", {
                runExport("Anki") { bank, questions, stamp ->
                    val deck = AnkiExport.build(bank.name, questions, stamp)
                    if (deck.noteCount == 0) null else deck.fileName to deck.text
                }
            }, Modifier.fillMaxWidth(), enabled = !busy, icon = Icons.Rounded.Download)

            MedButton("Export $count bank${if (count == 1) "" else "s"} to PDF", {
                runExport("PDF") { bank, questions, stamp ->
                    if (questions.isEmpty()) null else {
                        val doc = PdfExport.build(bank.name, questions.map(::pdfQuestionBlock), stamp)
                        doc.fileName to doc.text
                    }
                }
            }, Modifier.fillMaxWidth(), enabled = !busy, icon = Icons.Rounded.PictureAsPdf)

            note?.let { Muted(it) }
        }
    }
}

@Composable
private fun BankCard(bank: QuizBank, progress: QuizProgress, onClick: () -> Unit) {
    val x = Med.extras
    val tone = x.amber
    val answered = progress.answered(bank.id)
    val correct = progress.correct(bank.id)
    MedCard(onClick = onClick) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BankIcon(bank.packId, bank.iconPath, Icons.Rounded.Quiz, tone)
                Column(Modifier.weight(1f)) {
                    Text(bank.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Muted("${bank.usableSubjects.size} subjects · ${bank.questionCount} questions")
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (answered > 0) {
                MedProgress(answered.toFloat() / bank.questionCount.coerceAtLeast(1), Modifier.padding(top = 4.dp), tone.fg)
                Muted("$answered answered · $correct correct (${(correct * 100 / answered.coerceAtLeast(1))}%)")
            }
        }
    }
}

// ───────── Step 2: subjects ─────────

@Composable
private fun SubjectPicker(
    bank: QuizBank, data: AppData, query: String, onQuery: (String) -> Unit,
    onBack: () -> Unit, onStart: (QuizSubject, Int?) -> Unit,
) {
    val x = Med.extras
    val tone = x.amber
    val needle = query.trim()
    val systems = remember(bank) { bank.systems.filter { it.questionCount > 0 } }
    val subjects = remember(bank, needle) {
        val usable = bank.usableSubjects
        if (needle.isEmpty()) usable else usable.filter { it.name.contains(needle, true) }
    }
    val selected = bank.usableSubjects.firstOrNull { it.id == data.activeQuizSubjectId }
    val systemId = data.activeQuizSystemId
    val answered = data.quizProgress.answered(bank.id)
    val correct = data.quizProgress.correct(bank.id)
    val block = data.activeQuizBlockSize
    val tutor = data.activeQuizTutor
    val startCount = selected?.let { s ->
        // The system narrows the block, so count its questions, not the whole subject's.
        val available = systemId?.let { id -> systems.firstOrNull { it.id == id }?.questionCount } ?: s.questionCount
        if (block == -1) available else block.coerceAtMost(available)
    } ?: 0
    var showCount by remember { mutableStateOf(false) }
    var countInput by remember { mutableStateOf("") }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding(),
            // Reserve room for the floating dock so the last subject is never hidden under it.
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp,
                bottom = 300.dp + LocalBarLift.current),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
        item {
            ScreenHeader(bank.name, "${bank.usableSubjects.size} subjects · ${bank.questionCount} questions", onBack) { TabBadge() }
        }
        item {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Progress", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (answered == 0) "Not started" else "$answered / ${bank.questionCount}",
                            style = MaterialTheme.typography.labelLarge, color = tone.fg,
                        )
                    }
                    MedProgress(answered.toFloat() / bank.questionCount.coerceAtLeast(1), color = tone.fg)
                    Muted(
                        if (answered == 0) "Answers are saved on this device as you go."
                        else "$correct correct · ${(correct * 100 / answered.coerceAtLeast(1))}% accuracy",
                    )
                }
            }
        }
        if (systems.size > 1) {
            item { SectionLabel("System") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { SystemChip("All systems", systemId == null, tone) { data.activeQuizSystemId = null } }
                    items(systems, key = { it.id }) { s ->
                        SystemChip(s.name, systemId == s.id, tone) {
                            data.activeQuizSystemId = if (systemId == s.id) null else s.id
                        }
                    }
                }
            }
        }
        item { SearchField(query, onQuery, "Search subjects") }
        item { SectionLabel("Subjects") }
        if (subjects.isEmpty()) {
            item { Muted("No subject matches “$needle”.", Modifier.padding(16.dp)) }
        }
        items(subjects, key = { it.id }) { s ->
            val on = s.id == data.activeQuizSubjectId
            SubjectCard(s, on) {
                data.activeQuizSubjectId = s.id
                data.activeQuizQuestionId = null
            }
        }
        }
        // A floating dock keeps the block setup in reach while the subject list scrolls.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .imePadding().navigationBarsPadding()
                .padding(bottom = LocalBarLift.current)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            QBankStartBar(
                tutor = tutor, onTutor = { data.activeQuizTutor = true },
                onTimed = { data.activeQuizTutor = false },
                count = block.coerceAtLeast(-1), onCount = { data.activeQuizBlockSize = it },
                onTypeCount = {
                    countInput = if (block == -1) "" else block.toString()
                    showCount = true
                },
                canMinus = block > 10, canPlus = true,
                selected = selected,
                startCount = startCount,
                onStart = { selected?.let { onStart(it, systemId) } },
            )
        }
    }
    if (showCount) AlertDialog(
        onDismissRequest = { showCount = false },
        title = { Text("Questions per block") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Muted("Type an exact number, or leave blank for every question in the subject.")
                OutlinedTextField(
                    countInput, { countInput = it },
                    label = { Text("Number of questions") },
                    placeholder = { Text("All") },
                    singleLine = true, maxLines = 1,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val n = countInput.trim().toIntOrNull()
                data.activeQuizBlockSize = if (n == null || n <= 0) -1 else n
                showCount = false
            }) { Text("Set") }
        },
        dismissButton = { TextButton({ showCount = false }) { Text("Cancel") } },
    )
} // close SubjectPicker

/** Formats an integer with thousands separators (1,677). */
fun thousands(n: Int): String {
    val s = n.toString()
    return if (s.length <= 3) s else s.dropLast(3) + "," + s.takeLast(3)
}

/**
 * Inline start bar for Q-Bank block setup: tutor / timed switch, a question-count stepper
 * (−/+ 10, or tap the number to type an exact count), a one-line summary and the Start button.
 */
@Composable
fun QBankStartBar(
    tutor: Boolean, onTutor: () -> Unit, onTimed: () -> Unit,
    count: Int, onCount: (Int) -> Unit, onTypeCount: () -> Unit, canMinus: Boolean, canPlus: Boolean,
    selected: QuizSubject?, startCount: Int, onStart: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val summary = when {
        selected == null -> "Choose a subject to begin"
        else -> "${selected.name} · ${thousands(startCount)} questions · ${if (tutor) "tutor" else "timed"}"
    }
    val enabled = selected != null && startCount > 0
    val startLabel = if (selected == null) "Choose a subject" else "Start reading"

    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(cs.surfaceContainerHigh)
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(28.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(summary, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 2)
        // Manual block presets: pick a size directly instead of only stepping ±10 or typing one.
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf(10, 20, 40, -1)) { n ->
                FilterChip(
                    selected = count == n,
                    onClick = { onCount(n) },
                    label = { Text(if (n == -1) "All questions" else "$n questions") },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Tutor / timed toggle, two chips in one rounded box.
            Row(modifier = Modifier.height(42.dp).clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerHighest).padding(3.dp)) {
                val tutorOn = tutor
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(13.dp))
                        .background(if (tutorOn) cs.primaryContainer else Color.Transparent)
                        .clickable(onClick = onTutor),
                    contentAlignment = Alignment.Center,
                ) { Text("Tutor", style = MaterialTheme.typography.labelLarge, color = if (tutorOn) cs.onPrimaryContainer else cs.onSurfaceVariant, fontWeight = if (tutorOn) FontWeight.Bold else FontWeight.Medium) }
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(13.dp))
                        .background(if (!tutorOn) cs.primaryContainer else Color.Transparent)
                        .clickable(onClick = onTimed),
                    contentAlignment = Alignment.Center,
                ) { Text("Timed", style = MaterialTheme.typography.labelLarge, color = if (!tutorOn) cs.onPrimaryContainer else cs.onSurfaceVariant, fontWeight = if (!tutorOn) FontWeight.Bold else FontWeight.Medium) }
            }
            // Question-count stepper: − / "N Q" (tap to type) / +
            Row(Modifier.height(42.dp).clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerHighest), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ onCount(count - 10) }, Modifier.size(40.dp), enabled = canMinus) {
                    Icon(Icons.Rounded.Remove, "Fewer questions", Modifier.size(18.dp))
                }
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onTypeCount)
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(if (count == -1) "All" else "$count Q", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Icon(Icons.Rounded.Edit, "Type an exact count", Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                    }
                }
                IconButton({ onCount(count + 10) }, Modifier.size(40.dp), enabled = canPlus) {
                    Icon(Icons.Rounded.Add, "More questions", Modifier.size(18.dp))
                }
            }
        }
        Button(
            onStart, Modifier.fillMaxWidth().height(50.dp), enabled = enabled, shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary, disabledContainerColor = cs.surfaceVariant, disabledContentColor = cs.onSurfaceVariant),
        ) {
            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(startLabel, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@Composable
private fun SubjectCard(subject: QuizSubject, selected: Boolean, onClick: () -> Unit) {
    val x = Med.extras
    val tone = x.amber
    val shape = MaterialTheme.shapes.large
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) tone.bg else MaterialTheme.colorScheme.surfaceContainerLow)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) tone.fg else MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(subject.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Muted(
                if (subject.questionCount >= subject.sourceCount || subject.sourceCount == 0) "${subject.questionCount} questions"
                else "${subject.questionCount} of ${subject.sourceCount} questions imported",
            )
        }
        if (selected) Icon(Icons.Rounded.CheckCircle, null, tint = tone.fg, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun SystemChip(label: String, on: Boolean, tone: Tone, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.height(36.dp).widthIn(max = 240.dp).clip(shape)
            .background(if (on) tone.fg.copy(alpha = 0.18f) else Color.Transparent)
            .border(1.dp, if (on) tone.fg else MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (on) tone.fg else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModeChip(label: String, on: Boolean, tone: Tone, modifier: Modifier, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier.height(40.dp).clip(shape).background(if (on) tone.fg.copy(alpha = 0.2f) else Color.Transparent)
            .border(1.dp, if (on) tone.fg else MaterialTheme.colorScheme.outlineVariant, shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge,
            color = if (on) tone.fg else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SolidButton(
    text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone,
    modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit,
) {
    val ink = if (tone.fg.luminance() > 0.45f) Color(0xFF0B1214) else Color.White
    Button(
        onClick, modifier.height(48.dp), enabled = enabled, shape = RoundedCornerShape(15.dp),
        colors = ButtonDefaults.buttonColors(containerColor = tone.fg, contentColor = ink),
    ) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
