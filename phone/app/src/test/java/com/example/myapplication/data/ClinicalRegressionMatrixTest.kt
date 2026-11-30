package com.example.myapplication.data

import com.example.myapplication.ui.AclsCadence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Small cross-feature safety matrix run by the release verification entry point. */
class ClinicalRegressionMatrixTest {
    @Test
    fun blank_high_risk_scores_never_emit_a_result() {
        listOf("apache2", "news2").forEach { id ->
            val calculator = CalculatorRegistry.allCalculators.single { it.id == id }

            val evaluation = ClinicalToolEvaluator.evaluate(
                calculator = calculator,
                answers = emptyMap(),
                visibleFieldIds = calculator.fields.mapTo(linkedSetOf()) { it.id },
            )

            assertTrue("$id must require explicit clinical inputs", evaluation is ToolEvaluation.Incomplete)
        }
    }

    @Test
    fun valid_bmi_inputs_emit_the_hand_checked_result() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "bmi" }

        val evaluation = ClinicalToolEvaluator.evaluate(
            calculator = calculator,
            answers = mapOf(
                "weight" to CalcAnswer.Number(70.0),
                "height" to CalcAnswer.Number(175.0),
            ),
            visibleFieldIds = setOf("weight", "height"),
        ) as ToolEvaluation.Ready

        assertEquals("22.9", evaluation.result.displayValue)
        assertEquals("bmi", evaluation.result.provenance.toolId)
    }

    @Test
    fun stroke_risk_form_cannot_represent_mutually_impossible_age_bands() {
        val calculator = CalculatorRegistry.allCalculators.single { it.id == "cha2ds2vasc" }
        val ageFields = calculator.fields.filter { it.id.startsWith("age") }

        assertEquals(listOf("age"), ageFields.map { it.id })
        assertFalse(calculator.fields.any { it.id == "age65" || it.id == "age75" })
        assertEquals("1", calculator.compute(mapOf("age" to 70.0)).value)
        assertEquals("2", calculator.compute(mapOf("age" to 75.0)).value)
    }

    @Test
    fun fallback_drug_indication_never_becomes_a_copyable_prescription() {
        val result = DoseEngine.resolve(
            request = doseRequest(indication = "meningitis", indicationId = 99),
            rules = listOf(doseRule(indication = "pneumonia", indicationId = 11)),
        )

        assertTrue(result is DoseResolution.NeedsClarification)
        assertNull(result.prescriptionOrNull())
    }

    @Test
    fun renal_adjustment_uses_one_final_dose_for_value_display_and_prescription() {
        val result = DoseEngine.resolve(
            request = doseRequest(crCl = 25.0),
            rules = listOf(doseRule(perDoseMg = 500.0, renalMultiplier = 0.5)),
        ) as DoseResolution.Exact

        assertEquals(250.0, result.finalDose.perDoseMg, 0.001)
        assertEquals(result.finalDose.display(), result.display)
        assertEquals(result.finalDose.prescription(), result.prescription)
    }

    @Test
    fun adult_and_two_rescuer_pediatric_bag_mask_cadences_remain_distinct() {
        val adult = AclsCadence.forContext(
            mode = PatientMode.ADULT,
            advancedAirway = false,
            rescuerContext = AclsRescuerContext.TWO_RESCUERS,
        )
        val pediatric = AclsCadence.forContext(
            mode = PatientMode.PEDIATRIC,
            advancedAirway = false,
            rescuerContext = AclsRescuerContext.TWO_RESCUERS,
        )

        assertEquals(30, adult.compressionsPerCycle)
        assertEquals(2, adult.breathsPerCycle)
        assertEquals(15, pediatric.compressionsPerCycle)
        assertEquals(2, pediatric.breathsPerCycle)
    }

    @Test
    fun rosc_is_terminal_and_rejects_later_clinical_mutation() {
        val algorithm = AclsAlgorithms.byId("cardiac-arrest")!!
        val running = AclsEngine.start(algorithm, nowElapsedMs = 0L, nowWallMs = 100_000L)

        val rosc = AclsEngine.dispatch(running, algorithm, AclsCommand.Rosc, 9_000L, 109_000L)
        val lateRhythm = AclsEngine.dispatch(
            rosc.session,
            algorithm,
            AclsCommand.RhythmCheck("VF"),
            10_000L,
            110_000L,
        )

        assertTrue(rosc.accepted)
        assertEquals(Outcome.ROSC, rosc.session.outcome)
        assertEquals(109_000L, rosc.session.endedAt)
        assertFalse(lateRhythm.accepted)
        assertSame(rosc.session, lateRhythm.session)
    }

    @Test
    fun stale_reader_completion_cannot_replace_the_latest_topic() {
        val coordinator = ReaderLoadCoordinator()
        val stale = coordinator.begin(ReaderRequest(ReaderSource.UTD, "old"))
        val latest = coordinator.begin(ReaderRequest(ReaderSource.UTD, "new"))

        coordinator.complete(stale, readerDocument("old"))
        assertEquals("new", (coordinator.state as ReaderLoadState.Loading).request.id)

        coordinator.complete(latest, readerDocument("new"))
        assertEquals("new", (coordinator.state as ReaderLoadState.Content).document.id)
    }

    @Test
    fun exact_topic_identity_opens_the_matching_installed_reader() {
        val resolver = topicResolver(
            topicCandidate(ReaderSource.AMBOSS, "a1", "Acute pancreatitis", cui = "C0001339"),
        )

        val result = resolver.resolve(
            TopicIdentity("Acute pancreatitis", "C0001339"),
            ReaderSource.AMBOSS,
        ) as TopicResolution.Exact

        assertEquals("a1", result.candidate.id)
    }

    @Test
    fun ambiguous_topic_identity_returns_ranked_choices_instead_of_guessing() {
        val resolver = topicResolver(
            topicCandidate(ReaderSource.AMBOSS, "a1", "Acute kidney injury"),
            topicCandidate(ReaderSource.AMBOSS, "a2", "Acute kidney injury in pregnancy"),
            topicCandidate(ReaderSource.AMBOSS, "a3", "Kidney injury biomarkers"),
        )

        val result = resolver.resolve(
            TopicIdentity("acute kidney injury pregnancy", null),
            ReaderSource.AMBOSS,
        ) as TopicResolution.Candidates

        assertEquals("a2", result.items.first().id)
        assertTrue(result.items.size > 1)
    }

    @Test
    fun multi_token_search_queries_only_installed_sources() {
        val requests = mutableListOf<BackendSearchRequest>()
        val coordinator = SearchCoordinator(
            backend = SearchBackend { request ->
                requests += request
                listOf(
                    SearchCandidate(
                        SearchResult(
                            id = "stroke",
                            title = "Acute ischemic stroke",
                            previewText = "",
                            source = request.source,
                        ),
                    ),
                )
            },
            availability = SearchAvailabilityProvider { setOf(SearchSource.AMBOSS) },
        )

        val response = coordinator.search(
            SearchRequest(
                query = "acute ischemic",
                sources = setOf(SearchSource.AMBOSS, SearchSource.UTD),
            ),
        )

        assertEquals(listOf(SearchSource.AMBOSS), requests.map { it.source })
        assertEquals("acute* AND ischemic*", requests.single().matchExpression)
        assertEquals(listOf("stroke"), response.flat.map { it.id })
        assertEquals(setOf(SearchSource.UTD), response.diagnostics.unavailableSources)
    }

    @Test
    fun one_edit_medication_typo_has_a_visible_opt_in_correction() {
        val correction = MedicalQueryNormalizer(lexicon = setOf("metoprolol"))
            .correction("metoprololx")

        assertEquals(SearchCorrection("metoprololx", "metoprolol"), correction)
    }

    @Test
    fun first_aid_hit_is_gated_by_its_exact_referenced_pdf() {
        val row = FirstAidIndexRow(
            headingId = "pneumonia",
            edition = "2026",
            bookId = "missing.pdf",
            page = 10,
            pageEnd = 10,
            coordinates = null,
            title = "Pneumonia",
            hierarchy = "Pulmonary",
            bodyText = "",
            keywords = "",
            bm25 = 0.0,
        )
        val index = object : FirstAidIndexDataSource {
            override fun activeEdition(): String = "2026"
            override fun searchRows(
                query: NormalizedQuery,
                candidateLimit: Int,
                requireAllTokens: Boolean,
            ) = FirstAidIndexRead(listOf(row), FirstAidAvailability.READY)

            override fun rowByHeadingId(headingId: String, edition: String?) =
                FirstAidIndexRead(listOf(row), FirstAidAvailability.READY)
        }
        val repository = FirstAidRepository(
            index = index,
            pdfs = FirstAidPdfResolver { bookId ->
                if (bookId == "unrelated.pdf") InstalledFirstAidPdf("/packs/unrelated.pdf", 900) else null
            },
        )

        val response = repository.search("pneumonia", 10)

        assertTrue(response.hits.isEmpty())
        assertEquals(FirstAidAvailability.PDF_MISSING, response.diagnostics.availability)
        assertEquals(1, response.diagnostics.skippedMissingPdf)
    }

    private fun doseRequest(
        indication: String = "pneumonia",
        indicationId: Int = 11,
        crCl: Double = 25.0,
    ) = DoseRequest(
        medication = "Example medication",
        indication = indication,
        indicationId = indicationId,
        route = "PO",
        weightKg = 70.0,
        crCl = crCl,
    )

    private fun doseRule(
        indication: String = "pneumonia",
        indicationId: Int = 11,
        perDoseMg: Double = 500.0,
        renalMultiplier: Double? = null,
    ) = DoseRule(
        indication = indication,
        indicationId = indicationId,
        route = "PO",
        perDoseMg = perDoseMg,
        frequencyPerDay = 2,
        renalMultiplier = renalMultiplier,
    )

    private fun readerDocument(id: String) = ReaderDocument(
        id = id,
        title = "Title $id",
        html = "<p>$id</p>",
        outline = emptyList(),
        baseUrl = "file:///reader/",
        source = ReaderSource.UTD,
    )

    private fun topicResolver(vararg candidates: TopicCandidate): TopicResolver = TopicResolver(
        repository = TopicRepository { target, _ -> candidates.filter { it.source == target } },
        installedSources = candidates.mapTo(linkedSetOf()) { it.source },
    )

    private fun topicCandidate(
        source: ReaderSource,
        id: String,
        title: String,
        cui: String? = null,
    ) = TopicCandidate(source = source, id = id, title = title, cui = cui)
}
