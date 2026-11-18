package com.medos.mobile.data

/**
 * Desktop stand-in for the Phase 2 pilot. Mobile is the pilot target; desktop is not being
 * shipped yet, so it serves the same seed content from memory. Phase 7 will switch this to the
 * shared on-disk repository without touching any UI code.
 */
class DesktopPilotRepository : PilotRepository {
    private val glossary = listOf(
        GlossaryEntry("ABG", "Arterial blood gas — measures pH, PaO2, PaCO2 and HCO3 to assess acid–base status and oxygenation."),
        GlossaryEntry("ACE", "Angiotensin-converting enzyme — converts angiotensin I to II; ACE inhibitors block this step."),
        GlossaryEntry("AKI", "Acute kidney injury — abrupt rise in creatinine or fall in urine output over hours to days."),
        GlossaryEntry("ALT", "Alanine aminotransferase — hepatocellular enzyme elevated in liver injury."),
        GlossaryEntry("BMI", "Body mass index — weight (kg) divided by height squared (m2)."),
        GlossaryEntry("BUN", "Blood urea nitrogen — urea marker affected by hydration, renal function and GI bleeding."),
        GlossaryEntry("CKD", "Chronic kidney disease — reduced GFR or markers of kidney damage for more than 3 months."),
        GlossaryEntry("CrCl", "Creatinine clearance — estimate of GFR, commonly by the Cockcroft–Gault equation."),
        GlossaryEntry("eGFR", "Estimated glomerular filtration rate — CKD-EPI equation using creatinine."),
        GlossaryEntry("Na", "Sodium — major extracellular cation; serum level guides osmolality and neurologic symptoms."),
        GlossaryEntry("SIADH", "Syndrome of inappropriate antidiuretic hormone secretion — euvolemic hypotonic hyponatremia."),
        GlossaryEntry("TSH", "Thyroid-stimulating hormone — pituitary marker of thyroid function."),
    )

    private val document = ReaderDocument(
        id = "hyponatremia",
        title = "Hyponatremia: Evaluation of adults",
        subtitle = "Endocrinology · UpToDate",
        sections = listOf(
            ReaderSection("Overview", "Hyponatremia is defined as a serum sodium concentration below 135 mmol/L. It is the most common electrolyte disorder in hospitalized patients."),
            ReaderSection("Initial assessment", "Confirm true hypotonic hyponatremia with serum osmolality, then assess volume status and urine studies to narrow the cause."),
            ReaderSection("Severity", "Symptoms and the tempo of onset guide how quickly sodium should be corrected."),
            ReaderSection("Treatment", "Severe symptoms call for hypertonic saline. Limit correction to avoid osmotic demyelination, and recheck sodium frequently."),
        ),
    )

    override fun glossaryCount(): Int = glossary.size

    override fun searchGlossary(query: String): List<GlossaryEntry> {
        val q = query.trim()
        if (q.isEmpty()) return glossary
        return glossary.filter { it.term.contains(q, true) || it.definition.contains(q, true) }
    }

    override fun document(id: String): ReaderDocument? = if (id == document.id) document else null

    override fun allDocuments(): List<ReaderDocument> = listOf(document)

    // The real drug module is a downloadable pack planned for Phase 8 (other platforms).
    override fun realDrugs(): List<RealDrug> = emptyList()

    override fun search(query: String): List<PilotSearchHit> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        return glossary.filter { it.term.contains(q, true) || it.definition.contains(q, true) }
            .map { PilotSearchHit(it.term, "Glossary", it.definition, Source.Glossary, "glossary") }
    }

    // The MKSAP question pack ships with the Android app; other platforms get it in Phase 8.
    override fun quizSubjects(): List<QuizSubject> = emptyList()

    override fun quizQuestions(subjectId: Int): List<QuizQuestion> = emptyList()

    override fun dataStatus(): DataStatus = DataStatus("desktop-in-memory", emptyList(), emptyMap(), emptyList())
}
