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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
    val floatingControls = effectiveFloatingControls(AppSettings.floatingNav, AppSettings.floatingControls)
    var study by remember { mutableStateOf<StudySession?>(null) }
    val lease = rememberContentLease(context, study?.let { it.id to it.currentIndex })
    val readContext = remember(context, lease) { MediaReadContext(context, lease) }
    var settingsFailure by remember(lease) { mutableStateOf(false) }
    var visibleSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var consumedDeepLinkId by rememberSaveable { mutableStateOf<String?>(null) }
    var initialized by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<StudySession>>(emptyList()) }
    var banks by remember { mutableStateOf<List<QbankBankInfo>>(emptyList()) }
    var selectedBank by rememberSaveable { mutableStateOf("") }
    var subjects by remember { mutableStateOf<List<Subject>>(emptyList()) }
    var systems by remember { mutableStateOf<List<QbankSystem>>(emptyList()) }
    var subjectIds by rememberSaveable(
        stateSaver = listSaver<Set<Int>, Int>(
            save = { it.toList() },
            restore = { it.toSet() },
        )
    ) { mutableStateOf(emptySet()) }
    var systemIds by rememberSaveable(
        stateSaver = listSaver<Set<Int>, Int>(
            save = { it.toList() },
            restore = { it.toSet() },
        )
    ) { mutableStateOf(emptySet()) }
    var routeFamilyId by rememberSaveable { mutableStateOf<String?>(null) }
    var routeBankId by rememberSaveable { mutableStateOf<String?>(null) }
    var autoOpenDone by rememberSaveable { mutableStateOf(false) }

    // A one-bank family has no useful bank list: back returns home instead of a one-item card.
    fun closeBankRoute() {
        val family = routeFamilyId?.let { id -> groupQbankFamilies(banks).firstOrNull { it.id == id } }
        if (family == null || qbankBackTarget(family.banks.size) == QbankBackTarget.Home) {
            routeFamilyId = null
        }
        routeBankId = null
    }

    var homeQuery by rememberSaveable { mutableStateOf("") }
    var homeHistoryExpanded by rememberSaveable { mutableStateOf(false) }
    var blockCount by rememberSaveable { mutableStateOf(0) }
    var timed by rememberSaveable { mutableStateOf(false) }
    var progressBank by remember { mutableStateOf(selectedBank) }
    var idsBank by rememberSaveable { mutableStateOf<String?>(null) }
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
            if (routeBankId != null && banks.none { it.id == routeBankId && it.available }) closeBankRoute()
            if (banks.none { it.id == selectedBank && it.available }) {
                selectedBank = banks.firstOrNull { it.available }?.id ?: banks.firstOrNull()?.id ?: ""
            }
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
        if (idsBank != selectedBank) {
            idsBank = selectedBank
            subjectIds = emptySet()
            systemIds = emptySet()
        }
        subjects = emptyList()
        systems = emptyList()
        val metadata = withContext(Dispatchers.IO) {
            QbankRepository.subjects(context, selectedBank) to QbankRepository.systems(context, selectedBank)
        }
        subjects = metadata.first
        systems = metadata.second
    }
    LaunchedEffect(selection, progressRevision, study == null) {
        if (study != null) return@LaunchedEffect
        progressBank = selection.bank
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
    LaunchedEffect(eligibleIds.size, eligibleSelection == selection) {
        if (eligibleSelection != selection) return@LaunchedEffect
        blockCount = qbankClampCount(blockCount, eligibleIds.size)
    }
    LaunchedEffect(loading, banks, routeBankId) {
        if (!loading && routeBankId != null && banks.none { it.id == routeBankId && it.available }) {
            closeBankRoute()
        }
    }

    // Auto-open the only installed bank once per screen; never over a restorable route,
    // a pending deep link, saved history or a running session.
    val hasPendingDeepLink = !initialQuestionId.isNullOrBlank() && consumedDeepLinkId != initialQuestionId
    val autoOpenBank = if (initialized && routeBankId == null && routeFamilyId == null) {
        qbankAutoOpenBankId(
            banks = banks,
            hasActiveSession = study != null,
            hasHistory = history.isNotEmpty(),
            hasPendingDeepLink = hasPendingDeepLink,
            alreadyAutoOpened = autoOpenDone,
        )
    } else null
    LaunchedEffect(autoOpenBank) {
        if (autoOpenBank != null) {
            routeFamilyId = qbankFamilyIds(banks)[autoOpenBank] ?: qbankFamilyId(autoOpenBank)
            routeBankId = autoOpenBank
            selectedBank = autoOpenBank
            autoOpenDone = true
        }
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
                    routeBankId = null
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
    val hintsVisible = showHints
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

    BackHandler(enabled = active || routeBankId != null || routeFamilyId != null) {
        when {
            standaloneExhibit != null -> standaloneExhibit = null
            showLabs -> showLabs = false
            showNavigator -> showNavigator = false
            showReferences -> showReferences = false
            current != null -> requestLeave {}
            routeBankId != null -> closeBankRoute()
            routeFamilyId != null -> routeFamilyId = null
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

    val onResumeRecord: (StudySession) -> Unit = { record ->
        scope.launch {
            try {
                val marks = withContext(Dispatchers.IO) { SessionStore.progress(context, record.bank).markedIds }
                val resumed = record.copy(
                    currentIndex = record.visibleIndex(),
                    markedIds = marks.intersect(record.questionIds.toSet()),
                )
                checkpoint(resumed.resume(nowMillis()).copy(updatedAt = nowIso()))
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = "This saved block could not be reopened. Its progress is preserved."
            }
        }
    }

    CompositionLocalProvider(LocalQbankLease provides lease) {
    BoxWithConstraints(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val windowWidthDp = maxWidth.value.toInt()
        Column(Modifier.fillMaxSize()) {
            if (current == null) {
                val families = groupQbankFamilies(banks)
                val selectedFamily = families.firstOrNull { it.id == routeFamilyId }
                if (routeFamilyId == null) {
                    MedosScreenHeader(
                        title = "QBank",
                        subtitle = qbankHomeSubtitle(banks),
                        actions = {
                            IconButton(enabled = !syncing, onClick = {
                                syncing = true
                                scope.launch {
                                    try {
                                        syncMessage = withContext(Dispatchers.IO) { SyncManager.syncNow(context).message }
                                        progressRevision++
                                    } finally { syncing = false }
                                }
                            }) { Icon(Icons.Default.Refresh, "Check desktop connection") }
                        },
                    )
                    if (loading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else {
                        QbankFamilyHome(
                            families = families,
                            banks = banks,
                            progress = progress,
                            progressBank = progressBank,
                            history = history,
                            message = error ?: syncMessage,
                            query = homeQuery,
                            onQueryChange = { homeQuery = it },
                            historyExpanded = homeHistoryExpanded,
                            onHistoryExpandedChange = { homeHistoryExpanded = it },
                            onOpenFamily = { id ->
                                val member = families.firstOrNull { it.id == id }
                                routeFamilyId = id
                                // A one-bank family skips its pointless list, but only when the
                                // bank is installed: otherwise the list carries the reason.
                                routeBankId = member?.banks?.singleOrNull()?.takeIf { it.available }?.id
                                routeBankId?.let { selectedBank = it }
                                autoOpenDone = true
                            },
                            onOpenBank = { id ->
                                routeFamilyId = families.firstOrNull { f -> f.banks.any { it.id == id } }?.id
                                selectedBank = id
                                routeBankId = id
                                autoOpenDone = true
                            },
                            onResume = onResumeRecord,
                            saving = saving,
                        )
                    }
                } else if (routeBankId == null) {
                    val familyReady = selectedFamily != null
                    LaunchedEffect(loading, families, routeFamilyId) {
                        if (!loading && routeFamilyId != null && families.isNotEmpty()) {
                            val exists = families.any { it.id == routeFamilyId }
                            if (!exists) {
                                routeFamilyId = null
                                routeBankId = null
                            }
                        }
                    }
                    if (loading || (routeFamilyId != null && !familyReady)) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else if (familyReady) {
                        QbankFamilyBanksScreen(
                            family = selectedFamily,
                            progress = progress,
                            progressBank = progressBank,
                            message = error ?: syncMessage,
                            onBack = { routeFamilyId = null },
                            onOpenBank = { id -> selectedBank = id; routeBankId = id; autoOpenDone = true },
                        )
                    }
                } else {
                    val detailBank = banks.firstOrNull { it.id == routeBankId }
                    if (loading || detailBank == null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else {
                        val eligible = eligibleIds.size
                        val shownCount = qbankClampCount(blockCount, eligible)
                        val requested = requestedStudyCount(shownCount.toString(), all = false, eligible)
                        val busy = counting || saving || eligibleSelection != selection
                        QbankBankDetail(
                            bank = detailBank,
                            familyLabel = selectedFamily?.label ?: qbankFamilyLabel(qbankFamilyId(detailBank.id), listOf(detailBank)),
                            subjects = subjects,
                            systems = systems,
                            subjectIds = subjectIds,
                            systemIds = systemIds,
                            onSubjectIdsChange = { subjectIds = it },
                            onSystemIdsChange = { systemIds = it },
                            filter = filter,
                            onFilterChange = { filter = it },
                            eligible = eligible,
                            counting = busy,
                            progress = if (progressBank == detailBank.id) progress else StudyProgress(),
                            count = shownCount,
                            onCountChange = { blockCount = it },
                            timed = timed,
                            onTimedChange = { timed = it },
                            start = qbankStartState(requested, eligible, busy),
                            floatingControls = floatingControls,
                            emptyPrompt = if (!counting && eligible == 0) {
                                qbankEmptyPrompt(filter, subjectIds.isNotEmpty() || systemIds.isNotEmpty())
                            } else null,
                            message = error ?: syncMessage,
                            onBack = { closeBankRoute() },
                            onStart = { count, isTimed ->
                                if (eligibleSelection == selection && count in 1..eligibleIds.size) {
                                    val ids = (if (filter == StudyFilter.ALL) eligibleIds else eligibleIds.shuffled()).take(count)
                                    val stamp = nowIso()
                                    checkpoint(StudySession("phone-${java.util.UUID.randomUUID()}", selectedBank, if (isTimed) "exam" else "tutor",
                                        ids, stamp, stamp, durationMs = if (isTimed) ids.size * 90_000L else 0L,
                                        runningSinceMs = nowMillis(), markedIds = progress.markedIds.intersect(ids.toSet()),
                                        filters = StudyFilters(sort = if (filter == StudyFilter.ALL) "id" else "random",
                                            subjectIds = subjectIds, systemIds = systemIds,
                                            subjectNames = subjects.filter { it.id in subjectIds }.map { it.name },
                                            systemNames = systems.filter { it.id in systemIds }.map { it.name },
                                            pool = when (filter) { StudyFilter.UNANSWERED -> "unused"; StudyFilter.INCORRECT -> "incorrect"; StudyFilter.MARKED -> "marked"; else -> "all" })))
                                }
                            },
                        )
                    }
                }
            } else {
                val marked = currentId != null && currentId in current.markedIds
                val header = qbankHeaderState(
                    questionNumber = if (visibleIndices.isEmpty()) 0 else current.visibleNumber(index),
                    totalQuestions = visibleIndices.size,
                    reviewing = current.isCompleted,
                    answeredCount = current.answers.size,
                    correctCount = current.correctCount,
                    remainingSeconds = if (current.isTimed && !current.isCompleted) (current.remainingMs(tick) / 1000).toInt() else null,
                )
                Surface(color = appBg, tonalElevation = 0.dp, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { requestLeave {} }, enabled = !saving) { Icon(Icons.Default.Close, "Close block") }
                    Column(Modifier.weight(1f).padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Surface(shape = RoundedCornerShape(9.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
                            Text(header.position, Modifier.padding(horizontal = 9.dp, vertical = 3.dp).testTag("qbank-position"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(header.detail, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("qbank-detail"))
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
                }
                QbankQuestionDots(if (visibleIndices.isEmpty()) 0 else current.visibleNumber(index), visibleIndices.size)
                if (current.isCompleted && visibleIndices.isNotEmpty()) {
                    val result = qbankResultState(visibleIndices.size, current.answers.size, current.correctCount)
                    Surface(
                        color = appSurface,
                        border = BorderStroke(1.dp, appBorder.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 6.dp, end = 16.dp)
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                Text(result.headline, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
                                Text(result.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            }
                            OutlinedButton(
                                onClick = { requestLeave {} },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("Start a new block") }
                        }
                    }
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
                                Column(
                                    Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text("Nothing to review", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                    Text(
                                        "This block ended without answers, so there are no questions to review.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    Button(
                                        onClick = { requestLeave {} },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                        shape = RoundedCornerShape(14.dp)
                                    ) { Text("Start a new block") }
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
                                                if (choice != null) {
                                                    val next = current.submit(
                                                        index,
                                                        StudyAnswer(choice, answers.indexOfFirst { it.answerId == loadedQuestion.corrAns }, nowIso()),
                                                    )
                                                    val done = next.answers.size == next.questionIds.size
                                                    checkpoint(if (done) next.finish(nowIso(), nowMillis()) else next, protectedAction = true)
                                                }
                                            }, onTermClicked = onTermClicked,
                                            onLinkClicked = { link -> requestLeave { onLinkClicked(link) } },
                                            showHints = hintsVisible,
                                            onToggleHints = { showHints = !showHints },
                                            onPrevious = { previousIndex?.let { checkpoint(current.navigate(it).copy(updatedAt = nowIso())) } },
                                            onNext = { if (nextIndex != null) checkpoint(current.navigate(nextIndex).copy(updatedAt = nowIso())) else requestLeave {} },
                                            onFinish = {
                                                if (current.isCompleted) requestLeave {}
                                                else checkpoint(current.finish(nowIso(), nowMillis()))
                                            },
                                            revealFeedback = feedback, readOnly = current.isCompleted,
                                            floatingActions = floatingControls,
                                            modifier = Modifier.weight(1f))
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

private val QbankFamilyPalette = listOf(
    MedTeal, MedPurple, MedGreen, MedOrange, MedCyan, MedPink, MedRed,
)

internal fun qbankFamilyAccent(familyId: String): Color {
    val index = (familyId.hashCode() and Int.MAX_VALUE) % QbankFamilyPalette.size
    return QbankFamilyPalette[index]
}

internal fun qbankFamilyBadge(label: String): String {
    val parts = label.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    return when {
        parts.isEmpty() -> "QB"
        parts.size == 1 -> parts.first().take(2).uppercase()
        else -> parts.take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("")
    }
}

@Composable
private fun QbankFamilyHome(
    families: List<QbankFamilyGroup>,
    banks: List<QbankBankInfo>,
    progress: StudyProgress,
    progressBank: String,
    history: List<StudySession>,
    message: String?,
    query: String,
    onQueryChange: (String) -> Unit,
    historyExpanded: Boolean,
    onHistoryExpandedChange: (Boolean) -> Unit,
    onOpenFamily: (String) -> Unit,
    onOpenBank: (String) -> Unit,
    onResume: (StudySession) -> Unit,
    saving: Boolean,
    modifier: Modifier = Modifier,
) {
    val filteredBanks = searchQbankBanks(banks, query)
    val visibleFamilies = if (query.trim().isEmpty()) families else groupQbankFamilies(filteredBanks)
    val unfinished = history.firstOrNull { !it.isCompleted }
    val completed = history.filter { it.isCompleted }
    val recent = if (historyExpanded) completed else completed.take(3)
    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("qbank-home"),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        unfinished?.let { record ->
            item(key = "resume") {
                QbankResumeCard(
                    record = record,
                    bankLabel = banks.firstOrNull { it.id == record.bank }?.label ?: record.bank,
                    enabled = !saving,
                    onResume = { onResume(record) },
                )
            }
        }
        message?.let {
            item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        if (banks.isEmpty()) {
            item {
                QbankEmptyState("No question banks installed. Import a MedOS content pack from Storage.")
            }
        } else {
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    placeholder = { Text("Search question banks") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                )
            }
            if (visibleFamilies.isEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("No banks match \"$query\"", style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { onQueryChange("") }) { Text("Clear search") }
                    }
                }
            } else {
                items(visibleFamilies, key = { "family-${it.id}" }) { family ->
                    QbankFamilyCard(
                        family = family,
                        progress = progress,
                        progressBank = progressBank,
                        onOpenFamily = { onOpenFamily(family.id) },
                        onOpenBank = onOpenBank,
                    )
                }
            }
        }
        if (recent.isNotEmpty()) {
            item(key = "recent-header") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Recent blocks",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (completed.size > 3) {
                        TextButton(onClick = { onHistoryExpandedChange(!historyExpanded) }) {
                            Text(if (historyExpanded) "Show recent" else "Show all ${completed.size} blocks")
                        }
                    }
                }
            }
            items(recent, key = { it.id }) { record ->
                QbankRecentBlock(
                    record = record,
                    bankLabel = banks.firstOrNull { it.id == record.bank }?.label ?: record.bank,
                    enabled = !saving,
                    onClick = { onResume(record) },
                )
            }
        }
    }
}

@Composable
private fun QbankFamilyCard(
    family: QbankFamilyGroup,
    progress: StudyProgress,
    progressBank: String,
    onOpenFamily: () -> Unit,
    onOpenBank: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = qbankFamilyAccent(family.id)
    val single = family.banks.singleOrNull()
    val description =
        "${family.label}, ${qbankBankCountLabel(family.availableCount)}, ${qbankQuestionCountLabel(family.questionCount)}"
    // A lone installed bank opens from the header, so its child row would repeat it.
    val showChildren = family.banks.size > 1 || family.banks.none { it.available }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = appSurface,
        border = BorderStroke(1.dp, appBorder.copy(alpha = 0.7f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .testTag("qbank-family-${family.id}")
                    .clickable {
                        if (single != null) {
                            if (single.available) onOpenBank(single.id)
                        } else onOpenFamily()
                    }
                    .semantics(mergeDescendants = true) { contentDescription = description }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(qbankFamilyBadge(family.label), color = accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        family.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${qbankBankCountLabel(family.availableCount)} · ${qbankQuestionCountLabel(family.questionCount)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = appTextSecondary,
                    )
                }
                Icon(Icons.Default.KeyboardArrowRight, contentDescription = null, tint = appTextSecondary)
            }
            if (showChildren) {
                HorizontalDivider(color = appBorder.copy(alpha = 0.4f))
                family.banks.forEach { bank ->
                    QbankBankChildRow(
                        bank = bank,
                        label = qbankChildLabel(bank.label, family.label),
                        row = qbankBankRowState(
                            bank,
                            if (progressBank == bank.id) progress else StudyProgress(),
                            progressBank,
                        ),
                        accent = accent,
                        onClick = { if (bank.available) onOpenBank(bank.id) },
                        modifier = Modifier.testTag("qbank-family-bank-${bank.id}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun QbankBankChildRow(
    bank: QbankBankInfo,
    label: String,
    row: QbankBankRowState,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = buildString {
        append(bank.label)
        append(", ")
        append(if (row.enabled) row.countLabel else row.subtitle)
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (row.enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(start = 16.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(8.dp).clip(CircleShape).background(if (row.enabled) accent else appTextSecondary.copy(alpha = 0.5f)),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (row.enabled) MaterialTheme.colorScheme.onSurface else appTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (row.enabled) row.countLabel else row.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = appTextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (row.enabled) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Default.KeyboardArrowRight, contentDescription = null, tint = appTextSecondary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QbankFamilyBanksScreen(
    family: QbankFamilyGroup,
    progress: StudyProgress,
    progressBank: String,
    message: String?,
    onBack: () -> Unit,
    onOpenBank: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = qbankFamilyAccent(family.id)
    Column(modifier.fillMaxSize().testTag("qbank-family")) {
        MedosScreenHeader(
            title = family.label,
            subtitle = "Choose a bank",
            onBack = onBack,
            backTestTag = "qbank-family-back",
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            message?.let {
                item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
            items(family.banks, key = { it.id }) { bank ->
                QbankBankRow(
                    bank = bank,
                    row = qbankBankRowState(bank, progress, progressBank),
                    accent = accent,
                    badge = qbankFamilyBadge(bank.label),
                    onClick = { onOpenBank(bank.id) },
                )
            }
        }
    }
}

@Composable
private fun QbankBankRow(
    bank: QbankBankInfo,
    row: QbankBankRowState,
    accent: Color,
    badge: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = buildString {
        append(row.title)
        append(", ")
        append(if (row.enabled) row.countLabel else row.subtitle)
        row.progressLabel?.let { append(", "); append(it) }
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = appSurface,
        border = BorderStroke(1.dp, appBorder.copy(alpha = 0.7f)),
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp)
            .testTag("qbank-bank-row-${bank.id}")
            .then(if (row.enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(badge, color = accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    row.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.enabled) {
                    Text(row.countLabel, style = MaterialTheme.typography.bodySmall, color = appTextSecondary)
                } else {
                    Text(
                        row.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = appTextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (row.showProgress) {
                    LinearProgressIndicator(
                        progress = { row.usedFraction },
                        color = accent,
                        trackColor = appSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    )
                    row.progressLabel?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = appTextSecondary) }
                }
            }
            if (row.enabled) {
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Default.KeyboardArrowRight, contentDescription = null, tint = appTextSecondary)
            }
        }
    }
}

@Composable
private fun QbankResumeCard(
    record: StudySession,
    bankLabel: String,
    enabled: Boolean,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth().testTag("qbank-resume"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Continue where you left off", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(bankLabel, style = MaterialTheme.typography.titleMedium)
            Text(
                "${record.answers.size} / ${record.questionIds.size} answered · question ${record.currentIndex + 1}",
                style = MaterialTheme.typography.bodySmall,
                color = appTextSecondary,
            )
            Spacer(Modifier.height(6.dp))
            Button(onClick = onResume, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Continue")
            }
        }
    }
}

@Composable
private fun QbankRecentBlock(
    record: StudySession,
    bankLabel: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = appSurface,
        border = BorderStroke(1.dp, appBorder.copy(alpha = 0.7f)),
        modifier = modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    bankLabel,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (record.isCompleted) "Review" else "Resume",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            Text(
                "${record.answers.size}/${record.questionIds.size} answered · " +
                    (if (record.isTimed && !record.isCompleted) "Timed · feedback hidden" else "${record.correctCount} correct"),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(record.createdAt.replace("T", " ").take(16), style = MaterialTheme.typography.bodySmall, color = appTextSecondary)
        }
    }
}

@Composable
private fun QbankEmptyState(text: String) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = appSurface,
        border = BorderStroke(1.dp, appBorder.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = appTextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(24.dp),
        )
    }
}

@Composable
private fun QbankBankDetail(
    bank: QbankBankInfo,
    familyLabel: String,
    subjects: List<Subject>,
    systems: List<QbankSystem>,
    subjectIds: Set<Int>,
    systemIds: Set<Int>,
    onSubjectIdsChange: (Set<Int>) -> Unit,
    onSystemIdsChange: (Set<Int>) -> Unit,
    filter: StudyFilter,
    onFilterChange: (StudyFilter) -> Unit,
    eligible: Int,
    counting: Boolean,
    progress: StudyProgress,
    count: Int,
    onCountChange: (Int) -> Unit,
    timed: Boolean,
    onTimedChange: (Boolean) -> Unit,
    start: QbankStartState,
    floatingControls: Boolean,
    emptyPrompt: String?,
    message: String?,
    onBack: () -> Unit,
    onStart: (Int, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = qbankFamilyAccent(qbankFamilyId(bank.id))
    val stats = qbankStats(bank.questionCount, progress)
    val subjectOptions = subjects.map { QbankTopicOption(it.id, it.name, it.count) }
    val systemOptions = systems.map { QbankTopicOption(it.id, it.name, it.count) }
    val matching = qbankMatchingLabel(eligible, bank.questionCount)
    Box(modifier.fillMaxSize().testTag("qbank-bank-detail")) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 0.dp,
                end = 16.dp,
                bottom = if (floatingControls) 220.dp else 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                MedosScreenHeader(
                    title = bank.label,
                    subtitle = familyLabel.takeIf { !it.equals(bank.label, ignoreCase = true) },
                    onBack = onBack,
                    backTestTag = "qbank-detail-back",
                    modifier = Modifier.testTag("qbank-detail-header"),
                )
            }
            message?.let {
                item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
            item { QbankStatsCard(stats, accent) }
            item { QbankFilterChips(filter, onFilterChange) }
            emptyPrompt?.let {
                item { Text(it, style = MaterialTheme.typography.bodySmall, color = appTextSecondary) }
            }
            item {
                QbankTopicSection(
                    title = "Subjects",
                    options = subjectOptions,
                    selected = subjectIds,
                    accent = accent,
                    startExpanded = true,
                    stateKey = "${bank.id}:Subjects",
                    onSelectionChange = onSubjectIdsChange,
                )
            }
            item {
                QbankTopicSection(
                    title = "Systems",
                    options = systemOptions,
                    selected = systemIds,
                    accent = accent,
                    startExpanded = false,
                    stateKey = "${bank.id}:Systems",
                    onSelectionChange = onSystemIdsChange,
                )
            }
            if (progress.legacyUsedIds.isNotEmpty()) {
                item {
                    Text(
                        "Legacy usage is preserved. Unanswered and Incorrect use saved submissions; earlier opened-only questions cannot be scored.",
                        style = MaterialTheme.typography.bodySmall,
                        color = appTextSecondary,
                    )
                }
            }
            if (progress.unqualifiedMarkCount > 0) {
                item {
                    Text(
                        "${progress.unqualifiedMarkCount} older marks have no bank recorded. They are preserved; re-mark those questions to include them in this bank's filter.",
                        style = MaterialTheme.typography.bodySmall,
                        color = appTextSecondary,
                    )
                }
            }
            if (!floatingControls) {
                item {
                    QbankStartCard(
                        matchingLabel = matching,
                        count = count,
                        eligible = eligible,
                        timed = timed,
                        onCountChange = onCountChange,
                        onTimedChange = onTimedChange,
                        start = start,
                        floating = false,
                        onStart = { onStart(count, timed) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        if (floatingControls) {
            QbankStartCard(
                matchingLabel = matching,
                count = count,
                eligible = eligible,
                timed = timed,
                onCountChange = onCountChange,
                onTimedChange = onTimedChange,
                start = start,
                floating = true,
                onStart = { onStart(count, timed) },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun QbankStatsCard(stats: QbankStats, accent: Color) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = appSurface,
        border = BorderStroke(1.dp, appBorder),
        modifier = Modifier.fillMaxWidth().testTag("qbank-stats")
            .semantics { contentDescription = "${stats.used} of ${stats.questions} questions used" },
    ) {
        Box(Modifier.background(Brush.linearGradient(listOf(accent.copy(alpha = 0.18f), accent.copy(alpha = 0.06f))))) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "Questions" to stats.questions,
                        "Used" to stats.used,
                        "Correct" to stats.correct,
                    ).forEach { (label, value) ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("$value", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text(label, fontSize = 11.sp, color = appTextSecondary)
                        }
                    }
                }
                LinearProgressIndicator(
                    progress = { stats.usedFraction },
                    color = accent,
                    trackColor = appSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                )
                Text("${stats.used} of ${stats.questions} used", style = MaterialTheme.typography.labelSmall, color = appTextSecondary)
            }
        }
    }
}

@Composable
private fun QbankFilterChips(filter: StudyFilter, onFilterChange: (StudyFilter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StudyFilter.entries.forEach { choice ->
            FilterChip(
                selected = filter == choice,
                onClick = { onFilterChange(choice) },
                label = { Text(choice.label) },
                shape = RoundedCornerShape(12.dp),
            )
        }
    }
}

private data class QbankTopicOption(val id: Int, val name: String, val count: Int)

@Composable
private fun QbankTopicSection(
    title: String,
    options: List<QbankTopicOption>,
    selected: Set<Int>,
    accent: Color,
    startExpanded: Boolean,
    stateKey: String,
    onSelectionChange: (Set<Int>) -> Unit,
) {
    var expanded by rememberSaveable(stateKey) { mutableStateOf(startExpanded) }
    val isSubjectSection = title == "Subjects"
    val toggleVisible = options.size > 6
    val visible = if (isSubjectSection) {
        if (expanded || !toggleVisible) options else options.take(6)
    } else {
        if (expanded || !toggleVisible) options else emptyList()
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            Text(qbankSelectedIdsLabel(selected.size, options.size), style = MaterialTheme.typography.labelSmall, color = appTextSecondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { onSelectionChange(options.map { it.id }.toSet()) }, enabled = options.isNotEmpty()) {
                Text("Select all")
            }
            TextButton(onClick = { onSelectionChange(emptySet()) }, enabled = options.isNotEmpty()) {
                Text("Clear")
            }
        }
        if (options.isEmpty()) {
            Text("No ${title.lowercase()} in this bank.", style = MaterialTheme.typography.bodySmall, color = appTextSecondary)
        } else {
            visible.forEach { option ->
                QbankTopicRow(option, option.id in selected, accent) {
                    onSelectionChange(if (option.id in selected) selected - option.id else selected + option.id)
                }
            }
            if (toggleVisible) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Show first 6" else "Show all ${options.size}")
                }
            }
        }
    }
}

@Composable
private fun QbankTopicRow(
    option: QbankTopicOption,
    selected: Boolean,
    accent: Color,
    onToggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) accent.copy(alpha = 0.06f) else Color.Transparent)
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggle() })
            .heightIn(min = 56.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = selected, onCheckedChange = null)
        Text(
            option.name,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        Text(qbankQuestionCountLabel(option.count), style = MaterialTheme.typography.bodySmall, color = appTextSecondary)
    }
}

@Composable
private fun QbankStartCard(
    matchingLabel: String,
    count: Int,
    eligible: Int,
    timed: Boolean,
    onCountChange: (Int) -> Unit,
    onTimedChange: (Boolean) -> Unit,
    start: QbankStartState,
    floating: Boolean,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxWidth()
            .then(if (floating) Modifier.navigationBarsPadding().imePadding() else Modifier)
            .padding(horizontal = if (floating) 12.dp else 0.dp, vertical = if (floating) 8.dp else 0.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(if (floating) 24.dp else 16.dp),
            color = appSurface,
            tonalElevation = 2.dp,
            shadowElevation = if (floating) 10.dp else 0.dp,
            border = if (floating) BorderStroke(1.dp, appBorder.copy(alpha = 0.8f)) else null,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("qbank-start-card"),
        ) {
            Column(
                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    matchingLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = appTextSecondary,
                    modifier = Modifier.testTag("qbank-matching-line"),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QbankModePill(
                        timed = timed,
                        onTimedChange = onTimedChange,
                        modifier = Modifier.weight(1f),
                    )
                    QbankInlineStepper(
                        count = count,
                        eligible = eligible,
                        onCountChange = onCountChange,
                    )
                }
                start.reason?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = appTextSecondary)
                }
                Button(
                    onClick = onStart,
                    enabled = start.enabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("qbank-start"),
                ) {
                    Text(start.label)
                }
                if (start.enabled) {
                    Text(
                        if (timed) "Correctness is hidden until you finish" else "Explanation after each answer",
                        style = MaterialTheme.typography.labelSmall,
                        color = appTextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun QbankModePill(
    timed: Boolean,
    onTimedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = appSurfaceVariant,
        modifier = modifier.height(48.dp),
    ) {
        Row(Modifier.fillMaxSize().selectableGroup()) {
            listOf(false to "Tutor block", true to "Timed block").forEach { (value, label) ->
                val selected = timed == value
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .background(if (selected) accent.copy(alpha = 0.16f) else Color.Transparent)
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { onTimedChange(value) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun QbankInlineStepper(
    count: Int,
    eligible: Int,
    onCountChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = appSurfaceVariant,
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 2.dp),
        ) {
            IconButton(
                onClick = { onCountChange(countStep(count, eligible, -1)) },
                enabled = eligible > 0 && count > 1,
                modifier = Modifier.size(48.dp).testTag("qbank-count-dec"),
            ) {
                Icon(Icons.Default.Remove, contentDescription = "Decrease question count")
            }
            Text(
                "$count",
                modifier = Modifier.widthIn(min = 36.dp).testTag("qbank-count"),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            IconButton(
                onClick = { onCountChange(countStep(count, eligible, 1)) },
                enabled = eligible > 0 && count < eligible,
                modifier = Modifier.size(48.dp).testTag("qbank-count-inc"),
            ) {
                Icon(Icons.Default.Add, contentDescription = "Increase question count")
            }
        }
    }
}

@Composable
internal fun StudyLeaveDialog(saving: Boolean, onContinue: () -> Unit, onSave: () -> Unit, onEnd: () -> Unit) {
    AlertDialog(onDismissRequest = { if (!saving) onContinue() }, title = { Text("Leave this block?") },
        text = { Text("Save and leave keeps your answers and pauses the timer. End block finishes it, including unanswered questions.") },
        confirmButton = { TextButton(onClick = onSave, enabled = !saving) { Text("Save and leave") } },
        dismissButton = { Row { TextButton(onClick = onContinue, enabled = !saving) { Text("Continue") }; TextButton(onClick = onEnd, enabled = !saving) { Text("End block") } } })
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

/**
 * Position-only progress dots. Colour never encodes correctness, so a timed block
 * cannot leak answers: current is solid, earlier soft, later neutral. Above 20
 * questions only a 20-dot window is drawn, centred on the current question.
 */
@Composable
private fun QbankQuestionDots(number: Int, total: Int, modifier: Modifier = Modifier) {
    if (total <= 0) return
    val window = qbankDotWindow(number, total)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .semantics { contentDescription = "Question $number of $total" }
            .testTag("qbank-question-dots"),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (position in window.startIndex until window.endIndex) {
            Box(
                Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(
                    when {
                        position == number - 1 -> MaterialTheme.colorScheme.primary
                        position < number - 1 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                        else -> appSurfaceVariant
                    }
                )
            )
        }
        if (window.windowed) {
            Text(
                "${window.current}/${window.total}",
                style = MaterialTheme.typography.labelSmall,
                color = appTextSecondary,
                modifier = Modifier.padding(start = 6.dp).testTag("qbank-dot-position"),
            )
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
    onFinish: () -> Unit = onNext,
    showHints: Boolean = false,
    onToggleHints: () -> Unit = {},
    revealFeedback: Boolean = submitted,
    readOnly: Boolean = false,
    floatingActions: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mediaBaseUrl = remember(question) {
        "file://${DatabaseManager.getQbankMediaDir(context, question.bank).absolutePath}/"
    }
    val qText = remember(question) { qbankHtml(question.questionEnc) }
    val explanation = remember(question) { qbankHtml(question.explanationEnc) }
    val hasExplanation = remember(question) { qbankHasExplanation(question.explanationEnc) }
    val action = qbankQuizActionState(
        submitted = submitted,
        selected = selectedAnswerId != null,
        submitting = isSubmitting,
        questionNumber = questionNumber,
        totalQuestions = totalQuestions,
        readOnly = readOnly,
    )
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

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (listOf(qText, explanation).any { it.contains("medos-content://settings") } || answers.any { it.answerTextEnc.contains("medos-content://settings") }) item { ContentPasswordAction() }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = appSurface),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, appBorder.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth().testTag("qbank-question-card")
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

            item {
                val hintBorder = if (showHints) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                else appBorder.copy(alpha = 0.55f)
                Surface(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("qbank-hint-toggle")
                        .toggleable(
                            value = showHints,
                            enabled = !isSubmitting,
                            role = Role.Switch,
                            onValueChange = { onToggleHints() },
                        ),
                    shape = RoundedCornerShape(14.dp),
                    color = if (showHints) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    else appSurface,
                    border = BorderStroke(1.dp, hintBorder),
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (showHints) Icons.Filled.Lightbulb else Icons.Outlined.Lightbulb,
                            contentDescription = if (showHints) "Hide hint" else "Show hint",
                            tint = if (showHints) MaterialTheme.colorScheme.primary else appTextSecondary,
                        )
                        Text(
                            text = if (showHints) "Hints on" else "Hints",
                            color = if (showHints) MaterialTheme.colorScheme.primary else appOnSurface,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            answers.forEachIndexed { index, ans ->
                item(key = ans.id) {
                    val ansText = remember(ans) { qbankHtml(ans.answerTextEnc) }
                    val isRichAnswer = remember(ansText) { isRichQbankHtml(ansText) }
                    val answerState = qbankAnswerState(
                        index = index,
                        answerId = ans.answerId,
                        correctAnswerId = question.corrAns,
                        selectedAnswerId = selectedAnswerId,
                        revealed = revealFeedback,
                    )
                    val letter = if (index in 0..25) (65 + index).toChar().toString() else "?"
                    val color = when {
                        answerState.highlightCorrect -> MedGreen
                        answerState.highlightWrong -> MedRed
                        answerState.selected -> MaterialTheme.colorScheme.primary
                        else -> appSurfaceVariant
                    }
                    val emphasised = answerState.selected || answerState.highlightCorrect
                    Surface(
                        onClick = { onAnswerSelected(ans.answerId) },
                        enabled = !readOnly && !isSubmitting && !revealFeedback,
                        color = if (emphasised) color.copy(alpha = 0.12f) else appSurface,
                        border = BorderStroke(1.dp, color.copy(alpha = if (emphasised) 0.9f else 0.35f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                            selected = answerState.selected
                            contentDescription = answerState.description
                        }
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                            Surface(
                                shape = CircleShape,
                                color = if (emphasised) color else appSurfaceVariant,
                                modifier = Modifier.size(28.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = letter,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (answerState.highlightCorrect) Color.Black else if (answerState.selected) MaterialTheme.colorScheme.onPrimary else appTextSecondary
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
                            if (answerState.highlightCorrect) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MedGreen, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }

            if (revealFeedback) {
                val chosenCorrect = selectedAnswerId != null && selectedAnswerId == question.corrAns
                val correctIndex = answers.indexOfFirst { it.answerId == question.corrAns }
                val correctLetter = if (correctIndex in 0..25) (65 + correctIndex).toChar().toString() else "?"
                val chosenIndex = answers.indexOfFirst { it.answerId == selectedAnswerId }
                val chosenLetter = if (chosenIndex in 0..25) (65 + chosenIndex).toChar().toString() else null
                if (selectedAnswerId != null) item {
                    val verdictColor = if (chosenCorrect) MedGreen else MedRed
                    Surface(
                        color = verdictColor.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, verdictColor.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                if (chosenCorrect) Icons.Default.CheckCircle else Icons.Default.Cancel,
                                contentDescription = null,
                                tint = verdictColor,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(if (chosenCorrect) "Correct" else "Incorrect", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    when {
                                        chosenCorrect -> "You chose $correctLetter"
                                        chosenLetter != null -> "You chose $chosenLetter · correct answer $correctLetter"
                                        else -> "Correct answer $correctLetter"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                if (hasExplanation) item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = appSurface),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, appBorder.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth().testTag("qbank-explanation-card")
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Explanation", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black)
                            MedOSWebView(
                                htmlContent = explanation,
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

        }
        QbankQuizActionBar(
            state = action,
            floating = floatingActions,
            onPrevious = onPrevious,
            onPrimary = {
                when {
                    !submitted -> onSubmit()
                    action.primaryAction == QbankPrimaryAction.Finish -> onFinish()
                    else -> onNext()
                }
            },
            onSkip = onNext,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun QbankQuizActionBar(
    state: QbankQuizActionState,
    floating: Boolean,
    onPrevious: () -> Unit,
    onPrimary: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val saving = state.primaryReason?.startsWith("Saving") == true
    val outer = if (floating) {
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("qbank-quiz-actions-floating")
    } else {
        modifier.fillMaxWidth()
    }
    Box(outer) {
        Surface(
            color = appSurface,
            tonalElevation = if (floating) 2.dp else 4.dp,
            shadowElevation = if (floating) 10.dp else 12.dp,
            shape = RoundedCornerShape(if (floating) 24.dp else 0.dp),
            border = if (floating) BorderStroke(1.dp, appBorder.copy(alpha = 0.8f)) else null,
            modifier = Modifier.fillMaxWidth().testTag("qbank-quiz-actions"),
        ) {
            Column(
                Modifier.padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.primaryReason != null && !state.primaryEnabled) {
                    Text(
                        state.primaryReason,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("qbank-action-reason"),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onPrevious,
                        enabled = state.previousEnabled,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.NavigateBefore, contentDescription = null)
                        Text("Previous")
                    }
                    Button(
                        onClick = onPrimary,
                        enabled = state.primaryEnabled,
                        modifier = Modifier.weight(1.4f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        if (saving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = Color.Black,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text(state.primaryLabel, fontWeight = FontWeight.Bold)
                        }
                        if (state.primaryLabel != "Submit" && !saving) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(Icons.Default.NavigateNext, contentDescription = null)
                        }
                    }
                    if (state.skipVisible) {
                        TextButton(onClick = onSkip, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Skip")
                        }
                    }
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
