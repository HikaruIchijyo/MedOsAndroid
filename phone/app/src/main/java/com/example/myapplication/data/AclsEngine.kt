package com.example.myapplication.data

import java.util.UUID

/** Pure, guarded ACLS session reducer. UI and persistence stay outside this object. */
object AclsEngine {

    internal const val CLOCK_VERSION = 1

    private fun uid(): String = UUID.randomUUID().toString().take(8)

    fun fmtClock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%02d:%02d".format(s / 60, s % 60)
    }

    private fun algorithmMode(algorithm: Algorithm): PatientMode =
        if (algorithm.id == "pediatric-cardiac-arrest") PatientMode.PEDIATRIC else PatientMode.ADULT

    private fun rejected(session: CodeSession, message: String) =
        AclsCommandResult(accepted = false, session = session, message = message)

    private fun addEvent(
        session: CodeSession,
        type: EventType,
        label: String,
        nowElapsedMs: Long,
        nowWallMs: Long,
        detail: String? = null,
        counter: CounterKey? = null,
        clinicalData: ClinicalEventData? = null,
    ): CodeSession {
        var counters = session.counters
        var n: Int? = null
        if (counter != null) {
            n = (counters[counter] ?: 0) + 1
            counters = counters + (counter to n)
        }
        val event = CodeEvent(
            id = uid(), t = transcriptElapsedMs(session, nowElapsedMs), at = nowWallMs, type = type, label = label,
            detail = detail, n = n, clinicalData = clinicalData,
            elapsedMs = nowElapsedMs,
        )
        return session.copy(counters = counters, events = session.events + event)
    }

    private fun stopCpr(session: CodeSession, nowElapsedMs: Long, nowWallMs: Long): CodeSession {
        if (session.cprStartedAt == null && session.cprStartedElapsedMs == null) return session
        val logged = addEvent(session, EventType.CPR_STOP, "CPR stopped", nowElapsedMs, nowWallMs)
        return logged.copy(cprStartedAt = null, cprStartedElapsedMs = null)
    }

    private fun startCpr(session: CodeSession, nowElapsedMs: Long, nowWallMs: Long): CodeSession {
        val stopped = stopCpr(session, nowElapsedMs, nowWallMs)
        val logged = addEvent(stopped, EventType.CPR_START, "CPR started", nowElapsedMs, nowWallMs, counter = CounterKey.CPR)
        return logged.copy(cprStartedAt = nowWallMs, cprStartedElapsedMs = nowElapsedMs)
    }

    private fun activeCprStartedElapsedMs(session: CodeSession): Long? = session.cprStartedElapsedMs
        ?: session.events.lastOrNull { it.type == EventType.CPR_START }?.elapsedMs

    private fun isRhythmChoice(node: AlgoNode?): Boolean = node?.kind == NodeKind.DECISION &&
        node.isRhythmCheck && node.onEnter?.contains(NodeEffectType.STOP_CPR_CYCLE) == true

    private fun commandCanStopCpr(session: CodeSession, algorithm: Algorithm, command: AclsCommand): Boolean = when (command) {
        AclsCommand.Rosc, is AclsCommand.End, is AclsCommand.RhythmCheck,
        AclsCommand.StartCprCycle, AclsCommand.StopCprCycle -> true
        is AclsCommand.LogQuick -> command.type in setOf(EventType.RHYTHM, EventType.CPR_START, EventType.CPR_STOP)
        is AclsCommand.Choose -> isRhythmChoice(algorithm.nodes[session.currentNodeId]) ||
            algorithm.nodes[command.choice.to]?.onEnter?.contains(NodeEffectType.STOP_CPR_CYCLE) == true
        is AclsCommand.Advance -> algorithm.nodes[command.nodeId]?.onEnter?.contains(NodeEffectType.STOP_CPR_CYCLE) == true
        is AclsCommand.Jump -> algorithm.nodes[command.nodeId]?.onEnter?.contains(NodeEffectType.STOP_CPR_CYCLE) == true
        else -> false
    }

    private fun enterNode(
        session: CodeSession,
        algorithm: Algorithm,
        nodeId: String,
        nowElapsedMs: Long,
        nowWallMs: Long,
    ): CodeSession {
        val node = algorithm.nodes[nodeId] ?: return session
        var next = session.copy(currentNodeId = nodeId, path = session.path + nodeId)
        node.onEnter.orEmpty().forEach { effect ->
            next = when (effect) {
                NodeEffectType.START_CPR_CYCLE -> startCpr(next, nowElapsedMs, nowWallMs)
                NodeEffectType.STOP_CPR_CYCLE -> stopCpr(next, nowElapsedMs, nowWallMs)
            }
        }
        return next
    }

    /**
     * The sole command mutation path. Rejections return the original session instance/value unchanged.
     * [nowElapsedMs] is the absolute monotonic command clock; [nowWallMs] is an epoch timestamp for persistence.
     */
    fun dispatch(
        session: CodeSession,
        algorithm: Algorithm,
        command: AclsCommand,
        nowElapsedMs: Long,
        nowWallMs: Long,
    ): AclsCommandResult {
        if (session.endedAt != null || session.outcome != null) return rejected(session, "This code session has ended.")
        if (session.algoId != algorithm.id) return rejected(session, "The selected algorithm does not match this code session.")
        if (session.mode != algorithmMode(algorithm)) return rejected(session, "Patient mode does not match the selected algorithm.")
        val startedElapsedMs = session.startedElapsedMs
            ?: return rejected(session, "Session clock mapping must be restored before dispatch.")
        if (session.clockVersion != CLOCK_VERSION || session.clockOffsetMs == null) {
            return rejected(session, "Session clock mapping must be restored before dispatch.")
        }
        if (nowElapsedMs < startedElapsedMs) return rejected(session, "Invalid command clock.")
        session.events.lastOrNull()?.let { last ->
            if (nowElapsedMs < last.elapsedMs) return rejected(session, "Command time cannot move backwards.")
        }
        if ((session.cprStartedAt != null || session.cprStartedElapsedMs != null) && commandCanStopCpr(session, algorithm, command)) {
            val cprStartedElapsedMs = activeCprStartedElapsedMs(session)
                ?: return rejected(session, "Active CPR has no valid elapsed start time.")
            if (nowElapsedMs < cprStartedElapsedMs) return rejected(session, "Command time precedes the active CPR interval.")
        }

        fun accepted(next: CodeSession, message: String? = null) = AclsCommandResult(true, next, message)

        return when (command) {
            AclsCommand.Rosc -> {
                val stopped = stopCpr(session, nowElapsedMs, nowWallMs)
                val terminal = addEvent(stopped, EventType.ROSC, "ROSC — code ended", nowElapsedMs, nowWallMs)
                    .copy(endedAt = nowWallMs, outcome = Outcome.ROSC, cprStartedAt = null, cprStartedElapsedMs = null)
                accepted(terminal)
            }

            is AclsCommand.End -> {
                if (command.outcome == Outcome.ROSC) return dispatch(session, algorithm, AclsCommand.Rosc, nowElapsedMs, nowWallMs)
                val stopped = stopCpr(session, nowElapsedMs, nowWallMs)
                val terminal = addEvent(stopped, EventType.END, "Resuscitation ended", nowElapsedMs, nowWallMs)
                    .copy(endedAt = nowWallMs, outcome = Outcome.ENDED, cprStartedAt = null, cprStartedElapsedMs = null)
                accepted(terminal)
            }

            is AclsCommand.RhythmCheck -> {
                if (command.rhythm.isBlank()) return rejected(session, "Document the checked rhythm.")
                val stopped = stopCpr(session, nowElapsedMs, nowWallMs)
                accepted(addEvent(stopped, EventType.RHYTHM, "Rhythm: ${command.rhythm}", nowElapsedMs, nowWallMs))
            }

            is AclsCommand.GiveMedication -> {
                val medication = algorithm.nodes.values.asSequence().flatMap { it.meds.orEmpty().asSequence() }
                    .firstOrNull { it.name.equals(command.medication.name, ignoreCase = true) }
                    ?: return rejected(session, "This medication is not defined for the selected algorithm.")
                if (medication.dosePerKg != null && (!medication.dosePerKg.isFinite() || medication.dosePerKg <= 0.0)) {
                    return rejected(session, "The algorithm medication dose is invalid.")
                }
                if (medication.doseMaxMg != null && (!medication.doseMaxMg.isFinite() || medication.doseMaxMg <= 0.0)) {
                    return rejected(session, "The algorithm medication maximum is invalid.")
                }
                val weight = session.weightKg
                val requiresWeight = session.mode == PatientMode.PEDIATRIC && medication.dosePerKg != null
                if (requiresWeight && (weight == null || !weight.isFinite() || weight <= 0.0)) {
                    return rejected(session, "A valid patient weight is required for this pediatric medication.")
                }
                val conflict = medication.counter in setOf(CounterKey.AMIO, CounterKey.LIDO) &&
                    session.events.any {
                        it.type == EventType.MED && it.label.equals(
                            if (medication.counter == CounterKey.AMIO) "Lidocaine" else "Amiodarone",
                            ignoreCase = true,
                        )
                    }
                if (conflict && !command.overrideAcknowledged) {
                    return rejected(session, "Amiodarone and lidocaine cannot be combined without an acknowledged override.")
                }
                val amount = if (requiresWeight) {
                    val raw = medication.dosePerKg!! * weight!!
                    val capped = medication.doseMaxMg?.let { minOf(raw, it) } ?: raw
                    if (!capped.isFinite() || capped <= 0.0) return rejected(session, "The calculated medication dose is invalid.")
                    capped
                } else null
                val data = ClinicalEventData(
                    amount = amount,
                    unit = amount?.let { "mg" },
                    route = command.route?.takeIf { it.isNotBlank() },
                    overrideAcknowledged = command.overrideAcknowledged,
                ).takeIf { it.amount != null || it.route != null || it.overrideAcknowledged }
                val next = addEvent(session, EventType.MED, medication.name, nowElapsedMs, nowWallMs,
                    detail = medication.dose, counter = medication.counter, clinicalData = data)
                accepted(if (medication.counter == CounterKey.EPI) next.copy(lastEpiAt = nowWallMs) else next)
            }

            AclsCommand.DeliverShock, is AclsCommand.DeliverShockAtEnergy -> {
                val node = algorithm.nodes[session.currentNodeId]
                    ?.takeIf { it.primaryEvent == "shock" }
                    ?: return rejected(session, "Shock delivery is not available at this algorithm step.")
                val suppliedEnergy = (command as? AclsCommand.DeliverShockAtEnergy)?.energyJ
                val (energy, energyPerKg) = if (session.mode == PatientMode.PEDIATRIC) {
                    val kg = session.weightKg
                    if (kg == null || !kg.isFinite() || kg <= 0.0) {
                        return rejected(session, "A valid patient weight is required for pediatric shock energy.")
                    }
                    val expectedPerKg = node.shockEnergyJPerKg
                        ?: return rejected(session, "The selected pediatric shock step has no numeric energy definition.")
                    val expectedEnergy = expectedPerKg * kg
                    if (suppliedEnergy != null && (!suppliedEnergy.isFinite() || kotlin.math.abs(suppliedEnergy - expectedEnergy) > 0.001)) {
                        return rejected(session, "Pediatric shock energy must match the selected algorithm step.")
                    }
                    expectedEnergy to expectedPerKg
                } else {
                    if (suppliedEnergy != null && (!suppliedEnergy.isFinite() || suppliedEnergy <= 0.0)) {
                        return rejected(session, "Shock energy must be a finite positive value.")
                    }
                    suppliedEnergy to null
                }
                val data = ClinicalEventData(energyJ = energy, energyJPerKg = energyPerKg)
                val detail = if (session.mode == PatientMode.ADULT && energy == null) "Energy not documented" else null
                accepted(addEvent(session, EventType.SHOCK, "Shock delivered", nowElapsedMs, nowWallMs,
                    detail = detail, counter = CounterKey.SHOCK, clinicalData = data))
            }

            AclsCommand.StartCprCycle -> accepted(startCpr(session, nowElapsedMs, nowWallMs))

            AclsCommand.StopCprCycle -> {
                if (session.cprStartedAt == null && session.cprStartedElapsedMs == null) return rejected(session, "No active CPR interval is available to stop.")
                accepted(stopCpr(session, nowElapsedMs, nowWallMs))
            }

            is AclsCommand.Choose -> {
                val node = algorithm.nodes[session.currentNodeId]
                if (node?.choices?.contains(command.choice) != true) return rejected(session, "That choice is not available at this algorithm step.")
                if (command.choice.to == "rosc") return dispatch(session, algorithm, AclsCommand.Rosc, nowElapsedMs, nowWallMs)
                var next = session
                if (command.choice.log != null) {
                    if (isRhythmChoice(node)) {
                        val rhythm = dispatch(next, algorithm, AclsCommand.RhythmCheck(command.choice.log.removePrefix("Rhythm: ")), nowElapsedMs, nowWallMs)
                        if (!rhythm.accepted) return rhythm
                        next = rhythm.session
                    } else {
                        next = addEvent(next, EventType.NOTE, command.choice.log, nowElapsedMs, nowWallMs)
                    }
                }
                accepted(enterNode(next, algorithm, command.choice.to, nowElapsedMs, nowWallMs))
            }

            is AclsCommand.Advance -> {
                if (!algorithm.nodes.containsKey(command.nodeId)) return rejected(session, "The next algorithm step is unavailable.")
                if (command.nodeId == "rosc") return dispatch(session, algorithm, AclsCommand.Rosc, nowElapsedMs, nowWallMs)
                accepted(enterNode(session, algorithm, command.nodeId, nowElapsedMs, nowWallMs))
            }

            is AclsCommand.Jump -> {
                if (!algorithm.nodes.containsKey(command.nodeId)) return rejected(session, "The requested algorithm step is unavailable.")
                if (command.nodeId == "rosc") return dispatch(session, algorithm, AclsCommand.Rosc, nowElapsedMs, nowWallMs)
                val title = algorithm.nodes.getValue(command.nodeId).title
                val moved = addEvent(session, EventType.NAV, "Moved to: $title", nowElapsedMs, nowWallMs)
                accepted(enterNode(moved, algorithm, command.nodeId, nowElapsedMs, nowWallMs))
            }

            is AclsCommand.LogQuick -> when (command.type) {
                EventType.RHYTHM -> dispatch(session, algorithm, AclsCommand.RhythmCheck(command.label.removePrefix("Rhythm: ")), nowElapsedMs, nowWallMs)
                EventType.CPR_START -> dispatch(session, algorithm, AclsCommand.StartCprCycle, nowElapsedMs, nowWallMs)
                EventType.CPR_STOP -> dispatch(session, algorithm, AclsCommand.StopCprCycle, nowElapsedMs, nowWallMs)
                EventType.CPR, EventType.START, EventType.SHOCK, EventType.MED, EventType.ROSC, EventType.END ->
                    rejected(session, "Use the canonical clinical command for this event.")
                else -> accepted(addEvent(session, command.type, command.label, nowElapsedMs, nowWallMs,
                    detail = command.detail, counter = command.counter))
            }

            is AclsCommand.ToggleCause -> {
                val enabled = session.causes[command.id] != true
                val logged = if (enabled) addEvent(session, EventType.CAUSE, "Cause addressed: ${command.label}", nowElapsedMs, nowWallMs) else session
                accepted(logged.copy(causes = logged.causes + (command.id to enabled)))
            }

            is AclsCommand.Reminder -> accepted(addEvent(session, EventType.REMINDER, command.label, nowElapsedMs, nowWallMs))
        }
    }

    private fun currentWall(): Long = java.lang.System.currentTimeMillis()
    fun logicalNow(session: CodeSession, rawElapsedMs: Long): Long {
        if (rawElapsedMs < 0L || session.clockVersion != CLOCK_VERSION) return rawElapsedMs
        val offset = session.clockOffsetMs ?: return rawElapsedMs
        return try {
            Math.addExact(rawElapsedMs, offset)
        } catch (_: ArithmeticException) {
            Long.MAX_VALUE
        }
    }

    fun transcriptElapsedMs(session: CodeSession, nowElapsedMs: Long): Long =
        session.startedElapsedMs?.let { (nowElapsedMs - it).coerceAtLeast(0L) } ?: 0L
    private fun sessionDurationMs(session: CodeSession): Long = session.events.lastOrNull()?.t ?: 0L
    private fun normalizedWeight(weightKg: Double?): Double? = weightKg?.takeIf { it.isFinite() && it in 0.1..500.0 }

    fun start(
        algo: Algorithm,
        weightKg: Double? = null,
        nowElapsedMs: Long = 0L,
        nowWallMs: Long = currentWall(),
    ): CodeSession {
        val now = nowWallMs
        val session = CodeSession(
            id = uid(), algoId = algo.id, startedAt = now, startedElapsedMs = nowElapsedMs, mode = algorithmMode(algo),
            clockVersion = CLOCK_VERSION, clockOffsetMs = 0L,
            currentNodeId = algo.entry, path = listOf(algo.entry), weightKg = normalizedWeight(weightKg),
        )
        val started = addEvent(session, EventType.START, "Code start", nowElapsedMs, now)
        return if (algo.nodes[algo.entry]?.onEnter?.contains(NodeEffectType.START_CPR_CYCLE) == true) {
            dispatch(started, algo, AclsCommand.StartCprCycle, nowElapsedMs, now).session
        } else started
    }

    data class CodeMetrics(
        val firstShockMs: Long?,
        val firstEpiMs: Long?,
        val epiIntervals: List<Long>,
        val epiCompliance: Double?,
        val meanCycleMs: Long?,
    )

    fun metrics(session: CodeSession): CodeMetrics {
        val firstShock = session.events.firstOrNull { it.type == EventType.SHOCK }?.t
        val epiTimes = session.events.filter { it.type == EventType.MED && it.label == "Epinephrine" }.map { it.t }
        val epiIntervals = epiTimes.zipWithNext { first, second -> second - first }
        val compliance = epiIntervals.takeIf { it.isNotEmpty() }?.let { intervals ->
            intervals.count { it in 180_000..300_000 }.toDouble() / intervals.size
        }
        var openCprAt: Long? = null
        val completedCycles = buildList {
            session.events.forEach { event ->
                when (event.type) {
                    EventType.CPR_START -> openCprAt = event.t
                    EventType.CPR_STOP -> openCprAt?.let { startedAt ->
                        if (event.t >= startedAt) add(event.t - startedAt)
                        openCprAt = null
                    }
                    else -> Unit
                }
            }
        }
        val meanCycle = completedCycles.takeIf { it.isNotEmpty() }?.average()?.toLong()
        return CodeMetrics(firstShock, epiTimes.firstOrNull(), epiIntervals, compliance, meanCycle)
    }

    fun buildSbar(session: CodeSession, algoTitle: String): String {
        val counters = session.counters
        val duration = fmtClock(sessionDurationMs(session))
        val started = java.text.SimpleDateFormat("HH:mm").format(java.util.Date(session.startedAt))
        val firstRhythm = session.events.firstOrNull { it.type == EventType.RHYTHM }?.label?.removePrefix("Rhythm: ") ?: "not documented"
        val metrics = metrics(session)
        val airway = if ((counters[CounterKey.AIRWAY] ?: 0) > 0) "advanced airway placed" else "bag-mask ventilation"
        val causes = session.causes.filterValues { it }.keys
        val outcome = when (session.outcome) {
            Outcome.ROSC -> "ROSC achieved after $duration"
            Outcome.ENDED -> "resuscitation ended after $duration"
            null -> "resuscitation ongoing ($duration elapsed)"
        }
        return buildString {
            append("SITUATION: $algoTitle starting at $started — $outcome.\n\n")
            append("BACKGROUND: Initial rhythm $firstRhythm.\n\n")
            append("ASSESSMENT: ${counters[CounterKey.CPR] ?: 0} CPR cycles; ${counters[CounterKey.SHOCK] ?: 0} shocks")
            metrics.firstShockMs?.let { append(" (first at ${fmtClock(it)})") }
            append("; epinephrine ×${counters[CounterKey.EPI] ?: 0}")
            metrics.firstEpiMs?.let { append(" (first at ${fmtClock(it)})") }
            val antiarrhythmics = listOfNotNull(
                counters[CounterKey.AMIO]?.takeIf { it > 0 }?.let { "amiodarone ×$it" },
                counters[CounterKey.LIDO]?.takeIf { it > 0 }?.let { "lidocaine ×$it" },
            )
            if (antiarrhythmics.isNotEmpty()) append("; ${antiarrhythmics.joinToString(", ")}")
            append("; $airway.")
            if (causes.isNotEmpty()) append(" Reversible causes addressed: ${causes.joinToString(", ")}.")
            append("\n\n")
            append(if (session.outcome == Outcome.ROSC) {
                "RECOMMENDATION: Post–cardiac arrest care — 12-lead ECG, SpO₂ 90–98%, PaCO₂ 35–45, MAP ≥ 65 mm Hg, temperature-control decision, evaluate for emergency coronary angiography."
            } else "RECOMMENDATION: See attached code log for the full timeline.")
            if (session.notes.isNotBlank()) append("\n\nNOTES: ${session.notes.trim()}")
        }
    }

    fun buildTranscript(session: CodeSession, algoTitle: String): String {
        val started = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(session.startedAt))
        val duration = sessionDurationMs(session)
        val counters = session.counters
        val lines = mutableListOf(
            "MedOS Code Log — $algoTitle",
            "Started: $started",
            "Duration: ${fmtClock(duration)}   Outcome: ${when (session.outcome) { Outcome.ROSC -> "ROSC"; Outcome.ENDED -> "Resuscitation ended"; null -> "In progress" }}",
            "Totals: CPR cycles ${counters[CounterKey.CPR] ?: 0} · Shocks ${counters[CounterKey.SHOCK] ?: 0} · Epinephrine ${counters[CounterKey.EPI] ?: 0} · Amiodarone ${counters[CounterKey.AMIO] ?: 0} · Lidocaine ${counters[CounterKey.LIDO] ?: 0}",
            "─".repeat(46),
        )
        val metrics = metrics(session)
        lines += "Quality metrics:"
        lines += "  Time to first shock: ${metrics.firstShockMs?.let(::fmtClock) ?: "—"}"
        lines += "  Time to first epinephrine: ${metrics.firstEpiMs?.let(::fmtClock) ?: "—"}"
        lines += "  Epi intervals in 3–5 min window: ${metrics.epiCompliance?.let { "${(it * 100).toInt()}% (${metrics.epiIntervals.size} intervals)" } ?: "—"}"
        lines += "  Mean CPR cycle length: ${metrics.meanCycleMs?.let(::fmtClock) ?: "—"}"
        session.weightKg?.let { lines += "  Patient weight: ${"%.0f".format(it)} kg" }
        lines += "─".repeat(46)
        session.events.forEach { event ->
            val wall = java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date(event.at))
            val ordinal = event.n?.let { " #$it" } ?: ""
            val detail = event.detail?.let { " — $it" } ?: ""
            lines += "[${fmtClock(event.t)}] ($wall)  ${event.label}$ordinal$detail"
        }
        if (session.notes.isNotBlank()) { lines += "─".repeat(46); lines += "Notes:"; lines += session.notes.trim() }
        val causes = session.causes.filterValues { it }.keys
        if (causes.isNotEmpty()) { lines += "─".repeat(46); lines += "Reversible causes addressed: ${causes.joinToString(", ")}" }
        return lines.joinToString("\n")
    }
}
