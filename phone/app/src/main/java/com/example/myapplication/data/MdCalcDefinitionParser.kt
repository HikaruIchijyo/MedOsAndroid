package com.example.myapplication.data

/** Parses the bundled compact JSON without Android-only JSON classes, so the adapter is testable. */
object MdCalcDefinitionParser {
    fun parse(json: String): List<ImportedCalculatorDefinition> {
        val root = JsonDecoder(json).parse()
        val calculators = (root as? JsonValue.Object)?.values?.get("calculators") as? JsonValue.Array
            ?: JsonValue.Array(listOf(root))
        return calculators.values.mapNotNull { value ->
            val calculator = value as? JsonValue.Object ?: return@mapNotNull null
            val sourceId = calculator.text("id") ?: return@mapNotNull null
            parseCalculator(sourceId, calculator)
        }
    }

    private fun parseCalculator(sourceId: String, calculator: JsonValue.Object): ImportedCalculatorDefinition {
        val detailsValue = calculator.values["details"]
        val details = detailsValue as? JsonValue.Object
        return ImportedCalculatorDefinition(
            sourceId = sourceId,
            title = readable(calculator.text("title", "shortTitle", "name")).orEmpty(),
            fields = parseFields(calculator.arrayValue("inputs")),
            formula = calculator.text("formula"),
            equationLogicText = readable(calculator.text("equationLogicText")),
            details = ImportedCalculatorDetails(
                whenToUseText = readable(details?.text("whenToUseText", "whenToUse", "when_to_use")),
                notesText = readable(details?.text("notesText", "notes")),
                rawText = readable(details?.text("text", "description"))
                    ?: readable((detailsValue as? JsonValue.Scalar)?.value?.trim()?.takeIf { it.isNotBlank() }),
            ),
            references = parseReferences(calculator.arrayValue("references")),
        )
    }

    private fun parseFields(inputs: JsonValue.Array?): List<ImportedCalculatorField> = inputs?.values.orEmpty().mapNotNull { value ->
        val input = value as? JsonValue.Object ?: return@mapNotNull null
        val id = input.text("id", "key", "name") ?: return@mapNotNull null
        ImportedCalculatorField(
            id = id,
            label = readable(input.text("label", "title", "name")).orEmpty(),
            type = input.text("type", "inputType"),
            unit = readable(input.text("unit", "units")),
            options = parseOptions(input.arrayValue("options")),
        )
    }

    private fun parseOptions(options: JsonValue.Array?): List<ImportedCalculatorOption> = options?.values.orEmpty().mapNotNull { value ->
        when (value) {
            is JsonValue.Object -> ImportedCalculatorOption(
                value = value.text("value", "id", "key").orEmpty(),
                label = readable(value.text("label", "title", "name", "text")).orEmpty(),
            )
            is JsonValue.Scalar -> readable(value.value)?.let { ImportedCalculatorOption(value.value, it) }
            else -> null
        }
    }

    private fun parseReferences(references: JsonValue.Array?): List<ImportedCalculatorReference> = references?.values.orEmpty().mapNotNull { value ->
        when (value) {
            is JsonValue.Object -> value.text("text", "citation", "title", "name")?.let { raw ->
                readable(raw)?.let { ImportedCalculatorReference(it, value.text("url", "href", "locator")) }
            }
            is JsonValue.Scalar -> readable(value.value)?.let { ImportedCalculatorReference(it, null) }
            else -> null
        }
    }

    private fun JsonValue.Object.text(vararg keys: String): String? = keys.asSequence()
        .mapNotNull { (values[it] as? JsonValue.Scalar)?.value?.trim() }
        .firstOrNull { it.isNotBlank() }

    private fun readable(raw: String?): String? = CalculatorText.toReadableText(raw)

    private fun JsonValue.Object.objectValue(key: String): JsonValue.Object? = values[key] as? JsonValue.Object
    private fun JsonValue.Object.arrayValue(key: String): JsonValue.Array? = values[key] as? JsonValue.Array

    private sealed interface JsonValue {
        data class Object(val values: Map<String, JsonValue>) : JsonValue
        data class Array(val values: List<JsonValue>) : JsonValue
        data class Scalar(val value: String) : JsonValue
        data object Null : JsonValue
    }

    private class JsonDecoder(private val input: String) {
        private var index = 0

        fun parse(): JsonValue {
            val result = value()
            whitespace()
            require(index == input.length) { "Unexpected local catalog data." }
            return result
        }

        private fun value(): JsonValue {
            whitespace()
            return when (peek()) {
                '{' -> objectValue()
                '[' -> arrayValue()
                '"' -> JsonValue.Scalar(string())
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> { literal("null"); JsonValue.Null }
                '-', in '0'..'9' -> JsonValue.Scalar(number())
                else -> error("Invalid local catalog data.")
            }
        }

        private fun objectValue(): JsonValue.Object {
            expect('{'); whitespace()
            val values = linkedMapOf<String, JsonValue>()
            if (consume('}')) return JsonValue.Object(values)
            do {
                whitespace(); val key = string(); whitespace(); expect(':'); values[key] = value(); whitespace()
            } while (consume(','))
            expect('}')
            return JsonValue.Object(values)
        }

        private fun arrayValue(): JsonValue.Array {
            expect('['); whitespace()
            val values = mutableListOf<JsonValue>()
            if (consume(']')) return JsonValue.Array(values)
            do { values += value(); whitespace() } while (consume(','))
            expect(']')
            return JsonValue.Array(values)
        }

        private fun string(): String {
            expect('"')
            val output = StringBuilder()
            while (index < input.length) {
                val next = input[index++]
                when (next) {
                    '"' -> return output.toString()
                    '\\' -> output.append(escaped())
                    else -> output.append(next)
                }
            }
            error("Unterminated local catalog string.")
        }

        private fun escaped(): Char = when (val escaped = input.getOrNull(index++) ?: error("Invalid escape.")) {
            '"', '\\', '/' -> escaped
            'b' -> '\b'
            'f' -> '\u000C'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> input.substring(index, (index + 4).also { index += 4 }).toInt(16).toChar()
            else -> error("Invalid escape.")
        }

        private fun literal(expected: String): JsonValue.Scalar {
            require(input.regionMatches(index, expected, 0, expected.length)) { "Invalid local catalog data." }
            index += expected.length
            return JsonValue.Scalar(expected)
        }

        private fun number(): String {
            val start = index
            while (input.getOrNull(index)?.let { it in "-+0123456789.eE" } == true) index++
            return input.substring(start, index)
        }

        private fun whitespace() { while (input.getOrNull(index)?.isWhitespace() == true) index++ }
        private fun peek(): Char = input.getOrNull(index) ?: error("Unexpected end of local catalog data.")
        private fun expect(char: Char) { require(peek() == char) { "Invalid local catalog data." }; index++ }
        private fun consume(char: Char): Boolean = (peek() == char).also { if (it) index++ }
    }
}
