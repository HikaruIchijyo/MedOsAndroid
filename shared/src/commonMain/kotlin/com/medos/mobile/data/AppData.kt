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
    var age by mutableStateOf("54"); var creat by mutableStateOf("0.9"); var female by mutableStateOf(true)
    /** true = creatinine entered in µmol/L, false = mg/dL */
    var si by mutableStateOf(false)
    fun reset() { age = "54"; creat = "0.9"; female = true; si = false }
    fun toggleUnits() {
        val c = creat.toDoubleOrNull()
        creat = if (c == null) (if (si) "0.9" else "80") else if (si) (c / 88.4).fmt(2) else c.times(88.4).fmt(0)
        si = !si
    }
    val egfr: Double?
        get() {
            val a = age.toDoubleOrNull() ?: return null
            val s = (creat.toDoubleOrNull() ?: return null) / (if (si) 88.4 else 1.0)
            if (a <= 0 || s <= 0) return null
            val k = if (female) 0.7 else 0.9; val alpha = if (female) -0.241 else -0.302; val r = s / k
            return 142 * min(r, 1.0).pow(alpha) * max(r, 1.0).pow(-1.200) * 0.9938.pow(a) * (if (female) 1.012 else 1.0)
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
    fun inputsText() = "${if (female) "F" else "M"}, $age, Cr $creat ${if (si) "µmol/L" else "mg/dL"}"
}

/** Reader state shared by the reader screen, its dock and the Reader tools sheet. */
class ReaderState {
    var bookmarked by mutableStateOf(false)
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
class AppData(private val storage: SettingsStorage? = null) {
    /** Starts empty — only real events from this session are recorded. */
    val logs = mutableStateListOf<LogEntry>()
    val calc = CalcState()
    val reader = ReaderState()
    val calcHistory = mutableStateListOf(
        CalcHistory(78, "Stage G2", "F, 54, Cr 0.9", "Today"),
        CalcHistory(92, "Stage G1", "M, 41, Cr 1.0", "Yesterday"),
    )
    // ── Open tabs ──
    /** Every content tab that is open, oldest first. Restored from the last session. */
    val openTabs = mutableStateListOf<OpenTab>()
    /** The tab the screen is showing, or null when the user is on a main section. */
    var activeTabId by mutableStateOf<String?>(null)
        private set

    init { restoreTabs() }

    // Quiz selection survives navigation
    var activeQuizBankId by mutableStateOf<Int?>(null)
    var activeQuizSubjectId by mutableStateOf<Int?>(null)
    var activeQuizQuestionId by mutableStateOf<Int?>(null)
    /** Optional system filter for the next block; null = the whole subject. */
    var activeQuizSystemId by mutableStateOf<Int?>(null)
    /** Q-Bank block size: -1 = all, otherwise max questions in the block. */
    var activeQuizBlockSize by mutableStateOf(40)
    /** Tutor shows the answer and explanation right after submitting; timed hides them. */
    var activeQuizTutor by mutableStateOf(true)
    /** Results survive app restarts; see [QuizProgress]. */
    val quizProgress = QuizProgress(storage)
    var activeDocumentId by mutableStateOf<String?>(null)

    // Saved content
    val bookmarks = mutableStateListOf<ContentItem>()
    val notes = mutableStateListOf<NoteEntry>()
    fun isBookmarked(title: String) = bookmarks.any { it.title == title }
    fun toggleBookmark(item: ContentItem) {
        val i = bookmarks.indexOfFirst { it.title == item.title }
        if (i >= 0) { bookmarks.removeAt(i); log(LogLevel.Info, "Bookmarks", "Removed ${item.title}") }
        else { bookmarks.add(0, item); log(LogLevel.Info, "Bookmarks", "Saved ${item.title}") }
    }
    fun addNote(source: String, text: String) { if (text.isNotBlank()) { notes.add(0, NoteEntry(source, text.trim())); log(LogLevel.Info, "Notes", "Note added to $source") } }

    /** Newest first. */
    fun log(level: LogLevel, tag: String, message: String) {
        val t = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        logs.add(0, LogEntry("${pad2(t.hour)}:${pad2(t.minute)}:${pad2(t.second)}", level, tag, message))
        if (logs.size > 500) logs.removeAt(logs.lastIndex)
    }
    fun logsAsText() = logs.joinToString("\n") { "${it.time} ${it.level.label.uppercase()} [${it.tag}] ${it.message}" }

    fun saveCalcToHistory() {
        val v = calc.egfr ?: return
        calcHistory.add(0, CalcHistory(v.roundToInt(), "Stage ${calc.stageCode(v)}", calc.inputsText(), "Today"))
        log(LogLevel.Info, "Calc", "eGFR ${v.roundToInt()} saved to history")
    }
    /**
     * Open [tab], or focus it when it is already open. The live title and preview replace what the
     * tab showed before, while its scroll position is kept: reopening a topic does not jump it
     * back to the top.
     */
    fun openTab(tab: OpenTab) {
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
        runCatching {
            storage?.write(TabsKey, TabsJson.encodeToString(openTabs.toList()))
            storage?.write(ActiveTabKey, activeTabId.orEmpty())
        }
    }

    private companion object {
        /** Enough for a session's reading; older tabs drop off the front. */
        const val MaxTabs = 12
        const val TabsKey = "open_tabs"
        const val ActiveTabKey = "active_tab"
        val TabsJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
@Composable fun rememberAppData(storage: SettingsStorage? = null) = remember(storage) { AppData(storage) }
