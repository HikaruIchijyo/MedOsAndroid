package com.example.myapplication.ui

import com.example.myapplication.data.AppSettings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.CalcOption
import com.example.myapplication.data.CalcField
import com.example.myapplication.data.CalcBand
import com.example.myapplication.data.CalcResult
import com.example.myapplication.data.CalcAnswer
import com.example.myapplication.data.Calculator
import com.example.myapplication.data.CalculatorCatalogEntry
import com.example.myapplication.data.CalculatorCatalogIds
import com.example.myapplication.data.CalculatorCatalogRepository
import com.example.myapplication.data.CalculatorExecutionStatus
import com.example.myapplication.data.CalculatorRegistry
import com.example.myapplication.data.CalculatorText
import com.example.myapplication.data.ClinicalToolEvaluator
import com.example.myapplication.data.FieldError
import com.example.myapplication.data.FormulaFailureReason
import com.example.myapplication.data.FormulaRejected
import com.example.myapplication.data.ImportedCalculationMessages
import com.example.myapplication.data.ImportedCalculatorDefinition
import com.example.myapplication.data.ImportedCalculationState
import com.example.myapplication.data.ImportedCalculatorOutput
import com.example.myapplication.data.MdCalcFormulaEngine
import com.example.myapplication.data.ToolEvaluation
import com.example.myapplication.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

fun getCategoryIcon(category: String): androidx.compose.ui.graphics.vector.ImageVector {
    return when (category.trim()) {
        "Body Metrics"                 -> medosIcon(MedosIcon.User, AppSettings.iconStyle)
        "Renal"                        -> medosIcon(MedosIcon.Science, AppSettings.iconStyle)
        "Acid-Base"                    -> medosIcon(MedosIcon.Science, AppSettings.iconStyle)
        "Cardiology"                   -> medosIcon(MedosIcon.Heart, AppSettings.iconStyle)
        "Critical Care", "Critical Care / Emergency" -> medosIcon(MedosIcon.Emergency, AppSettings.iconStyle)
        "Hematology / Coagulation", "Haematology / Vascular" -> medosIcon(MedosIcon.Heart, AppSettings.iconStyle)
        "Pulmonology"                  -> medosIcon(MedosIcon.Activity, AppSettings.iconStyle)
        "Gastroenterology"             -> medosIcon(MedosIcon.Emergency, AppSettings.iconStyle)
        "Neurology"                    -> medosIcon(MedosIcon.Info, AppSettings.iconStyle)
        "Endocrinology", "Endocrine / Metabolic" -> medosIcon(MedosIcon.Science, AppSettings.iconStyle)
        "Infectious Disease"           -> medosIcon(MedosIcon.Bug, AppSettings.iconStyle)
        "Obstetrics", "Obstetrics / Neonatology" -> medosIcon(MedosIcon.User, AppSettings.iconStyle)
        "Pharmacology", "Drug Dosing"  -> medosIcon(MedosIcon.Drug, AppSettings.iconStyle)
        "Toxicology"                   -> medosIcon(MedosIcon.Warning, AppSettings.iconStyle)
        "Electrolytes"                 -> medosIcon(MedosIcon.Warning, AppSettings.iconStyle)
        "Nutrition"                    -> medosIcon(MedosIcon.Info, AppSettings.iconStyle)
        "Oncology"                     -> medosIcon(MedosIcon.Heart, AppSettings.iconStyle)
        "Rheumatology"                 -> medosIcon(MedosIcon.User, AppSettings.iconStyle)
        "Dermatology"                  -> medosIcon(MedosIcon.User, AppSettings.iconStyle)
        "Ophthalmology"                -> medosIcon(MedosIcon.Image, AppSettings.iconStyle)
        "ENT"                          -> medosIcon(MedosIcon.Info, AppSettings.iconStyle)
        "Urology"                      -> medosIcon(MedosIcon.Science, AppSettings.iconStyle)
        "Psychiatry"                   -> medosIcon(MedosIcon.Info, AppSettings.iconStyle)
        "Pediatrics"                   -> medosIcon(MedosIcon.User, AppSettings.iconStyle)
        "Geriatrics"                   -> medosIcon(MedosIcon.User, AppSettings.iconStyle)
        "Trauma / Surgery"             -> medosIcon(MedosIcon.Clinical, AppSettings.iconStyle)
        "Emergency Medicine"           -> medosIcon(MedosIcon.Emergency, AppSettings.iconStyle)
        "Orthopedics / Bone"           -> medosIcon(MedosIcon.Clinical, AppSettings.iconStyle)
        else                           -> medosIcon(MedosIcon.Calculator, AppSettings.iconStyle)
    }
}

fun getCategoryColor(category: String): Color {
    return when (category.trim()) {
        "Body Metrics"                 -> MedTeal
        "Renal"                        -> MedPurple
        "Acid-Base"                    -> MedGreen
        "Cardiology"                   -> MedRed
        "Critical Care", "Critical Care / Emergency" -> MedOrange
        "Hematology / Coagulation", "Haematology / Vascular" -> MedTeal
        "Pulmonology"                  -> MedPurple
        "Gastroenterology"             -> MedGreen
        "Neurology"                    -> MedRed
        "Endocrinology", "Endocrine / Metabolic" -> MedCyan
        "Infectious Disease"           -> MedOrange
        "Obstetrics", "Obstetrics / Neonatology" -> MedPink
        "Pharmacology", "Drug Dosing"  -> MedPurple
        "Toxicology"                   -> MedRed
        "Electrolytes"                 -> MedCyan
        "Nutrition"                    -> MedGreen
        "Oncology"                     -> MedPink
        "Rheumatology"                 -> MedTeal
        "Dermatology"                  -> MedOrange
        "Psychiatry"                   -> MedPurple
        "Pediatrics"                   -> MedCyan
        "Geriatrics"                   -> MedTeal
        "Trauma / Surgery", "Orthopedics / Bone" -> MedRed
        "Emergency Medicine"           -> MedOrange
        else                           -> MedTeal
    }
}

internal fun resultBandColor(raw: String?): Color? = when (raw?.trim()?.lowercase()) {
    "green" -> MedGreen
    "yellow", "amber", "orange" -> MedOrange
    "red" -> MedRed
    "teal", "blue" -> MedTeal
    "purple" -> MedPurple
    else -> null
}

private fun readable(value: String?): String? = CalculatorText.toReadableText(value)

/** Output names can carry a source row id (`10495_AIRQ_result`); show words, not the id. */
internal fun calculatorOutputName(raw: String?): String? =
    readable(raw)
        ?.replace(Regex("""^\d+[_\s-]+"""), "")
        ?.replace('_', ' ')
        ?.replace(Regex("""\s+"""), " ")
        ?.trim()
        ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
        ?.takeIf { it.isNotBlank() }

private fun readableLines(values: Iterable<String?>): List<String> =
    values.mapNotNull { readable(it) }.filter { it.isNotBlank() }

private fun readableBulletLines(values: Iterable<String?>): List<String> =
    readableLines(values).flatMap { text ->
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line -> "• $line" }
            .toList()
    }

fun calculatorSearchText(calculator: Calculator): String {
    val parts = mutableListOf<String>()
    readable(calculator.name)?.let(parts::add)
    readable(calculator.category)?.let(parts::add)
    readable(calculator.description)?.let(parts::add)
    readable(calculator.explanation)?.let(parts::add)
    calculator.references.forEach { reference -> readable(reference)?.let(parts::add) }
    return parts.filter { it.isNotBlank() }.joinToString(" ")
}

fun invalidFieldErrorLines(errors: List<FieldError>, fields: List<CalcField>): List<String> =
    errors.map { error ->
        val label = readable(fields.firstOrNull { it.id == error.fieldId }?.label)
            .orEmpty()
            .ifBlank { error.fieldId }
        val message = readable(error.message) ?: error.message
        "$label: $message"
    }

fun isFieldVisible(calcId: String, fieldId: String, inputs: Map<String, Double>): Boolean {
    return when (calcId) {
        "egfr" -> {
            val calc = inputs["calc"] ?: 3.0
            when (fieldId) {
                "creatinine" -> calc == 0.0 || calc == 2.0 || calc == 3.0 || calc == 4.0
                "cystatin" -> calc == 1.0 || calc == 2.0 || calc == 4.0
                "race" -> calc == 0.0 || calc == 2.0
                else -> true
            }
        }
        "apache2" -> {
            val fio2 = inputs["fio2"] ?: 0.0
            when (fieldId) {
                "pao2" -> fio2 == 0.0
                "aa_grad" -> fio2 == 1.0
                else -> true
            }
        }
        "news2" -> {
            val scale2 = (inputs["failure"] ?: 0.0) == 1.0
            when (fieldId) {
                "spo2" -> !scale2
                "spo2_scale2" -> scale2
                else -> true
            }
        }
        else -> true
    }
}

internal fun calculatorDetailIsOpen(
    nativeSelected: Boolean,
    catalogSelected: Boolean,
    unavailableSelected: Boolean,
): Boolean = nativeSelected || catalogSelected || unavailableSelected

@Stable
internal class CalculatorDetailSelectionState(selectedId: String? = null) {
    var selectedId by mutableStateOf(selectedId?.let(CalculatorCatalogIds::normalize))
        private set

    fun consumeInitial(initialId: String?): Boolean {
        val canonicalId = initialId?.let(CalculatorCatalogIds::normalize) ?: return false
        selectedId = canonicalId
        return true
    }

    fun select(id: String) {
        selectedId = CalculatorCatalogIds.normalize(id)
    }

    fun close() {
        selectedId = null
    }

    fun savedValues(): List<String> = listOf(selectedId.orEmpty())

    companion object {
        fun restore(values: List<String>): CalculatorDetailSelectionState =
            CalculatorDetailSelectionState(values.firstOrNull()?.takeIf(String::isNotEmpty))

        val Saver = listSaver<CalculatorDetailSelectionState, String>(
            save = { state -> state.savedValues() },
            restore = ::restore,
        )
    }
}

fun evaluateCalculatorForm(
    calculator: Calculator,
    answers: Map<String, CalcAnswer>,
    visibleFieldIds: Set<String>,
    rawNumberInputs: Map<String, String>
): ToolEvaluation = ClinicalToolEvaluator.evaluate(
    calculator = calculator,
    answers = answers,
    visibleFieldIds = visibleFieldIds,
    rawNumberInputs = rawNumberInputs
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalculatorsScreen(
    modifier: Modifier = Modifier,
    initialCalculatorId: String? = null,
    initialCalculatorAnswers: Map<String, CalcAnswer> = emptyMap(),
    onClearInitialId: () -> Unit = {}
) {
    val context = LocalContext.current
    val detailSelection = rememberSaveable(saver = CalculatorDetailSelectionState.Saver) {
        CalculatorDetailSelectionState(initialCalculatorId)
    }
    var selectedCalc by remember { mutableStateOf<Calculator?>(null) }
    var selectedCatalogEntry by remember { mutableStateOf<CalculatorCatalogEntry?>(null) }
    // Seed from the warmed catalog so an imported list is on screen on the first frame; the
    // load below only rebuilds it when installed content changed.
    var catalogEntries by remember { mutableStateOf(CalculatorCatalogRepository.peekCached()) }
    var catalogLoaded by remember { mutableStateOf(false) }
    var unavailableCatalogId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(initialCalculatorId) {
        if (detailSelection.consumeInitial(initialCalculatorId)) {
            onClearInitialId()
        }
    }

    LaunchedEffect(Unit) {
        catalogEntries = withContext(Dispatchers.IO) {
            CalculatorCatalogRepository.load(context)
        }
        catalogLoaded = true
    }

    LaunchedEffect(detailSelection.selectedId, catalogLoaded, catalogEntries) {
        val selectedId = detailSelection.selectedId
        if (selectedId == null) {
            selectedCalc = null
            selectedCatalogEntry = null
            unavailableCatalogId = null
            return@LaunchedEffect
        }
        val nativeCalculator = CalculatorRegistry.calculatorForId(selectedId)
        if (nativeCalculator != null) {
            selectedCalc = nativeCalculator
            selectedCatalogEntry = null
            unavailableCatalogId = null
            return@LaunchedEffect
        }
        selectedCalc = null
        if (!catalogLoaded) {
            selectedCatalogEntry = null
            unavailableCatalogId = null
            return@LaunchedEffect
        }
        selectedCatalogEntry = CalculatorCatalogRepository.resolveAfterLoad(selectedId, catalogEntries)
        unavailableCatalogId = selectedId.takeIf { selectedCatalogEntry == null }
    }

    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }

    val categories = remember(catalogEntries) {
        listOf("All") + (CalculatorRegistry.allCalculators.map { it.category } + catalogEntries.map { it.category }).distinct().sorted()
    }

    val filteredCalculators = remember(searchQuery, selectedCategory) {
        CalculatorRegistry.allCalculators.filter { calc ->
            val matchesSearch = searchQuery.isBlank() ||
                calculatorSearchText(calc).contains(searchQuery, ignoreCase = true)
            val matchesCategory = selectedCategory == "All" || calc.category == selectedCategory
            matchesSearch && matchesCategory
        }
    }

    val filteredCatalogEntries = remember(searchQuery, selectedCategory, catalogEntries) {
        catalogEntries.filter { calc ->
            val haystack = listOfNotNull(
                readable(calc.title),
                readable(calc.description),
                readable(calc.category),
                readable(calc.source),
                readable(calc.searchText),
            ).joinToString(" ")
            val matchesSearch = searchQuery.isBlank() || haystack.contains(searchQuery, ignoreCase = true)
            val matchesCategory = selectedCategory == "All" || calc.category == selectedCategory
            matchesSearch && matchesCategory
        }
    }

    fun closeCalculatorDetail() {
        detailSelection.close()
        selectedCalc = null
        selectedCatalogEntry = null
        unavailableCatalogId = null
        onClearInitialId()
    }

    val detailOpen = calculatorDetailIsOpen(
        nativeSelected = selectedCalc != null,
        catalogSelected = selectedCatalogEntry != null,
        unavailableSelected = unavailableCatalogId != null,
    )
    BackHandler(enabled = detailOpen) { closeCalculatorDetail() }

    Column(modifier = modifier.fillMaxSize().background(appBg)) {
        MedosTopBarCard(testTag = "calculators-header") {
            TopAppBar(
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                title = {
                    if (selectedCalc != null) {
                        Text(readable(selectedCalc!!.name) ?: "", fontWeight = FontWeight.Bold, color = appOnSurface)
                    } else if (selectedCatalogEntry != null) {
                        Text(readable(selectedCatalogEntry!!.title) ?: "", fontWeight = FontWeight.Bold, color = appOnSurface)
                    } else if (unavailableCatalogId != null) {
                        Text("Calculator unavailable", fontWeight = FontWeight.Bold, color = appOnSurface)
                    } else {
                        Text("Clinical Calculators", fontWeight = FontWeight.Bold, color = appOnSurface)
                    }
                },
                navigationIcon = {
                    if (detailOpen) {
                        IconButton(onClick = ::closeCalculatorDetail) {
                            Icon(medosIcon(MedosIcon.Back, AppSettings.iconStyle), "Back", tint = appOnSurface)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = appCard)
            )
        }

        if (unavailableCatalogId != null) {
            CalculatorUnavailableDetail(unavailableCatalogId!!)
        } else if (selectedCalc == null && selectedCatalogEntry == null) {
            // Search Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    // Keep the field one compact line tall: a long hint wraps in portrait and
                    // makes the whole search row taller than the calculator list needs.
                    placeholder = {
                        Text(
                            "Search calculators",
                            color = appTextSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
                    leadingIcon = { Icon(medosIcon(MedosIcon.Search, AppSettings.iconStyle), null, tint = appTextSecondary) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(medosIcon(MedosIcon.Close, AppSettings.iconStyle), null, tint = appTextSecondary)
                            }
                        }
                    },
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MedTeal,
                        unfocusedBorderColor = appBorder,
                        focusedContainerColor = appCard,
                        unfocusedContainerColor = appCard,
                        focusedTextColor = appOnSurface,
                        unfocusedTextColor = appOnSurface
                    ),
                    singleLine = true
                )
            }

            // Categories LazyRow
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                items(categories) { category ->
                    val selected = category == selectedCategory
                    FilterChip(
                        selected = selected,
                        onClick = { selectedCategory = category },
                        label = { Text(category) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = appCard,
                            labelColor = appOnSurface,
                            selectedContainerColor = MedTeal.copy(alpha = 0.2f),
                            selectedLabelColor = MedTeal
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = if (selected) MedTeal else appBorder,
                            selectedBorderColor = MedTeal,
                            borderWidth = 1.dp
                        )
                    )
                }
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (filteredCalculators.isEmpty() && filteredCatalogEntries.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("No calculators found", color = appTextSecondary, fontSize = 16.sp)
                        }
                    }
                } else {
                    if (filteredCalculators.isNotEmpty()) {
                        item {
                            Text(
                                "Executable calculators",
                                color = MedTeal,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    items(filteredCalculators) { calc ->
                        CalculatorCard(calc = calc) {
                            detailSelection.select(calc.id)
                            selectedCalc = calc
                        }
                    }
                    if (filteredCatalogEntries.isNotEmpty()) {
                        item {
                            Text(
                                "Catalog entries",
                                color = MedPurple,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(top = 10.dp)
                            )
                        }
                    }
                    items(filteredCatalogEntries) { calc ->
                        CalculatorCatalogCard(entry = calc) {
                            detailSelection.select(calc.id)
                            selectedCatalogEntry = calc
                        }
                    }
                }
            }
        } else if (selectedCalc != null) {
            // Calculator Input/Output View
            CalculatorDetail(
                calculator = selectedCalc!!,
                initialAnswers = initialCalculatorAnswers
            )
        } else if (selectedCatalogEntry!!.executionStatus == CalculatorExecutionStatus.VALIDATED && selectedCatalogEntry!!.importedDefinition != null) {
            ImportedCalculatorDetail(selectedCatalogEntry!!)
        } else {
            CalculatorCatalogDetail(entry = selectedCatalogEntry!!)
        }
    }
}

@Composable
fun CalculatorCard(calc: Calculator, onClick: () -> Unit) {
    val categoryColor = getCategoryColor(calc.category)
    val categoryIcon = getCategoryIcon(calc.category)
    
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = appCard),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag("calculator-card-${calc.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(categoryColor.copy(alpha = 0.15f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(categoryIcon, null, tint = categoryColor, modifier = Modifier.size(24.dp))
            }
            
            Spacer(modifier = Modifier.width(12.dp))
            
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    calc.category.uppercase(),
                    fontSize = 10.sp,
                    color = categoryColor,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    calc.name,
                    fontSize = 15.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = appOnSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    readable(calc.description) ?: "",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = appTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun CalculatorCatalogCard(entry: CalculatorCatalogEntry, onClick: () -> Unit) {
    val categoryColor = getCategoryColor(entry.category)
    val categoryIcon = getCategoryIcon(entry.category)

    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = appCard),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(categoryColor.copy(alpha = 0.12f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(categoryIcon, null, tint = categoryColor, modifier = Modifier.size(24.dp))
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "${entry.source} · ${entry.category}".uppercase(),
                    fontSize = 10.sp,
                    color = categoryColor,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    readable(entry.title) ?: "",
                    fontSize = 15.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = appOnSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(readable(entry.description) ?: "", fontSize = 12.sp, lineHeight = 16.sp, color = appTextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun CalculatorUnavailableDetail(requestedId: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Unavailable offline", color = MedOrange, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(
            "The requested calculator ($requestedId) is not in the installed local catalog. No online lookup was attempted.",
            color = appTextSecondary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ImportedCalculatorDetail(entry: CalculatorCatalogEntry) {
    val definition = entry.importedDefinition ?: return
    val inputValues = remember(definition.sourceId) { mutableStateMapOf<String, String>() }
    fun currentInputs(): Map<String, String> =
        definition.fields.associate { field -> field.id to inputValues[field.id].orEmpty() }

    val currentInputSnapshot = currentInputs()
    var execution by remember(definition.sourceId) { mutableStateOf(ImportedCalculationState.initial(currentInputSnapshot)) }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val outputs = execution.outputs.takeIf { execution.inputSnapshot == currentInputSnapshot }.orEmpty()
    val visibleError = execution.error
        ?.takeIf { execution.inputSnapshot == currentInputSnapshot }
    val categoryColor = getCategoryColor(entry.category)

    if (entry.executionStatus != CalculatorExecutionStatus.VALIDATED) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("LOCAL REFERENCE", color = MedOrange, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            Text(readable(entry.description) ?: "", color = appTextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
            ImportedReferenceContent(definition, categoryColor)
        }
        return
    }

    val stateLabel = when {
        execution.loading -> "Calculating locally…"
        outputs.isNotEmpty() -> "Local results ready"
        visibleError != null -> "Local result unavailable"
        else -> ImportedCalculationMessages.inputNeeded()
    }
    val stateColor = when {
        execution.loading -> appTextSecondary
        outputs.isNotEmpty() -> categoryColor
        visibleError != null -> MedOrange
        else -> appTextSecondary
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("VALIDATED LOCAL FORMULA", color = categoryColor, fontWeight = FontWeight.Bold, fontSize = 11.sp)
        Text(readable(entry.description) ?: "", color = appTextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
        Text(stateLabel, color = stateColor, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        definition.fields.forEach { field ->
            val fieldLabel = readable(field.label).orEmpty().ifBlank { field.id }
            if (field.options.isNotEmpty()) {
                val options = field.options.map { option ->
                    option.copy(label = readable(option.label).orEmpty().ifBlank { option.value })
                }
                var expanded by remember(field.id) { mutableStateOf(false) }
                val selectedOption = options.firstOrNull { it.value == inputValues[field.id] }
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(fieldLabel, color = appTextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
                    ExposedDropdownMenuBox(
                        expanded = expanded,
                        onExpandedChange = { expanded = !expanded },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedTextField(
                            readOnly = true,
                            value = selectedOption?.label ?: "Select an option",
                            onValueChange = {},
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MedTeal,
                                unfocusedBorderColor = appBorder,
                                focusedContainerColor = appCard,
                                unfocusedContainerColor = appCard,
                                focusedTextColor = appOnSurface,
                                unfocusedTextColor = appOnSurface,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(),
                        )
                        ExposedDropdownMenu(
                            expanded = expanded,
                            onDismissRequest = { expanded = false },
                        ) {
                            options.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    onClick = {
                                        inputValues[field.id] = option.value
                                        execution = execution.inputsChanged(currentInputs())
                                        expanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            } else {
                OutlinedTextField(
                    value = inputValues[field.id].orEmpty(),
                    onValueChange = { value ->
                        inputValues[field.id] = value
                        execution = execution.inputsChanged(currentInputs())
                    },
                    label = { Text(fieldLabel) },
                    supportingText = CalculatorText.displayUnit(field.unit, field.label)?.let { unit -> { Text(unit) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Button(
            onClick = {
                focusManager.clearFocus()
                val snapshot = currentInputs()
                val numbers = definition.fields.associate { field ->
                    field.id to snapshot.getValue(field.id).trim().toDoubleOrNull()
                }
                if (numbers.values.any { it == null || !it.isFinite() }) {
                    execution = execution.inputsChanged(snapshot)
                        .correctableError("Enter a finite number for every local input.")
                } else {
                    val safeInputs = numbers.mapValues { it.value!! }
                    val started = execution.start(snapshot)
                    execution = started
                    scope.launch {
                        try {
                            val result = withTimeout(8_000L) {
                                withContext(Dispatchers.Default) {
                                    MdCalcFormulaEngine.evaluate(definition.equationLogicText.orEmpty(), safeInputs)
                                }
                            }
                            execution = execution.completeSuccess(started.generation, snapshot, result)
                        } catch (timeout: TimeoutCancellationException) {
                            val reason = FormulaFailureReason.EXECUTION_BUDGET
                            execution = execution.completeRuntimeFailure(
                                started.generation,
                                snapshot,
                                ImportedCalculationMessages.failure(reason),
                                reason,
                            )
                        } catch (error: FormulaRejected) {
                            execution = execution.completeRuntimeFailure(
                                started.generation,
                                snapshot,
                                ImportedCalculationMessages.failure(error.reason, detail = error.message),
                                error.reason,
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            val reason = FormulaFailureReason.RUNTIME
                            execution = execution.completeRuntimeFailure(
                                started.generation,
                                snapshot,
                                ImportedCalculationMessages.failure(reason),
                                reason,
                            )
                        }
                    }
                }
            },
            enabled = !execution.loading,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (execution.loading) "Calculating locally…" else "Calculate locally") }

        visibleError?.let {
            Card(
                colors = CardDefaults.cardColors(containerColor = MedOrange.copy(alpha = 0.12f)),
                border = BorderStroke(1.dp, MedOrange.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(it, color = appOnSurface, modifier = Modifier.padding(14.dp)) }
        }
        if (outputs.isNotEmpty()) {
            // Imported formulas often emit one real answer plus parallel copies of it under
            // internal names (`10495_AIRQ_result`). Show the first as the answer to use, and
            // keep the rest as supporting detail instead of three equal, ambiguous results.
            val answer = outputs.first()
            val supporting = outputs.drop(1)
            Text("Answer", color = categoryColor, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Card(
                colors = CardDefaults.cardColors(containerColor = appCard),
                border = BorderStroke(1.dp, categoryColor.copy(alpha = 0.4f)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    calculatorOutputName(answer.name)?.let {
                        Text(it, color = appTextSecondary, fontSize = 13.sp)
                    }
                    Text(
                        listOfNotNull(readable(answer.value), readable(answer.valueText))
                            .distinct()
                            .joinToString(" "),
                        color = appOnSurface,
                        fontWeight = FontWeight.Bold,
                        fontSize = 24.sp,
                    )
                    readable(answer.message)?.let {
                        Text(it, color = appOnSurface, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }
            }
            if (supporting.isNotEmpty()) {
                Text("Other results", color = appTextSecondary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Card(
                    colors = CardDefaults.cardColors(containerColor = appCard),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        supporting.forEachIndexed { index, output ->
                            if (index > 0) {
                                HorizontalDivider(
                                    color = appBorder.copy(alpha = 0.5f),
                                    modifier = Modifier.padding(vertical = 10.dp),
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                calculatorOutputName(output.name)?.let {
                                    Text(it, color = appTextSecondary, fontSize = 12.sp)
                                }
                                Text(
                                    listOfNotNull(readable(output.value), readable(output.valueText))
                                        .distinct()
                                        .joinToString(" "),
                                    color = appOnSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 16.sp,
                                )
                                readable(output.message)?.let { Text(it, color = appTextSecondary, fontSize = 13.sp) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportedReferenceContent(definition: ImportedCalculatorDefinition, categoryColor: Color) {
    definition.formula?.takeIf { it.isNotBlank() }?.let {
        Text("Local equation notes", color = categoryColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text(it, color = appTextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
    }
    readable(definition.details.whenToUseText)?.let {
        Text("When to use", color = categoryColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text(it, color = appTextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
    }
    readable(definition.details.notesText)?.let { Text(it, color = appTextSecondary, fontSize = 13.sp, lineHeight = 18.sp) }
    readable(definition.details.rawText)?.let {
        Text("Local details", color = categoryColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text(it, color = appTextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
    }
    if (definition.references.isNotEmpty()) {
        Text("References", color = categoryColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        definition.references.forEach { reference ->
            readable(reference.text)?.let { Text("• $it", color = appTextSecondary, fontSize = 12.sp, lineHeight = 16.sp) }
        }
    }
}

@Composable
fun CalculatorCatalogDetail(entry: CalculatorCatalogEntry) {
    val categoryColor = getCategoryColor(entry.category)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = appCard),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(entry.source.uppercase(), color = categoryColor, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(readable(entry.category) ?: "", color = appTextSecondary, fontSize = 13.sp)
                Text(readable(entry.description) ?: "", color = appOnSurface, fontSize = 14.sp, lineHeight = 20.sp)
            }
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = MedOrange.copy(alpha = 0.12f)),
            border = BorderStroke(1.dp, MedOrange.copy(alpha = 0.35f)),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (entry.executionStatus == CalculatorExecutionStatus.UNAVAILABLE_DATA) {
                    "Unavailable offline: the required local source data is missing."
                } else {
                    "Reference-only entry: local descriptive content is available, but a validated executable formula is not available."
                },
                color = appOnSurface,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(16.dp)
            )
        }
        if (entry.references.isNotEmpty()) {
            Text("References", color = categoryColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            entry.references.forEach { ref ->
                readable(ref)?.let { Text("• $it", color = appTextSecondary, fontSize = 12.sp, lineHeight = 16.sp) }
            }
        }
        entry.importedDefinition?.let { ImportedReferenceContent(it, categoryColor) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalculatorDetail(
    calculator: Calculator,
    initialAnswers: Map<String, CalcAnswer> = emptyMap()
) {
    val categoryColor = getCategoryColor(calculator.category)
    val canonicalInitialAnswers = remember(calculator, initialAnswers) {
        ClinicalToolEvaluator.canonicalInitialAnswers(calculator, initialAnswers)
    }
    val answers = remember(calculator, initialAnswers) {
        mutableStateMapOf<String, CalcAnswer>().apply {
            calculator.fields.forEach { field ->
                this[field.id] = canonicalInitialAnswers[field.id] ?: CalcAnswer.Unanswered
            }
        }
    }
    val numberInputs = remember(calculator, initialAnswers) {
        mutableStateMapOf<String, String>().apply {
            calculator.fields.forEach { field ->
                if (field.type == "number") {
                    this[field.id] = (answers[field.id] as? CalcAnswer.Number)?.value?.formatInput().orEmpty()
                }
            }
        }
    }

    val currentInputs = remember(answers.toMap()) {
        answers.mapNotNull { (id, answer) ->
            when (answer) {
                is CalcAnswer.Number -> id to answer.value
                is CalcAnswer.Choice -> id to answer.value
                CalcAnswer.Unanswered -> null
            }
        }.toMap()
    }

    val visibleFields = remember(calculator, currentInputs) {
        calculator.fields.filter { field ->
            isFieldVisible(calculator.id, field.id, currentInputs)
        }
    }

    val answerSnapshot = answers.toMap()
    val rawNumberInputSnapshot = numberInputs.toMap()
    val visibleFieldIds = visibleFields.map { it.id }.toSet()
    val evaluation = remember(calculator, answerSnapshot, visibleFieldIds, rawNumberInputSnapshot) {
        evaluateCalculatorForm(
            calculator = calculator,
            answers = answerSnapshot,
            visibleFieldIds = visibleFieldIds,
            rawNumberInputs = rawNumberInputSnapshot
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Calculator Info Card
        Card(
            colors = CardDefaults.cardColors(containerColor = appCard),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    calculator.category.uppercase(),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = categoryColor
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    readable(calculator.description) ?: "",
                    fontSize = 14.sp,
                    color = appOnSurface
                )
            }
        }

        // Fields Header
        Text("Inputs", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = categoryColor)

        // Render visible fields
        visibleFields.forEach { field ->
            val fieldError = (evaluation as? ToolEvaluation.Invalid)?.errors?.firstOrNull { it.fieldId == field.id }
            val fieldLabel = readable(field.label).orEmpty().ifBlank { field.id }
            val labelSuffix = if (field.required) " *" else " (optional)"
            val helpText = readable(field.helpText)
            val errorMessage = fieldError?.message?.let { readable(it) ?: it }
            if (field.type == "select") {
                val options = (field.options ?: emptyList()).map { option ->
                    option.copy(label = readable(option.label).orEmpty().ifBlank { option.value.toString() })
                }
                SelectField(
                    label = fieldLabel + labelSuffix,
                    options = options,
                    selectedValue = (answers[field.id] as? CalcAnswer.Choice)?.value,
                    onValueChange = { option -> answers[field.id] = CalcAnswer.Choice(option.value, option.label) },
                    isError = fieldError != null,
                    errorMessage = errorMessage,
                    helpText = helpText,
                )
            } else {
                val value = numberInputs[field.id] ?: ""
                val label = "$fieldLabel$labelSuffix${readable(field.unit)?.let { " ($it)" }.orEmpty()}"
                OutlinedTextField(
                    value = value,
                    onValueChange = { text ->
                        numberInputs[field.id] = text
                        answers[field.id] = text.toDoubleOrNull()?.let(CalcAnswer::Number) ?: CalcAnswer.Unanswered
                    },
                    label = { Text(label) },
                    isError = fieldError != null,
                    supportingText = (errorMessage ?: helpText)?.let { text -> { Text(text) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("calculator-input-${field.id}"),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = categoryColor,
                        unfocusedBorderColor = appBorder,
                        focusedContainerColor = appCard,
                        unfocusedContainerColor = appCard,
                        focusedTextColor = appOnSurface,
                        unfocusedTextColor = appOnSurface
                    ),
                    shape = RoundedCornerShape(12.dp)
                )
            }
        }

        // Action Buttons Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                onClick = {
                    answers.clear()
                    numberInputs.clear()
                    calculator.fields.forEach { field ->
                        answers[field.id] = CalcAnswer.Unanswered
                        if (field.type == "number") {
                            numberInputs[field.id] = ""
                        }
                    }
                },
                colors = ButtonDefaults.textButtonColors(contentColor = appTextSecondary)
            ) {
                Icon(medosIcon(MedosIcon.Refresh, AppSettings.iconStyle), null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Reset Inputs")
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        when (evaluation) {
            is ToolEvaluation.Incomplete -> {
                Card(colors = CardDefaults.cardColors(containerColor = appCard), shape = RoundedCornerShape(16.dp)) {
                    Text(
                        "Complete ${evaluation.missingFieldIds.size} required input${if (evaluation.missingFieldIds.size == 1) "" else "s"} to calculate.",
                        color = appTextSecondary,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            is ToolEvaluation.Invalid -> {
                Card(colors = CardDefaults.cardColors(containerColor = MedRed.copy(alpha = 0.12f)), shape = RoundedCornerShape(16.dp)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Correct invalid inputs", color = MedRed, fontWeight = FontWeight.Bold)
                        invalidFieldErrorLines(evaluation.errors, calculator.fields).forEach { line ->
                            Text(line, color = appOnSurface, fontSize = 13.sp)
                        }
                    }
                }
            }
            is ToolEvaluation.Ready -> {
                val result = evaluation.result
                val resultColor = resultBandColor(result.band?.color) ?: categoryColor
                Text("Result", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = categoryColor)
                Card(
                    colors = CardDefaults.cardColors(containerColor = resultColor.copy(alpha = 0.12f)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                    border = ButtonDefaults.outlinedButtonBorder.copy(brush = androidx.compose.ui.graphics.SolidColor(resultColor.copy(alpha = 0.4f)))
                ) {
                    Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        readable(result.unit)?.let { Text(it, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = resultColor) }
                        Text(readable(result.displayValue) ?: "", fontSize = 38.sp, fontWeight = FontWeight.Black, color = resultColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        readable(result.band?.label)?.let { Text(it, color = appOnSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                    }
                }
                readable(result.interpretation)?.let { interpretation ->
                    Text("Interpretation", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = categoryColor)
                    Text(interpretation, color = appOnSurface, fontSize = 14.sp)
                }
                readable(calculator.explanation)?.let { explanation ->
                    Text("About this calculator", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = categoryColor)
                    Text(explanation, color = appOnSurface, fontSize = 14.sp, lineHeight = 20.sp)
                }
                val implications = readableBulletLines(result.implications)
                if (implications.isNotEmpty()) {
                    Text("Clinical implications", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = categoryColor)
                    implications.forEach { Text(it, color = appOnSurface, fontSize = 13.sp) }
                }
                val suggestedActions = readableBulletLines(result.suggestedActions)
                if (suggestedActions.isNotEmpty()) {
                    Text("Next considerations", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = categoryColor)
                    suggestedActions.forEach { Text(it, color = appOnSurface, fontSize = 13.sp, lineHeight = 18.sp) }
                }
                val breakdown = readableLines(result.breakdown.map { component ->
                    val label = readable(component.label).orEmpty().ifBlank { "" }
                    val value = readable(component.value).orEmpty()
                    val unit = readable(component.unit)?.let { " $it" }.orEmpty()
                    "$label: $value$unit"
                })
                if (breakdown.isNotEmpty()) {
                    Text("How this result was calculated", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = categoryColor)
                    breakdown.forEach { Text(it, color = appOnSurface, fontSize = 13.sp, lineHeight = 18.sp) }
                }
                val limitations = readableBulletLines(result.limitations)
                if (limitations.isNotEmpty()) {
                    Text("Limitations", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = categoryColor)
                    limitations.forEach { Text(it, color = appOnSurface, fontSize = 13.sp) }
                }
                val references = readableBulletLines(result.references.map { it.text })
                if (references.isNotEmpty()) {
                    Text("References", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = categoryColor)
                    references.forEach { Text(it, color = appTextSecondary, fontSize = 12.sp, lineHeight = 16.sp) }
                }
            }
        }
        
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectField(
    label: String,
    options: List<CalcOption>,
    selectedValue: Double?,
    onValueChange: (CalcOption) -> Unit,
    isError: Boolean = false,
    errorMessage: String? = null,
    helpText: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedOption = selectedValue?.let { value -> options.firstOrNull { it.value == value } }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            readOnly = true,
            value = selectedOption?.label ?: "Select an option",
            onValueChange = {},
            label = { Text(label) },
            isError = isError,
            supportingText = (errorMessage ?: helpText)?.let { text -> { Text(text) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MedTeal,
                unfocusedBorderColor = appBorder,
                focusedContainerColor = appCard,
                unfocusedContainerColor = appCard,
                focusedTextColor = appOnSurface,
                unfocusedTextColor = appOnSurface
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor()
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    onClick = {
                        onValueChange(option)
                        expanded = false
                    }
                )
            }
        }
    }
}

private fun Double.formatInput(): String =
    if (this == toInt().toDouble()) toInt().toString() else toString()
