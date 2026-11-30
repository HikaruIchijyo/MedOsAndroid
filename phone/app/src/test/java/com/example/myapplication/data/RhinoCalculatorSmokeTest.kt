package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end host-JVM smoke test for the imported-calculator path: a synthetic
 * catalog definition is parsed without Android classes, then its own formula is
 * executed by the real Rhino-backed engine and the structured outputs are
 * checked. No medical pack, device, or Android framework is involved.
 */
class RhinoCalculatorSmokeTest {
    @Test
    fun parsed_definition_formula_evaluates_through_real_rhino() {
        val definition = MdCalcDefinitionParser.parse(SMOKE_CATALOG_JSON).single()
        val formula = requireNotNull(definition.formula)

        assertEquals("smoke-score", definition.sourceId)
        assertEquals(listOf("age", "unit"), definition.fields.map { it.id })
        assertTrue("Fixture formula must come from the parsed definition", formula.contains("calc_output.push"))

        val outputs = MdCalcFormulaEngine.evaluate(formula, mapOf("age" to 70.0))

        assertEquals(2, outputs.size)
        assertEquals(ImportedCalculatorOutput("risk", "2", "points", "Risk band"), outputs[0])
        assertEquals(ImportedCalculatorOutput("age", "70", "years", null), outputs[1])
    }

    @Test
    fun parsed_definition_recomputes_when_input_changes() {
        val definition = MdCalcDefinitionParser.parse(SMOKE_CATALOG_JSON).single()
        val formula = requireNotNull(definition.formula)

        assertEquals("0", MdCalcFormulaEngine.evaluate(formula, mapOf("age" to 40.0)).first().value)
    }

    private companion object {
        const val SMOKE_CATALOG_JSON = """
            {
              "calculators": [{
                "id": "smoke-score",
                "title": "Smoke score",
                "inputs": [
                  {"id":"age","label":"Age","type":"number","unit":"years"},
                  {"id":"unit","label":"Unit","type":"select","options":[{"value":"a","label":"A"}]}
                ],
                "formula": "var points = age >= 65 ? 2 : 0; calc_output.push({name:'risk', value:points, value_text:'points', message:'Risk <b>band</b>'}); calc_output.push({name:'age', value:age, value_text:'years'});",
                "equationLogicText": "Two points at 65 years or older."
              }]
            }
        """
    }
}
