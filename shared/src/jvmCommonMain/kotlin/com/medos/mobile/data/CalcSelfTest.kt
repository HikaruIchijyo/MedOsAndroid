package com.medos.mobile.data

/**
 * Sanity harness for the shared calculator catalog. Feeds every spec its own example/reference
 * values and checks that it produces a usable result without throwing. Also checks that every
 * catalog entry (except the dedicated eGFR screen) resolves back to a runnable spec and that no
 * two calculators share a route title. Run with `--calc-selftest` on the desktop target.
 */
object CalcSelfTest {
    fun run(): String {
        val specs = allCalcSpecs()
        require(specs.isNotEmpty()) { "calculator catalog is empty" }

        val failures = mutableListOf<String>()
        specs.forEach { spec ->
            try {
                val values = spec.fields.associate { f ->
                    f.key to when {
                        f.isSelect -> f.options.firstOrNull()?.value
                            ?: error("${spec.title}: select field '${f.key}' has no options")
                        else -> f.example.toDoubleOrNull()
                            ?: f.default
                            ?: if (f.optional) 0.0 else error("${spec.title}: field '${f.key}' has no example/default")
                    }
                }
                val out = spec.run(values, false)
                if (out == null) failures.add("${spec.title}: no result for example values")
                else if (out.value.isBlank()) failures.add("${spec.title}: blank result value")
            } catch (t: Throwable) {
                failures.add("${spec.title}: threw ${t::class.simpleName}: ${t.message}")
            }
        }

        val catalog = calculatorCatalog()
        val titles = catalog.map { it.title }
        titles.groupingBy { it }.eachCount().filter { it.value > 1 }.forEach { (title, count) ->
            failures.add("duplicate catalog title '$title' ($count entries)")
        }
        catalog.filterNot { it.title.startsWith("eGFR") }.forEach { c ->
            if (CalcSpec.find(c.title) == null) failures.add("catalog entry '${c.title}' does not resolve to a spec")
        }

        return if (failures.isEmpty())
            "calc self-test OK · ${specs.size} runnable specs · ${catalog.size} catalog entries · " +
                "${specs.groupBy { it.category }.size} categories"
        else "calc self-test FAILED (${failures.size}):\n" + failures.joinToString("\n") { " - $it" }
    }
}
