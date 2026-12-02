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
            formula = readable(calculator.text("formula")),
            equationLogicText = calculator.text("equationLogicText")
                ?.trim()
                ?.takeIf { it.isNotBlank() },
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
}
