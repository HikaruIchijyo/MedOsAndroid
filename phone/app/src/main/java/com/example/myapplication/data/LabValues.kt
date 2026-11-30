package com.example.myapplication.data

data class LabValue(
    val category: String,
    val name: String,
    val range: String,
    val unit: String
)

object LabValuesRegistry {
    val allValues = listOf(
        // Blood Gas
        LabValue("Blood Gas", "pH", "7.35 – 7.45", ""),
        LabValue("Blood Gas", "pCO₂", "35 – 45", "mmHg"),
        LabValue("Blood Gas", "pO₂", "80 – 100", "mmHg"),
        LabValue("Blood Gas", "HCO₃⁻", "22 – 28", "mEq/L"),
        
        // Electrolytes
        LabValue("Electrolytes", "Sodium", "135 – 145", "mEq/L"),
        LabValue("Electrolytes", "Potassium", "3.5 – 5.0", "mEq/L"),
        LabValue("Electrolytes", "Chloride", "98 – 107", "mEq/L"),
        LabValue("Electrolytes", "Bicarbonate", "22 – 29", "mEq/L"),
        LabValue("Electrolytes", "Calcium", "8.5 – 10.5", "mg/dL"),
        LabValue("Electrolytes", "Magnesium", "1.5 – 2.5", "mEq/L"),
        LabValue("Electrolytes", "Phosphate", "2.5 – 4.5", "mg/dL"),
        
        // Renal / Metabolic
        LabValue("Renal", "BUN", "7 – 20", "mg/dL"),
        LabValue("Renal", "Creatinine (male)", "0.7 – 1.3", "mg/dL"),
        LabValue("Renal", "Creatinine (female)", "0.6 – 1.1", "mg/dL"),
        LabValue("Metabolic", "Glucose (fasting)", "70 – 100", "mg/dL"),
        LabValue("Metabolic", "HbA1c", "< 5.7", "%"),
        
        // Hematology
        LabValue("Hematology", "Hemoglobin (male)", "13.5 – 17.5", "g/dL"),
        LabValue("Hematology", "Hemoglobin (female)", "12.0 – 15.5", "g/dL"),
        LabValue("Hematology", "Hematocrit (male)", "41% – 50%", ""),
        LabValue("Hematology", "Hematocrit (female)", "36% – 44%", ""),
        LabValue("Hematology", "WBC count", "4,500 – 11,000", "/µL"),
        LabValue("Hematology", "Platelet count", "150,000 – 450,000", "/µL"),
        
        // Liver
        LabValue("Liver", "Albumin", "3.5 – 5.0", "g/dL"),
        LabValue("Liver", "Bilirubin (total)", "0.1 – 1.2", "mg/dL"),
        LabValue("Liver", "AST", "10 – 40", "U/L"),
        LabValue("Liver", "ALT", "7 – 56", "U/L"),
        LabValue("Liver", "Alkaline Phosphatase", "44 – 147", "U/L")
    )
}
