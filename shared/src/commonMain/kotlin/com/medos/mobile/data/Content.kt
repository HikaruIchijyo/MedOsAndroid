package com.medos.mobile.data

/** Placeholder content for the new screens. TODO(agent): replace with repositories. */
object Content {
    data class Book(val title: String, val meta: String, val progress: Float)
    data class Subject(val name: String, val meta: String, val progress: Float)
    val books = listOf(
        Book("First Aid 2024", "Page 142 of 712", 0.20f), Book("Harrison Principles", "Page 88 of 3,402", 0.03f),
        Book("Robbins Pathology", "Not started", 0f), Book("Clinical Guidelines", "PDF · 126 pages", 0.55f),
    )
    val subjects = listOf(
        Subject("Cardiology", "312 questions · 80% correct", 0.68f), Subject("Nephrology", "204 questions · 71% correct", 0.42f),
        Subject("Endocrinology", "188 questions · 66% correct", 0.30f), Subject("Pharmacology", "260 questions · 64% correct", 0.22f),
    )
    val diseases = listOf(
        "Acute kidney injury" to "Nephrology", "Acute pancreatitis" to "Gastroenterology", "Anemia, iron deficiency" to "Hematology",
        "Asthma" to "Pulmonology", "Atrial fibrillation" to "Cardiology", "Chronic kidney disease" to "Nephrology",
    )
    val glossary = listOf(
        "ABG" to "Arterial blood gas", "ACE" to "Angiotensin-converting enzyme", "AKI" to "Acute kidney injury", "ALT" to "Alanine aminotransferase",
        "BMI" to "Body mass index", "BUN" to "Blood urea nitrogen", "CKD" to "Chronic kidney disease", "CrCl" to "Creatinine clearance",
    )
    val drugs = listOf("Meropenem" to "Carbapenem", "Paracetamol" to "Analgesic", "Hydroxychloroquine" to "Antimalarial", "Amoxicillin" to "Penicillin")
}
