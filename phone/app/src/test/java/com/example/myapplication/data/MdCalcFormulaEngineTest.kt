package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MdCalcFormulaEngineTest {
    @Test
    fun structured_inputs_and_details_are_preserved() {
        val definition = MdCalcDefinitionParser.parse(mdCalcFixtureJson()).single()

        assertEquals("10514", definition.sourceId)
        assertTrue(definition.fields.isNotEmpty())
        assertEquals("Use only for the stated population.", definition.details.whenToUseText)
        assertEquals("Primary citation", definition.references.first().text)
        assertEquals("age >= 65 ? 2 : 0", definition.formula)
        assertEquals("Age contributes two points at 65 years.", definition.equationLogicText)
    }

    @Test
    fun unstructured_local_details_are_preserved_as_raw_text() {
        val definition = MdCalcDefinitionParser.parse(
            """{"id":"raw","details":"Local details that must remain visible."}"""
        ).single()

        assertEquals("Local details that must remain visible.", definition.details.rawText)
    }

    @Test
    fun imported_display_text_is_readable_when_parsed() {
        val definition = MdCalcDefinitionParser.parse(
            """
            {
              "id":"html",
              "title":"<p>Risk <b>score</b></p>",
              "inputs":[{"id":"age","label":"<p>Age&nbsp;in years</p>","type":"number","options":[{"value":"1","label":"<strong>Yes</strong>"}]}],
              "formula":"age >= 65 ? 2 : 0",
              "equationLogicText":"<p>Age &ge; 65<br>adds two points.</p>",
              "details":{"whenToUseText":"<p>Use with <em>adults</em>.</p>","notesText":"<ul><li>One</li><li>Two</li></ul>","text":"<p>&amp; raw details</p>"},
              "references":[{"text":"<p>Citation &amp; source</p>"}]
            }
            """.trimIndent()
        ).single()

        assertEquals("Risk score", definition.title)
        assertEquals("Age in years", definition.fields.single().label)
        assertEquals("Yes", definition.fields.single().options.single().label)
        assertEquals("Age ≥ 65\nadds two points.", definition.equationLogicText)
        assertEquals("Use with adults.", definition.details.whenToUseText)
        assertEquals("• One\n• Two", definition.details.notesText)
        assertEquals("& raw details", definition.details.rawText)
        assertEquals("Citation & source", definition.references.single().text)
    }

    @Test
    fun formula_returns_multiple_named_outputs_and_messages() {
        val formula = """
            var score = age >= 65 ? 2 : 0;
            calc_output.push({name:'score', value:score, value_text:'points', message:'Risk <b>score</b>'});
            calc_output.push({name:'age', value:age, value_text:'years', message:'Entered age'});
        """.trimIndent()

        val outputs = MdCalcFormulaEngine.evaluate(formula, mapOf("age" to 70.0))

        assertEquals(listOf("2", "70"), outputs.map { it.value })
        assertEquals(listOf("Risk score", "Entered age"), outputs.map { it.message })
        assertEquals(listOf("score", "age"), outputs.map { it.name })
    }

    @Test
    fun formula_cannot_access_java_classes_or_network_objects() {
        listOf("java", "Packages", "Runtime", "ClassLoader", "fetch", "WebView", "socket").forEach { token ->
            assertFormulaRejectedWith("blocked class or network access") {
                MdCalcFormulaEngine.evaluate("$token;", emptyMap())
            }
        }
    }

    @Test
    fun non_finite_input_is_rejected_before_formula_execution() {
        assertFormulaRejected {
            MdCalcFormulaEngine.evaluate("calc_output.push({name:'x', value:x});", mapOf("x" to Double.NaN))
        }
    }

    @Test
    fun malformed_output_entry_rejects_the_whole_formula() {
        assertFormulaRejected {
            MdCalcFormulaEngine.evaluate(
                """
                    calc_output.push({name:'valid', value:1});
                    calc_output.push({name:'broken'});
                """.trimIndent(),
                emptyMap(),
            )
        }
    }

    @Test
    fun nonfinite_output_rejects_the_whole_formula() {
        assertFormulaRejected {
            MdCalcFormulaEngine.evaluate("calc_output.push({name:'broken', value:NaN});", emptyMap())
        }
    }

    @Test(timeout = 2_000)
    fun infinite_loop_is_rejected_by_fixed_execution_budget() {
        assertFormulaRejected {
            MdCalcFormulaEngine.evaluate("while (true) {}", emptyMap())
        }
    }

    @Test
    fun each_evaluation_has_a_fresh_scope() {
        MdCalcFormulaEngine.evaluate("var leaked = 7; calc_output.push({name:'ok', value:leaked});", emptyMap())

        assertFormulaRejected {
            MdCalcFormulaEngine.evaluate("calc_output.push({name:'leaked', value:leaked});", emptyMap())
        }
    }

    @Test
    fun unsigned_native_array_length_is_rejected_before_integer_conversion() {
        assertFormulaRejected {
            MdCalcFormulaEngine.evaluate("calc_output.length = 4294967295;", emptyMap())
        }
    }

    @Test
    fun excessive_int_sized_output_is_rejected_before_partial_reading() {
        val formula = (0..64).joinToString("\n") { index ->
            "calc_output.push({name:'result$index', value:$index});"
        }
        assertFormulaRejectedWith("too many") {
            MdCalcFormulaEngine.evaluate(formula, emptyMap())
        }
    }

    @Test
    fun formula_source_and_input_count_are_bounded() {
        assertFormulaRejected {
            MdCalcFormulaEngine.evaluate(" ".repeat(40_000), emptyMap())
        }
        assertFormulaRejected {
            MdCalcFormulaEngine.evaluate(
                "calc_output.push({name:'x', value:1});",
                (0..128).associate { "input$it" to it.toDouble() },
            )
        }
    }

    @Test(timeout = 5_000)
    fun source_limit_sized_left_associative_expression_is_safely_rejected() {
        val formula = List(16_384) { "1" }.joinToString("+") + ";"

        assertFormulaRejected {
            MdCalcFormulaEngine.evaluate(formula, emptyMap())
        }
    }

    @Test(timeout = 5_000)
    fun deeply_nested_expression_is_safely_rejected() {
        val formula = "(".repeat(12_000) + "1" + ")".repeat(12_000)

        assertFormulaRejected {
            MdCalcFormulaEngine.evaluate(formula, emptyMap())
        }
    }

    @Test
    fun output_name_value_unit_and_message_lengths_are_bounded() {
        listOf(
            "calc_output.push({name:'${"n".repeat(257)}', value:1});",
            "calc_output.push({name:'x', value:'${"v".repeat(1025)}'});",
            "calc_output.push({name:'x', value:1, value_text:'${"u".repeat(257)}'});",
            "calc_output.push({name:'x', value:1, message:'${"m".repeat(2049)}'});",
        ).forEach { formula -> assertFormulaRejected { MdCalcFormulaEngine.evaluate(formula, emptyMap()) } }
    }

    @Test
    fun native_allocation_primitives_are_rejected_before_execution() {
        listOf(
            "new Array(1000)",
            "Array(1000)",
            "'x'.repeat(1000)",
            "[1,2].join('')",
            "String.fromCharCode(65)",
            "eval('1+1')",
            "Function('return 1')()",
        ).forEach { formula ->
            assertFormulaRejectedWith("allocation") { MdCalcFormulaEngine.evaluate("$formula;", emptyMap()) }
        }
    }

    @Test
    fun computed_string_and_array_allocation_methods_are_unavailable_at_runtime() {
        listOf(
            "'x'['re' + 'peat'](3)",
            "[1, 2]['jo' + 'in']('')",
            "this['Str' + 'ing']['from' + 'CharCode'](65)",
        ).forEach { expression ->
            assertFormulaRejected {
                MdCalcFormulaEngine.evaluate(
                    "calc_output.push({name:'blocked', value:$expression});",
                    emptyMap(),
                )
            }
        }
    }

    @Test
    fun constructor_and_prototype_chains_are_unavailable_at_runtime() {
        listOf(
            "({}).constructor.constructor('return 7')()",
            "({})['con' + 'structor']['con' + 'structor']('return 7')()",
            "({}).__proto__.constructor.constructor('return 7')()",
            "({})['__' + 'proto__']['con' + 'structor']['con' + 'structor']('return 7')()",
            "([])['con' + 'structor'](3).length",
            "String.prototype.repeat.call('x', 3)",
            "this['Str' + 'ing']['pro' + 'totype']['re' + 'peat'].call('x', 3)",
        ).forEach { expression ->
            assertFormulaRejected {
                MdCalcFormulaEngine.evaluate(
                    "calc_output.push({name:'blocked', value:$expression});",
                    emptyMap(),
                )
            }
        }
    }

    @Test
    fun computed_global_constructor_reflection_and_evaluation_paths_are_unavailable() {
        listOf(
            "Obj" to "ect",
            "Refl" to "ect",
            "Pro" to "xy",
            "Sym" to "bol",
            "Fun" to "ction",
            "ev" to "al",
            "Arr" to "ay",
            "Str" to "ing",
        ).forEach { (prefix, suffix) ->
            listOf(prefix + suffix, "this['$prefix' + '$suffix']").forEach { globalAccess ->
                assertFormulaRejected {
                    MdCalcFormulaEngine.evaluate(
                        "if (typeof $globalAccess !== 'undefined') " +
                            "calc_output.push({name:'blocked', value:1});",
                        emptyMap(),
                    )
                }
            }
        }
    }

    @Test
    fun hardened_runtime_retains_the_formula_language_subset() {
        val outputs = MdCalcFormulaEngine.evaluate(
            """
                var adjusted = Math.max(score * 2, 3);
                calc_output.push({name:'score', value:adjusted >= 4 ? adjusted : 0});
            """.trimIndent(),
            mapOf("score" to 2.0),
        )

        assertEquals(listOf("score"), outputs.map { it.name })
        assertEquals(listOf("4"), outputs.map { it.value })
    }

    @Test
    fun intermediate_string_growth_is_rejected_by_static_validation_before_execution() {
        val formulas = listOf(
            "var s='x'; for(var i=0;i<31;i++) s=s+s; calc_output.push({name:'x', value:s});",
            "var a='x'; var b=a+a; var c=b+b; var d=c+c; var e=d+d; var f=e+e; " +
                "var g=f+f; var h=g+g; var i=h+h; var j=i+i; var k=j+j; var l=k+k; " +
                "var m=l+l; var n=m+m; var o=n+n; calc_output.push({name:'x', value:o});",
            "var s='x'; var alias=s; alias=alias+alias; calc_output.push({name:'x', value:alias});",
        )

        formulas.forEach { formula ->
            assertFormulaRejectedWith("static") { MdCalcFormulaEngine.evaluate(formula, emptyMap()) }
        }
    }

    @Test
    fun string_number_concatenation_and_dynamic_calls_are_statically_rejected() {
        listOf(
            "calc_output.push({name:'x', value:'risk ' + score});" to mapOf("score" to 4.0),
            "var target=Math; target['max'](1,2); calc_output.push({name:'x', value:1});" to emptyMap(),
            "var call=Math.max; call(1,2); calc_output.push({name:'x', value:1});" to emptyMap(),
        ).forEach { (formula, inputs) ->
            assertFormulaRejectedWith("static") { MdCalcFormulaEngine.evaluate(formula, inputs) }
        }
    }

    @Test
    fun focused_numeric_formula_corpus_remains_supported() {
        val cases = listOf(
            Triple("var score=age>=65?2:0; calc_output.push({name:'score',value:score});", mapOf("age" to 70.0), "2"),
            Triple("var score=0; if(age>=65){score+=2;} calc_output.push({name:'score',value:score});", mapOf("age" to 70.0), "2"),
            Triple("var ratio=weight/(height*height); calc_output.push({name:'ratio',value:ratio,value_text:'kg/m2'});", mapOf("weight" to 80.0, "height" to 2.0), "20"),
            Triple("var result=Math.max(0,a-b); calc_output.push({name:'result',value:result,message:'Local result'});", mapOf("a" to 9.0, "b" to 4.0), "5"),
        )

        cases.forEach { (formula, inputs, expected) ->
            assertEquals(expected, MdCalcFormulaEngine.evaluate(formula, inputs).single().value)
        }
    }

    @Test
    fun current_input_snapshot_invalidates_output_and_rejects_stale_completion() {
        val first = ImportedCalculationState.initial(mapOf("age" to "70"))
            .start(mapOf("age" to "70"))
        val edited = first.inputsChanged(mapOf("age" to "71"))
        val stale = edited.completeSuccess(
            first.generation,
            first.inputSnapshot,
            listOf(ImportedCalculatorOutput("score", "2", "points", null)),
        )

        assertTrue(edited.outputs.isEmpty())
        assertTrue(stale.outputs.isEmpty())
        assertEquals(CalculatorExecutionStatus.VALIDATED, stale.status)
    }

    @Test
    fun correctable_invalid_input_keeps_validated_status() {
        val state = ImportedCalculationState.initial(mapOf("age" to ""))
            .correctableError("Enter a finite number for every local input.")

        assertEquals(CalculatorExecutionStatus.VALIDATED, state.status)
        assertTrue(state.error!!.contains("finite"))
        assertTrue(state.outputs.isEmpty())
    }

    @Test
    fun bounded_for_loop_with_postfix_increment_is_supported() {
        val formula = """
            var total = 0;
            for (var i = 0; i < 4; i++) { total += i; }
            calc_output.push({name:'total', value:total});
        """.trimIndent()

        assertEquals("6", MdCalcFormulaEngine.evaluate(formula, emptyMap()).single().value)
    }

    @Test
    fun bounded_for_loop_with_postfix_decrement_is_supported() {
        val formula = """
            var total = 0;
            for (var i = 3; i > 0; i--) { total += i; }
            calc_output.push({name:'total', value:total});
        """.trimIndent()

        assertEquals("6", MdCalcFormulaEngine.evaluate(formula, emptyMap()).single().value)
    }

    @Test
    fun bounded_while_loop_with_prefix_increment_is_supported() {
        val formula = """
            var total = 0;
            var i = 0;
            while (i < 4) { total += i; ++i; }
            calc_output.push({name:'total', value:total});
        """.trimIndent()

        assertEquals("6", MdCalcFormulaEngine.evaluate(formula, emptyMap()).single().value)
    }

    @Test
    fun bounded_do_while_loop_is_supported() {
        val formula = """
            var total = 0;
            var i = 0;
            do { total += i; i++; } while (i < 4);
            calc_output.push({name:'total', value:total});
        """.trimIndent()

        assertEquals("6", MdCalcFormulaEngine.evaluate(formula, emptyMap()).single().value)
    }

    @Test
    fun numeric_update_expressions_outside_loops_are_supported() {
        val formula = """
            var i = 1;
            i++;
            calc_output.push({name:'i', value:i});
        """.trimIndent()

        assertEquals("2", MdCalcFormulaEngine.evaluate(formula, emptyMap()).single().value)
    }

    @Test
    fun unproven_loop_is_rejected_with_unsupported_operation_reason() {
        val formula = """
            var count = 0;
            while (age > 0) { count++; }
            calc_output.push({name:'count', value:count});
        """.trimIndent()

        assertFormulaRejectedWithReason(FormulaFailureReason.UNSUPPORTED_OPERATION) {
            MdCalcFormulaEngine.evaluate(formula, mapOf("age" to 3.0))
        }
        assertFormulaRejectedWith("unsupported local operations") {
            MdCalcFormulaEngine.evaluate(formula, mapOf("age" to 3.0))
        }
    }

    @Test
    fun execution_budget_failure_has_a_readable_reason() {
        assertFormulaRejectedWithReason(FormulaFailureReason.EXECUTION_BUDGET) {
            MdCalcFormulaEngine.evaluate("while (true) {}", emptyMap())
        }
    }

    @Test
    fun non_finite_input_has_an_input_reason() {
        assertFormulaRejectedWithReason(FormulaFailureReason.INVALID_INPUT) {
            MdCalcFormulaEngine.evaluate("calc_output.push({name:'x', value:x});", mapOf("x" to Double.NaN))
        }
    }

    @Test
    fun nested_bounded_loops_are_rejected() {
        val formula = """
            var total = 0;
            for (var i = 0; i < 3; i++) {
                for (var j = 0; j < 3; j++) { total++; }
            }
            calc_output.push({name:'total', value:total});
        """.trimIndent()

        assertFormulaRejectedWithReason(FormulaFailureReason.UNSUPPORTED_OPERATION) {
            MdCalcFormulaEngine.evaluate(formula, emptyMap())
        }
        assertFormulaRejectedWith("nested loop") {
            MdCalcFormulaEngine.evaluate(formula, emptyMap())
        }
    }

    @Test
    fun airq_style_formula_with_parsefloat_and_calc_output_reinit_is_supported() {
        val formula = """
            var calc_output = [];
            var q1 = parseFloat(q1);
            var q2 = parseFloat(q2);
            var q3 = parseFloat(q3);
            var q4 = parseFloat(q4);
            var q5 = parseFloat(q5);
            var q6 = parseFloat(q6);
            var q7 = parseFloat(q7);
            var q8 = parseFloat(q8);
            var q9 = parseFloat(q9);
            var q10 = parseFloat(q10);
            var score = q1 + q2 + q3 + q4 + q5 + q6 + q7 + q8 + q9 + q10;
            var severity;
            if (score <= 1) {
                severity = 'Well-controlled';
            } else if (score <= 4) {
                severity = 'Not well-controlled';
            } else {
                severity = 'Very poorly controlled';
            }
            calc_output.push({name:'mini', value:score, value_text:'points', message:severity + ' asthma'});
            calc_output.push({name:'10495_AIRQ_result', value:score, value_text:'points', message:'AIRQ Score'});
            calc_output.push({name:'10495_AIRQ_interpretation', value:severity, value_text:'', message:'Interpretation'});
        """.trimIndent()

        val outputs = MdCalcFormulaEngine.evaluate(
            formula,
            mapOf(
                "q1" to 0.0, "q2" to 1.0, "q3" to 0.0, "q4" to 1.0, "q5" to 0.0,
                "q6" to 1.0, "q7" to 0.0, "q8" to 1.0, "q9" to 0.0, "q10" to 1.0,
            ),
        )

        assertEquals(3, outputs.size)
        assertEquals("5", outputs[0].value)
        assertEquals("points", outputs[0].valueText)
        assertEquals("Very poorly controlled asthma", outputs[0].message)
        assertEquals("10495_AIRQ_result", outputs[1].name)
        assertEquals("10495_AIRQ_interpretation", outputs[2].name)
        assertEquals("Very poorly controlled", outputs[2].value)
        assertEquals("", outputs[2].valueText)
    }

    @Test
    fun number_coercion_and_calc_output_reassignment_are_supported() {
        val formula = """
            calc_output = [];
            var x = Number(x);
            calc_output.push({name:'x', value:x});
        """.trimIndent()

        assertEquals("3", MdCalcFormulaEngine.evaluate(formula, mapOf("x" to 3.0)).single().value)
    }

    @Test
    fun parseint_and_numeric_guards_are_supported() {
        val formula = """
            var calc_output = [];
            var x = parseInt(x);
            var ok = isFinite(x) && !isNaN(x);
            calc_output.push({name:'x', value:x, message: ok ? 'ok' : 'bad'});
        """.trimIndent()

        val outputs = MdCalcFormulaEngine.evaluate(formula, mapOf("x" to 7.0))
        assertEquals("7", outputs.single().value)
        assertEquals("ok", outputs.single().message)
    }

    @Test
    fun toFixed_and_string_cast_are_supported() {
        val formula = """
            var calc_output = [];
            var x = parseFloat(x);
            calc_output.push({name:'rounded', value:x, value_text: x.toFixed(1), message:String(x)});
        """.trimIndent()

        val outputs = MdCalcFormulaEngine.evaluate(formula, mapOf("x" to 3.14159))
        assertEquals("3.14159", outputs.single().value)
        assertEquals("3.1", outputs.single().valueText)
        assertEquals("3.14159", outputs.single().message)
    }

    private fun mdCalcFixtureJson() = """
        {
          "calculators": [{
            "id": "10514",
            "title": "Fixture score",
            "inputs": [{"id":"age","label":"Age","type":"number","unit":"years"}],
            "formula": "age >= 65 ? 2 : 0",
            "equationLogicText": "Age contributes two points at 65 years.",
            "details": {"whenToUseText":"Use only for the stated population.","notesText":"Local note."},
            "references": [{"text":"Primary citation","url":"local://reference/1"}]
          }]
        }
    """.trimIndent()

    private fun assertFormulaRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected FormulaRejected")
        } catch (_: FormulaRejected) {
            // Expected rejection from the offline evaluator.
        }
    }

    private fun assertFormulaRejectedWith(expectedMessage: String, block: () -> Unit) {
        try {
            block()
            fail("Expected FormulaRejected")
        } catch (error: FormulaRejected) {
            java.lang.System.err.println("DEBUG assertFormulaRejectedWith: expectedMessage='$expectedMessage' reason=${error.reason} message='${error.message}' cause=${error.cause}")
            assertTrue(
                "Expected message containing '$expectedMessage' but reason=${error.reason} message='${error.message}' cause=${error.cause}",
                error.message.orEmpty().contains(expectedMessage),
            )
        }
    }

    private fun assertFormulaRejectedWithReason(expected: FormulaFailureReason, block: () -> Unit) {
        try {
            block()
            fail("Expected FormulaRejected")
        } catch (error: FormulaRejected) {
            java.lang.System.err.println("DEBUG assertFormulaRejectedWithReason: expected=$expected reason=${error.reason} message='${error.message}' cause=${error.cause}")
            assertEquals(
                "Expected reason $expected but was ${error.reason}; message='${error.message}' cause=${error.cause}",
                expected,
                error.reason,
            )
        }
    }
}
