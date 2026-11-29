package com.medos.mobile.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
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
import com.medos.mobile.data.packs.QBankGroup
import com.medos.mobile.data.packs.banksForGroup
import com.medos.mobile.data.packs.canStartRefresh
import com.medos.mobile.data.packs.displayBankTitle
import com.medos.mobile.data.packs.qbankGroups
import com.medos.mobile.data.packs.qualifiedBankTitles
import com.medos.mobile.data.packs.refreshing
import com.medos.mobile.data.packs.resolveFamilyGroup
import com.medos.mobile.data.packs.sortedBanks
import com.medos.mobile.data.packs.visibleFamilyRows
import com.medos.mobile.saveMedOsFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import com.medos.mobile.ui.LocalPacks
import com.medos.mobile.ui.LocalRepoData
import com.medos.mobile.ui.QuizQuestionLoads
import com.medos.mobile.ui.rememberPackImage
import com.medos.mobile.ui.components.*
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone

@Composable
private fun Muted(t: String, m: Modifier = Modifier) =
    Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * A pack-supplied Q-Bank icon when the source shipped one beside its database, otherwise the
 * semantic fallback. The path is pack-relative, so it is resolved through the installed pack store
 * on IO: store.file() does canonical-file checks and can materialise a lazy ZIP entry, neither of
 * which belongs in composition. bankIcon() excludes lazy entries, so icons never extract here.
 */
@Composable
private fun BankIcon(packId: String, iconPath: String?, fallback: ImageVector, tone: Tone) {
    val packs = LocalPacks.current
    val absolute by produceState<String?>(null, packs, packId, iconPath) {
        value = withContext(Dispatchers.IO) {
            iconPath?.let { packs?.store?.file(packId, it) }
        }
    }
    // A card is 40 dp: decode only what we draw, off the UI thread, and keep it cached by path.
    val bitmap = rememberPackImage(absolute, 96)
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
 * A picker list with session scroll memory. The state is created from the saved position for this
 * key, and writes back only while the unfiltered, loaded list is on screen: a search result or a
 * loading skeleton must never overwrite the user's place in the real list. Stale indices are
 * clamped to the live item count before they are stored.
 */
@Composable
private fun rememberPickerList(data: AppData, key: String, enabled: Boolean): LazyListState {
    val state = remember(key) {
        val saved = data.qBankScroll(key)
        LazyListState(saved?.index ?: 0, saved?.offset ?: 0)
    }
    LaunchedEffect(state, enabled) {
        if (!enabled) return@LaunchedEffect
        val count = state.layoutInfo.totalItemsCount
        if (count > 0 && state.firstVisibleItemIndex >= count) state.scrollToItem(count - 1)
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (index, offset) ->
                val total = state.layoutInfo.totalItemsCount
                if (total > 0) data.rememberQBankScroll(key, index.coerceIn(0, total - 1), offset)
            }
    }
    return state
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
    var refreshInFlight by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val isRefreshing = refreshing(rd.loaded, false, refreshInFlight)
    val onRefresh: () -> Unit = {
        if (canStartRefresh(rd.loaded, false, refreshInFlight)) {
            refreshInFlight = true
            scope.launch {
                try { rd.reload() } finally { refreshInFlight = false }
            }
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var subjectQuery by rememberSaveable { mutableStateOf("") }
    // First picker level: a family, not a source-scoped key. Saved under the old key so a process
    // death from an earlier build migrates its legacy `family:<scope>:<family>` value to the one
    // live family card; resolveFamilyGroup also rejects a family whose pack is gone.
    var selectedFamily by rememberSaveable(key = "selectedKey") { mutableStateOf<String?>(null) }
    val groups = remember(banks) { qbankGroups(banks) }
    val bankTitles = remember(banks) { qualifiedBankTitles(banks) }
    val selected = remember(groups, selectedFamily) { resolveFamilyGroup(groups, selectedFamily) }

    // Duration-only, like more_sheet_first_open: one structured line for the time from the first
    // composition to the picker becoming interactive. No content, no new setting.
    val opened = remember { Diagnostics.mark() }
    LaunchedEffect(Unit) {
        data.logEvent(Diagnostics.Phase.NAV, "qbank_first_open", durMs = Diagnostics.elapsedMs(opened))
    }

    // Normalise a migrated key once banks load; an uninstalled family falls back to the top level.
    LaunchedEffect(groups, selectedFamily) {
        val saved = selectedFamily ?: return@LaunchedEffect
        val canonical = resolveFamilyGroup(groups, saved)?.family
        when {
            canonical != null && canonical != saved -> selectedFamily = canonical
            canonical == null && banks.isNotEmpty() && bank == null -> selectedFamily = null
        }
    }

    // A stale recent falls back here with a preselected family. Its hint only carries a family
    // name, so resolve it against the live rows instead of guessing from the first bank: only a
    // family that still has banks is opened. Wait for banks before consuming the one-shot hint.
    LaunchedEffect(groups) {
        val hint = data.activeQuizFamily ?: return@LaunchedEffect
        if (selectedFamily.isNullOrBlank()) {
            resolveFamilyGroup(groups, hint)?.let { selectedFamily = it.family }
        }
        if (banks.isNotEmpty()) data.activeQuizFamily = null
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
        // A deep link can open a bank without a family selection. Keep that bank's family so Back
        // lands on the bank list, not at the top-level family cards.
        bank?.family?.takeIf { it.isNotBlank() }?.let { selectedFamily = it }
        data.activeQuizBankId = null
        data.activeQuizSubjectId = null
        data.activeQuizSystemId = null
        data.quizMixedSubjectIds = emptySet()
        data.quizCountNote = null
        subjectQuery = ""
    }

    // Back walks subjects → banks → families, then leaves Q-Bank to the parent. Leaving a bank
    // keeps its family for the bank list; leaving that list clears the family.
    PlatformBackHandler(enabled = bank != null || selected != null) {
        if (bank != null) leaveBank() else selectedFamily = null
    }

    if (bank == null) {
        if (selected == null || groups.isEmpty()) {
            FamilyPicker(
                groups = groups, banks = banks, titles = bankTitles, loading = !rd.loaded,
                data = data, refreshing = isRefreshing, onRefresh = onRefresh,
                query = query, onQuery = { query = it },
                progress = data.quizProgress, resume = data.quizResume, onBack = onBack,
                onResume = { saved ->
                    data.activeQuizBankId = saved.bankId
                    data.activeQuizSubjectId = saved.subjectId
                    data.activeQuizQuestionId = saved.questionId
                    data.activeQuizSystemId = null
                    // Restore the mixed set too: a mixed block must resume across subjects, not
                    // silently become a single-subject block. Old saves carry an empty set.
                    data.quizMixedSubjectIds = saved.mixedSubjectIds
                    data.quizCountNote = null
                    data.activeQuizTutor = saved.tutor
                    data.activeQuizBlockSize = saved.blockSize
                    data.quizRedoIds = null
                    onOpen("question")
                },
                onIncorrect = { onOpen("incorrect") },
                onPick = { picked ->
                    selectedFamily = picked.family
                    query = ""
                },
            )
        } else {
            val row = selected!!
            BankPicker(
                banks = banksForGroup(banks, row), family = row.family,
                titles = bankTitles, repo = repo, data = data,
                loading = !rd.loaded, query = query, onQuery = { query = it },
                progress = data.quizProgress,
                onBack = { selectedFamily = null; query = "" },
                onPick = { picked ->
                    data.activeQuizBankId = picked.id
                    data.activeQuizSubjectId = null
                    data.activeQuizSystemId = null
                    data.quizMixedSubjectIds = emptySet()
                    data.quizCountNote = null
                    query = ""
                    data.log(LogLevel.Info, "Q-Bank", "Bank · ${picked.name} · ${picked.usableSubjects.size} subjects · ${picked.questionCount} questions")
                },
            )
        }
    } else {
        SubjectPicker(
            bank = bank, title = bankTitles[bank.id] ?: displayBankTitle(bank),
            data = data, query = subjectQuery, onQuery = { subjectQuery = it },
            onBack = leaveBank,
            onStart = {
                val mixedIds = data.quizMixedSubjectIds
                val chosen = if (mixedIds.isNotEmpty()) bank.usableSubjects.filter { it.id in mixedIds }
                else listOfNotNull(bank.usableSubjects.firstOrNull { it.id == data.activeQuizSubjectId })
                val subject = chosen.firstOrNull()
                if (subject == null) {
                    data.quizCountNote = "Choose subjects to begin"
                } else {
                    // A mixed block spans subjects; the bank-wide system filter cannot be applied
                    // per subject, so it is cleared rather than reporting a count it cannot honour.
                    val systemId = if (mixedIds.isEmpty()) data.activeQuizSystemId else null
                    data.activeQuizSubjectId = subject.id
                    data.activeQuizSystemId = systemId
                    data.activeQuizQuestionId = null
                    data.quizRedoIds = null
                    data.rememberQuizSession(bank.id, subject.id)
                    // With a system chosen the block is that system's questions, not the whole subject's.
                    val system = systemId?.let { id -> bank.systems.firstOrNull { it.id == id } }
                    val available = if (mixedIds.isNotEmpty()) chosen.sumOf { it.questionCount }
                    else system?.questionCount ?: subject.questionCount
                    val take = if (data.activeQuizBlockSize == -1) available
                    else data.activeQuizBlockSize.coerceIn(1, available.coerceAtLeast(1))
                    data.log(
                        LogLevel.Info, "Q-Bank",
                        "Started $take questions · ${bank.name} · " +
                            (if (mixedIds.isNotEmpty()) "${chosen.size} mixed subjects" else subject.name) +
                            (system?.let { " · ${it.name}" } ?: "") +
                            " · ${if (data.activeQuizTutor) "tutor" else "timed"}",
                    )
                    data.addRecent(
                        ContentItem(
                            title = listOfNotNull(bankTitles[bank.id] ?: displayBankTitle(bank),
                                if (mixedIds.isNotEmpty()) "${chosen.size} mixed subjects" else subject.name,
                                system?.name).joinToString(" · "),
                            source = Source.QBank,
                            kind = "Question block",
                            summary = "$take questions · ${if (data.activeQuizTutor) "tutor" else "timed"}",
                            route = "question:${bank.id}:${subject.id}",
                            // Path-derived identity survives a re-import that renumbers banks/subjects.
                            targetKey = QuizRecent.key(bank, subject, bank.family),
                        ),
                    )
                    onOpen("question")
                }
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

// ───────── Step 0: families ─────────

/**
 * The top level shows one card per family across every installed source, so a flat wall of banks
 * becomes a short list of families that can each be opened to see its banks and subjects.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FamilyPicker(
    groups: List<QBankGroup>, banks: List<QuizBank>, titles: Map<Int, String>, loading: Boolean,
    data: AppData, refreshing: Boolean, onRefresh: () -> Unit,
    query: String, onQuery: (String) -> Unit, progress: QuizProgress,
    resume: QuizResume?, onBack: (() -> Unit)?,
    onResume: (QuizResume) -> Unit, onIncorrect: () -> Unit, onPick: (QBankGroup) -> Unit,
) {
    val x = Med.extras
    val tone = x.amber
    val needle = query.trim()
    // Grouping is already family-only (QBankFamily.qbankGroups). Search stays a pure filter over
    // those live rows, including the bank and source text behind each family, never a second key.
    val shown = remember(groups, needle) {
        if (needle.isEmpty()) groups
        else groups.filter { row ->
            row.family.contains(needle, true) || row.displayTitle.contains(needle, true) ||
                row.banks.any { b ->
                    (titles[b.id] ?: displayBankTitle(b)).contains(needle, true) ||
                        b.sourceTitle.contains(needle, true)
                }
        }
    }
    val listState = rememberPickerList(data, QBankScrollKeys.FAMILIES, !loading && needle.isEmpty())
    val totalQuestions = banks.sumOf { it.questionCount }
    val answered = banks.sumOf { progress.answered(it.id) }
    // Count the same rows the Incorrect-answers screen can actually show, so the card's number and
    // the review list never disagree. wrongCount() is the per-bank form of allWrongIds(): the old
    // cross product scanned up to 5000 records for each of 77 banks on every recomposition.
    val wrong = banks.sumOf { progress.wrongCount(it.id) }
    val resumeBank = resume?.let { saved -> banks.firstOrNull { it.id == saved.bankId } }
    val resumeSubject = resumeBank?.usableSubjects?.firstOrNull { it.id == resume?.subjectId }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = listPadding(main = onBack == null),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                ScreenHeader(
                    "Q-Bank",
                    if (groups.isEmpty()) "Questions from your imported packs"
                    else "${groups.size} families · ${banks.size} banks · ${thousands(totalQuestions)} questions",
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
                        bankName = resumeBank?.let { titles[it.id] ?: displayBankTitle(it) },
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
                                Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(x.rose.bg), contentAlignment = Alignment.Center) {
                                    Text("$wrong", style = MaterialTheme.typography.titleMedium, color = x.rose.fg, fontWeight = FontWeight.Bold)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text("Review incorrect answers", style = MaterialTheme.typography.titleMedium)
                                    Muted("$wrong to review · see your answer and redo just these")
                                }
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (loading && groups.isEmpty()) {
                item { SkeletonList(3) }
            } else if (groups.isEmpty()) {
                item {
                    MedCard {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("No question bank is installed", style = MaterialTheme.typography.titleMedium)
                            Muted("Import a Q-bank pack in Settings › Modules. Questions, answers, explanations and references are copied verbatim from the source.")
                        }
                    }
                }
            } else {
                item { SearchField(query, onQuery, "Search families and banks") }
                if (needle.isNotEmpty()) item {
                    Muted("${shown.size} of ${groups.size} families match “$needle”.", Modifier.padding(horizontal = 16.dp))
                }
                if (shown.isEmpty()) {
                    item { Muted("No family matches “$needle”.", Modifier.padding(16.dp)) }
                }
                items(visibleFamilyRows(shown), key = { it.key }) { row ->
                    FamilyCard(row.displayTitle.ifBlank { row.family }, row.banks, progress) { onPick(row) }
                }
            }
            item { Muted("Questions, answers, explanations and references are verbatim source rows. Verify against current guidelines before clinical use.") }
        }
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
                    Muted("${banks.size} banks · $subjects subjects · ${thousands(total)} questions")
                }
                Text("${answered * 100 / total.coerceAtLeast(1)}%", style = MaterialTheme.typography.labelLarge, color = tone.fg)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            MedProgress(answered.toFloat() / total.coerceAtLeast(1), Modifier.padding(top = 4.dp), tone.fg)
            Muted(
                if (answered == 0) "Not started · $total questions"
                else "$answered answered · $correct correct (${(correct * 100 / answered.coerceAtLeast(1))}%)",
            )
        }
    }
}

// ───────── Step 1: banks ─────────

@Composable
private fun BankPicker(
    banks: List<QuizBank>, family: String, titles: Map<Int, String>,
    repo: MedRepository, data: AppData,
    loading: Boolean, query: String, onQuery: (String) -> Unit,
    progress: QuizProgress, onBack: (() -> Unit)?, onPick: (QuizBank) -> Unit,
) {
    val x = Med.extras
    val tone = x.amber
    val needle = query.trim()
    val shown = remember(banks, titles, needle) {
        val matching = if (needle.isEmpty()) banks
        else banks.filter { b ->
            (titles[b.id] ?: displayBankTitle(b)).contains(needle, true) ||
                b.subjects.any { it.name.contains(needle, true) }
        }
        sortedBanks(matching)
    }
    val listState = rememberPickerList(data, QBankScrollKeys.banks(family), !loading && needle.isEmpty())
    val answered = banks.sumOf { progress.answered(it.id) }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        state = listState,
        contentPadding = listPadding(main = onBack == null),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ScreenHeader("", null, onBack) {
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
            if (needle.isNotEmpty()) item {
                Muted("${shown.size} of ${banks.size} banks match “$needle”.", Modifier.padding(horizontal = 16.dp))
            }
            if (shown.isEmpty()) {
                item { Muted("No bank or subject matches “$needle”.", Modifier.padding(16.dp)) }
            }
            items(shown, key = { it.id }) { b ->
                BankCard(titles[b.id] ?: displayBankTitle(b), b, progress, { onPick(b) })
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
            Text("Export / Print (PDF)", style = MaterialTheme.typography.titleMedium)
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
                                val questions = QuizQuestionLoads.all(repo, bank.id)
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
private fun BankCard(title: String, bank: QuizBank, progress: QuizProgress, onClick: () -> Unit) {
    val x = Med.extras
    val tone = x.amber
    val answered = progress.answered(bank.id)
    val correct = progress.correct(bank.id)
    MedCard(onClick = onClick) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BankIcon(bank.packId, bank.iconPath, Icons.Rounded.Quiz, tone)
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Muted("${bank.usableSubjects.size} subjects · ${thousands(bank.questionCount)} questions")
                }
                Text("${answered * 100 / bank.questionCount.coerceAtLeast(1)}%", style = MaterialTheme.typography.labelLarge, color = tone.fg)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            MedProgress(answered.toFloat() / bank.questionCount.coerceAtLeast(1), Modifier.padding(top = 4.dp), tone.fg)
            Muted(
                if (answered == 0) "Not started · ${bank.questionCount} questions"
                else "$answered answered · $correct correct (${(correct * 100 / answered.coerceAtLeast(1))}%)",
            )
        }
    }
}

// ───────── Step 2: subjects ─────────

@Composable
private fun SubjectPicker(
    bank: QuizBank, title: String, data: AppData, query: String, onQuery: (String) -> Unit,
    onBack: () -> Unit, onStart: () -> Unit,
) {
    val x = Med.extras
    val tone = x.amber
    val needle = query.trim()
    val systems = remember(bank) { bank.systems.filter { it.questionCount > 0 } }
    val subjects = remember(bank, needle) {
        val usable = bank.usableSubjects
        if (needle.isEmpty()) usable else usable.filter { it.name.contains(needle, true) }
    }
    val mixedIds = data.quizMixedSubjectIds
    var mixed by remember(bank) { mutableStateOf(mixedIds.isNotEmpty()) }
    val chosen = bank.usableSubjects.filter { it.id in mixedIds }
    val selected = if (mixed) chosen.firstOrNull() else bank.usableSubjects.firstOrNull { it.id == data.activeQuizSubjectId }
    val systemId = if (mixed) null else data.activeQuizSystemId
    val answered = data.quizProgress.answered(bank.id)
    val correct = data.quizProgress.correct(bank.id)
    val block = data.activeQuizBlockSize
    val tutor = data.activeQuizTutor
    // The ceiling is the real number of questions the chosen pool can supply — never a guess.
    val available = when {
        mixed && chosen.isNotEmpty() -> chosen.sumOf { it.questionCount }
        selected != null -> systemId?.let { id -> systems.firstOrNull { it.id == id }?.questionCount }
            ?: selected.questionCount
        else -> 0
    }
    val startCount = if (available == 0) 0 else if (block == -1) available else block.coerceIn(1, available)
    var showCount by remember { mutableStateOf(false) }
    var countInput by remember { mutableStateOf("") }
    val listState = rememberPickerList(
        data, QBankScrollKeys.subjects(bank.packId, bank.rel, bank.family), needle.isEmpty(),
    )

    fun applyCount(requested: Int) {
        if (requested <= 0) {
            data.activeQuizBlockSize = -1
            data.quizCountNote = null
            return
        }
        if (available > 0 && requested > available) {
            data.activeQuizBlockSize = available
            data.quizCountNote = "Only ${thousands(available)} questions available — showing ${thousands(available)}"
        } else {
            data.activeQuizBlockSize = requested
            data.quizCountNote = null
        }
    }

    /** Seed a real block size from the NEW pool: min(40, available), never more than it holds. */
    fun autoCount(nextPool: Int) {
        data.activeQuizBlockSize = if (nextPool > 0) minOf(40, nextPool) else 40
        data.quizCountNote = null
    }

    fun poolFor(nextMixed: Boolean, ids: Set<Int>, subjectId: Int?, systemId: Int?): Int = when {
        nextMixed && ids.isNotEmpty() -> bank.usableSubjects.filter { it.id in ids }.sumOf { it.questionCount }
        !nextMixed && subjectId != null ->
            systemId?.let { id -> systems.firstOrNull { it.id == id }?.questionCount }
                ?: bank.usableSubjects.firstOrNull { it.id == subjectId }?.questionCount ?: 0
        else -> 0
    }

    fun toggleSubject(id: Int) {
        if (mixed) {
            // Derive from the NEW set, not the stale captured one: deselecting the last mixed
            // subject falls back to a single-subject selection instead of leaving nothing chosen.
            val next = if (id in mixedIds) mixedIds - id else mixedIds + id
            if (next.isEmpty()) {
                mixed = false
                data.quizMixedSubjectIds = emptySet()
                data.activeQuizSubjectId = id
                autoCount(poolFor(false, emptySet(), id, data.activeQuizSystemId))
            } else {
                data.quizMixedSubjectIds = next
                autoCount(poolFor(true, next, null, null))
            }
            data.activeQuizQuestionId = null
        } else {
            data.activeQuizSubjectId = id
            data.activeQuizQuestionId = null
            autoCount(poolFor(false, emptySet(), id, data.activeQuizSystemId))
        }
        data.quizCountNote = null
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding(),
            state = listState,
            // Reserve room for the floating dock so the last subject is never hidden under it.
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp,
                bottom = 300.dp + LocalBarLift.current),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
        item {
            ScreenHeader(
                title,
                "${bank.family} › ${bank.usableSubjects.size} subjects · ${thousands(bank.questionCount)} questions",
                onBack,
            ) { TabBadge() }
        }
        item {
            MedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Bank progress", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${answered * 100 / bank.questionCount.coerceAtLeast(1)}%",
                            style = MaterialTheme.typography.headlineSmall, color = tone.fg, fontWeight = FontWeight.Bold,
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
        if (systems.size > 1 && !mixed) {
            item { SectionLabel("System") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { SystemChip("All systems", systemId == null, tone) {
                        data.activeQuizSystemId = null
                        autoCount(poolFor(false, emptySet(), data.activeQuizSubjectId, null))
                    } }
                    items(systems, key = { it.id }) { s ->
                        SystemChip(s.name, systemId == s.id, tone) {
                            val next = if (systemId == s.id) null else s.id
                            data.activeQuizSystemId = next
                            autoCount(poolFor(false, emptySet(), data.activeQuizSubjectId, next))
                        }
                    }
                }
            }
        }
        item { SearchField(query, onQuery, "Search subjects") }
        if (needle.isNotEmpty()) item {
            Muted("${subjects.size} of ${bank.usableSubjects.size} subjects match “$needle”.", Modifier.padding(horizontal = 16.dp))
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Subjects", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold)
                FilterChip(
                    selected = mixed,
                    onClick = {
                        mixed = !mixed
                        val ids = if (mixed) {
                            data.activeQuizSubjectId?.let { setOf(it) } ?: emptySet()
                        } else emptySet()
                        data.quizMixedSubjectIds = ids
                        // Turning mixed on with the current subject is the first mixed item: seed a
                        // real count from that pool. Turning it off falls back to that subject.
                        autoCount(
                            if (mixed) poolFor(true, ids, null, null)
                            else poolFor(false, emptySet(), data.activeQuizSubjectId, data.activeQuizSystemId),
                        )
                        data.quizCountNote = null
                    },
                    label = { Text("Mix subjects") },
                    leadingIcon = { Icon(Icons.Rounded.Layers, null, Modifier.size(16.dp)) },
                )
            }
        }
        if (mixed) {
            if (chosen.isEmpty()) {
                item { Muted("Choose subjects to begin — their question counts add up below.", Modifier.padding(horizontal = 16.dp)) }
            } else {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(chosen, key = { it.id }) { s ->
                            FilterChip(
                                selected = true,
                                onClick = { toggleSubject(s.id) },
                                label = { Text("${s.name} · ${thousands(s.questionCount)}") },
                                trailingIcon = { Icon(Icons.Rounded.Close, "Remove ${s.name}", Modifier.size(16.dp)) },
                            )
                        }
                    }
                }
            }
        }
        if (subjects.isEmpty()) {
            item { Muted("No subject matches “$needle”.", Modifier.padding(16.dp)) }
        }
        items(subjects, key = { it.id }) { s ->
            val on = if (mixed) s.id in mixedIds else s.id == data.activeQuizSubjectId
            SubjectCard(s, on) { toggleSubject(s.id) }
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
                count = block, onCount = { applyCount(it) },
                onTypeCount = {
                    countInput = if (block == -1) "" else block.toString()
                    showCount = true
                },
                canMinus = startCount > 1,
                canPlus = available > 0 && startCount < available,
                selected = selected,
                startCount = startCount,
                onStart = onStart,
                available = available,
                mixedCount = if (mixed) chosen.size else 0,
                note = data.quizCountNote,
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
                applyCount(n ?: 0)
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
 * Inline start bar for Q-Bank block setup: tutor / timed switch, a real question-number stepper
 * (− / exact number / +, tap the number to type), the available count and a Start button labelled
 * with the exact number of questions that will be created. With no subject chosen the dock stays
 * visible with a neutral 40, an inactive stepper and a disabled Start.
 */
@Composable
fun QBankStartBar(
    tutor: Boolean, onTutor: () -> Unit, onTimed: () -> Unit,
    count: Int, onCount: (Int) -> Unit, onTypeCount: () -> Unit, canMinus: Boolean, canPlus: Boolean,
    selected: QuizSubject?, startCount: Int, onStart: () -> Unit,
    available: Int = startCount, mixedCount: Int = 0, note: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val empty = if (mixedCount > 0) false else selected == null
    val mode = if (tutor) "tutor" else "timed"
    val summary = when {
        mixedCount > 0 -> "$mixedCount subjects · ${thousands(startCount)} questions · $mode"
        empty -> "Choose subjects to begin"
        else -> "${selected?.name} · ${thousands(startCount)} questions · $mode"
    }
    val enabled = !empty && available > 0 && startCount > 0
    val startLabel = when {
        mixedCount > 0 -> "Start ${thousands(startCount)} mixed questions · $mixedCount ${if (mixedCount == 1) "subject" else "subjects"}"
        empty -> "Choose subjects to begin"
        else -> "Start ${thousands(startCount)} questions"
    }
    // Neutral default, not a placeholder: with nothing selected the dock shows a real 40 but the
    // stepper and Start are disabled. Selecting a subject replaces it with min(40, available).
    val field = if (empty) "40" else if (count == -1) "All" else "$count Q"

    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(cs.surfaceContainerHigh)
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(28.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(summary, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 2)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${thousands(available)} available", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f))
            note?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = Med.extras.amber.fg, maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Tutor / timed toggle, two chips in one rounded box.
            Row(modifier = Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerHighest).padding(3.dp)) {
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
            // Question-count stepper: − / exact number (tap to type) / +.
            Row(Modifier.height(42.dp).clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerHighest), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ onCount(if (count == -1) available - 1 else count - 1) }, Modifier.size(40.dp), enabled = canMinus) {
                    Icon(Icons.Rounded.Remove, "One fewer question", Modifier.size(18.dp))
                }
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp))
                        .then(if (empty) Modifier else Modifier.clickable(onClick = onTypeCount))
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(field, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Icon(Icons.Rounded.Edit, "Type an exact count", Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                    }
                }
                IconButton({ onCount(if (count == -1) available else count + 1) }, Modifier.size(40.dp), enabled = canPlus) {
                    Icon(Icons.Rounded.Add, "One more question", Modifier.size(18.dp))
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
