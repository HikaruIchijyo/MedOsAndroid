package com.medos.mobile.data

enum class Source(val label: String) { UpToDate("UpToDate"), Drugs("Drugs"), Calculators("Calculators"), QBank("QBank"), Glossary("Glossary") }
data class ContentItem(val title: String, val source: Source, val kind: String, val summary: String = "", val facts: List<String> = emptyList())

enum class CalcCategory(val label: String) { BodyMetrics("Body metrics"), Renal("Renal"), AcidBase("Acid-base") }
data class Calculator(val title: String, val subtitle: String, val category: CalcCategory)

enum class ClinicalSource(val short: String, val title: String) {
    UTD("UTD", "UpToDate"), AB("AB", "AMBOSS"), UW("UW", "UWorld"), Drugs("Drugs", "Drug reference")
}

data class Module(val name: String, val desc: String, val sizeMb: Float, val meta: String?, val installed: Boolean, val primaryAction: String? = null)

enum class LogLevel(val label: String) { Info("Info"), Warn("Warn"), Error("Error") }
data class LogEntry(val time: String, val level: LogLevel, val tag: String, val message: String)

/** One open topic in the tab switcher (phone sheet and desktop top tabs). */
data class OpenTopic(val id: String, val title: String, val source: String, val route: String)

data class NoteEntry(val source: String, val text: String)
data class CalcHistory(val value: Int, val stage: String, val meta: String, val whenText: String)

// ───────── Q-Bank ─────────
enum class Step(val label: String, val blurb: String) {
    Step1("Step 1", "Basic science"), Step2("Step 2 CK", "Clinical knowledge"), Step3("Step 3", "Patient management")
}
/** [toneIndex] indexes Med.extras.all so every provider keeps its own colour. */
data class QProvider(val id: String, val name: String, val tag: String, val toneIndex: Int)
data class QBank(val provider: QProvider, val step: Step, val total: Int, val used: Int, val correct: Int, val subjects: List<QSubject>) {
    val unused get() = total - used
    val percent get() = if (used == 0) 0 else correct * 100 / used
    val progress get() = if (total == 0) 0f else used.toFloat() / total
}
data class QSubject(val name: String, val questions: Int, val percent: Int, val progress: Float)

/** Replace with real repositories. UI only depends on these shapes. */
object SampleData {
    val recents = listOf(
        ContentItem("Patient education: H. pylori tests (The Basics)", Source.UpToDate, "Topic"),
        ContentItem("Patient education: H. pylori infection (The Basics)", Source.UpToDate, "Topic"),
        ContentItem("Causes of vitamin D deficiency and resistance", Source.UpToDate, "Topic"),
        ContentItem("Meropenem", Source.Drugs, "Reference"),
    )
    val calculators = listOf(
        Calculator("BMI", "Body mass index: weight (kg) / height² (m²)", CalcCategory.BodyMetrics),
        Calculator("Ideal Body Weight", "Devine formula for adult drug dosing", CalcCategory.BodyMetrics),
        Calculator("Body Surface Area", "Mosteller formula for chemotherapy and paediatric dosing", CalcCategory.BodyMetrics),
        Calculator("eGFR (CKD-EPI)", "CKD-EPI equations using creatinine or cystatin C", CalcCategory.Renal),
        Calculator("Creatinine Clearance", "Cockcroft-Gault for drug dose adjustment", CalcCategory.Renal),
        Calculator("Anion Gap", "Na⁺ − (Cl⁻ + HCO₃⁻) with albumin correction", CalcCategory.AcidBase),
    )
    val modules = listOf(
        Module("Drug Reference", "Monographs, dosing, interactions, boxed warnings", 201.0f, "2,663 drugs", true, "Open"),
        Module("Glossary", "Abbreviations and definitions", 11.6f, null, true),
        Module("Diseases", "Clinical conditions and guidelines", 3.0f, null, true),
        Module("Library", "Books and PDFs", 126.8f, null, true, "Add books"),
        Module("Reference", "Term lookups, abbreviations and definitions", 108.7f, null, true),
        Module("Pharmacology Atlas", "Mechanisms, drug classes and pathways", 88.0f, null, false),
    )
    val logs = listOf(
        LogEntry("21:46:12", LogLevel.Info, "Search", "Index ready · 4,812 topics"),
        LogEntry("21:45:58", LogLevel.Info, "Modules", "Drug Reference opened"),
        LogEntry("21:44:30", LogLevel.Warn, "Library", "2 books skipped (unsupported format)"),
        LogEntry("21:42:07", LogLevel.Error, "Import", "content-pack.zip: checksum mismatch"),
        LogEntry("21:40:19", LogLevel.Info, "Modules", "Glossary installed (11.6 MB)"),
        LogEntry("21:38:02", LogLevel.Warn, "Storage", "Free space below 15%"),
        LogEntry("21:35:44", LogLevel.Info, "App", "Cold start 412 ms"),
    )
    val specialties = listOf(
        "Allergy and Immunology", "Anesthesiology", "Calculators", "Cardiovascular Medicine", "Dermatology",
        "Drug Information", "Emergency Medicine (Adult and Pediatric)", "Endocrinology and Diabetes",
        "Family Medicine and General Practice", "Gastroenterology and Hepatology",
    )
    val searchable: List<ContentItem> = listOf(
        ContentItem("Hyponatremia", Source.UpToDate, "Topic", "Serum sodium below 135 mmol/L. Assess volume status and osmolality first; correction speed depends on symptoms and tempo of onset.", listOf("Na < 135 mmol/L", "Most common electrolyte disorder")),
        ContentItem("Treatment of hyponatremia", Source.UpToDate, "Topic", "Hypertonic saline for severe symptoms; limit correction to avoid osmotic demyelination."),
        ContentItem("Meropenem", Source.Drugs, "Reference", "Carbapenem antibiotic. Renal dose adjustment below CrCl 50 mL/min."),
    ) + recents +
        calculators.map { ContentItem(it.title, Source.Calculators, it.category.label, it.subtitle) } +
        specialties.map { ContentItem(it, Source.UpToDate, "Specialty") }

    // Q-Bank catalogue (demo numbers)
    val providers = listOf(
        QProvider("amboss", "AMBOSS", "Library-linked", 0),
        QProvider("uworld", "UWorld", "Gold standard", 5),
        QProvider("mehlman", "Mehlman", "High-yield", 3),
        QProvider("kaplan", "Kaplan", "Full length", 1),
        QProvider("nbme", "NBME", "Self-assessment", 2),
        QProvider("rx", "USMLE-Rx", "Flash + Q", 4),
    )
    private fun subs(vararg s: Triple<String, Int, Int>) = s.map { QSubject(it.first, it.second, it.third, (it.third / 100f)) }
    val qbanks: List<QBank> = run {
        fun p(id: String) = providers.first { it.id == id }
        val s1 = subs(Triple("Cardiology", 312, 80), Triple("Nephrology", 204, 71), Triple("Endocrinology", 188, 66), Triple("Pharmacology", 260, 64))
        val s2 = subs(Triple("Internal medicine", 540, 74), Triple("Surgery", 330, 68), Triple("Pediatrics", 280, 72), Triple("OB/GYN", 240, 65))
        val s3 = subs(Triple("Biostatistics", 120, 77), Triple("Ethics", 160, 82), Triple("Management", 210, 69), Triple("CCS cases", 60, 58))
        listOf(
            QBank(p("amboss"), Step.Step1, 2800, 1284, 922, s1), QBank(p("amboss"), Step.Step2, 3200, 640, 454, s2), QBank(p("amboss"), Step.Step3, 1500, 90, 62, s3),
            QBank(p("uworld"), Step.Step1, 3900, 2210, 1480, s1), QBank(p("uworld"), Step.Step2, 3500, 420, 298, s2), QBank(p("uworld"), Step.Step3, 1700, 0, 0, s3),
            QBank(p("mehlman"), Step.Step1, 1200, 380, 262, s1), QBank(p("mehlman"), Step.Step2, 1400, 0, 0, s2),
            QBank(p("kaplan"), Step.Step1, 2000, 150, 96, s1), QBank(p("kaplan"), Step.Step2, 2200, 0, 0, s2), QBank(p("kaplan"), Step.Step3, 900, 0, 0, s3),
            QBank(p("nbme"), Step.Step1, 800, 200, 150, s1), QBank(p("nbme"), Step.Step2, 700, 0, 0, s2),
            QBank(p("rx"), Step.Step1, 2500, 60, 41, s1), QBank(p("rx"), Step.Step2, 1800, 0, 0, s2),
        )
    }
}
