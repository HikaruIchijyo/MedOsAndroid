package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DoseEngineTest {
    @Test
    fun fallback_indication_never_emits_prescription() {
        val result = DoseEngine.resolve(request(indication = "meningitis", indicationId = 99), listOf(rule(indication = "pneumonia")))

        assertTrue(result is DoseResolution.NeedsClarification)
        assertNull(result.prescriptionOrNull())
    }

    @Test
    fun ambiguous_exact_rules_never_emit_prescription() {
        val result = DoseEngine.resolve(request(), listOf(rule(), rule()))

        assertTrue(result is DoseResolution.NeedsClarification)
        assertNull(result.prescriptionOrNull())
    }

    @Test
    fun final_display_matches_renal_adjusted_dose() {
        val result = DoseEngine.resolve(request(crCl = 25.0), listOf(rule(perDoseMg = 500.0, renalMultiplier = 0.5))) as DoseResolution.Exact

        assertEquals(250.0, result.finalDose.perDoseMg, 0.001)
        assertTrue(result.display.contains("250 mg"))
        assertTrue(result.prescription.contains("250 mg"))
    }

    @Test
    fun per_dose_cap_recomputes_daily_total() {
        val result = DoseEngine.resolve(request(), listOf(rule(perDoseMg = 700.0, frequencyPerDay = 3, maxPerDoseMg = 500.0))) as DoseResolution.Exact

        assertEquals(500.0, result.finalDose.perDoseMg, 0.001)
        assertEquals(1500.0, result.finalDose.perDayMg, 0.001)
    }

    @Test
    fun smallest_applicable_ceiling_wins() {
        val result = DoseEngine.resolve(request(), listOf(rule(perDoseMg = 800.0, maxPerDoseMg = 600.0, maxPerDayMg = 1000.0, frequencyPerDay = 2))) as DoseResolution.Exact

        assertEquals(500.0, result.finalDose.perDoseMg, 0.001)
    }

    @Test
    fun absent_required_weight_is_not_70kg() {
        val result = DoseEngine.resolve(request(weightKg = null), listOf(weightBasedRule(mgPerKg = 10.0)))

        assertTrue(result is DoseResolution.NeedsClarification)
    }

    @Test
    fun enabled_renal_context_requires_valid_crcl() {
        val result = DoseEngine.resolve(request(useRenalContext = true, crCl = null), listOf(rule()))

        assertTrue(result is DoseResolution.NeedsClarification)
    }

    @Test
    fun enabled_hepatic_context_requires_a_child_pugh_class() {
        val result = DoseEngine.resolve(request(useHepaticContext = true, childPugh = null), listOf(rule()))

        assertTrue(result is DoseResolution.NeedsClarification)
    }

    @Test
    fun nonfinite_or_nonpositive_inputs_are_errors() {
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { weight ->
            val result = DoseEngine.resolve(request(weightKg = weight), listOf(weightBasedRule(mgPerKg = 10.0)))
            assertTrue("weight=$weight", result is DoseResolution.Error)
        }
    }

    @Test
    fun implausibly_out_of_range_context_values_are_errors() {
        val excessiveWeight = DoseEngine.resolve(request(weightKg = 501.0), listOf(weightBasedRule(mgPerKg = 10.0)))
        val excessiveCrCl = DoseEngine.resolve(request(crCl = 501.0), listOf(rule()))

        assertTrue(excessiveWeight is DoseResolution.Error)
        assertTrue(excessiveCrCl is DoseResolution.Error)
    }

    @Test
    fun invalid_rule_numbers_are_not_prescribed() {
        val result = DoseEngine.resolve(request(), listOf(rule(perDoseMg = Double.NaN)))

        assertTrue(result is DoseResolution.Error)
        assertNull(result.prescriptionOrNull())
    }

    @Test
    fun display_and_prescription_are_derived_from_the_same_final_dose() {
        val result = DoseEngine.resolve(request(), listOf(rule(perDoseMg = 500.0, frequencyPerDay = 2))) as DoseResolution.Exact

        assertEquals(result.finalDose.display(), result.display)
        assertEquals(result.finalDose.prescription(), result.prescription)
        assertFalse(result.display.contains("500.0 mg"))
    }

    @Test
    fun prescription_is_available_only_for_exact_resolutions() {
        val clarification = DoseEngine.resolve(request(indication = "other", indicationId = 99), listOf(rule()))
        val unsupported = DoseEngine.resolve(request(), emptyList())
        val error = DoseEngine.resolve(request(), listOf(rule(frequencyPerDay = 0)))

        assertNull(clarification.prescriptionOrNull())
        assertNull(unsupported.prescriptionOrNull())
        assertNull(error.prescriptionOrNull())
    }

    @Test
    fun source_rows_with_multiple_exact_candidates_require_clarification() {
        val result = DoseEngine.resolveSourceRows(request(), listOf(sourceRow(), sourceRow()))

        assertTrue(result is DoseResolution.NeedsClarification)
        assertNull(result.prescriptionOrNull())
    }

    @Test
    fun source_row_with_zero_or_malformed_dose_or_frequency_is_not_prescribed() {
        val invalidRows = listOf(
            sourceRow(fixedDoseMg = 0.0),
            sourceRow(frequencyPerDay = 0.0),
            sourceRow(fixedDoseMg = Double.NaN),
            sourceRow(doseUnit = "tablet"),
        )

        invalidRows.forEach { row ->
            val result = DoseEngine.resolveSourceRows(request(), listOf(row))
            assertTrue("$row", result is DoseResolution.Error || result is DoseResolution.Unsupported)
            assertNull(result.prescriptionOrNull())
        }
    }

    @Test
    fun source_row_adjustments_and_all_ceilings_feed_one_final_dose() {
        val result = DoseEngine.resolveSourceRows(
            request(useRenalContext = true, crCl = 25.0),
            listOf(
                sourceRow(
                    fixedDoseMg = 800.0,
                    frequencyPerDay = 2.0,
                    renalMultiplier = 0.5,
                    maxPerDoseMg = 450.0,
                    maxPerDayMg = 700.0,
                )
            )
        ) as DoseResolution.Exact

        assertEquals(350.0, result.finalDose.perDoseMg, 0.001)
        assertEquals(700.0, result.finalDose.perDayMg, 0.001)
        assertEquals(result.finalDose.display(), result.display)
        assertEquals(result.finalDose.prescription(), result.prescription)
    }

    @Test
    fun source_row_adapter_uses_smallest_absolute_and_weight_based_cap() {
        val result = DoseEngine.resolveSourceRows(
            request(weightKg = 20.0),
            listOf(
                sourceRow(
                    fixedDoseMg = 900.0,
                    frequencyPerDay = 2.0,
                    maxPerDoseMg = 700.0,
                    maxPerDayMg = 1_200.0,
                    maxMgPerKgDose = 25.0,
                    maxMgPerKgDay = 40.0,
                )
            )
        ) as DoseResolution.Exact

        assertEquals(400.0, result.finalDose.perDoseMg, 0.001)
        assertEquals(800.0, result.finalDose.perDayMg, 0.001)
    }

    @Test
    fun source_row_adapter_requires_weight_when_any_applicable_cap_is_per_kg() {
        val result = DoseEngine.resolveSourceRows(
            request(weightKg = null),
            listOf(sourceRow(maxPerDoseMg = 500.0, maxMgPerKgDay = 30.0))
        )

        assertTrue(result is DoseResolution.NeedsClarification)
        assertTrue((result as DoseResolution.NeedsClarification).missing.contains("weight"))
        assertNull(result.prescriptionOrNull())
    }

    @Test
    fun stale_dose_completion_cannot_replace_newer_request_or_enable_copy() {
        val first = DoseResolutionUiState.initial(requestKey(weightKg = 70.0))
        val second = first.begin(requestKey(weightKg = 20.0))
        val oldExact = DoseResolution.Exact(FinalDose("Example", 500.0, 2, "PO", 1_000.0))

        val afterStale = second.complete(first.generation, first.request, oldExact)

        assertNull(afterStale.currentResolution)
        assertNull(afterStale.copyablePrescription)
    }

    @Test
    fun editing_any_dose_request_input_immediately_invalidates_exact_result() {
        val originalKey = requestKey(weightKg = 70.0)
        val exact = DoseResolution.Exact(FinalDose("Example", 500.0, 2, "PO", 1_000.0))
        val resolved = DoseResolutionUiState.initial(originalKey)
            .complete(0L, originalKey, exact)

        val edits = listOf(
            requestKey(indicationId = 22),
            requestKey(route = "IV"),
            requestKey(population = "pediatric"),
            requestKey(weightKg = 20.0),
            requestKey(crCl = 50.0),
            requestKey(childPugh = "B"),
        )

        edits.forEach { edited ->
            val state = resolved.begin(edited)
            assertNull("request=$edited", state.currentResolution)
            assertNull("request=$edited", state.copyablePrescription)
        }
    }

    @Test
    fun selected_indication_id_wins_when_display_labels_are_duplicates() {
        val result = DoseEngine.resolveSourceRows(
            request(indicationId = 22),
            listOf(sourceRow(indicationId = 11), sourceRow(indicationId = 22, fixedDoseMg = 250.0))
        ) as DoseResolution.Exact

        assertEquals(250.0, result.finalDose.perDoseMg, 0.001)
    }

    @Test
    fun duplicate_same_id_candidates_require_clarification() {
        val result = DoseEngine.resolveSourceRows(request(indicationId = 11), listOf(sourceRow(), sourceRow()))

        assertTrue(result is DoseResolution.NeedsClarification)
        assertNull(result.prescriptionOrNull())
    }

    @Test
    fun population_specific_rule_requires_explicit_population_selection() {
        val result = DoseEngine.resolveSourceRows(request(patientPopulation = null), listOf(sourceRow(population = "pediatric")))

        assertTrue(result is DoseResolution.NeedsClarification)
    }

    @Test
    fun selected_population_is_part_of_exact_candidate_identity() {
        val result = DoseEngine.resolveSourceRows(
            request(patientPopulation = "pediatric"),
            listOf(sourceRow(population = "adult", fixedDoseMg = 500.0), sourceRow(population = "pediatric", fixedDoseMg = 100.0))
        ) as DoseResolution.Exact

        assertEquals(100.0, result.finalDose.perDoseMg, 0.001)
    }

    @Test
    fun one_explicit_population_neutral_candidate_is_exact_without_population() {
        val result = DoseEngine.resolveSourceRows(request(patientPopulation = null), listOf(sourceRow(population = null)))

        assertTrue(result is DoseResolution.Exact)
    }

    private fun request(
        indication: String? = "pneumonia",
        indicationId: Int? = 11,
        route: String? = "PO",
        weightKg: Double? = 70.0,
        useRenalContext: Boolean = false,
        crCl: Double? = 25.0,
        useHepaticContext: Boolean = false,
        childPugh: String? = "A",
        patientPopulation: String? = null,
    ) = DoseRequest(
        medication = "Example medication",
        indication = indication,
        indicationId = indicationId,
        route = route,
        weightKg = weightKg,
        useRenalContext = useRenalContext,
        crCl = crCl,
        useHepaticContext = useHepaticContext,
        childPugh = childPugh,
        patientPopulation = patientPopulation,
    )

    private fun rule(
        indication: String = "pneumonia",
        route: String = "PO",
        perDoseMg: Double = 500.0,
        frequencyPerDay: Int = 2,
        renalMultiplier: Double? = null,
        maxPerDoseMg: Double? = null,
        maxPerDayMg: Double? = null,
    ) = DoseRule(
        indication = indication,
        indicationId = 11,
        route = route,
        perDoseMg = perDoseMg,
        frequencyPerDay = frequencyPerDay,
        renalMultiplier = renalMultiplier,
        maxPerDoseMg = maxPerDoseMg,
        maxPerDayMg = maxPerDayMg,
    )

    private fun weightBasedRule(mgPerKg: Double) = DoseRule(
        indication = "pneumonia",
        indicationId = 11,
        route = "PO",
        mgPerKg = mgPerKg,
        frequencyPerDay = 2,
    )

    private fun sourceRow(
        indication: String = "pneumonia",
        indicationId: Int = 11,
        route: String = "PO",
        fixedDoseMg: Double? = 500.0,
        frequencyPerDay: Double? = 2.0,
        doseUnit: String = "mg",
        renalMultiplier: Double? = null,
        maxPerDoseMg: Double? = null,
        maxPerDayMg: Double? = null,
        maxMgPerKgDose: Double? = null,
        maxMgPerKgDay: Double? = null,
        population: String? = null,
    ) = DoseRuleSourceRow(
        indication = indication,
        indicationId = indicationId,
        route = route,
        doseUnit = doseUnit,
        fixedDoseMg = fixedDoseMg,
        frequencyPerDay = frequencyPerDay,
        renalMultiplier = renalMultiplier,
        maxPerDoseMg = maxPerDoseMg,
        maxPerDayMg = maxPerDayMg,
        maxMgPerKgDose = maxMgPerKgDose,
        maxMgPerKgDay = maxMgPerKgDay,
        population = population,
    )

    private fun requestKey(
        indicationId: Int? = 11,
        route: String? = "PO",
        population: String? = "adult",
        weightKg: Double? = 70.0,
        crCl: Double? = 25.0,
        childPugh: String? = "A",
    ) = DoseRequestKey(
        indicationId = indicationId,
        route = route,
        patientPopulation = population,
        weightText = weightKg?.toString().orEmpty(),
        renalEnabled = true,
        crClText = crCl?.toString().orEmpty(),
        hepaticEnabled = true,
        childPugh = childPugh,
    )
}
