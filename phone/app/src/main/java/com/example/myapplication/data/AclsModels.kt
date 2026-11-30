package com.example.myapplication.data

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * MedOS ACLS — shared types for the walkable algorithm engine (phone port).
 *
 * Mirrors the desktop's lib/acls/types.ts node-graph model exactly so the two
 * stay content-compatible: an algorithm is a directed graph of nodes; "walk"
 * moves a cursor through it one node at a time, "map" renders the whole graph
 * as the familiar two-column AHA chart. Content follows the 2025 AHA
 * Guidelines for CPR & ECC (current standard through 2026).
 */

enum class NodeKind { ACTION, DECISION, OUTCOME, LOOP }

/** Inline emphasis within a bullet line: plain text or a bold run. */
sealed class Rich {
    data class Plain(val text: String) : Rich()
    data class Bold(val text: String) : Rich()
}
fun t(s: String): Rich = Rich.Plain(s)
fun b(s: String): Rich = Rich.Bold(s)
fun line(vararg parts: Rich): List<Rich> = parts.toList()

enum class CounterKey {
    CPR, SHOCK, EPI, AMIO, LIDO, BICARB, CALCIUM, MAG,
    NALOXONE, ATROPINE, ADENOSINE, AIRWAY, ACCESS, PULSE, COMPRESSOR;

    val jsonKey: String get() = name.lowercase()
    companion object {
        fun fromJsonKey(k: String): CounterKey? = entries.firstOrNull { it.jsonKey == k }
    }
}

data class MedDose(
    val name: String,
    val dose: String,
    val counter: CounterKey? = null,
    val detail: String? = null,
    /** Weight-based dosing (pediatric): computed dose = dosePerKg × weight, capped at doseMaxMg. */
    val dosePerKg: Double? = null,
    val doseMaxMg: Double? = null,
) {
    /** "0.35 mg (0.01 mg/kg × 35 kg)" when a weight is known, else null. */
    fun computedDose(weightKg: Double?): String? {
        if (dosePerKg == null || !dosePerKg.isFinite() || dosePerKg <= 0.0 ||
            weightKg == null || !weightKg.isFinite() || weightKg <= 0.0 ||
            (doseMaxMg != null && (!doseMaxMg.isFinite() || doseMaxMg <= 0.0))
        ) return null
        val raw = dosePerKg * weightKg
        val capped = if (doseMaxMg != null) minOf(raw, doseMaxMg) else raw
        val amt = if (capped < 1) "%.2f".format(capped) else "%.1f".format(capped).removeSuffix(".0")
        val capNote = if (doseMaxMg != null && raw > doseMaxMg) " — capped at max" else ""
        return "$amt mg for ${"%.0f".format(weightKg)} kg$capNote"
    }
}

enum class Tone { DANGER, SAFE, NEUTRAL }

data class NodeChoice(
    val label: String,
    val sub: String? = null,
    val to: String,
    val log: String? = null,
    val tone: Tone = Tone.NEUTRAL,
)

enum class NodeEffectType { START_CPR_CYCLE, STOP_CPR_CYCLE }

data class MapHint(val col: Int, val row: Int, val span: Int = 1)
data class GotoRef(val label: String, val to: String)

data class AlgoNode(
    val id: String,
    val kind: NodeKind,
    val num: Int? = null,
    val title: String,
    val bullets: List<List<Rich>>? = null,
    val question: String? = null,
    val choices: List<NodeChoice>? = null,
    val next: String? = null,
    val meds: List<MedDose>? = null,
    val detail: String? = null,
    val onEnter: List<NodeEffectType>? = null,
    /** Structural marker for decision nodes that perform a rhythm check. */
    val isRhythmCheck: Boolean = false,
    val primaryLabel: String? = null,
    /** Set to "shock" so the walk screen's primary button auto-logs a shock. */
    val primaryEvent: String? = null,
    val shockEnergyJPerKg: Double? = null,
    val shockMinEnergyJ: Double? = null,
    val shockMaxEnergyJ: Double? = null,
    val shockAtLeastPreviousEnergy: Boolean = false,
    val map: MapHint? = null,
    val goto: GotoRef? = null,
)

data class Algorithm(
    val id: String,
    val title: String,
    val short: String,
    val guideline: String,
    val entry: String,
    val nodes: Map<String, AlgoNode>,
    val codeMode: Boolean,
    val mapCols: List<String>? = null,
    val accent: Color,
    val icon: ImageVector,
    val blurb: String,
)

/* ── Code session / event log ─────────────────────────────────── */

enum class EventType {
    START, CPR, CPR_START, CPR_STOP, SHOCK, MED, RHYTHM, AIRWAY, ACCESS,
    PULSE, NOTE, NAV, ROSC, END, REMINDER, CAUSE;

    val jsonKey: String get() = name.lowercase()
    companion object {
        fun fromJsonKey(k: String): EventType = entries.firstOrNull { it.jsonKey == k } ?: NOTE
    }
}

/** The clinical population selected for a code; it must match the selected algorithm. */
enum class PatientMode { ADULT, PEDIATRIC }

enum class AclsRescuerContext { ONE_RESCUER, TWO_RESCUERS }

/** Machine-readable values actually documented in an ACLS event. */
data class ClinicalEventData(
    val amount: Double? = null,
    val unit: String? = null,
    val route: String? = null,
    val concentration: String? = null,
    val energyJ: Double? = null,
    val energyJPerKg: Double? = null,
    val overrideAcknowledged: Boolean = false,
)

data class CodeEvent(
    val id: String,
    /** Precise elapsed milliseconds since code start; UI may round for display but never for ordering. */
    val t: Long,
    /** wall-clock epoch ms */
    val at: Long,
    val type: EventType,
    val label: String,
    val detail: String? = null,
    /** ordinal for counted events (EPI #2 …) */
    val n: Int? = null,
    val clinicalData: ClinicalEventData? = null,
    /** Absolute SystemClock.elapsedRealtime() command marker; never display this in a transcript. */
    val elapsedMs: Long = t,
)

enum class Outcome { ROSC, ENDED }

data class CodeSession(
    val id: String,
    val algoId: String,
    val startedAt: Long,
    /** Absolute logical monotonic marker at code start; null identifies a legacy session requiring rebase. */
    val startedElapsedMs: Long? = null,
    /** Version of persisted elapsed markers; absent records predate the absolute-marker schema. */
    val elapsedClockVersion: Int? = ACLS_ELAPSED_CLOCK_VERSION,
    /** Version of the persisted raw-to-logical monotonic clock mapping. */
    val clockVersion: Int? = null,
    /** Added to raw SystemClock.elapsedRealtime() to obtain this session's logical monotonic clock. */
    val clockOffsetMs: Long? = null,
    val mode: PatientMode = PatientMode.ADULT,
    val endedAt: Long? = null,
    val outcome: Outcome? = null,
    val events: List<CodeEvent> = emptyList(),
    val counters: Map<CounterKey, Int> = emptyMap(),
    /** epoch ms when the current CPR cycle started (null = no cycle running) */
    val cprStartedAt: Long? = null,
    /** Absolute logical monotonic marker for the current CPR cycle; zero is valid. */
    val cprStartedElapsedMs: Long? = null,
    /** epoch ms of the last epinephrine dose */
    val lastEpiAt: Long? = null,
    val currentNodeId: String,
    val path: List<String> = emptyList(),
    val soundOn: Boolean = true,
    val voiceOn: Boolean = true,
    val metronomeOn: Boolean = false,
    /** Narrate each walk step aloud on entry (guided, eyes-free mode). */
    val narrateOn: Boolean = true,
    /** Compression rate for the metronome (beats/min). 2025 target 100–120; default 100. */
    val compressionsPerMin: Int = 100,
    /** Pulse the camera flash on every metronome beat (loud/noisy room, hearing-impaired). */
    val flashMetronomeOn: Boolean = false,
    /** Defibrillator on scene — gates shock/pre-charge audio prompts. */
    val defibAvailable: Boolean = true,
    /** Epinephrine reminders on — gates epi pre-draw/window/due audio prompts. */
    val epiReminderOn: Boolean = true,
    /** Hands-free voice-command logging via on-device SpeechRecognizer. */
    val voiceLogOn: Boolean = false,
    /** Patient weight for weight-based (pediatric) dosing. */
    val weightKg: Double? = null,
    /** Required before pediatric bag-mask ratio coaching; unanswered is intentional. */
    val rescuerContext: AclsRescuerContext? = null,
    val notes: String = "",
    /** H's & T's checklist state: cause id -> considered */
    val causes: Map<String, Boolean> = emptyMap(),
)

sealed interface AclsCommand {
    data object Rosc : AclsCommand
    data class End(val outcome: Outcome = Outcome.ENDED) : AclsCommand
    data class RhythmCheck(val rhythm: String) : AclsCommand
    data class GiveMedication(
        val medication: MedDose,
        val route: String? = null,
        val overrideAcknowledged: Boolean = false,
    ) : AclsCommand
    data object DeliverShock : AclsCommand
    data class DeliverShockAtEnergy(val energyJ: Double) : AclsCommand
    data object StartCprCycle : AclsCommand
    data object StopCprCycle : AclsCommand
    data class Choose(val choice: NodeChoice) : AclsCommand
    data class Advance(val nodeId: String) : AclsCommand
    data class Jump(val nodeId: String) : AclsCommand
    data class LogQuick(
        val type: EventType,
        val label: String,
        val counter: CounterKey? = null,
        val detail: String? = null,
    ) : AclsCommand
    data class ToggleCause(val id: String, val label: String) : AclsCommand
    data class Reminder(val label: String) : AclsCommand
}

data class AclsCommandResult(
    val accepted: Boolean,
    val session: CodeSession,
    val message: String? = null,
)

const val CPR_CYCLE_MS = 120_000L
const val EPI_WINDOW_OPEN_MS = 180_000L
const val EPI_DUE_MS = 300_000L
/** Current schema for persisted started/event/CPR elapsed markers. */
const val ACLS_ELAPSED_CLOCK_VERSION = 1
