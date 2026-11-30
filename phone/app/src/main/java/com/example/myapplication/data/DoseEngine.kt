package com.example.myapplication.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * On-device port of the desktop dose engine (app/backend/dose_engine.py).
 *
 * Replicates the core dose computation, renal/hepatic guidance parsing, safety
 * ceilings and the "withhold the prescription when uncertain" fail-safe design.
 * Where the desktop engine has extra edge-case handling (named-drug rules,
 * practical-strength rounding) this port stays conservative: it shows the
 * computed numbers and calculation steps but only emits a ready-to-copy
 * prescription for clean, structurally-complete, non-suspect rules — exactly
 * like the web app. Anything unsure surfaces "verify" instead of a number.
 */

data class DoseIndication(val id: Int, val text: String)

data class DoseGuidance(
    val kind: String,          // "renal" | "hepatic"
    val status: String,        // factor | no_change | avoid | replace | day_cap | increase_possible | verify | none
    val message: String,
    val sourceText: String,
    var factorVal: Double? = null,
    var dayCap: Double? = null
)

data class DoseResult(
    val ok: Boolean,
    val message: String? = null,          // set when no rule / structured dosing absent
    val display: String? = null,          // "500 mg PO q8h"
    val computedDose: Double? = null,     // per-dose amount
    val doseUnit: String = "mg",
    val dosesPerDay: Double? = null,
    val totalPerDay: Double? = null,
    val weightKg: Double? = null,
    val cappedByMax: Boolean = false,
    val confidence: String = "low",
    val prescription: String? = null,
    val indicationText: String? = null,
    val indicationFallbackFrom: String? = null,
    val renal: DoseGuidance? = null,
    val hepatic: DoseGuidance? = null,
    val steps: List<String> = emptyList(),
    val assumptions: List<String> = emptyList(),
    val needs: List<String> = emptyList(),
    val doseNotes: List<String> = emptyList(),
    val maxCeilingMgDay: Double? = null,
    val disclaimer: String = "For clinical reference only. Verify every dose against the full prescribing information."
)

/**
 * Deliberately small, database-free contract for a dose that is safe to render.
 * Callers must supply the clinical context intentionally; no patient values are
 * inferred by this type.
 */
data class DoseRequest(
    val medication: String,
    val indication: String? = null,
    val indicationId: Int? = null,
    val route: String? = null,
    val weightKg: Double? = null,
    val useRenalContext: Boolean = false,
    val crCl: Double? = null,
    val useHepaticContext: Boolean = false,
    val childPugh: String? = null,
    val patientPopulation: String? = null,
)

/** A source-specific, already-selected candidate regimen. */
data class DoseRule(
    val indication: String,
    val indicationId: Int? = null,
    val route: String,
    val population: String? = null,
    val perDoseMg: Double? = null,
    val mgPerKg: Double? = null,
    val frequencyPerDay: Int,
    val renalMultiplier: Double? = null,
    val hepaticMultiplier: Double? = null,
    val maxPerDoseMg: Double? = null,
    val maxPerDayMg: Double? = null,
    val maxMgPerKgDose: Double? = null,
    val maxMgPerKgDay: Double? = null,
)

/** Raw local-source fields before strict conversion into an executable rule. */
data class DoseRuleSourceRow(
    val indication: String,
    val indicationId: Int,
    val route: String,
    val population: String? = null,
    val doseUnit: String = "mg",
    val doseBasis: String = "per_dose",
    val fixedDoseMg: Double? = null,
    val mgPerKg: Double? = null,
    val frequencyPerDay: Double? = null,
    val renalMultiplier: Double? = null,
    val hepaticMultiplier: Double? = null,
    val maxPerDoseMg: Double? = null,
    val maxPerDayMg: Double? = null,
    val maxMgPerKgDose: Double? = null,
    val maxMgPerKgDay: Double? = null,
)

/** Numeric source of truth for both display and copyable prescription text. */
data class FinalDose(
    val medication: String,
    val perDoseMg: Double,
    val frequencyPerDay: Int,
    val route: String,
    val perDayMg: Double,
) {
    fun display(): String = "${doseNumber(perDoseMg)} mg $route ${doseFrequency(frequencyPerDay)} (${doseNumber(perDayMg)} mg/day)"

    fun prescription(): String = "$medication ${doseNumber(perDoseMg)} mg $route ${doseFrequency(frequencyPerDay)}"
}

sealed interface DoseResolution {
    data class Exact(val finalDose: FinalDose) : DoseResolution {
        val display: String get() = finalDose.display()
        val prescription: String get() = finalDose.prescription()
    }

    data class NeedsClarification(val missing: Set<String>, val message: String) : DoseResolution
    data class Unsupported(val message: String) : DoseResolution
    data class Error(val message: String) : DoseResolution
}

fun DoseResolution.prescriptionOrNull(): String? = (this as? DoseResolution.Exact)?.prescription

/** Every value that identifies an asynchronous dose request, including raw invalid text. */
data class DoseRequestKey(
    val indicationId: Int?,
    val route: String?,
    val patientPopulation: String?,
    val weightText: String,
    val renalEnabled: Boolean,
    val crClText: String,
    val hepaticEnabled: Boolean,
    val childPugh: String?,
)

/** Pure generation gate: a result is renderable/copyable only for the current request. */
data class DoseResolutionUiState(
    val request: DoseRequestKey,
    val generation: Long,
    private val resolution: DoseResolution? = null,
) {
    val currentResolution: DoseResolution? get() = resolution
    val copyablePrescription: String? get() = resolution?.prescriptionOrNull()

    fun begin(nextRequest: DoseRequestKey): DoseResolutionUiState =
        if (nextRequest == request) this else DoseResolutionUiState(nextRequest, generation + 1L)

    fun complete(completedGeneration: Long, completedRequest: DoseRequestKey, value: DoseResolution): DoseResolutionUiState =
        if (completedGeneration == generation && completedRequest == request) copy(resolution = value) else this

    companion object {
        fun initial(request: DoseRequestKey): DoseResolutionUiState = DoseResolutionUiState(request, 0L)
    }
}

private fun doseNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString()
    else "%.3f".format(java.util.Locale.US, value).trimEnd('0').trimEnd('.')

private fun doseFrequency(frequencyPerDay: Int): String = when (frequencyPerDay) {
    1 -> "daily"
    2 -> "twice daily"
    3 -> "three times daily"
    4 -> "four times daily"
    else -> "$frequencyPerDay times daily"
}

object DoseEngine {
    private const val DEFAULT_CHRONIC_SUPPLY_DAYS = 30

    // ── public API ────────────────────────────────────────────────────────────

    /**
     * Resolves a dose without database or UI state. A prescription is constructed
     * only after one exact indication/route rule and all required inputs validate.
     */
    fun resolve(request: DoseRequest, rules: List<DoseRule>): DoseResolution {
        val inputError = validateRequest(request)
        if (inputError != null) return DoseResolution.Error(inputError)

        val missing = linkedSetOf<String>()
        if (request.indicationId == null && request.indication.isNullOrBlank()) missing += "indication"
        if (request.route.isNullOrBlank()) missing += "route"
        if (request.useRenalContext && request.crCl == null) missing += "creatinine_clearance"
        if (request.useHepaticContext && request.childPugh.isNullOrBlank()) missing += "child_pugh"
        if (missing.isNotEmpty()) return DoseResolution.NeedsClarification(missing, "Complete the required dosing context.")

        if (rules.isEmpty()) return DoseResolution.Unsupported("No source-specific dosing rule is available.")
        val rule = when (val selection = selectExactCandidate(request, rules)) {
            is CandidateSelection.Ready -> selection.rule
            is CandidateSelection.Result -> return selection.resolution
        }
        val ruleError = validateRule(rule)
        if (ruleError != null) return DoseResolution.Error(ruleError)
        if ((rule.mgPerKg != null || rule.maxMgPerKgDose != null || rule.maxMgPerKgDay != null) && request.weightKg == null) {
            return DoseResolution.NeedsClarification(setOf("weight"), "Weight is required for this regimen.")
        }

        val basePerDose = rule.perDoseMg ?: rule.mgPerKg!! * request.weightKg!!
        val renalMultiplier = if (request.useRenalContext || request.crCl != null) rule.renalMultiplier ?: 1.0 else 1.0
        val hepaticMultiplier = if (request.useHepaticContext || request.childPugh != null) rule.hepaticMultiplier ?: 1.0 else 1.0
        val adjustedPerDose = basePerDose * renalMultiplier * hepaticMultiplier
        if (!adjustedPerDose.isFinite() || adjustedPerDose <= 0.0) {
            return DoseResolution.Error("The adjusted dose is not a finite positive value.")
        }

        val ceilings = listOfNotNull(
            rule.maxPerDoseMg,
            rule.maxPerDayMg?.div(rule.frequencyPerDay.toDouble()),
            rule.maxMgPerKgDose?.times(request.weightKg!!),
            rule.maxMgPerKgDay?.times(request.weightKg!!)?.div(rule.frequencyPerDay.toDouble()),
        )
        val finalPerDose = minOf(adjustedPerDose, ceilings.minOrNull() ?: adjustedPerDose)
        val finalPerDay = finalPerDose * rule.frequencyPerDay
        if (!finalPerDay.isFinite() || finalPerDay <= 0.0) {
            return DoseResolution.Error("The final daily dose is not a finite positive value.")
        }

        return DoseResolution.Exact(
            FinalDose(
                medication = request.medication.trim(),
                perDoseMg = finalPerDose,
                frequencyPerDay = rule.frequencyPerDay,
                route = rule.route.trim().uppercase(),
                perDayMg = finalPerDay,
            )
        )
    }

    private sealed interface CandidateSelection {
        data class Ready(val rule: DoseRule) : CandidateSelection
        data class Result(val resolution: DoseResolution) : CandidateSelection
    }

    /** Pure indication-ID, route, and population selector shared by all adapters. */
    private fun selectExactCandidate(request: DoseRequest, rules: List<DoseRule>): CandidateSelection {
        val byIndicationAndRoute = rules.filter { rule ->
            val indicationMatches = if (rule.indicationId != null) {
                request.indicationId != null && rule.indicationId == request.indicationId
            } else {
                request.indicationId == null && rule.indication.equals(request.indication, ignoreCase = true)
            }
            indicationMatches && rule.route.equals(request.route, ignoreCase = true)
        }
        if (byIndicationAndRoute.isEmpty()) {
            return CandidateSelection.Result(DoseResolution.NeedsClarification(setOf("indication_or_route"), "No exact indication and route rule is available."))
        }
        val requestedPopulation = request.patientPopulation?.trim()?.takeIf { it.isNotEmpty() }
        val namedPopulationRules = byIndicationAndRoute.filter { !it.population.isNullOrBlank() }
        if (requestedPopulation == null && namedPopulationRules.isNotEmpty()) {
            return CandidateSelection.Result(DoseResolution.NeedsClarification(setOf("population"), "Select the patient population for this local rule."))
        }
        val populationMatches = if (requestedPopulation == null) byIndicationAndRoute
        else byIndicationAndRoute.filter { it.population?.trim()?.equals(requestedPopulation, ignoreCase = true) == true }
        if (populationMatches.size != 1) {
            return CandidateSelection.Result(DoseResolution.NeedsClarification(setOf(if (populationMatches.isEmpty()) "population" else "source_rule"), "Select one exact indication, route, population, and source-specific regimen."))
        }
        return CandidateSelection.Ready(populationMatches.single())
    }

    /**
     * Strict adapter for persisted local-rule fields. It is intentionally pure so
     * malformed source rows cannot be coerced into a dose by database/UI code.
     */
    fun resolveSourceRows(request: DoseRequest, rows: List<DoseRuleSourceRow>): DoseResolution {
        when (val requestResult = resolve(request, emptyList())) {
            is DoseResolution.Error, is DoseResolution.NeedsClarification -> return requestResult
            is DoseResolution.Exact -> return DoseResolution.Error("A source rule is required.")
            is DoseResolution.Unsupported -> Unit
        }
        val matching = rows.filter {
            request.indicationId != null && it.indicationId == request.indicationId &&
                it.route.equals(request.route, ignoreCase = true)
        }
        if (matching.isEmpty()) {
            return DoseResolution.NeedsClarification(
                setOf("indication_or_route"),
                "No exact local source rule is available for the selected indication and route."
            )
        }
        val rules = ArrayList<DoseRule>(matching.size)
        for (row in matching) {
            when (val converted = sourceRowToRule(row)) {
                is SourceRowConversion.Ready -> rules += converted.rule
                is SourceRowConversion.Result -> return converted.resolution
            }
        }
        return resolve(request, rules)
    }

    private sealed interface SourceRowConversion {
        data class Ready(val rule: DoseRule) : SourceRowConversion
        data class Result(val resolution: DoseResolution) : SourceRowConversion
    }

    private fun sourceRowToRule(row: DoseRuleSourceRow): SourceRowConversion {
        if (!row.doseUnit.equals("mg", ignoreCase = true)) {
            return SourceRowConversion.Result(DoseResolution.Unsupported("Only local rules expressed in mg are supported."))
        }
        val frequency = row.frequencyPerDay
        if (frequency == null || !frequency.isFinite() || frequency <= 0.0 || frequency != frequency.toInt().toDouble()) {
            return SourceRowConversion.Result(DoseResolution.Error("Local source rule has an invalid dosing frequency."))
        }
        val fixed = row.fixedDoseMg
        val perKg = row.mgPerKg
        if ((fixed == null) == (perKg == null)) {
            return SourceRowConversion.Result(DoseResolution.NeedsClarification(setOf("source_rule"), "Local source rule must specify exactly one dose format."))
        }
        val sourceAmount = fixed ?: perKg!!
        if (!sourceAmount.isFinite() || sourceAmount <= 0.0) {
            return SourceRowConversion.Result(DoseResolution.Error("Local source rule has an invalid dose."))
        }
        val multiplierAndCaps = listOfNotNull(
            row.renalMultiplier,
            row.hepaticMultiplier,
            row.maxPerDoseMg,
            row.maxPerDayMg,
            row.maxMgPerKgDose,
            row.maxMgPerKgDay,
        )
        if (multiplierAndCaps.any { !it.isFinite() || it <= 0.0 }) {
            return SourceRowConversion.Result(DoseResolution.Error("Local source rule has an invalid adjustment or ceiling."))
        }
        val divisor = when (row.doseBasis.lowercase()) {
            "per_dose" -> 1.0
            "per_day" -> frequency
            else -> return SourceRowConversion.Result(DoseResolution.Unsupported("Local source dose format is not supported."))
        }
        return SourceRowConversion.Ready(
            DoseRule(
                indication = row.indication,
                indicationId = row.indicationId,
                route = row.route,
                population = row.population,
                perDoseMg = fixed?.div(divisor),
                mgPerKg = perKg?.div(divisor),
                frequencyPerDay = frequency.toInt(),
                renalMultiplier = row.renalMultiplier,
                hepaticMultiplier = row.hepaticMultiplier,
                maxPerDoseMg = row.maxPerDoseMg,
                maxPerDayMg = row.maxPerDayMg,
                maxMgPerKgDose = row.maxMgPerKgDose,
                maxMgPerKgDay = row.maxMgPerKgDay,
            )
        )
    }

    private fun validateRequest(request: DoseRequest): String? {
        if (request.medication.isBlank()) return "Medication is required."
        if (request.weightKg != null && (!request.weightKg.isFinite() || request.weightKg !in 0.1..500.0)) return "Weight must be a finite value between 0.1 and 500 kg."
        if (request.crCl != null && (!request.crCl.isFinite() || request.crCl !in 0.1..500.0)) return "Creatinine clearance must be a finite value between 0.1 and 500 mL/min."
        if (request.childPugh != null && request.childPugh.uppercase() !in setOf("A", "B", "C")) return "Child-Pugh class must be A, B, or C."
        return null
    }

    private fun validateRule(rule: DoseRule): String? {
        if (rule.indication.isBlank() || rule.route.isBlank()) return "Source rule must specify indication and route."
        if (rule.frequencyPerDay <= 0) return "Source rule frequency must be positive."
        val doses = listOfNotNull(rule.perDoseMg, rule.mgPerKg)
        if (doses.size != 1 || doses.any { !it.isFinite() || it <= 0.0 }) return "Source rule must contain one finite positive dose."
        val numeric = listOfNotNull(
            rule.renalMultiplier,
            rule.hepaticMultiplier,
            rule.maxPerDoseMg,
            rule.maxPerDayMg,
            rule.maxMgPerKgDose,
            rule.maxMgPerKgDay,
        )
        if (numeric.any { !it.isFinite() || it <= 0.0 }) return "Source rule contains an invalid adjustment or ceiling."
        return null
    }

    fun indicationsFor(db: SQLiteDatabase, drugId: Int): List<DoseIndication> {
        val out = ArrayList<DoseIndication>()
        try {
            db.rawQuery(
                "SELECT id, indication_text FROM drug_indications WHERE drug_id=? " +
                    "ORDER BY COALESCE(indication_rank, 999), id", arrayOf(drugId.toString())
            ).use { c ->
                while (c.moveToNext()) out.add(DoseIndication(c.getInt(0), c.getString(1) ?: ""))
            }
        } catch (_: Exception) {}
        return out
    }

    fun routesFor(db: SQLiteDatabase, drugId: Int, indicationId: Int): List<String> {
        if (!hasTable(db, "drug_dosing_rules")) return emptyList()
        return try {
            db.rawQuery(
                "SELECT DISTINCT route FROM drug_dosing_rules WHERE drug_id=? AND indication_id=? " +
                    "AND route IS NOT NULL AND TRIM(route)<>'' ORDER BY route",
                arrayOf(drugId.toString(), indicationId.toString())
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun populationsFor(db: SQLiteDatabase, drugId: Int, indicationId: Int, route: String): List<String> {
        if (!hasTable(db, "drug_dosing_rules")) return emptyList()
        return try {
            db.rawQuery(
                "SELECT DISTINCT population FROM drug_dosing_rules WHERE drug_id=? AND indication_id=? AND route=? " +
                    "AND population IS NOT NULL AND TRIM(population)<>'' ORDER BY population",
                arrayOf(drugId.toString(), indicationId.toString(), route)
            ).use { cursor -> buildList { while (cursor.moveToNext()) cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let(::add) } }
        } catch (_: Exception) { emptyList() }
    }

    /** Database boundary: local rows are converted then resolved by the sole typed pipeline. */
    fun resolve(db: SQLiteDatabase, drugId: Int, request: DoseRequest): DoseResolution {
        when (val input = resolve(request, emptyList())) {
            is DoseResolution.Error, is DoseResolution.NeedsClarification -> return input
            is DoseResolution.Exact -> return DoseResolution.Error("A source rule is required.")
            is DoseResolution.Unsupported -> Unit
        }
        if (!hasTable(db, "drug_dosing_rules")) return DoseResolution.Unsupported("Structured local dosing data is unavailable.")
        val route = request.route!!
        val indicationId = request.indicationId
            ?: return DoseResolution.NeedsClarification(setOf("indication"), "Select an indication before calculating a dose.")

        val renal = if (request.useRenalContext || request.crCl != null) renalRuleContext(db, drugId, request.crCl!!) else RuleContext()
        if (renal.resolution != null) return renal.resolution
        val hepatic = if (request.useHepaticContext || request.childPugh != null) hepaticRuleContext(db, drugId, request.childPugh!!) else RuleContext()
        if (hepatic.resolution != null) return hepatic.resolution

        val sourceRows = ArrayList<DoseRuleSourceRow>()
        db.rawQuery(
            "SELECT * FROM drug_dosing_rules WHERE drug_id=? AND indication_id=? AND route=? ORDER BY id",
            arrayOf(drugId.toString(), indicationId.toString(), route)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val row = rowToMap(cursor)
                val fixed = strictSingleValue(row.dbl("fixed_dose_low"), row.dbl("fixed_dose_high"))
                val perKg = strictSingleValue(row.dbl("mg_per_kg_low"), row.dbl("mg_per_kg_high"))
                val localCeiling = databaseCeiling(
                    db = db,
                    drugId = drugId,
                    population = row.str("population") ?: "",
                    route = route,
                    weightKg = request.weightKg,
                )
                if (localCeiling.invalid) return DoseResolution.Error("Local source ceiling is invalid.")
                if (localCeiling.requiresWeight) {
                    return DoseResolution.NeedsClarification(setOf("weight"), "Weight is required for an applicable local dose ceiling.")
                }
                sourceRows += DoseRuleSourceRow(
                    indication = request.indication ?: "Selected indication",
                    indicationId = indicationId,
                    route = route,
                    population = row.str("population")?.trim()?.takeIf { it.isNotEmpty() },
                    doseUnit = row.str("dose_unit") ?: "",
                    doseBasis = row.str("dose_basis") ?: "",
                    fixedDoseMg = fixed,
                    mgPerKg = perKg,
                    frequencyPerDay = row.dbl("divisions_per_day"),
                    renalMultiplier = renal.multiplier,
                    hepaticMultiplier = hepatic.multiplier,
                    maxPerDoseMg = row.dbl("max_mg_per_dose"),
                    maxPerDayMg = listOfNotNull(row.dbl("max_mg_per_day"), hepatic.maxPerDayMg, localCeiling.maxPerDayMg).minOrNull(),
                    maxMgPerKgDose = row.dbl("max_mg_per_kg_dose"),
                    maxMgPerKgDay = row.dbl("max_mg_per_kg_day"),
                )
            }
        }
        return resolveSourceRows(request, sourceRows)
    }

    private data class DatabaseCeilingResult(
        val maxPerDayMg: Double? = null,
        val requiresWeight: Boolean = false,
        val invalid: Boolean = false,
    )

    private fun databaseCeiling(db: SQLiteDatabase, drugId: Int, population: String, route: String, weightKg: Double?): DatabaseCeilingResult {
        if (!hasTable(db, "drug_dose_ceilings")) return DatabaseCeilingResult()
        var minimum: Double? = null
        var requiresWeight = false
        db.rawQuery(
            "SELECT route, max_mg_per_day, max_mg_per_kg_day FROM drug_dose_ceilings WHERE drug_id=? AND population=?",
            arrayOf(drugId.toString(), population)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val ceilingRoute = (if (cursor.isNull(0)) "" else cursor.getString(0).orEmpty()).trim()
                if (ceilingRoute.isNotEmpty() && !ceilingRoute.equals(route, ignoreCase = true)) continue
                val day = if (cursor.isNull(1)) null else cursor.getDouble(1)
                val perKgDay = if (cursor.isNull(2)) null else cursor.getDouble(2)
                if ((day != null && (!day.isFinite() || day <= 0.0)) || (perKgDay != null && (!perKgDay.isFinite() || perKgDay <= 0.0))) return DatabaseCeilingResult(invalid = true)
                if (perKgDay != null && weightKg == null) requiresWeight = true
                listOfNotNull(day, perKgDay?.let { multiplier -> weightKg?.let { multiplier * it } }).forEach { candidate ->
                    minimum = minOf(minimum ?: candidate, candidate)
                }
            }
        }
        return DatabaseCeilingResult(maxPerDayMg = minimum, requiresWeight = requiresWeight)
    }

    private data class RuleContext(
        val multiplier: Double? = null,
        val maxPerDayMg: Double? = null,
        val resolution: DoseResolution? = null,
    )

    private fun renalRuleContext(db: SQLiteDatabase, drugId: Int, crCl: Double): RuleContext {
        val guidance = renalGuidance(db, drugId, crCl)
        return when (guidance.status) {
            "no_change" -> RuleContext()
            "factor" -> guidance.factorVal?.takeIf { it.isFinite() && it > 0.0 }?.let(::RuleContext)
                ?: RuleContext(resolution = DoseResolution.Error("Local renal adjustment is invalid."))
            else -> RuleContext(resolution = DoseResolution.NeedsClarification(setOf("renal_guidance"), "Use the selected drug's specific local renal guidance."))
        }
    }

    private fun hepaticRuleContext(db: SQLiteDatabase, drugId: Int, childPugh: String): RuleContext {
        val guidance = hepaticGuidance(db, drugId, childPugh)
        return when (guidance.status) {
            "no_change" -> RuleContext()
            "factor" -> guidance.factorVal?.takeIf { it.isFinite() && it > 0.0 }?.let(::RuleContext)
                ?: RuleContext(resolution = DoseResolution.Error("Local hepatic adjustment is invalid."))
            "day_cap" -> guidance.dayCap?.takeIf { it.isFinite() && it > 0.0 }?.let { RuleContext(maxPerDayMg = it) }
                ?: RuleContext(resolution = DoseResolution.Error("Local hepatic ceiling is invalid."))
            else -> RuleContext(resolution = DoseResolution.NeedsClarification(setOf("hepatic_guidance"), "Use the selected drug's specific local hepatic guidance."))
        }
    }

    private fun strictSingleValue(low: Double?, high: Double?): Double? = when {
        low == null && high == null -> null
        low == null -> high
        high == null -> low
        low == high -> low
        else -> Double.NaN
    }

    @Deprecated("Use resolve(db, drugId, request) and DoseResolution", level = DeprecationLevel.ERROR)
    fun calculate(
        db: SQLiteDatabase,
        drugId: Int,
        indicationId: Int?,
        route: String?,
        weightKg: Double?,
        ageYears: Double?,
        crcl: Double?,
        childPugh: String?,
    ): DoseResult {
        return legacyResult(
            resolve(
                db,
                drugId,
                DoseRequest(
                    medication = "Medication",
                    indication = indicationId?.let { indicationText(db, it) },
                    indicationId = indicationId,
                    route = route,
                    weightKg = weightKg,
                    useRenalContext = crcl != null,
                    crCl = crcl,
                    useHepaticContext = childPugh != null,
                    childPugh = childPugh,
                )
            )
        )
    }

    private fun legacyResult(resolution: DoseResolution): DoseResult = when (resolution) {
        is DoseResolution.Exact -> DoseResult(
            ok = true,
            display = resolution.display,
            computedDose = resolution.finalDose.perDoseMg,
            dosesPerDay = resolution.finalDose.frequencyPerDay.toDouble(),
            totalPerDay = resolution.finalDose.perDayMg,
            prescription = resolution.prescription,
        )
        is DoseResolution.NeedsClarification -> DoseResult(false, message = resolution.message)
        is DoseResolution.Unsupported -> DoseResult(false, message = resolution.message)
        is DoseResolution.Error -> DoseResult(false, message = resolution.message)
    }

    private fun indicationText(db: SQLiteDatabase, id: Int): String? {
        db.rawQuery("SELECT indication_text FROM drug_indications WHERE id=?", arrayOf(id.toString())).use { c ->
            return if (c.moveToNext()) c.getString(0) else null
        }
    }

    // ── renal / hepatic guidance (source-text classification) ────────────────────

    private fun renalGuidance(db: SQLiteDatabase, drugId: Int, crcl: Double): DoseGuidance {
        val rows = adjustRows(db, "drug_renal_adjust", drugId)
        if (rows.isEmpty()) return DoseGuidance("renal", "none", "No renal dosing text available for CrCl ${fmt(crcl)} — verify with a pharmacist.", "")
        // bracket rows first
        for (r in rows) {
            val lo = r.dbl("crcl_min"); val hi = r.dbl("crcl_max")
            if (lo == null && hi == null) continue
            if ((lo == null || crcl >= lo) && (hi == null || crcl < hi)) {
                val text = cleanAdjust(r.str("adjustment_text"))
                val factor = r.dbl("adjustment_factor")
                if (factor != null) {
                    val noChange = abs(factor - 1.0) < 1e-9
                    return DoseGuidance("renal", if (noChange) "no_change" else "factor",
                        if (noChange) "renal (CrCl ${fmt(crcl)}): no dosage adjustment necessary" else "renal (CrCl ${fmt(crcl)}): dose ×${fmt(factor)} per source bracket",
                        text.take(320)).also { it.factorVal = if (noChange) null else factor }
                }
                val (st, f) = classifyAction(text)
                return renalMsg(crcl, st, f, text)
            }
        }
        // full-text fallback
        val textRow = rows.firstOrNull { it.dbl("crcl_min") == null && it.dbl("crcl_max") == null } ?: rows.first()
        val text = cleanAdjust(textRow.str("adjustment_text"))
        val seg = parseRenalSegments(text).firstOrNull { (it.lo == null || crcl >= it.lo) && (it.hi == null || crcl < it.hi) }
        if (seg == null) {
            val (st, f) = classifyAction(text)
            if (st == "no_change" || st == "avoid") return renalMsg(crcl, st, f, text)
            return DoseGuidance("renal", "verify", "renal (CrCl ${fmt(crcl)}): no CrCl-specific rule parsed — verify source guidance", text.take(320))
        }
        val (st, f) = classifyAction(seg.action)
        return renalMsg(crcl, st, f, seg.action)
    }

    private fun renalMsg(crcl: Double, status: String, factor: Double?, text: String): DoseGuidance {
        val msg = when (status) {
            "avoid" -> "renal (CrCl ${fmt(crcl)}): source says avoid/contraindicated at this kidney function"
            "no_change" -> "renal (CrCl ${fmt(crcl)}): no dosage adjustment necessary"
            "factor" -> "renal (CrCl ${fmt(crcl)}): administer ${pct(factor)} of the usual dose"
            "replace" -> "renal (CrCl ${fmt(crcl)}): use the source's reduced regimen — ${text.take(160)}"
            "increase_possible" -> "renal (CrCl ${fmt(crcl)}): higher doses may be required for effect"
            else -> "renal (CrCl ${fmt(crcl)}): verify source guidance"
        }
        return DoseGuidance("renal", status, msg, text.take(320)).also { it.factorVal = if (status == "factor") factor else null }
    }

    private fun hepaticGuidance(db: SQLiteDatabase, drugId: Int, childPugh: String): DoseGuidance {
        val cp = childPugh.uppercase()
        val rows = adjustRows(db, "drug_hepatic_adjust", drugId)
        if (rows.isEmpty()) return DoseGuidance("hepatic", "none", "No hepatic dosing text available for Child-Pugh $cp — verify with a pharmacist.", "")
        for (r in rows) {
            val rowClass = (r.str("child_pugh_class") ?: "").trim().uppercase()
            if (rowClass.isNotEmpty() && rowClass == cp) {
                val text = cleanAdjust(r.str("adjustment_text"))
                r.dbl("adjustment_factor")?.let { f ->
                    val noChange = abs(f - 1.0) < 1e-9
                    return DoseGuidance("hepatic", if (noChange) "no_change" else "factor",
                        if (noChange) "hepatic (Child-Pugh $cp): no dosage adjustment necessary" else "hepatic (Child-Pugh $cp): dose ×${fmt(f)} per source", text.take(320))
                        .also { it.factorVal = if (noChange) null else f }
                }
                var (st, f) = classifyAction(text)
                val cap = actionDayCap(text)
                if (cap != null && (st == "verify" || st == "no_change")) st = "day_cap"
                return hepaticMsg(cp, st, f, cap, text)
            }
        }
        val textRow = rows.firstOrNull { (it.str("child_pugh_class") ?: "").isBlank() } ?: rows.first()
        val text = cleanAdjust(textRow.str("adjustment_text"))
        val seg = parseHepaticSegments(text).firstOrNull { cp in it.classes }
        if (seg == null) {
            val (st, f) = classifyAction(text)
            if (st == "no_change" || st == "avoid") return hepaticMsg(cp, st, f, null, text)
            return DoseGuidance("hepatic", "verify", "hepatic (Child-Pugh $cp): no class-specific rule parsed — verify source guidance", text.take(320))
        }
        var (st, f) = classifyAction(seg.action)
        val cap = actionDayCap(seg.action)
        if (cap != null && (st == "verify" || st == "no_change")) st = "day_cap"
        return hepaticMsg(cp, st, f, cap, seg.action)
    }

    private fun hepaticMsg(cp: String, status: String, factor: Double?, dayCap: Double?, text: String): DoseGuidance {
        val msg = when (status) {
            "avoid" -> "hepatic (Child-Pugh $cp): source says avoid/contraindicated in this degree of impairment"
            "no_change" -> "hepatic (Child-Pugh $cp): no dosage adjustment necessary"
            "factor" -> "hepatic (Child-Pugh $cp): administer ${pct(factor)} of the usual dose"
            "replace" -> "hepatic (Child-Pugh $cp): use the source's adjusted regimen — ${text.take(160)}"
            "day_cap" -> "hepatic (Child-Pugh $cp): do not exceed ${dayCap?.let { fmt(it) }} mg/day"
            else -> "hepatic (Child-Pugh $cp): verify source guidance"
        }
        return DoseGuidance("hepatic", status, msg, text.take(320)).also {
            it.factorVal = if (status == "factor") factor else null; it.dayCap = if (status == "day_cap") dayCap else null
        }
    }

    private data class Seg(val lo: Double?, val hi: Double?, val action: String)
    private data class HSeg(val classes: Set<String>, val action: String)

    private val renalSegRe = Regex("(?:eGFR|CrCl|GFR|creatinine clearance)[^0-9<>≥≤]{0,24}([<>≥≤]?)\\s*(\\d+(?:\\.\\d+)?)(?:\\s*(?:to|-|–|—)\\s*[<≤]?\\s*(\\d+(?:\\.\\d+)?))?(\\s*(?:mL/min(?:ute)?(?:/1\\.73\\s*m2)?)?\\s*(?:or (?:less|lower|below)|or (?:more|greater|higher|above)|and (?:above|below))?)?", RegexOption.IGNORE_CASE)

    private fun normalizeRenalOps(text: String): String {
        var t = text.replace(Regex(">\\s*=|greater than or equal to", RegexOption.IGNORE_CASE), "≥")
        t = t.replace(Regex("<\\s*=|less than or equal to", RegexOption.IGNORE_CASE), "≤")
        t = t.replace(Regex("\\bgreater than\\b|\\babove\\b", RegexOption.IGNORE_CASE), ">")
        t = t.replace(Regex("\\bless than\\b|\\bbelow\\b", RegexOption.IGNORE_CASE), "<")
        return t
    }

    private fun bracketBounds(op: String, a: Double, b: Double?, suffix: String): Pair<Double?, Double?> {
        val s = suffix.lowercase()
        if (b != null) return minOf(a, b) to maxOf(a, b) + 1
        if (listOf("or less", "or lower", "or below", "and below").any { s.contains(it) }) return null to a + 0.001
        if (listOf("or more", "or greater", "or higher", "or above", "and above").any { s.contains(it) }) return a to null
        return when (op) {
            "<" -> null to a
            "≤" -> null to a + 0.001
            ">" -> a + 0.001 to null
            "≥" -> a to null
            else -> a to a + 1
        }
    }

    private fun parseRenalSegments(textIn: String): List<Seg> {
        val text = normalizeRenalOps(textIn)
        val matches = renalSegRe.findAll(text).filter {
            !Regex("\\bif\\s*$", RegexOption.IGNORE_CASE).containsMatchIn(text.substring(maxOf(0, it.range.first - 6), it.range.first))
        }.toList()
        val out = ArrayList<Seg>()
        for ((i, m) in matches.withIndex()) {
            val op = m.groupValues[1]; val a = m.groupValues[2].toDouble(); val b = m.groupValues[3].toDoubleOrNull()
            val (lo, hi) = bracketBounds(op, a, b, m.groupValues[4])
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else minOf(text.length, m.range.last + 320)
            val action = text.substring(m.range.last + 1, end).replace(Regex("^[^A-Za-z]+"), "").trim(' ', ';', ',', '.')
            if (action.isNotEmpty()) out.add(Seg(lo, hi, action))
        }
        return out
    }

    private val hepClassRe = Regex("Child[-\\s]?Pugh\\s+class(?:es)?\\s+([ABC])(?:\\s*(?:,|and|or|to|through)\\s*([ABC]))?(?:\\s*(?:,|and|or|to|through)\\s*([ABC]))?", RegexOption.IGNORE_CASE)
    private val hepSevRe = Regex("\\b(mild|moderate|severe)(?:\\s+(?:to|or)\\s+(mild|moderate|severe))?\\s+(?:hepatic\\s+|liver\\s+)?impairment", RegexOption.IGNORE_CASE)
    private val sevClass = mapOf("mild" to "A", "moderate" to "B", "severe" to "C")

    private fun parseHepaticSegments(text: String): List<HSeg> {
        Regex("decompensated cirrhosis[^:;]*:\\s*([^;]+)", RegexOption.IGNORE_CASE).find(text)?.let {
            return listOf(HSeg(setOf("B", "C"), it.groupValues[1].trim()))
        }
        val hits = ArrayList<Triple<Int, Int, Set<String>>>()
        for (m in hepClassRe.findAll(text)) {
            val letters = m.groupValues.drop(1).filter { it.isNotEmpty() }.map { it.uppercase() }
            var classes = letters.toSet()
            val span = m.value.lowercase()
            if (letters.size >= 2 && (span.contains(" to ") || span.contains("through"))) {
                val lo = letters.min()[0]; val hi = letters.max()[0]
                classes = (lo..hi).map { it.toString() }.toSet()
            }
            hits.add(Triple(m.range.first, m.range.last + 1, classes))
        }
        if (hits.isEmpty()) for (m in hepSevRe.findAll(text)) {
            val words = m.groupValues.drop(1).filter { it.isNotEmpty() }.map { it.lowercase() }
            var classes = words.mapNotNull { sevClass[it] }.toSet()
            if (words.size >= 2 && m.value.lowercase().contains(" to ")) {
                val cs = words.mapNotNull { sevClass[it] }.sorted()
                classes = (cs.first()[0]..cs.last()[0]).map { it.toString() }.toSet()
            }
            hits.add(Triple(m.range.first, m.range.last + 1, classes))
        }
        val out = ArrayList<HSeg>()
        for ((i, h) in hits.withIndex()) {
            val end = if (i + 1 < hits.size) hits[i + 1].first else minOf(text.length, h.second + 320)
            val action = text.substring(h.second, end).replace(Regex("^[^A-Za-z]+"), "").trim(' ', ';', ',', '.')
            if (action.isNotEmpty()) out.add(HSeg(h.third, action))
        }
        return out
    }

    private val pctRangeRe = Regex("\\d{1,3}\\s*-\\s*\\d{1,3}\\s*%")
    private val replacementRe = Regex("^(?:(?:start|give|use)\\s+)?\\d+(?:\\.\\d+)?(?:\\s*-\\s*\\d+(?:\\.\\d+)?)?\\s*(?:mg|mcg|g)\\b|^give usual dose\\s+q\\d", RegexOption.IGNORE_CASE)
    private val dayCapRe = Regex("(?:do not exceed|maximum(?: daily)?(?: dose)?:?)\\s*(?:of\\s*)?(\\d+(?:\\.\\d+)?)\\s*mg(?:\\s*/?\\s*day|\\s+daily|\\s+per day)?", RegexOption.IGNORE_CASE)

    private fun classifyAction(action: String): Pair<String, Double?> {
        val a = action.lowercase().trim()
        if (Regex("contraindicat|avoid use|should not be used|do not use|not recommended for use").containsMatchIn(a)) return "avoid" to null
        if (Regex("no (?:dosage |dose )?adjustment|no change (?:in|to) dos|dose adjustment (?:is )?not (?:necessary|required)").containsMatchIn(a)) return "no_change" to null
        if (pctRangeRe.containsMatchIn(a)) return "replace" to null
        Regex("(?:administer|give|reduce (?:dose )?to)\\s*(\\d{1,3})\\s*%").find(a)?.let {
            val p = it.groupValues[1].toDouble(); if (p in 10.0..100.0) return "factor" to p / 100.0
        }
        Regex("decr(?:ease|\\.)?\\s+(?:usual\\s+)?dose\\s+by\\s+(\\d{1,2})\\s*%").find(a)?.let {
            val p = it.groupValues[1].toDouble(); if (p in 10.0..90.0) return "factor" to (100.0 - p) / 100.0
        }
        if (Regex("(?:reduce|decrease|decr\\.?|lower)[^.]{0,60}(?:50\\s*%|half)").containsMatchIn(a)) return "factor" to 0.5
        if (replacementRe.containsMatchIn(action.trim())) return "replace" to null
        if (Regex("higher doses may be required|may require (?:a )?higher dos").containsMatchIn(a)) return "increase_possible" to null
        return "verify" to null
    }

    private fun actionDayCap(action: String): Double? = dayCapRe.find(action)?.groupValues?.get(1)?.toDoubleOrNull()

    private val adjAnchorRe = Regex("(Altered kidney function|Kidney function|eGFR|CrCl\\s*[<>≥≤\\d]|GFR\\s*[<>≥≤\\d]|Note:|Mild\\s|Moderate\\s|Severe\\s|Oral:|IV, Oral|IV:|Hemodialysis|Impair|Liver|Hepatic|Child)")
    private fun cleanAdjust(textIn: String?): String {
        val t = Regex("\\s+").replace(textIn ?: "", " ").trim()
        val marker = t.indexOf("Senior Editorial Team:")
        if (marker == -1 && !t.take(200).contains("recommendations are based upon")) return t
        val m = adjAnchorRe.find(t, if (marker >= 0) marker + 22 else 0)
        return if (m != null) t.substring(m.range.first).trim() else t
    }

    // ── db / number helpers ─────────────────────────────────────────────────────

    private fun hasTable(db: SQLiteDatabase, name: String): Boolean {
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name)).use { c -> return c.moveToNext() }
    }

    private fun adjustRows(db: SQLiteDatabase, table: String, drugId: Int): List<Map<String, Any?>> {
        val rows = ArrayList<Map<String, Any?>>()
        try { db.rawQuery("SELECT * FROM $table WHERE drug_id=? ORDER BY id", arrayOf(drugId.toString())).use { c -> while (c.moveToNext()) rows.add(rowToMap(c)) } } catch (_: Exception) {}
        // curated (epocrates) rows first
        return rows.sortedWith(compareBy({ if ((it.str("source_name") ?: "").lowercase() == "epocrates") 0 else 1 }, { it.lng("id") ?: 0L }))
    }

    private fun rowToMap(c: Cursor): Map<String, Any?> {
        val m = HashMap<String, Any?>(c.columnCount)
        for (i in 0 until c.columnCount) {
            m[c.getColumnName(i)] = when (c.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> null
                Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                else -> c.getString(i)
            }
        }
        return m
    }

    private fun Map<String, Any?>.dbl(k: String): Double? = (this[k] as? Number)?.toDouble()
    private fun Map<String, Any?>.lng(k: String): Long? = (this[k] as? Number)?.toLong()
    private fun Map<String, Any?>.str(k: String): String? = this[k] as? String

    private fun fmt(n: Double): String {
        if (n == n.toLong().toDouble()) return n.toLong().toString()
        val r = (n * 1000).roundToLong() / 1000.0
        return r.toString().trimEnd('0').trimEnd('.')
    }
    private fun round3(n: Double): Double = (n * 1000).roundToLong() / 1000.0
    private fun pct(f: Double?): String = if (f == null) "" else "${(f * 100).roundToLong()}%"
}
