package com.medos.mobile.data

/**
 * Sanity harness for the shared calculator catalog. Feeds every spec its own example/reference
 * values, checks known numeric answers, verifies both two-way converters round-trip, and makes
 * sure no patient measurement is ever prefilled. Run with `--calc-selftest` on the desktop target.
 */
object CalcSelfTest {
    fun run(): String {
        val specs = allCalcSpecs()
        require(specs.isNotEmpty()) { "calculator catalog is empty" }

        val failures = mutableListOf<String>()
        fun check(ok: Boolean, message: String) { if (!ok) failures.add(message) }

        specs.forEach { spec ->
            try {
                val values = spec.fields.associate { f ->
                    f.key to when {
                        f.isSelect -> f.options.firstOrNull()?.value
                            ?: error("${spec.title}: select field '${f.key}' has no options")
                        else -> f.example.toDoubleOrNull()
                            ?: if (f.optional) 0.0 else error("${spec.title}: field '${f.key}' has no numeric example")
                    }
                }
                val out = spec.run(values, false)
                if (out == null) failures.add("${spec.title}: no result for example values")
                else if (out.value.isBlank()) failures.add("${spec.title}: blank result value")
            } catch (t: Throwable) {
                failures.add("${spec.title}: threw ${t::class.simpleName}: ${t.message}")
            }
        }

        // No calculator may prefill any field: an untouched form must show no patient values.
        specs.forEach { spec ->
            spec.fields.filter { !it.isSelect && it.default != null }.forEach { f ->
                failures.add("${spec.title}: field '${f.key}' still has a prefilled default")
            }
        }

        // Catalog and runnable list must agree in both directions (eGFR is the only hand-written one).
        val catalog = calculatorCatalog()
        val titles = catalog.map { it.title }
        titles.groupingBy { it }.eachCount().filter { it.value > 1 }.forEach { (title, count) ->
            failures.add("duplicate catalog title '$title' ($count entries)")
        }
        catalog.filterNot { it.title.startsWith("eGFR") }.forEach { c ->
            check(CalcSpec.find(c.title) != null, "catalog entry '${c.title}' does not resolve to a spec")
        }
        specs.forEach { s ->
            check(titles.contains(s.title), "runnable spec '${s.title}' is missing from the catalog")
        }

        // Known numeric answers catch a wrong formula that still returns a non-blank string.
        fun result(title: String, values: Map<String, Double>): String? =
            CalcSpec.find(title)?.run(values, false)?.value
        check(result("BMI", mapOf("weight" to 70.0, "height" to 170.0)) == "24.2", "BMI numeric answer")
        check(
            result("Anion Gap", mapOf("na" to 140.0, "cl" to 104.0, "hco3" to 24.0, "albumin" to 4.0)) == "12.0",
            "albumin-corrected anion gap numeric answer",
        )
        // Without albumin the gap must stay raw — no invented 4.0 patient value.
        check(
            result("Anion Gap", mapOf("na" to 140.0, "cl" to 104.0, "hco3" to 24.0)) == "12.0",
            "anion gap without albumin must not invent one",
        )

        // MDRD needs a real age: age 0 (or NaN/Infinity) made age^-0.203 infinite and fmt(0)
        // rounded that into a huge fabricated GFR. Invalid ages must return no result at all.
        check(
            result("MDRD GFR", mapOf("creatinine" to 1.2, "age" to 0.0, "sex" to 1.0, "black" to 0.0)) == null &&
                result("MDRD GFR", mapOf("creatinine" to 1.2, "age" to -1.0, "sex" to 1.0, "black" to 0.0)) == null,
            "MDRD GFR with non-positive age must return no result",
        )
        check(
            result("MDRD GFR", mapOf("creatinine" to 1.2, "age" to Double.NaN, "sex" to 1.0, "black" to 0.0)) == null &&
                result("MDRD GFR", mapOf("creatinine" to 1.2, "age" to Double.POSITIVE_INFINITY, "sex" to 1.0, "black" to 0.0)) == null,
            "MDRD GFR with non-finite age must return no result",
        )
        check(
            result("MDRD GFR", mapOf("creatinine" to 1.2, "age" to 60.0, "sex" to 1.0, "black" to 0.0)) == "62",
            "MDRD GFR valid age numeric answer",
        )

        // New native/published formulas: numeric answer and the ±2 compensation band.
        check(result("Winter's Formula", mapOf("hco3" to 24.0)) == "36.8", "Winter's formula numeric answer")
        check(
            CalcSpec.find("Winter's Formula")?.run(mapOf("hco3" to 24.0), false)?.label?.contains("34.8–38.8") == true,
            "Winter's formula ±2 range label",
        )
        // Published Glasgow-Blatchford case: urea 3, male Hb 100 g/L 3, SBP 95 1, pulse >100 1,
        // melaena 1, liver disease 2, no heart failure 0 → 11 points.
        check(
            result("Glasgow-Blatchford Score", mapOf(
                "bun" to 3.0, "sex" to 1.0, "hb" to 100.0, "sbp" to 1.0,
                "pulse" to 1.0, "presentation" to 1.0, "liver" to 2.0, "heart" to 0.0,
            )) == "11",
            "Glasgow-Blatchford published case total",
        )

        // Two-way converters: same-to-same is identity and A→B→A returns the original dose.
        fun converter(title: String): CalcSpec = CalcSpec.find(title)
            ?: error("missing converter '$title'")
        fun twoWay(title: String, doseKey: String, dose: Double) {
            val spec = converter(title)
            val fromField = spec.fields.first { it.key == "from" }
            val toField = spec.fields.first { it.key == "to" }
            check(fromField.options.map { it.value }.toSet() == toField.options.map { it.value }.toSet()) {
                "$title: 'from' and 'to' must offer the same options"
            }
            fromField.options.forEach { opt ->
                val same = spec.run(mapOf(doseKey to dose, "from" to opt.value, "to" to opt.value), false)
                check(same?.value?.toDoubleOrNull()?.let { kotlin.math.abs(it - dose) < 0.05 } == true) {
                    "$title: ${opt.value}→${opt.value} should be the original dose, got ${same?.value}"
                }
            }
            val a = fromField.options.first().value
            val b = toField.options.last().value
            val ab = spec.run(mapOf(doseKey to dose, "from" to a, "to" to b), false)?.value?.toDoubleOrNull()
            val back = ab?.let { spec.run(mapOf(doseKey to it, "from" to b, "to" to a), false)?.value?.toDoubleOrNull() }
            check(back != null && kotlin.math.abs(back - dose) < 0.1) {
                "$title: $a→$b→$a should round-trip to $dose, got $back"
            }
        }
        twoWay("Steroid Conversion", "dose", 10.0)
        twoWay("Morphine Milligram Equivalents", "dailyDose", 60.0)
        check(result("Steroid Conversion", mapOf("dose" to 10.0, "from" to 5.0, "to" to 0.75)) == "1.50", "prednisone→dexamethasone")
        check(
            result("Morphine Milligram Equivalents", mapOf("dailyDose" to 60.0, "from" to 1.5, "to" to 4.0)) == "22.5",
            "oxycodone→hydromorphone MME conversion",
        )

        return if (failures.isEmpty())
            "calc self-test OK · ${specs.size} runnable specs · ${catalog.size} catalog entries · " +
                "${specs.groupBy { it.category }.size} categories"
        else "calc self-test FAILED (${failures.size}):\n" + failures.joinToString("\n") { " - $it" }
    }
}
