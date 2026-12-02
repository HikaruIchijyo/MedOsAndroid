package com.example.myapplication.ui

import com.example.myapplication.crypto.ContentFailure
import com.example.myapplication.data.MediaReadContext
import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Subject
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.myapplication.data.*
import com.example.myapplication.data.System as QbankSystem
import com.example.myapplication.ui.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun nowIso(): String = java.time.Instant.now().toString()
private fun nowMillis(): Long = java.lang.System.currentTimeMillis()
private fun formatClock(totalSec: Int): String = "%d:%02d".format(totalSec.coerceAtLeast(0) / 60, totalSec.coerceAtLeast(0) % 60)
private data class StudySelection(val bank: String, val subjects: Set<Int>, val systems: Set<Int>, val filter: StudyFilter)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QbankScreen(
    initialQuestionId: String?,
    onTermClicked: (String) -> Unit = {},
    onLinkClicked: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    onActiveChange: (Boolean) -> Unit = {},
    onLeaveGuardChange: (((() -> Unit) -> Unit)?) -> Unit = {},
    onInitialQuestionConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var study by remember { mutableStateOf<StudySession?>(null) }
    val lease = rememberContentLease(context, study?.let { it.id to it.currentIndex })
    val readContext = remember(context, lease) { MediaReadContext(context, lease) }
    var settingsFailure by remember(lease) { mutableStateOf(false) }
    var visibleSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var consumedDeepLinkId by rememberSaveable { mutableStateOf<String?>(null) }
    var initialized by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<StudySession>>(emptyList()) }
    var banks by remember { mutableStateOf<List<QbankBankInfo>>(emptyList()) }
    var selectedBank by rememberSaveable { mutableStateOf("step2") }
    var subjects by remember { mutableStateOf<List<Subject>>(emptyList()) }
    var systems by remember { mutableStateOf<List<QbankSystem>>(emptyList()) }
    var subjectIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var systemIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var filter by rememberSaveable { mutableStateOf(StudyFilter.UNANSWERED) }
    var eligibleIds by remember { mutableStateOf<List<Int>>(emptyList()) }
    var eligibleSelection by remember { mutableStateOf<StudySelection?>(null) }
    var progress by remember { mutableStateOf(StudyProgress()) }
    var progressRevision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var counting by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var question by remember(lease) { mutableStateOf<QbankQuestion?>(null) }
    var answers by remember(lease) { mutableStateOf<List<QbankAnswer>>(emptyList()) }
    var questionLoading by remember { mutableStateOf(false) }
    var questionError by remember(lease) { mutableStateOf<String?>(null) }
    var tick by remember { mutableLongStateOf(nowMillis()) }
    var showLabs by rememberSaveable { mutableStateOf(false) }
    var showNavigator by rememberSaveable { mutableStateOf(false) }
    var showReferences by rememberSaveable { mutableStateOf(false) }
    var navigatorPinned by rememberSaveable { mutableStateOf(true) }
    var referencePinned by rememberSaveable { mutableStateOf(false) }
    var pendingLeave by remember { mutableStateOf<(() -> Unit)?>(null) }
    var syncMessage by remember { mutableStateOf<String?>(null) }
    var syncing by remember { mutableStateOf(false) }
    var standaloneExhibit by remember(lease) { mutableStateOf<Triple<String, String, String>?>(null) }
    val selection = StudySelection(selectedBank, subjectIds, systemIds, filter)

    fun checkpoint(next: StudySession, leave: Boolean = false, protectedAction: Boolean = false, after: () -> Unit = {}) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val save = { SessionStore.saveStudy(context, next, active = !leave && !next.isCompleted) }
                    if (protectedAction) lease.current(save) else save()
                }
                study = if (leave) null else next
                visibleSessionId = if (leave) null else next.id
                if (!leave) selectedBank = next.bank
                progressRevision++
                error = null
                after()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = "Progress could not be saved. Keep this block open and try again."
            } finally { saving = false }
        }
    }

    fun requestLeave(action: () -> Unit) {
        val active = study
        if (active != null && !active.isCompleted) pendingLeave = action
        else { study = null; visibleSessionId = null; action() }
    }

    val currentRequestLeave by rememberUpdatedState<(()->Unit)->Unit> { action -> requestLeave(action) }
    val active = study != null || standaloneExhibit != null
    LaunchedEffect(active) { onActiveChange(active) }
    DisposableEffect(study?.id, study?.isCompleted) {
        onLeaveGuardChange(if (study?.isCompleted == false) ({ action -> currentRequestLeave(action) }) else null)
        onDispose { onLeaveGuardChange(null) }
    }
    DisposableEffect(Unit) { onDispose { onActiveChange(false); onLeaveGuardChange(null) } }

    LaunchedEffect(Unit) {
        try {
            val loaded = withContext(Dispatchers.IO) {
                val records = SessionStore.loadAll(context).mapNotNull(StudySessionCodec::decode)
                Triple(QbankRepository.availableBanks(context),
                    records.firstOrNull { it.id == visibleSessionId } ?: SessionStore.activeStudy(context), records)
            }
            banks = loaded.first
            history = loaded.third
            if (banks.none { it.id == selectedBank && it.available }) selectedBank = banks.firstOrNull { it.available }?.id ?: selectedBank
            if (initialQuestionId.isNullOrBlank() || initialQuestionId == consumedDeepLinkId) {
                study = loaded.second?.resume(nowMillis())
                visibleSessionId = study?.id
                study?.let { selectedBank = it.bank }
            }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "Could not read the installed question banks. Check the content pack in Storage."
        } finally {
            initialized = true
            if (initialQuestionId.isNullOrBlank() || initialQuestionId == consumedDeepLinkId) loading = false
        }
    }

    LaunchedEffect(selectedBank) {
        subjectIds = emptySet(); systemIds = emptySet()
        subjects = emptyList(); systems = emptyList()
        val metadata = withContext(Dispatchers.IO) {
            QbankRepository.subjects(context, selectedBank) to QbankRepository.systems(context, selectedBank)
        }
        subjects = metadata.first; systems = metadata.second
    }
    LaunchedEffect(selection, progressRevision, study == null) {
        if (study != null) return@LaunchedEffect
        counting = true
        try {
            val loaded = withContext(Dispatchers.IO) {
                val p = SessionStore.progress(context, selection.bank)
                Triple(p, QbankRepository.eligibleQuestionIds(context, selection.bank, selection.subjects, selection.systems, selection.filter, p),
                    SessionStore.loadAll(context).mapNotNull(StudySessionCodec::decode))
            }
            progress = loaded.first; eligibleIds = loaded.second; history = loaded.third
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            eligibleIds = emptyList()
            error = "Could not count this selection. Check that this bank's database is intact in Storage."
        } finally { eligibleSelection = selection; counting = false }
    }

    LaunchedEffect(initialQuestionId, initialized, lease) {
        if (!initialized) return@LaunchedEffect
        val raw = initialQuestionId?.takeIf { it.isNotBlank() }
        if (raw == null) { consumedDeepLinkId = null; return@LaunchedEffect }
        if (raw == consumedDeepLinkId) return@LaunchedEffect
        loading = true
        try {
            if (raw.startsWith("exhibit:")) {
                val ref = raw.removePrefix("exhibit:")
                val bank = phoneStudyBankKey(ref.substringBeforeLast(":", selectedBank))
                val exhibitId = ref.substringAfterLast(":")
                val base = "file://${DatabaseManager.getQbankMediaDir(context, bank).absolutePath}/"
                val html = withContext(Dispatchers.IO) { QbankRepository.exhibitHtml(readContext, bank, exhibitId) }
                standaloneExhibit = Triple("Exhibit $exhibitId", qbankHtml(html ?: "<p>This exhibit is unavailable in the installed pack.</p>"), base)
            } else {
                val bank = raw.substringBeforeLast(":", "").takeIf { it.isNotBlank() }?.let(::phoneStudyBankKey)
                val qid = raw.substringAfterLast(":").toIntOrNull()
                val found = withContext(Dispatchers.IO) { qid?.let { QbankRepository.findQuestion(readContext, it, bank, includeExplanation = false)?.also { (actualBank, _) -> if (QbankRepository.answers(readContext, actualBank, it).isEmpty()) throw ContentFailure(com.example.myapplication.crypto.ContentCode.ABSENT) } } }
                if (found == null) error = "Question $raw is unavailable in its installed bank."
                else {
                    val stamp = nowIso()
                    val fresh = StudySession("phone-${java.util.UUID.randomUUID()}", found.first, "tutor", listOf(found.second.id), stamp, stamp, runningSinceMs = nowMillis())
                    withContext(Dispatchers.IO) { lease.current { SessionStore.saveStudy(context, fresh, active = true) } }
                    study = fresh
                    visibleSessionId = fresh.id
                    selectedBank = fresh.bank
                }
            }
            consumedDeepLinkId = raw
            onInitialQuestionConsumed()
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            settingsFailure = failure is ContentFailure
            error = (failure as? ContentFailure)?.message ?: "Could not open this question or exhibit. The current block remains saved."
        } finally { loading = false }
    }

    val current = study
    val visibleIndices = current?.visibleIndices().orEmpty()
    val index = current?.visibleIndex() ?: 0
    val currentId = current?.questionIds?.getOrNull(index)
    // Hints are a per-question reveal: switching question resets them synchronously.
    var showHints by remember(current?.id, currentId) { mutableStateOf(false) }
    val feedback = current?.revealFeedback(index) == true
    val hintsVisible = feedback && showHints
    LaunchedEffect(current?.id, currentId, feedback, hintsVisible, lease) {
        val block = current ?: return@LaunchedEffect
        val qid = currentId ?: return@LaunchedEffect
        // A review with no answered questions shows only the empty-state message.
        if (block.isCompleted && block.visibleIndices().isEmpty()) return@LaunchedEffect
        val newQuestion = question?.id != qid || question?.bank != block.bank
        questionLoading = newQuestion; questionError = null
        if (newQuestion) { question = null; answers = emptyList() }
        try {
            val loaded = withContext(Dispatchers.IO) {
                QbankRepository.question(readContext, block.bank, qid, includeExplanation = feedback, annotateReferences = hintsVisible) to
                    QbankRepository.answers(readContext, block.bank, qid)
            }
            lease.current { question = loaded.first; answers = loaded.second }
            if (loaded.first == null) questionError = "Question $qid is missing from ${block.bank}. Your block and answers are preserved."
            else if (loaded.second.isEmpty()) questionError = "This question has no answer choices in the installed pack."
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            question = null
            answers = emptyList()
            settingsFailure = failure is ContentFailure
            questionError = (failure as? ContentFailure)?.message ?: "This question could not be loaded. Check its content pack, or move to another question."
        } finally { questionLoading = false }
    }
    LaunchedEffect(current?.id, current?.isCompleted, current?.runningSinceMs) {
        while (study?.let { it.isTimed && !it.isCompleted } == true) { tick = nowMillis(); delay(1000) }
    }
    LaunchedEffect(tick, saving) {
        val block = study
        if (block != null && block.isTimed && !block.isCompleted && block.remainingMs(tick) == 0L && !saving) {
            checkpoint(block.finish(nowIso(), tick))
        }
    }

    BackHandler(enabled = active) {
        when {
            standaloneExhibit != null -> standaloneExhibit = null
            showLabs -> showLabs = false
            showNavigator -> showNavigator = false
            showReferences -> showReferences = false
            else -> requestLeave {}
        }
    }
    pendingLeave?.let { action ->
        StudyLeaveDialog(
            saving = saving,
            onContinue = { pendingLeave = null },
            onSave = { study?.let { checkpoint(it.pause(nowMillis()).copy(updatedAt = nowIso()), leave = true) { pendingLeave = null; action() } } },
            onEnd = { study?.let { checkpoint(it.finish(nowIso(), nowMillis()), leave = true) { pendingLeave = null; action() } } },
        )
    }
    if (showLabs) LabValuesDialog { showLabs = false }

    CompositionLocalProvider(LocalQbankLease provides lease) {
    BoxWithConstraints(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val windowWidthDp = maxWidth.value.toInt()
        Column(Modifier.fillMaxSize()) {
            if (current == null) {
                TopAppBar(title = { Text("Qbank") }, windowInsets = WindowInsets(0.dp), actions = {
                    IconButton(enabled = !syncing, onClick = {
                        syncing = true
                        scope.launch {
                            try { syncMessage = withContext(Dispatchers.IO) { SyncManager.syncNow(context).message }; progressRevision++ }
                            finally { syncing = false }
                        }
                    }) { Icon(Icons.Default.Refresh, "Check desktop connection") }
                })
                if (loading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else QbankSetupView(subjects, systems, banks, selectedBank, { selectedBank = it }, subjectIds, systemIds,
                    { subjectIds = it }, { systemIds = it }, filter, { filter = it }, eligibleIds.size, counting || saving || eligibleSelection != selection,
                    error ?: syncMessage, progress, history,
                    onResume = { record ->
                        scope.launch {
                            try {
                                val marks = withContext(Dispatchers.IO) { SessionStore.progress(context, record.bank).markedIds }
                                val resumed = record.copy(currentIndex = record.visibleIndex(), markedIds = marks.intersect(record.questionIds.toSet()))
                                checkpoint(resumed.resume(nowMillis()).copy(updatedAt = nowIso()))
                            } catch (failure: Exception) {
                                if (failure is CancellationException) throw failure
                                error = "This saved block could not be reopened. Its progress is preserved."
                            }
                        }
                    },
                    onStart = { count, timed ->
                        if (eligibleSelection == selection && count in 1..eligibleIds.size) {
                            val ids = (if (filter == StudyFilter.ALL) eligibleIds else eligibleIds.shuffled()).take(count)
                            val stamp = nowIso()
                            checkpoint(StudySession("phone-${java.util.UUID.randomUUID()}", selectedBank, if (timed) "exam" else "tutor",
                                ids, stamp, stamp, durationMs = if (timed) ids.size * 90_000L else 0L,
                                runningSinceMs = nowMillis(), markedIds = progress.markedIds.intersect(ids.toSet()),
                                filters = StudyFilters(sort = if (filter == StudyFilter.ALL) "id" else "random",
                                    subjectIds = subjectIds, systemIds = systemIds,
                                    subjectNames = subjects.filter { it.id in subjectIds }.map { it.name },
                                    systemNames = systems.filter { it.id in systemIds }.map { it.name },
                                    pool = when (filter) { StudyFilter.UNANSWERED -> "unused"; StudyFilter.INCORRECT -> "incorrect"; StudyFilter.MARKED -> "marked"; else -> "all" })))
                        }
                    })
            } else {
                val marked = currentId != null && currentId in current.markedIds
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { requestLeave {} }, enabled = !saving) { Icon(Icons.Default.Close, "Close block") }
                    Column(Modifier.weight(1f)) {
                        val position = if (visibleIndices.isEmpty()) "Review" else "${if (current.isCompleted) "Review" else "Question"} ${current.visibleNumber(index)} of ${visibleIndices.size}"
                        Text(position, style = MaterialTheme.typography.titleSmall)
                        Text(if (current.isCompleted) "${current.correctCount} correct · ${current.answers.size} answered" else if (current.isTimed) formatClock((current.remainingMs(tick) / 1000).toInt()) else "Tutor · ${current.answers.size} answered", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(enabled = !saving, onClick = {
                        val qid = currentId
                        if (qid != null) {
                            saving = true
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { SessionStore.setMarked(context, current.bank, qid, !marked) }
                                    val next = current.copy(markedIds = if (marked) current.markedIds - qid else current.markedIds + qid, updatedAt = nowIso())
                                    withContext(Dispatchers.IO) { SessionStore.saveStudy(context, next, active = !next.isCompleted) }
                                    study = next; progressRevision++
                                } catch (failure: Exception) { if (failure is CancellationException) throw failure; error = "The mark could not be saved." }
                                finally { saving = false }
                            }
                        }
                    }) { Icon(if (marked) Icons.Default.Flag else Icons.Outlined.Flag, if (marked) "Unmark question" else "Mark question", tint = if (marked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
                    IconButton(onClick = { showLabs = true }) { Icon(Icons.Outlined.Science, "Lab values") }
                    IconButton(onClick = {
                        val panes = qbankPaneLayout(windowWidthDp, navigatorPinned, referencePinned)
                        if (panes.canPin) {
                            navigatorPinned = true
                            if (!panes.allowBoth) referencePinned = false
                        } else showNavigator = true
                    }) { Icon(Icons.Default.List, "Question navigator") }
                }
                if (settingsFailure) ContentPasswordAction()
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
                BoxWithConstraints(Modifier.weight(1f)) {
                    val panes = qbankPaneLayout(maxWidth.value.toInt(), navigatorPinned, referencePinned)
                    Row(Modifier.fillMaxSize()) {
                        if (panes.navigatorVisible) {
                            Column(Modifier.width(176.dp).fillMaxHeight().padding(8.dp).testTag("qbank-navigator-pane")) {
                                TextButton(onClick = { navigatorPinned = false }) { Text("Hide navigator") }
                                StudyNavigator(current, saving, { checkpoint(current.navigate(it).copy(updatedAt = nowIso())) })
                            }
                            VerticalDivider()
                        }
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                if (panes.canPin && !panes.navigatorVisible) TextButton(onClick = {
                                    navigatorPinned = true
                                    if (!panes.allowBoth) referencePinned = false
                                }) { Text("Navigator") }
                                TextButton(onClick = { if (panes.canPin) referencePinned = !referencePinned else showReferences = true }) {
                                    Text(if (panes.referencesVisible) "Hide references" else "References")
                                }
                                if (!current.isCompleted) TextButton(onClick = { pendingLeave = {} }, enabled = !saving) { Text("End / save") }
                            }
                            if (current.isCompleted && visibleIndices.isEmpty()) {
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    Text("This block ended without answers, so there is nothing to review.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            } else if (questionLoading) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                            else {
                                if (settingsFailure) ContentPasswordAction()
                                questionError?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
                                val loadedQuestion = question
                                val previousIndex = current.previousVisibleIndex(index)
                                val nextIndex = current.nextVisibleIndex(index)
                                if (loadedQuestion != null && questionError == null) {
                                    val draft = current.drafts[index]
                                    val selectedIndex = if (current.isCompleted) current.answers[index]?.choiceIndex else draft ?: current.answers[index]?.choiceIndex
                                    key(current.id, currentId, lease) {
                                        ActiveQuizView(loadedQuestion, answers, current.visibleNumber(index), visibleIndices.size,
                                            answers.getOrNull(selectedIndex ?: -1)?.answerId,
                                            submitted = current.isCompleted || (index in current.answers && draft == null),
                                            isSubmitting = saving,
                                            onAnswerSelected = { answerId ->
                                                if (!current.isCompleted && (!current.revealFeedback(index) || current.isTimed) && !saving) {
                                                    val choice = answers.indexOfFirst { it.answerId == answerId }
                                                    checkpoint(current.copy(drafts = current.drafts + (index to choice), updatedAt = nowIso()), protectedAction = true)
                                                }
                                            },
                                            onSubmit = {
                                                val choice = selectedIndex
                                                if (choice != null) checkpoint(current.submit(index, StudyAnswer(choice, answers.indexOfFirst { it.answerId == loadedQuestion.corrAns }, nowIso())), protectedAction = true)
                                            }, onTermClicked = onTermClicked,
                                            onLinkClicked = { link -> requestLeave { onLinkClicked(link) } },
                                            showHints = hintsVisible,
                                            onToggleHints = { showHints = !showHints },
                                            onPrevious = { previousIndex?.let { checkpoint(current.navigate(it).copy(updatedAt = nowIso())) } },
                                            onNext = { if (nextIndex != null) checkpoint(current.navigate(nextIndex).copy(updatedAt = nowIso())) else requestLeave {} },
                                            revealFeedback = feedback, readOnly = current.isCompleted)
                                    }
                                } else Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    OutlinedButton(enabled = previousIndex != null && !saving, onClick = { previousIndex?.let { checkpoint(current.navigate(it)) } }) { Text("Previous") }
                                    Button(enabled = nextIndex != null && !saving, onClick = { if (nextIndex != null) checkpoint(current.navigate(nextIndex)) else requestLeave {} }) { Text("Next question") }
                                }
                            }
                        }
                        if (panes.referencesVisible) {
                            VerticalDivider()
                            Column(Modifier.width(280.dp).fillMaxHeight().testTag("qbank-reference-pane")) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    IconButton(onClick = { referencePinned = false }) { Icon(Icons.Default.Close, "Close references") }
                                }
                                StudyReferences(Modifier.fillMaxWidth().weight(1f), onTermClicked) { link -> requestLeave { onLinkClicked(link) } }
                            }
                        }
                    }
                }
                if (showNavigator) ModalBottomSheet(onDismissRequest = { showNavigator = false }) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(16.dp)) {
                        Text("Question navigator", style = MaterialTheme.typography.titleLarge)
                        StudyNavigator(current, saving, { checkpoint(current.navigate(it).copy(updatedAt = nowIso())) { showNavigator = false } })
                    }
                }
                if (showReferences) ModalBottomSheet(onDismissRequest = { showReferences = false }) {
                    StudyReferences(Modifier.fillMaxWidth().heightIn(max = 560.dp), onTermClicked) { link -> showReferences = false; requestLeave { onLinkClicked(link) } }
                }
            }
        }
    }
    standaloneExhibit?.let { (title, html, base) -> QbankExhibitDialog(title, html, base, { standaloneExhibit = null }, onTermClicked, onLinkClicked) }
    }
}

@Composable
internal fun StudyLeaveDialog(saving: Boolean, onContinue: () -> Unit, onSave: () -> Unit, onEnd: () -> Unit) {
    AlertDialog(onDismissRequest = { if (!saving) onContinue() }, title = { Text("Leave this block?") },
        text = { Text("Save and leave keeps your answers and pauses the timer. End block finishes it, including unanswered questions.") },
        confirmButton = { TextButton(onClick = onSave, enabled = !saving) { Text("Save and leave") } },
        dismissButton = { Row { TextButton(onClick = onContinue, enabled = !saving) { Text("Continue") }; TextButton(onClick = onEnd, enabled = !saving) { Text("End block") } } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QbankSetupView(
    subjects: List<Subject>, systems: List<QbankSystem>, banks: List<QbankBankInfo>, selectedBank: String,
    onBankChange: (String) -> Unit, subjectIds: Set<Int>, systemIds: Set<Int>,
    onSubjectsChange: (Set<Int>) -> Unit, onSystemsChange: (Set<Int>) -> Unit,
    filter: StudyFilter, onFilterChange: (StudyFilter) -> Unit, eligible: Int, busy: Boolean,
    message: String?, progress: StudyProgress, history: List<StudySession>, onResume: (StudySession) -> Unit,
    onStart: (Int, Boolean) -> Unit,
) {
    var countText by rememberSaveable { mutableStateOf("40") }
    var all by rememberSaveable { mutableStateOf(false) }
    var timed by rememberSaveable { mutableStateOf(false) }
    var topics by remember { mutableStateOf<String?>(null) }
    var fullHistory by rememberSaveable { mutableStateOf(false) }
    var showBankPicker by rememberSaveable { mutableStateOf(false) }
    var bankQuery by rememberSaveable { mutableStateOf("") }
    val count = requestedStudyCount(countText, all, eligible)
    if (showBankPicker) AlertDialog(onDismissRequest = { showBankPicker = false }, title = { Text("Question bank") },
        text = { Column(Modifier.fillMaxWidth().heightIn(max = 500.dp)) {
            OutlinedTextField(bankQuery, { bankQuery = it }, singleLine = true, label = { Text("Search banks and forms") }, modifier = Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f)) {
                items(banks.filter { it.label.contains(bankQuery, true) || it.id.contains(bankQuery, true) }, key = { it.id }) { bank ->
                    ListItem(headlineContent = { Text(bank.label) }, supportingContent = { Text(if (bank.available) "${bank.questionCount} questions" else "Pack unavailable") },
                        leadingContent = { RadioButton(selectedBank == bank.id, onClick = null, enabled = bank.available) },
                        modifier = Modifier.fillMaxWidth().clickable(enabled = bank.available) { onBankChange(bank.id); showBankPicker = false })
                }
            }
        } }, confirmButton = { TextButton(onClick = { showBankPicker = false }) { Text("Close") } })
    if (topics != null) TopicSelectionDialog(if (topics == "subjects") "Subjects" else "Systems",
        if (topics == "subjects") subjects.map { it.id to it.name } else systems.map { it.id to it.name },
        if (topics == "subjects") subjectIds else systemIds, { topics = null },
        { if (topics == "subjects") onSubjectsChange(it) else onSystemsChange(it) })
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Text("Your next practice block", style = MaterialTheme.typography.headlineSmall)
            Text("Choose a bank and focus. Progress saves after every answer.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        history.firstOrNull { !it.isCompleted }?.let { saved -> item {
            OutlinedButton(onClick = { onResume(saved) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(4.dp)) {
                    Text("Resume ${banks.firstOrNull { it.id == saved.bank }?.label ?: saved.bank}")
                    Text("${saved.answers.size} / ${saved.questionIds.size} answered · question ${saved.currentIndex + 1}", style = MaterialTheme.typography.bodySmall)
                }
            }
        } }
        item {
            Text("Question bank", style = MaterialTheme.typography.titleMedium)
            val bank = banks.firstOrNull { it.id == selectedBank }
            OutlinedButton(onClick = { showBankPicker = true }, enabled = !busy && banks.isNotEmpty(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(bank?.let { "${it.label} · ${it.questionCount}" } ?: "Select an installed bank", Modifier.weight(1f))
                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
            }
            if (banks.none { it.available }) Text("No supported question bank installed. Import a MedOS content pack from Storage.")
        }
        item {
            Text("Question state", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudyFilter.entries.forEach { choice -> FilterChip(filter == choice, { onFilterChange(choice) }, label = { Text(choice.label) }, enabled = !busy) }
            }
            if (progress.legacyUsedIds.isNotEmpty()) Text("Legacy usage is preserved. Unanswered and Incorrect use saved submissions; earlier opened-only questions cannot be scored.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (progress.unqualifiedMarkCount > 0) Text("${progress.unqualifiedMarkCount} older marks have no bank recorded. They are preserved; re-mark those questions to include them in this bank's filter.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { topics = "subjects" }, enabled = !busy && subjects.isNotEmpty()) { Text(if (subjectIds.isEmpty()) "All subjects" else "${subjectIds.size} subjects") }
                OutlinedButton(onClick = { topics = "systems" }, enabled = !busy && systems.isNotEmpty()) { Text(if (systemIds.isEmpty()) "All systems" else "${systemIds.size} systems") }
                if (subjectIds.isNotEmpty() || systemIds.isNotEmpty()) TextButton(onClick = { onSubjectsChange(emptySet()); onSystemsChange(emptySet()) }) { Text("Clear topics") }
            }
            Text(if (busy) "Counting matching questions…" else "$eligible matching questions", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
        }
        item {
            Text("Block size", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 20, 40, 80).forEach { number -> FilterChip(!all && countText == number.toString(), { all = false; countText = number.toString() }, label = { Text("$number") }, enabled = !busy && number <= eligible) }
                FilterChip(all, { all = true }, label = { Text("All matching") }, enabled = !busy && eligible > 0)
            }
            if (!all) OutlinedTextField(countText, { countText = it.filter(Char::isDigit) }, label = { Text("Custom question count") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
                isError = !busy && count == null, supportingText = { Text(if (eligible > 0) "Choose 1–$eligible questions" else "Choose a selection with matching questions") }, modifier = Modifier.fillMaxWidth())
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!timed, { timed = false }, label = { Text("Tutor") })
                FilterChip(timed, { timed = true }, label = { Text("Timed") })
            }
            Text(if (timed) "90 seconds per question. Feedback appears after you end the block; background time counts." else "Review the explanation after each submission. No time limit.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Button(onClick = { count?.let { onStart(it, timed) } }, enabled = !busy && count != null, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (count != null) "Start $count questions" else "Start block") }
        }
        if (history.isNotEmpty()) {
            item { HorizontalDivider(); Text("Block history", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp)) }
            items(if (fullHistory) history else history.take(8), key = { it.id }) { record ->
                Column(Modifier.fillMaxWidth().clickable(enabled = !busy) { onResume(record) }.padding(vertical = 12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(banks.firstOrNull { it.id == record.bank }?.label ?: record.bank, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Text(if (record.isCompleted) "Review" else "Resume", color = MaterialTheme.colorScheme.primary)
                    }
                    Text("${record.answers.size}/${record.questionIds.size} answered · ${if (record.isTimed && !record.isCompleted) "Timed · feedback hidden" else "${record.correctCount} correct"}", style = MaterialTheme.typography.bodyMedium)
                    Text(record.createdAt.replace("T", " ").take(16), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
            }
            if (history.size > 8) item { TextButton(onClick = { fullHistory = !fullHistory }) { Text(if (fullHistory) "Show recent blocks" else "Show all ${history.size} blocks") } }
        }
    }
}

@Composable
private fun StudyNavigator(session: StudySession, busy: Boolean, onNavigate: (Int) -> Unit) {
    val visible = session.visibleIndices()
    val currentVisible = session.visibleIndex()
    Text("${session.answers.size} answered · ${session.markedIds.size} marked", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
    LazyVerticalGrid(GridCells.Adaptive(56.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(visible.size) { position ->
            val index = visible[position]
            val marked = session.questionIds[index] in session.markedIds
            val answered = index in session.answers
            val description = "Question ${position + 1}, ${if (answered) "answered" else "unanswered"}${if (marked) ", marked" else ""}"
            FilterChip(currentVisible == index, { onNavigate(index) }, enabled = !busy,
                label = { Text("${position + 1}${if (marked) " ⚑" else if (answered) " ✓" else ""}") },
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = description })
        }
    }
}

@Composable
private fun StudyReferences(modifier: Modifier, onTermClicked: (String) -> Unit, onLinkClicked: (String) -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var searched by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(searched) {
        if (searched.isBlank()) return@LaunchedEffect
        searching = true; results = emptyList(); message = null
        try {
            val found = withContext(Dispatchers.IO) { SearchService.search(context, SearchRequest(searched, setOf(SearchSource.AMBOSS, SearchSource.UTD, SearchSource.DRUGS), limit = 12)) }
            results = found.flat
            if (results.isEmpty()) message = "No matching installed references. Try another term or check your content packs."
        } catch (failure: Exception) { if (failure is CancellationException) throw failure; message = "Reference search is unavailable. Your block is still saved." }
        finally { searching = false }
    }
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Reference tools", style = MaterialTheme.typography.titleMedium)
            Text("Look up a term without losing your place.", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(query, { query = it }, label = { Text("Search references") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row {
                TextButton(onClick = { searched = query.trim() }, enabled = query.isNotBlank()) { Text("Search") }
                TextButton(onClick = { onTermClicked(query.trim()) }, enabled = query.isNotBlank()) { Text("Define") }
            }
            if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        message?.let { item { Text(it, style = MaterialTheme.typography.bodySmall) } }
        items(results, key = { "${it.source}:${it.id}" }) { result ->
            Column(Modifier.fillMaxWidth().clickable {
                val scheme = when (result.source) { SearchSource.AMBOSS -> "amboss"; SearchSource.UTD -> "uptodate"; else -> "drugs" }
                onLinkClicked("$scheme://${result.id}")
            }.padding(vertical = 8.dp)) {
                Text(result.title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                Text(result.source.displayName(), style = MaterialTheme.typography.labelSmall)
                Text(result.previewText, maxLines = 3, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopicSelectionDialog(
    title: String,
    items: List<Pair<Int, String>>,
    selectedIds: Set<Int>,
    onDismiss: () -> Unit,
    onConfirm: (Set<Int>) -> Unit
) {
    var currentSelection by remember { mutableStateOf(selectedIds) }
    var searchQuery by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = appOnSurface) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 450.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search...") },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    singleLine = true
                )
                TextButton(onClick = { currentSelection = emptySet() }) { Text("Clear selection") }
                LazyColumn(modifier = Modifier.weight(1f)) {
                    val filtered = items.filter { it.second.contains(searchQuery, ignoreCase = true) }
                    items(filtered) { (id, name) ->
                        val isSelected = currentSelection.contains(id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    currentSelection = if (isSelected) currentSelection - id else currentSelection + id
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = {
                                    currentSelection = if (isSelected) currentSelection - id else currentSelection + id
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(name, color = appOnSurface)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(currentSelection)
                onDismiss()
            }) {
                Text("Confirm", color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = appTextSecondary)
            }
        },
        containerColor = appSurface
    )
}

@Composable
fun LabValuesDialog(onDismiss: () -> Unit) {
    var searchQuery by remember { mutableStateOf("") }
    
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Normal Laboratory Values", color = appOnSurface) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search labs...") },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    singleLine = true
                )
                
                val filteredValues = LabValuesRegistry.allValues.filter { 
                    it.name.contains(searchQuery, ignoreCase = true) || 
                    it.category.contains(searchQuery, ignoreCase = true)
                }
                
                val grouped = filteredValues.groupBy { it.category }
                
                LazyColumn(modifier = Modifier.weight(1f)) {
                    grouped.forEach { (category, values) ->
                        item {
                            Text(
                                text = category,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                        items(values) { lab ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(lab.name, color = appOnSurface, modifier = Modifier.weight(1f), fontSize = 14.sp)
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(lab.range, color = appOnSurface, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                    if (lab.unit.isNotBlank()) {
                                        Text(lab.unit, color = appTextSecondary, fontSize = 10.sp)
                                    }
                                }
                            }
                            HorizontalDivider(color = appSurfaceVariant, thickness = 0.5.dp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = MaterialTheme.colorScheme.primary)
            }
        },
        containerColor = appSurface
    )
}

@Composable
fun ActiveQuizView(
    question: QbankQuestion,
    answers: List<QbankAnswer>,
    questionNumber: Int,
    totalQuestions: Int,
    selectedAnswerId: Int?,
    submitted: Boolean,
    isSubmitting: Boolean,
    onAnswerSelected: (Int) -> Unit,
    onSubmit: () -> Unit,
    onTermClicked: (String) -> Unit,
    onLinkClicked: (String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    showHints: Boolean = false,
    onToggleHints: () -> Unit = {},
    revealFeedback: Boolean = submitted,
    readOnly: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mediaBaseUrl = remember(question) {
        "file://${DatabaseManager.getQbankMediaDir(context, question.bank).absolutePath}/"
    }
    val qText = remember(question) { qbankHtml(question.questionEnc) }
    val explanation = remember(question) { qbankHtml(question.explanationEnc) }
    val progress = questionNumber.toFloat() / totalQuestions.toFloat().coerceAtLeast(1f)
    var mediaViewerUrl by remember { mutableStateOf<String?>(null) }
    var exhibitHtml by remember { mutableStateOf<Pair<String, String>?>(null) }
    val viewLease = LocalQbankLease.current
    var openSettings by remember { mutableStateOf(false) }
    var exhibitFailure by remember { mutableStateOf<ContentFailure?>(null) }
    if (openSettings) ContentPasswordsDialog { openSettings = false }
    exhibitFailure?.let { failure -> AlertDialog(onDismissRequest = { exhibitFailure = null }, title = { Text("Exhibit unavailable") }, text = { Text(failure.message.orEmpty()) }, confirmButton = { ContentPasswordAction() }, dismissButton = { TextButton(onClick = { exhibitFailure = null }) { Text("Close") } }) }
    val qbankLinkHandler: (String) -> Unit = { rawUrl ->
        val clean = rawUrl.trim()
        val exhibitId = qbankExhibitId(clean)
        when {
            clean == "medos-content://settings" -> openSettings = true
            isQbankMediaUrl(clean) -> mediaViewerUrl = clean
            exhibitId != null -> {
                scope.launch {
                    val html = try { withContext(Dispatchers.IO) {
                        QbankRepository.exhibitHtml(viewLease?.let { MediaReadContext(context, it) } ?: context, question.bank, exhibitId, question.id)
                    } } catch (failure: ContentFailure) { exhibitHtml = null; exhibitFailure = failure; return@launch }
                    exhibitHtml = exhibitId to qbankHtml(html ?: "<p>Exhibit not found.</p>")
                }
            }
            else -> onLinkClicked(clean)
        }
    }

    mediaViewerUrl?.let { url ->
        QbankMediaDialog(url = url, onDismiss = { mediaViewerUrl = null })
    }

    exhibitHtml?.let { (title, html) ->
        QbankExhibitDialog(
            title = "Exhibit $title",
            html = html,
            mediaBaseUrl = mediaBaseUrl,
            onDismiss = { exhibitHtml = null },
            onTermClicked = onTermClicked,
            onLinkClicked = qbankLinkHandler
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (listOf(qText, explanation).any { it.contains("medos-content://settings") } || answers.any { it.answerTextEnc.contains("medos-content://settings") }) item { ContentPasswordAction() }
        item {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = appSurfaceVariant
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = appSurface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                MedOSWebView(
                    htmlContent = qText,
                    modifier = Modifier.fillMaxWidth(),
                    baseUrl = mediaBaseUrl,
                    accentColor = "#087F8C",
                    sourceClass = "qbank-question",
                    autoHeight = true,
                    minAutoHeight = 180.dp,
                    maxAutoHeight = 8000.dp,
                    onTermClicked = onTermClicked,
                    onLinkClicked = qbankLinkHandler
                )
            }
        }

        if (revealFeedback) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    OutlinedButton(
                        onClick = onToggleHints,
                        enabled = !isSubmitting,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            if (showHints) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (showHints) "Hide hints" else "Show hints")
                    }
                }
            }
        }

        answers.forEachIndexed { index, ans ->
            item(key = ans.id) {
                val ansText = remember(ans) { qbankHtml(ans.answerTextEnc) }
                val isRichAnswer = remember(ansText) { isRichQbankHtml(ansText) }
                val isSelected = selectedAnswerId == ans.answerId
                val isCorrect = ans.answerId == question.corrAns
                val color = when {
                    revealFeedback && isCorrect -> MedGreen
                    revealFeedback && isSelected && !isCorrect -> MedRed
                    isSelected -> MaterialTheme.colorScheme.primary
                    else -> appSurfaceVariant
                }
                Surface(
                    onClick = { onAnswerSelected(ans.answerId) },
                    enabled = !readOnly && !isSubmitting && !revealFeedback,
                    color = if (isSelected || revealFeedback && isCorrect) color.copy(alpha = 0.12f) else appSurface,
                    border = BorderStroke(1.dp, color.copy(alpha = if (isSelected || revealFeedback && isCorrect) 0.9f else 0.35f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                        selected = isSelected
                        contentDescription = "Choice ${(65 + index).toChar()}${if (revealFeedback && isCorrect) ", correct answer" else ""}"
                    }
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                        Surface(
                            shape = CircleShape,
                            color = if (isSelected || revealFeedback && isCorrect) color else appSurfaceVariant,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = (65 + index).toChar().toString(),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (revealFeedback && isCorrect) Color.Black else if (isSelected) MaterialTheme.colorScheme.onPrimary else appTextSecondary
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            if (isRichAnswer) {
                                MedOSWebView(
                                    htmlContent = ansText,
                                    modifier = Modifier.fillMaxWidth(),
                                    baseUrl = mediaBaseUrl,
                                    accentColor = "#087F8C",
                                    sourceClass = "qbank-answer",
                                    autoHeight = true,
                                    minAutoHeight = 42.dp,
                                    maxAutoHeight = 4000.dp,
                                    onTermClicked = onTermClicked,
                                    onLinkClicked = qbankLinkHandler
                                )
                            } else {
                                Text(
                                    text = qbankPlainText(ansText).ifBlank { "No answer text." },
                                    color = appOnSurface,
                                    fontSize = 15.sp,
                                    lineHeight = 21.sp
                                )
                            }
                            if (revealFeedback && ans.correctPercentage != null) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text("${ans.correctPercentage}% selected this answer", color = appTextSecondary, fontSize = 11.sp)
                            }
                        }
                        if (revealFeedback && isCorrect) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MedGreen, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }

        if (revealFeedback) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = appSurface),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Explanation", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black)
                        MedOSWebView(
                            htmlContent = explanation.ifBlank { "<p>No explanation available.</p>" },
                            modifier = Modifier.fillMaxWidth(),
                            baseUrl = mediaBaseUrl,
                            accentColor = "#087F8C",
                            sourceClass = "qbank-explanation",
                            autoHeight = true,
                            minAutoHeight = 240.dp,
                            maxAutoHeight = 30000.dp,
                            onTermClicked = onTermClicked,
                            onLinkClicked = qbankLinkHandler
                        )
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onPrevious,
                    enabled = questionNumber > 1 && !isSubmitting,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.NavigateBefore, contentDescription = null)
                    Text("Prev")
                }
                Button(
                    onClick = {
                        if (!submitted) onSubmit() else onNext()
                    },
                    enabled = !isSubmitting && (submitted || selectedAnswerId != null),
                    modifier = Modifier.weight(1.25f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.Black,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(if (!submitted) "Submit" else if (questionNumber == totalQuestions) "Finish" else "Next", fontWeight = FontWeight.Bold)
                    }
                    if (submitted && !isSubmitting) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(Icons.Default.NavigateNext, contentDescription = null)
                    }
                }
                if (!submitted) {
                    TextButton(onClick = onNext, enabled = !isSubmitting, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (questionNumber == totalQuestions) "Finish" else "Skip") }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QbankExhibitDialog(
    title: String,
    html: String,
    mediaBaseUrl: String,
    onDismiss: () -> Unit,
    onTermClicked: (String) -> Unit,
    onLinkClicked: (String) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            color = appBg,
            shape = RoundedCornerShape(10.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(title, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = appOnSurface)
                    }
                }
                if (html.contains("medos-content://settings")) ContentPasswordAction()
                MedOSWebView(
                    htmlContent = html,
                    modifier = Modifier.fillMaxSize(),
                    baseUrl = mediaBaseUrl,
                    accentColor = "#087F8C",
                    sourceClass = "qbank-exhibit",
                    onTermClicked = onTermClicked,
                    onLinkClicked = onLinkClicked
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun QbankMediaDialog(url: String, onDismiss: () -> Unit) {
    val lease = LocalQbankLease.current
    val available by produceState(false, url, lease) { value = withContext(Dispatchers.IO) { allowedQbankFile(url, lease) } }
    val unavailable = !available
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            if (unavailable) Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Media unavailable", color = Color.White, style = MaterialTheme.typography.titleLarge)
                Text("This file is missing from the installed question pack. Your answers are saved.", color = Color.White, modifier = Modifier.padding(top = 12.dp))
                TextButton(onClick = onDismiss) { Text("Return to question") }
            } else AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setBackgroundColor(android.graphics.Color.BLACK)
                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun shouldInterceptRequest(view: WebView?, request: android.webkit.WebResourceRequest?) =
                                blockedQbankResponse(request?.url?.toString().orEmpty(), lease)
                        }
                        settings.javaScriptEnabled = false
                        settings.allowFileAccess = true
                        settings.allowContentAccess = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    }
                },
                onRelease = { webView -> webView.stopLoading(); webView.destroy() },
                update = { webView ->
                    // A timed block recomposes each second; preserve this viewer's zoom and media playback.
                    if (webView.tag == url) return@AndroidView
                    webView.tag = url
                    val safeUrl = url.replace("\"", "&quot;")
                    val body = when {
                        Regex("""(?i)\.(mp4|webm)(?:$|\?)""").containsMatchIn(url) ->
                            """<video controls autoplay src="$safeUrl"></video>"""
                        Regex("""(?i)\.(mp3|wav|m4a)(?:$|\?)""").containsMatchIn(url) ->
                            """<audio controls autoplay src="$safeUrl"></audio>"""
                        else -> """<img src="$safeUrl" alt="">"""
                    }
                    webView.loadDataWithBaseURL(
                        null,
                        """
                        <!doctype html>
                        <html>
                        <head>
                          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=6.0">
                          <style>
                            html,body{margin:0;width:100%;height:100%;background:#000;display:flex;align-items:center;justify-content:center;overflow:auto}
                            img,video{max-width:100%;max-height:100%;object-fit:contain;background:#fff}
                            audio{width:92vw}
                          </style>
                        </head>
                        <body>$body</body>
                        </html>
                        """.trimIndent(),
                        "text/html",
                        "UTF-8",
                        null
                    )
                }
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).background(appSurface, CircleShape)
            ) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = appOnSurface)
            }
        }
    }
}

private fun isRichQbankHtml(value: String): Boolean {
    return Regex("""(?i)<(img|picture|video|audio|table|figure|svg|canvas)\b""").containsMatchIn(value)
}

private fun qbankPlainText(value: String): String {
    return value
        .replace(Regex("""(?i)<br\s*/?>"""), "\n")
        .replace(Regex("""(?i)</(?:p|div|li|tr|h[1-6])>"""), "\n")
        .replace(Regex("""<[^>]+>"""), " ")
        .htmlUnescape()
        .replace(Regex("""[ \t\x0B\f\r]+"""), " ")
        .replace(Regex("""\n\s+"""), "\n")
        .trim()
}

private fun String.htmlUnescape(): String {
    return replace("&nbsp;", " ")
        .replace("&#160;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
}

private fun isQbankMediaUrl(url: String): Boolean {
    return url.startsWith("file://") ||
        url.contains("/qbank/media/", ignoreCase = true) ||
        Regex("""(?i)\.(jpg|jpeg|png|gif|webp|mp4|mp3|wav|m4a)(?:$|\?)""").containsMatchIn(url)
}

internal fun allowedQbankFile(url: String, lease: com.example.myapplication.data.QbankMediaLease?): Boolean {
    val uri = android.net.Uri.parse(url)
    if (uri.scheme != "file" || !uri.authority.isNullOrEmpty() || lease == null) return false
    return uri.path?.let { lease.permits(java.io.File(it)) } == true
}

internal fun blockedQbankResponse(url: String, lease: com.example.myapplication.data.QbankMediaLease?): android.webkit.WebResourceResponse? {
    if (!url.startsWith("file:", true) || allowedQbankFile(url, lease)) return null
    return android.webkit.WebResourceResponse("text/plain", "UTF-8", java.io.ByteArrayInputStream(byteArrayOf()))
}

private fun qbankExhibitId(url: String): String? {
    return Regex("""(?i)(?:/qbank/exhibit/|qbank://exhibit/|^)(\d{3,8})(?:\.html)?(?:$|[?#])""")
        .find(url)
        ?.groupValues
        ?.getOrNull(1)
}
