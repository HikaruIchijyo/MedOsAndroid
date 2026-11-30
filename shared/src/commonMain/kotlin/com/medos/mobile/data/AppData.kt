package com.medos.mobile.data

import androidx.compose.runtime.*
import com.medos.mobile.ui.theme.ThemeMode
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** CKD-EPI 2021 (creatinine, mg/dL) calculator state. Shared by phone + desktop. */
class CalcState {
    // Starts empty: a prefilled patient is not this patient, and a result nobody entered is a lie.
    var age by mutableStateOf(""); var creat by mutableStateOf(""); var female by mutableStateOf<Boolean?>(null)
    /** true = creatinine entered in µmol/L, false = mg/dL */
    var si by mutableStateOf(false)
    fun reset() { age = ""; creat = ""; female = null; si = false }
    fun toggleUnits() {
        val c = creat.toDoubleOrNull()
        if (c != null) creat = if (si) (c / 88.4).fmt(2) else c.times(88.4).fmt(0)
        si = !si
    }
    val egfr: Double?
        get() {
            val a = age.toDoubleOrNull() ?: return null
            val s = (creat.toDoubleOrNull() ?: return null) / (if (si) 88.4 else 1.0)
            val f = female ?: return null // sex is part of CKD-EPI; never invent one
            if (a <= 0 || s <= 0) return null
            val k = if (f) 0.7 else 0.9; val alpha = if (f) -0.241 else -0.302; val r = s / k
            return 142 * min(r, 1.0).pow(alpha) * max(r, 1.0).pow(-1.200) * 0.9938.pow(a) * (if (f) 1.012 else 1.0)
        }
    fun stageCode(v: Double) = when { v >= 90 -> "G1"; v >= 60 -> "G2"; v >= 45 -> "G3a"; v >= 30 -> "G3b"; v >= 15 -> "G4"; else -> "G5" }
    fun stageLabel(v: Double) = when { v >= 90 -> "Normal or high"; v >= 60 -> "Mildly decreased"; v >= 45 -> "Mild to moderate"
        v >= 30 -> "Moderate to severe"; v >= 15 -> "Severely decreased"; else -> "Kidney failure" }
    fun stage(v: Double) = "${stageCode(v)} · ${stageLabel(v)}"
    fun meaning(v: Double) = when {
        v >= 90 -> "Normal filtration. CKD needs other markers of kidney damage."
        v >= 60 -> "Mildly reduced filtration. Interpret with albuminuria and clinical context; kidney damage markers are needed for CKD."
        v >= 30 -> "Moderately reduced filtration. Review drug doses and look for reversible causes."
        v >= 15 -> "Severely reduced filtration. Nephrology input and renal dosing are advised."
        else -> "Kidney failure range. Plan renal replacement or conservative care."
    }
    fun resultText(): String? = egfr?.let { "eGFR ${it.roundToInt()} mL/min/1.73 m² (${stage(it)})" }
    fun inputsText() = "${when (female) { true -> "F"; false -> "M"; null -> "?" }}, $age, Cr $creat ${if (si) "µmol/L" else "mg/dL"}"
}

/** Where the Q-Bank was left, so the provider list can offer one-tap resume. */
data class QuizResume(
    val bankId: Int,
    val subjectId: Int?,
    val questionId: Int?,
    val tutor: Boolean,
    val blockSize: Int,
    val savedAt: Long,
    /** Mixed-subject block selection. Empty = a single-subject block; survives restart with the rest. */
    val mixedSubjectIds: Set<Int> = emptySet(),
)

/** Session-only scroll position of one Q-Bank picker level. Never persisted or logged. */
data class ScrollMemory(val index: Int, val offset: Int)

/**
 * Stable scroll keys for the three Q-Bank picker levels. The subject key uses the source pack id,
 * relative database path and family — not the numeric bank id — so a re-import that re-ids the bank
 * still returns to the same row.
 */
object QBankScrollKeys {
    const val FAMILIES = "family"
    fun banks(family: String) = "bank:$family"
    fun subjects(packId: String, rel: String, family: String) = "subject:$packId|$rel|$family"
}

/** Reader state shared by the reader screen, its dock and the Reader tools sheet. */
class ReaderState {
    var highlighting by mutableStateOf(true)
    var highlightTerm by mutableStateOf("")
    var focusMode by mutableStateOf(false)
    /** Reader tools sheet writes a LazyColumn item index here; the reader scrolls and clears it. */
    var jumpTo by mutableStateOf<Int?>(null)
    var section by mutableStateOf(0)
}

/**
 * App-wide mutable content. TODO: swap for repositories; the UI only depends on these shapes.
 * Everything that changes state also writes to [logs], so the Logs screen is always meaningful.
 */
class AppData(
    private val storage: SettingsStorage? = null,
    /**
     * False in the app: the nine saved-state reads are SQLite reads and must not run while the
     * first frame is being composed. Tests and previews keep the old synchronous behaviour.
     */
    private val restoreOnCreate: Boolean = true,
) {
    /** Starts empty — only real events from this session are recorded. Capped at 500 lines. */
    val logs = mutableStateListOf<LogEntry>()
    /**
     * Whether structured diagnostic lines (the `phase=…` wire format) are kept. The shell mirrors
     * the persisted "Debug logs" setting here; tests and previews keep the full trail. Ordinary
     * human-readable [log] events are always kept, so Logs stays useful with debug logging off.
     */
    var debugLogs by mutableStateOf(true)
    /**
     * Short, separate timeline of structured phase events (64 entries, oldest first). Keeping it
     * apart from [logs] means a busy import cannot push a startup phase out of the diagnostic trail.
     */
    val phaseTimeline = mutableStateListOf<LogEntry>()
    val calc = CalcState()
    val reader = ReaderState()
    /** Results the user chose to save, newest first. Restored from the last session. */
    val calcHistory = mutableStateListOf<CalcHistory>()
    /** Search terms the user actually ran, newest first. Restored from the last session. */
    val recentSearches = mutableStateListOf<String>()
    /** Content the user opened, newest first: the real "recent" list on Home. Restored too. */
    val recentItems = mutableStateListOf<ContentItem>()
    // ── Open tabs ──
    /** Every content tab that is open, oldest first. Restored from the last session. */
    val openTabs = mutableStateListOf<OpenTab>()
    /** The tab the screen is showing, or null when the user is on a main section. */
    var activeTabId by mutableStateOf<String?>(null)
        private set
    /**
     * Set by the shell on each navigation from the TabOpenMode setting: whether the content screen
     * about to compose should register itself as a tab. Sticky across recompositions so a live tab
     * (e.g. eGFR recalculating as you type) does not flip mode mid-view; only a new navigation changes it.
     */
    var openNextAsTab: Boolean = false

    /**
     * One-shot override from a topic list (DDx/Pathways): its reader must be pushed on the current
     * stack so Back returns to the list, even when browser tabs are set to "Always". The shell
     * consumes and clears it in its open/go handler; no tab is ever registered for that reader.
     */
    var forcePushNextRoute: Boolean = false

    // Quiz selection survives navigation
    var activeQuizBankId by mutableStateOf<Int?>(null)
    var activeQuizSubjectId by mutableStateOf<Int?>(null)
    var activeQuizQuestionId by mutableStateOf<Int?>(null)
    /** Set when a stale Q-Bank recent falls back to the picker, to preselect its family once. */
    var activeQuizFamily by mutableStateOf<String?>(null)
    /**
     * One-shot marker: the Q-Bank ids currently in [activeQuizBankId] and friends were written for
     * the route being shown (a deep link, a restored route, or an explicit Home shortcut), not left
     * over from a previous visit. The shell consumes it on that route change so plain shell
     * navigation to `qbank` can clear stale detail state without erasing a real deep link.
     */
    var qbankRoutePopulated by mutableStateOf(false)

    /** Optional system filter for the next block; null = the whole subject. */
    var activeQuizSystemId by mutableStateOf<Int?>(null)
    /** Q-Bank block size: -1 = all, otherwise the exact number of questions in the block. */
    var activeQuizBlockSize by mutableStateOf(40)
    /** Mixed-subject selection inside one bank. Empty = the single-subject picker. */
    var quizMixedSubjectIds by mutableStateOf<Set<Int>>(emptySet())

    /**
     * Scroll positions of the three picker levels, keyed by [QBankScrollKeys]. In-memory only: a
     * process death clears them, which is preferable to restoring a stale offset against changed
     * packs. Writes are disabled while loading or searching so those transient lists never replace
     * the user's real position.
     */
    private val qbankScrolls = LinkedHashMap<String, ScrollMemory>()

    fun qBankScroll(key: String): ScrollMemory? {
        val hit = qbankScrolls.remove(key) ?: return null
        qbankScrolls[key] = hit // most recently used last
        return hit
    }

    fun rememberQBankScroll(key: String, index: Int, offset: Int) {
        if (key.isBlank()) return
        qbankScrolls[key] = ScrollMemory(index.coerceAtLeast(0), offset.coerceAtLeast(0))
        while (qbankScrolls.size > MaxQBankScrolls) qbankScrolls.remove(qbankScrolls.keys.first())
    }
    /** One-line explanation when a typed count was snapped down to the real available count. */
    var quizCountNote by mutableStateOf<String?>(null)
    /** Tutor shows the answer and explanation right after submitting; timed hides them. */
    var activeQuizTutor by mutableStateOf(true)

    // Pills/filters live here, not in a screen-local remember: opening a detail and coming back
    // must land on the same filtered list, not silently reset to "All".
    var calculatorCategory by mutableStateOf<CalcCategory?>(null)
    var searchSourceFilter by mutableStateOf<Source?>(null)

    /** Remember the block and question so the provider list can resume it on the next visit. */
    fun rememberQuizSession(bankId: Int, subjectId: Int?, questionId: Int? = null) {
        val persistedAt = Clock.System.now().toEpochMilliseconds()
        quizResume = QuizResume(
            bankId, subjectId, questionId, activeQuizTutor, activeQuizBlockSize, persistedAt,
            quizMixedSubjectIds,
        )
        // Capture an immutable line on the caller: quizMixedSubjectIds is Compose-backed and must
        // not be read from IO. The in-memory QuizResume above is already set for the Resume card.
        val ids = quizMixedSubjectIds.sorted().joinToString(",")
        val raw = listOf(
            bankId, subjectId ?: -1, questionId ?: -1, if (activeQuizTutor) 1 else 0, activeQuizBlockSize, persistedAt, ids,
        ).joinToString("|")
        SaveWriter.enqueue(storage, listOf(QuizResumeKey to raw))
    }

    private fun restoreQuizSession() {
        val parts = storage?.read(QuizResumeKey)?.split('|') ?: return
        if (parts.size < 6) return
        quizResume = QuizResume(
            bankId = parts[0].toIntOrNull() ?: return,
            subjectId = parts[1].toIntOrNull()?.takeIf { it >= 0 },
            questionId = parts[2].toIntOrNull()?.takeIf { it >= 0 },
            tutor = parts[3] == "1",
            blockSize = parts[4].toIntOrNull() ?: 40,
            savedAt = parts[5].toLongOrNull() ?: 0L,
            // Old six-field saves predate mixed blocks and correctly resume as single-subject.
            mixedSubjectIds = if (parts.size > 6) parts[6].split(',')
                .mapNotNull { it.toIntOrNull() }.toSet() else emptySet(),
        )
        activeQuizTutor = quizResume!!.tutor
        activeQuizBlockSize = quizResume!!.blockSize
    }

    /** Results survive app restarts; see [QuizProgress]. */
    val quizProgress = QuizProgress(storage)
    /** Last block the user started, restored on launch for the Resume card. */
    var quizResume by mutableStateOf<QuizResume?>(null)
        private set
    /**
     * When set, the question player is a redo block over just these question ids (in the active
     * bank) — the ones answered incorrectly. Null is the normal, full block.
     */
    var quizRedoIds by mutableStateOf<List<Int>?>(null)

    private var _activeDocumentId by mutableStateOf<String?>(null)
    /**
     * Reader document id. The setter logs only an actual change; it still stores exactly the value
     * the caller supplied, so routing and tab identity are untouched.
     */
    var activeDocumentId: String?
        get() = _activeDocumentId
        set(value) {
            if (_activeDocumentId == value) return
            _activeDocumentId = value
            logEvent(
                Diagnostics.Phase.READER, "document_selected",
                target = Diagnostics.sanitizeFileName(value ?: "-"),
                kv = Diagnostics.sanitizeKv("set" to (value != null)),
            )
        }

    /**
     * Sanford topic currently expanded inside the Drugs screen. Owned here so the shell's Back key
     * can close it before navigating away; the setter records the inline reader open. Only a
     * sanitised document id is logged — topic text is content and never enters diagnostics.
     */
    private var _activeSanfordDocumentId by mutableStateOf<String?>(null)
    var activeSanfordDocumentId: String?
        get() = _activeSanfordDocumentId
        set(value) {
            if (_activeSanfordDocumentId == value) return
            _activeSanfordDocumentId = value
            if (value != null) {
                logEvent(
                    Diagnostics.Phase.READER, "reader_open",
                    target = Diagnostics.sanitizeFileName(value),
                    kv = Diagnostics.sanitizeKv("inline" to true),
                )
            }
        }

    /** Clears an inline Sanford topic and reports whether Back was consumed. */
    fun consumeSanfordBack(): Boolean {
        if (_activeSanfordDocumentId == null) return false
        activeSanfordDocumentId = null
        return true
    }

    /** Book file the Library's detail screen is showing (kept here so the route is just "book"). */
    var activeBook by mutableStateOf<LibraryFile?>(null)
        private set

    /**
     * Real reading positions, keyed by absolute file path. The PDF reader writes here whenever the
     * visible page changes; the Library reads it for the progress bars and the Continue card.
     */
    val bookProgress = mutableStateMapOf<String, BookProgress>()

    /** Called by the reader as the user turns pages. No position is invented when a page count is unknown. */
    fun rememberBookPosition(path: String, page: Int, pageCount: Int) {
        if (path.isBlank() || pageCount <= 0) return
        val safe = page.coerceIn(0, pageCount - 1)
        val previous = bookProgress[path]
        if (previous != null && previous.page == safe && previous.pageCount == pageCount) return
        bookProgress[path] = BookProgress(path, safe, pageCount, Clock.System.now().toEpochMilliseconds())
        if (bookProgress.size > MaxBookProgress) {
            bookProgress.entries.sortedBy { it.value.updatedAt }.firstOrNull()?.let { bookProgress.remove(it.key) }
        }
        saveBookProgress()
    }

    private fun restoreBookProgress() {
        val raw = storage?.read(BookProgressKey) ?: return
        runCatching { TabsJson.decodeFromString<List<BookProgress>>(raw) }
            .getOrNull()?.let { restored ->
                bookProgress.clear()
                restored.take(MaxBookProgress).forEach { bookProgress[it.path] = it }
            }
    }

    private fun saveBookProgress() {
        val raw = TabsJson.encodeToString(bookProgress.values.toList())
        SaveWriter.enqueue(storage, listOf(BookProgressKey to raw))
    }

    /** Page a saved PDF highlight wants to jump to; consumed by the PDF reader on entry. */
    var pendingPdfPage by mutableStateOf<Int?>(null)

    /** Open a saved PDF highlight's exact page by remembering its book and the page to show. */
    fun jumpToPdfHighlight(path: String, page: Int) {
        activeBook = LibraryFile(path, path.substringAfterLast('/'), 0L, packEntryKind(path), "On this device")
        pendingPdfPage = page
        SaveWriter.enqueue(storage, listOf(ActiveBookKey to path))
    }

    /** Remember the selected book by path so a restored "book" tab still shows the real file. */
    fun selectBook(book: LibraryFile?) {
        activeBook = book
        SaveWriter.enqueue(storage, listOf(ActiveBookKey to book?.path.orEmpty()))
    }

    private fun restoreActiveBook() {
        val path = storage?.read(ActiveBookKey)?.takeIf { it.isNotBlank() } ?: return
        activeBook = LibraryFile(path, path.substringAfterLast('/'), 0L, packEntryKind(path), "On this device")
    }

    // Saved content, restored from the last session
    val bookmarks = mutableStateListOf<ContentItem>()
    val notes = mutableStateListOf<NoteEntry>()
    /** Saved highlights from every screen, newest first. Each one remembers where it came from. */
    val highlights = mutableStateListOf<SavedHighlight>()
    fun isBookmarked(title: String) = bookmarks.any { it.title == title }
    fun toggleBookmark(item: ContentItem) {
        val i = bookmarks.indexOfFirst { it.title == item.title }
        if (i >= 0) { bookmarks.removeAt(i); log(LogLevel.Info, "Bookmarks", "Removed ${item.title}") }
        else { bookmarks.add(0, item); log(LogLevel.Info, "Bookmarks", "Saved ${item.title}") }
        while (bookmarks.size > MaxBookmarks) bookmarks.removeAt(bookmarks.lastIndex)
        saveBookmarks()
    }
    fun addNote(source: String, text: String) {
        if (text.isBlank()) return
        notes.add(0, NoteEntry(source, text.trim()))
        while (notes.size > MaxNotes) notes.removeAt(notes.lastIndex)
        saveNotes()
        log(LogLevel.Info, "Notes", "Note added to $source")
    }
    fun removeNote(note: NoteEntry) {
        if (notes.remove(note)) { saveNotes(); log(LogLevel.Info, "Notes", "Note deleted") }
    }

    /** Save a highlight from any screen; [locator] reopens the exact place it came from. */
    fun addHighlight(h: SavedHighlight) {
        if (h.anchor.isBlank()) return
        highlights.removeAll { it.id == h.id }
        highlights.add(0, h)
        while (highlights.size > MaxHighlights) highlights.removeAt(highlights.lastIndex)
        saveHighlights()
        log(LogLevel.Info, "Highlights", "Saved from ${h.source}")
    }

    fun removeHighlight(h: SavedHighlight) {
        if (highlights.remove(h)) { saveHighlights(); log(LogLevel.Info, "Highlights", "Removed a highlight") }
    }

    fun setHighlightNote(h: SavedHighlight, note: String, notebook: String? = null) {
        val i = highlights.indexOfFirst { it.id == h.id }
        if (i < 0) return
        highlights[i] = if (notebook == null) h.copy(note = note.trim())
            else h.copy(note = note.trim(), notebook = notebook.trim())
        saveHighlights()
    }

    private fun restoreHighlights() {
        val raw = storage?.read(HighlightsKey) ?: return
        val restored = runCatching { TabsJson.decodeFromString<List<SavedHighlight>>(raw) }.getOrNull() ?: return
        highlights.clear()
        highlights.addAll(restored.take(MaxHighlights))
    }

    private fun saveHighlights() {
        val raw = TabsJson.encodeToString(highlights.toList())
        SaveWriter.enqueue(storage, listOf(HighlightsKey to raw))
    }

    /** Newest first. */
    fun log(level: LogLevel, tag: String, message: String) {
        val t = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        logs.add(0, LogEntry("${pad2(t.hour)}:${pad2(t.minute)}:${pad2(t.second)}", level, tag, message))
        if (logs.size > Diagnostics.LOG_CAP) logs.removeAt(logs.lastIndex)
    }

    /**
     * One structured line, written to the 500-line log AND the separate 64-entry phase timeline.
     * The value passed as [target] is sanitised by [Diagnostics.format], so callers must never pass
     * a document body, a query or a secret here.
     */
    fun logEvent(
        phase: Diagnostics.Phase,
        event: String,
        target: String = "-",
        kv: String = "-",
        durMs: Long = -1L,
        out: String = Diagnostics.Out.OK,
        reason: String = Diagnostics.Reason.NONE,
    ) {
        if (!debugLogs) return
        val stamp = Diagnostics.stamp()
        val line = Diagnostics.format(phase, event, target, kv, durMs, out, reason, stamp)
        val level = when (out) {
            Diagnostics.Out.FAIL -> LogLevel.Error
            Diagnostics.Out.WARN, Diagnostics.Out.SKIP, Diagnostics.Out.CANCEL, Diagnostics.Out.PENDING -> LogLevel.Warn
            else -> LogLevel.Info
        }
        val t = stamp.wall.substringBeforeLast('.')
        val entry = LogEntry(
            time = t, level = level, tag = phase.wire.replaceFirstChar { it.uppercase() }, message = line,
            phase = phase.wire, event = event, reason = reason, kv = kv,
        )
        logs.add(0, entry)
        if (logs.size > Diagnostics.LOG_CAP) logs.removeAt(logs.lastIndex)
        phaseTimeline.add(entry)
        while (phaseTimeline.size > Diagnostics.TIMELINE_CAP) phaseTimeline.removeAt(0)
    }

    /** Clears both logs and the phase timeline, so "Clear" really clears what the screen shows. */
    fun clearLogs() { logs.clear(); phaseTimeline.clear() }

    /**
     * Display order, oldest first (newest at the bottom). Storage is newest-first because the cap
     * drops from the tail; this single accessor is the only order the UI and exports may use.
     */
    fun displayLogs(): List<LogEntry> = logs.asReversed()

    /** The timeline is stored oldest-first and shown in that same order. */
    fun displayPhaseTimeline(): List<LogEntry> = phaseTimeline

    /** Structured lines already carry phase/event/kv in [LogEntry.message], in fixed field order. */
    fun logsAsText() = displayLogs().joinToString("\n") { "${it.time} ${it.level.label.uppercase()} [${it.tag}] ${it.message}" }

    /** Oldest first, the same order as the screen. */
    fun phaseTimelineAsText() = displayPhaseTimeline().joinToString("\n") { it.message }

    /** A stable, device-safe name for the exported log file; no content or path goes into it. */
    fun logsFileName(): String {
        val t = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        return "MedOS-logs-${t.year}${pad2(t.monthNumber)}${pad2(t.dayOfMonth)}-" +
            "${pad2(t.hour)}${pad2(t.minute)}${pad2(t.second)}.txt"
    }

    /**
     * The file body is the same already-sanitised text the screen shows: no query text, medical
     * content, secrets or absolute paths. The timeline is included only when debug logging is on.
     */
    fun logsFileText(): String = buildString {
        appendLine("MedOS logs · ${logs.size} events")
        if (debugLogs && phaseTimeline.isNotEmpty()) {
            appendLine()
            appendLine("Phase timeline · oldest first")
            appendLine(phaseTimelineAsText())
        }
        appendLine()
        appendLine("Events · oldest first (newest at the bottom)")
        appendLine(logsAsText())
    }

    fun saveCalcToHistory() {
        val v = calc.egfr ?: return
        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val stamp = "${now.year}-${pad2(now.monthNumber)}-${pad2(now.dayOfMonth)} ${pad2(now.hour)}:${pad2(now.minute)}"
        calcHistory.add(0, CalcHistory(v.roundToInt(), "Stage ${calc.stageCode(v)}", calc.inputsText(), stamp))
        while (calcHistory.size > MaxCalcHistory) calcHistory.removeAt(calcHistory.lastIndex)
        saveCalcHistory()
        log(LogLevel.Info, "Calc", "eGFR ${v.roundToInt()} saved to history")
    }

    fun clearCalcHistory() {
        if (calcHistory.isEmpty()) return
        calcHistory.clear()
        saveCalcHistory()
        log(LogLevel.Info, "Calc", "Calculation history cleared")
    }

    private fun restoreCalcHistory() {
        val raw = storage?.read(CalcHistoryKey) ?: return
        val restored = runCatching { TabsJson.decodeFromString<List<CalcHistory>>(raw) }.getOrNull() ?: return
        calcHistory.clear()
        calcHistory.addAll(restored.take(MaxCalcHistory))
    }

    private fun saveCalcHistory() {
        val raw = TabsJson.encodeToString(calcHistory.toList())
        SaveWriter.enqueue(storage, listOf(CalcHistoryKey to raw))
    }

    /** Record a search the user actually ran; repeated terms move back to the front. */
    fun addSearch(term: String) {
        val t = term.trim()
        if (t.length < 2) return
        // Typing "sepsis" settles on every prefix along the way; the newest one replaces the
        // prefix it grew out of instead of filling the list with "sep", "seps", "sepsi".
        val newest = recentSearches.firstOrNull()
        if (newest != null && t.startsWith(newest, ignoreCase = true) && !t.equals(newest, ignoreCase = true)) {
            recentSearches.removeAt(0)
        }
        recentSearches.removeAll { it.equals(t, ignoreCase = true) }
        recentSearches.add(0, t)
        while (recentSearches.size > MaxRecentSearches) recentSearches.removeAt(recentSearches.lastIndex)
        saveRecentSearches()
    }

    fun clearSearches() {
        if (recentSearches.isEmpty()) return
        recentSearches.clear()
        saveRecentSearches()
    }

    private fun restoreRecentSearches() {
        val raw = storage?.read(RecentSearchesKey) ?: return
        val restored = runCatching { TabsJson.decodeFromString<List<String>>(raw) }.getOrNull() ?: return
        recentSearches.clear()
        recentSearches.addAll(restored.filter { it.isNotBlank() }.take(MaxRecentSearches))
    }

    private fun saveRecentSearches() {
        val raw = TabsJson.encodeToString(recentSearches.toList())
        SaveWriter.enqueue(storage, listOf(RecentSearchesKey to raw))
    }

    /** Note that the user opened this content; the same item moves back to the front. */
    fun addRecent(item: ContentItem) {
        if (item.title.isBlank()) return
        val key = recentKeyOf(item)
        recentItems.removeAll { recentKeyOf(it) == key }
        recentItems.add(0, item)
        while (recentItems.size > MaxRecentItems) recentItems.removeAt(recentItems.lastIndex)
        saveRecentItems()
    }

    /** Drop one stale recent (e.g. a Q-Bank whose bank/subject no longer exists). */
    fun removeRecent(item: ContentItem) {
        if (recentItems.remove(item)) saveRecentItems()
    }

    fun clearRecentItems() {
        if (recentItems.isEmpty()) return
        recentItems.clear()
        saveRecentItems()
    }

    private fun restoreRecentItems() {
        val raw = storage?.read(RecentItemsKey) ?: return
        val restored = runCatching { TabsJson.decodeFromString<List<ContentItem>>(raw) }.getOrNull() ?: return
        // Only content the user actually opened belongs here. Older builds auto-added built-in
        // calculators, and a restored backup can carry them; drop them once, on load.
        val visited = restored.filter { it.title.isNotBlank() && it.source != Source.Calculators }
            .distinctBy { recentKeyOf(it) }
            .take(MaxRecentItems)
        recentItems.clear()
        recentItems.addAll(visited)
        if (visited.size != restored.size) saveRecentItems()
    }

    private fun saveRecentItems() {
        val raw = TabsJson.encodeToString(recentItems.toList())
        SaveWriter.enqueue(storage, listOf(RecentItemsKey to raw))
    }

    private fun restoreLibrary() {
        storage?.read(BookmarksKey)?.let { raw ->
            runCatching { TabsJson.decodeFromString<List<ContentItem>>(raw) }.getOrNull()?.let {
                bookmarks.clear(); bookmarks.addAll(it.take(MaxBookmarks))
            }
        }
        storage?.read(NotesKey)?.let { raw ->
            runCatching { TabsJson.decodeFromString<List<NoteEntry>>(raw) }.getOrNull()?.let {
                notes.clear(); notes.addAll(it.take(MaxNotes))
            }
        }
    }

    private fun saveBookmarks() {
        val raw = TabsJson.encodeToString(bookmarks.toList())
        SaveWriter.enqueue(storage, listOf(BookmarksKey to raw))
    }

    private fun saveNotes() {
        val raw = TabsJson.encodeToString(notes.toList())
        SaveWriter.enqueue(storage, listOf(NotesKey to raw))
    }
    /**
     * Open [tab], or focus it when it is already open. The live title and preview replace what the
     * tab showed before, while its scroll position is kept: reopening a topic does not jump it
     * back to the top.
     */
    fun openTab(tab: OpenTab) {
        // Long-press mode: a plain tap only displays the content. It does not register a tab, and
        // it leaves no tab highlighted as active. The tab switcher still lists tabs opened before.
        if (!openNextAsTab) {
            if (activeTabId != null) clearActiveTab()
            return
        }
        val i = openTabs.indexOfFirst { it.id == tab.id }
        if (i >= 0) {
            val old = openTabs[i]
            openTabs[i] = tab.copy(scrollIndex = old.scrollIndex, scrollOffset = old.scrollOffset)
        } else {
            openTabs.add(tab)
            // A browser keeps a handful; older ones drop off the front rather than growing forever.
            while (openTabs.size > MaxTabs) openTabs.removeAt(0)
        }
        activeTabId = tab.id
        saveTabs()
    }

    fun activateTab(id: String) {
        if (openTabs.none { it.id == id }) return
        if (activeTabId == id) return
        activeTabId = id
        saveTabs()
    }

    /** Leaving for a main section: no content tab is the current one any more. */
    fun clearActiveTab() {
        if (activeTabId == null) return
        activeTabId = null
        saveTabs()
    }

    fun closeTab(id: String) {
        val removed = openTabs.removeAll { it.id == id }
        if (!removed) return
        if (activeTabId == id) activeTabId = null
        saveTabs()
    }

    fun closeAllTabs() {
        if (openTabs.isEmpty()) return
        openTabs.clear()
        activeTabId = null
        saveTabs()
    }

    /** Browser-style "close other tabs": keep [id] (and therefore the current place). */
    fun closeOtherTabs(id: String): List<OpenTab> {
        val removed = openTabs.filter { it.id != id }
        if (removed.isEmpty()) return emptyList()
        openTabs.removeAll { it.id != id }
        if (activeTabId != id) activeTabId = id
        saveTabs()
        return removed
    }

    /**
     * Remember where a reader tab is scrolled to. Called as the list scrolls, so it only writes to
     * storage when the first visible item changes; the pixel offset rides along with that write.
     */
    fun tabScrolled(id: String?, index: Int, offset: Int) {
        val key = id ?: return
        val i = openTabs.indexOfFirst { it.id == key }
        if (i < 0) return
        val t = openTabs[i]
        if (t.scrollIndex == index && t.scrollOffset == offset) return
        val indexChanged = t.scrollIndex != index
        openTabs[i] = t.copy(scrollIndex = index, scrollOffset = offset)
        if (indexChanged) saveTabs()
    }

    /** The tab a route belongs to, used to keep the header badge honest while navigating. */
    fun tabFor(id: String): OpenTab? = openTabs.firstOrNull { it.id == id }

    private fun restoreTabs() {
        val raw = storage?.read(TabsKey) ?: return
        val restored = runCatching { TabsJson.decodeFromString<List<OpenTab>>(raw) }.getOrNull() ?: return
        openTabs.clear()
        openTabs.addAll(restored.filter { it.id.isNotBlank() && it.route.isNotBlank() }.takeLast(MaxTabs))
        val active = storage?.read(ActiveTabKey)
        activeTabId = openTabs.firstOrNull { it.id == active }?.id
    }

    private fun saveTabs() {
        // Snapshot both values on the caller: openTabs is a mutable state list and activeTabId is
        // Compose state, neither may be read from IO. Both writes stay in one coroutine so a rapid
        // second tab action cannot tear the tabs/active-tab pair apart.
        val rawTabs = TabsJson.encodeToString(openTabs.toList())
        val rawActive = activeTabId.orEmpty()
        // One job keeps the two writes adjacent in the single queue: a later tab action cannot
        // slip between them and leave tabs/active-tab pointing at different sessions.
        SaveWriter.enqueue(storage, listOf(TabsKey to rawTabs, ActiveTabKey to rawActive))
    }

    /**
     * Restore runs here, at the END of the class body, not next to the properties: Kotlin executes
     * property initialisers and init blocks in source order, so an init block placed above the
     * declarations below would call `.clear()` on fields that are still null. That was the startup
     * NPE on any device with saved book progress, highlights, bookmarks or notes — the app crashed
     * before its first frame while a fresh install (nothing to restore) worked fine.
     */
    init { if (restoreOnCreate) restoreAll() }

    /**
     * The nine restores, in their original order and with their original error semantics. Kept as a
     * plain function so it can be called from an init block (previews/tests) or from [restoreAllOnIo].
     */
    internal fun restoreAll() {
        restoreTabs(); restoreActiveBook(); restoreBookProgress(); restoreCalcHistory()
        restoreRecentSearches(); restoreRecentItems(); restoreLibrary(); restoreHighlights(); restoreQuizSession()
    }

    /** App startup path: all saved-state reads on IO, off the main thread. */
    suspend fun restoreAllOnIo() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { restoreAll() }

    private companion object {
        /** Stable identity for dedupe: the path-derived key wins over the stale numeric route. */
        fun recentKeyOf(i: ContentItem) =
            i.targetKey.ifBlank { i.route.ifBlank { "${i.source.label}:${i.title}" } }

        /** Enough for a session's reading; older tabs drop off the front. */
        const val MaxTabs = 12
        const val MaxQBankScrolls = 16
        const val TabsKey = "open_tabs"
        const val ActiveTabKey = "active_tab"
        const val ActiveBookKey = "active_book"
        const val MaxBookProgress = 500
        const val BookProgressKey = "book_progress"
        const val MaxCalcHistory = 50
        const val CalcHistoryKey = "calc_history"
        const val MaxRecentSearches = 8
        const val RecentSearchesKey = "recent_searches"
        const val MaxRecentItems = 8
        const val RecentItemsKey = "recent_items"
        const val MaxBookmarks = 200
        const val BookmarksKey = "bookmarks"
        const val MaxNotes = 200
        const val NotesKey = "notes"
        const val MaxHighlights = 300
        const val HighlightsKey = "saved_highlights"
        const val QuizResumeKey = "qbank_resume"
        val TabsJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
@Composable fun rememberAppData(storage: SettingsStorage? = null) = remember(storage) { AppData(storage) }
