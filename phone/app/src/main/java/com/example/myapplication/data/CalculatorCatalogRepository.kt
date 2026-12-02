package com.example.myapplication.data

import android.content.Context
import android.util.Log
import org.json.JSONObject

object CalculatorCatalogRepository {
    private const val TAG = "CalculatorCatalogRepo"

    fun classify(
        source: String,
        localDataPresent: Boolean,
        executable: Boolean,
    ): CalculatorExecutionStatus = when {
        !localDataPresent -> CalculatorExecutionStatus.UNAVAILABLE_DATA
        executable && source.equals("Native", ignoreCase = true) -> CalculatorExecutionStatus.VALIDATED
        executable -> CalculatorExecutionStatus.VALIDATED
        else -> CalculatorExecutionStatus.REFERENCE
    }

    /** Shows bundled catalog text as plain text without changing stored data. */
    fun readableDescription(raw: String?, fallback: String): String = readable(raw) ?: fallback

    /** Resolves only after the caller's local catalog load has completed. */
    fun resolveAfterLoad(id: String, entries: List<CalculatorCatalogEntry>): CalculatorCatalogEntry? {
        val canonicalId = CalculatorCatalogIds.normalize(id)
        return entries.firstOrNull { CalculatorCatalogIds.normalize(it.id) == canonicalId }
    }

    /** Only an exact local title match may upgrade an imported link to a native tool. */
    fun validatedNativeIdForExactTitle(title: String): String? =
        CalculatorRegistry.allCalculators.firstOrNull { it.name == title }?.id

    /** A runtime/formula failure is never shown as a validated clinical calculation. */
    fun effectiveStatus(
        entry: CalculatorCatalogEntry,
        executionFailed: Boolean,
    ): CalculatorExecutionStatus = if (executionFailed && entry.executionStatus == CalculatorExecutionStatus.VALIDATED) {
        CalculatorExecutionStatus.REFERENCE
    } else {
        entry.executionStatus
    }

    /** Local UTD article links become native tools only for an exact stable local title. */
    fun resolveLocalUtdCalculatorLink(url: String, title: String?): LocalContentLocator? {
        val localTopic = SearchService.localContentLocator(url) ?: return null
        return title?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let(::validatedNativeIdForExactTitle)
            ?.let(LocalContentLocator::NativeCalculator)
            ?: localTopic
    }

    /**
     * Uses MainActivity's existing internal calculator deep-link scheme. Non-native local
     * links deliberately retain their original URL so the UTD reader keeps the topic anchor.
     */
    fun routeLocalUtdCalculatorLink(url: String, title: String?): String? = when (
        val destination = resolveLocalUtdCalculatorLink(url, title)
    ) {
        is LocalContentLocator.NativeCalculator -> "calc://${destination.calculatorId}"
        is LocalContentLocator.UtdTopic -> url
        else -> null
    }

    fun load(context: Context): List<CalculatorCatalogEntry> {
        val nativeIds = CalculatorRegistry.allCalculators.map { normalize(it.name) }.toSet()
        val entries = mutableListOf<CalculatorCatalogEntry>()
        entries += loadLexi(context)
        entries += loadMdCalc(context)
        return entries
            .filterNot { normalize(it.title) in nativeIds }
            .distinctBy { "${it.source}:${normalize(it.title)}" }
            .sortedWith(compareBy<CalculatorCatalogEntry> { it.category }.thenBy { it.title.lowercase() })
    }

    private fun loadLexi(context: Context): List<CalculatorCatalogEntry> {
        val db = DatabaseManager.getLexiCalcDb(context) ?: return emptyList()
        return try {
            db.rawQuery(
                """
                SELECT d.id, d.title, c.title AS chapter
                FROM document d
                JOIN chapter c ON c.id = d.chapter_id
                ORDER BY d.title
                """.trimIndent(),
                null
            ).use { cursor ->
                val rows = mutableListOf<CalculatorCatalogEntry>()
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val title = readable(cursor.getString(1)).orEmpty()
                    if (title.isBlank()) continue
                    val chapter = readable(cursor.getString(2)).orEmpty()
                    rows += CalculatorCatalogEntry(
                        id = "lexi_$id",
                        title = title,
                        category = inferCategory(title),
                        description = "Lexi calculator catalog entry. Formula details are available in the local Lexi database; this entry is not implemented as a native executable calculator yet.",
                        source = "Lexi",
                        executionStatus = classify("Lexi", localDataPresent = true, executable = false),
                        localContent = LocalContentLocator.LexiDocument(id),
                        searchText = listOf(title, chapter).filter { it.isNotBlank() }.joinToString(" ")
                    )
                }
                rows
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to load Lexi calculator catalog", e)
            emptyList()
        }
    }

    private fun loadMdCalc(context: Context): List<CalculatorCatalogEntry> {
        val file = DatabaseManager.getMdCalcCatalogFile(context) ?: return emptyList()
        return try {
            val rawJson = file.readText()
            val definitions = runCatching { MdCalcDefinitionParser.parse(rawJson) }
                .getOrDefault(emptyList())
                .associateBy { it.sourceId }
            val json = JSONObject(rawJson)
            val array = json.optJSONArray("calculators") ?: return emptyList()
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id")
                    val title = readable(item.optString("title", item.optString("shortTitle"))).orEmpty()
                    if (title.isBlank()) continue
                    val systems = item.optJSONArray("systems")
                    val diseases = item.optJSONArray("diseases")
                    val category = readable(firstJsonString(systems))
                        ?: readable(firstJsonString(diseases))
                        ?: inferCategory(title)
                    val rawDescription = listOf(
                        item.optString("shortDescription"),
                        item.optString("mediumDescription"),
                        item.optString("description")
                    ).firstOrNull { it.isNotBlank() }
                    val description = readableDescription(
                        rawDescription,
                        "MDCalc calculator catalog entry. Not implemented as a native executable calculator yet.",
                    )
                    val definition = definitions[id]
                    val executable = definition?.fields?.isNotEmpty() == true &&
                        !definition.equationLogicText.isNullOrBlank()
                    val slug = readable(item.optString("slug")).orEmpty()
                    val formulaName = readable(item.optString("formulaName")).orEmpty()
                    add(
                        CalculatorCatalogEntry(
                            id = "mdcalc_$id",
                            title = title,
                            category = category,
                            description = description,
                            source = "MDCalc",
                            executionStatus = classify(
                                "MDCalc",
                                localDataPresent = true,
                                executable = executable,
                            ),
                            importedDefinition = definition,
                            references = definition?.references?.map { readableDescription(it.text, it.text) }.orEmpty(),
                            searchText = listOf(title, category, description, slug, formulaName)
                                .filter { it.isNotBlank() }
                                .joinToString(" ")
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to load MDCalc catalog", e)
            emptyList()
        }
    }

    private fun firstJsonString(array: org.json.JSONArray?): String? {
        if (array == null || array.length() == 0) return null
        for (i in 0 until array.length()) {
            val value = array.optString(i).trim()
            if (value.isNotBlank()) return value
        }
        return null
    }

    private fun inferCategory(text: String): String {
        val t = text.lowercase()
        return when {
            listOf("egfr", "creatinine", "renal", "kidney", "urine").any { it in t } -> "Renal"
            listOf("cardiac", "heart", "stroke", "cha", "qtc", "mace", "afib").any { it in t } -> "Cardiology"
            listOf("pe", "oxygen", "pneumonia", "asthma", "pulmonary").any { it in t } -> "Pulmonology"
            listOf("heparin", "inr", "bleed", "platelet", "neutrophil").any { it in t } -> "Hematology / Coagulation"
            listOf("sepsis", "icu", "shock", "apache", "sofa").any { it in t } -> "Critical Care / Emergency"
            listOf("dose", "dosing", "infusion", "drug", "tox", "poison").any { it in t } -> "Pharmacology"
            listOf("preg", "obstetric", "pediatric", "neonate").any { it in t } -> "Obstetrics / Neonatology"
            else -> "General"
        }
    }

    private fun readable(raw: String?): String? = CalculatorText.toReadableText(raw)

    private fun normalize(value: String): String {
        return value.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
    }
}
