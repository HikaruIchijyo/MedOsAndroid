package com.example.myapplication.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.javascript.Context

class ReaderCalculatorScriptsTest {
    private val fixtureHtml = """
        <form id="fixture-calculator"><input name="amount"></form>
        <script>function calculateFixture(amount, multiplier) { return amount * multiplier; }</script>
    """.trimIndent()

    @Test
    fun local_calculator_preserves_and_runs_the_supplied_inline_evaluator() {
        val rendered = prepareReaderSourceScripts(fixtureHtml, localUtdCalculator = true)
        assertEquals(fixtureHtml, rendered)
        val script = checkNotNull(Regex("(?is)<script\\b[^>]*>(.*?)</script\\s*>").find(rendered))
            .groupValues[1]
        val context = Context.enter()
        try {
            val scope = context.initStandardObjects()
            val result = context.evaluateString(scope, "$script calculateFixture(7, 3);", "calculator-fixture", 1, null)
            assertEquals("21", Context.toString(result))
        } finally {
            Context.exit()
        }
    }

    @Test
    fun ordinary_article_scripts_are_removed_even_with_calculator_shaped_html() {
        val rendered = prepareReaderSourceScripts(fixtureHtml, localUtdCalculator = false)
        assertFalse(Regex("(?is)<script\\b").containsMatchIn(rendered))
        assertTrue(rendered.contains("fixture-calculator"))
    }

    @Test
    fun unavailable_calculator_runtime_is_clearly_reference_only_and_controls_are_disabled() {
        for (script in listOf("", "<SCRIPT SRC='missing.js'></SCRIPT>")) {
            val rendered = prepareReaderSourceScripts("<p>Source reference</p>$script<form><input><select></select><button>Calculate</button></form>", true)
            assertTrue(rendered.contains("Reference only"))
            assertTrue(rendered.contains("calculator runtime is unavailable"))
            assertTrue(rendered.contains("Source reference"))
            assertTrue(rendered.contains("<input disabled"))
            assertTrue(rendered.contains("<select disabled"))
            assertTrue(rendered.contains("<button disabled"))
            assertFalse(Regex("(?is)<script\\b").containsMatchIn(rendered))
        }
    }
}
