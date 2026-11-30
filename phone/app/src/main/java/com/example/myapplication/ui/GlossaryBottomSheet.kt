package com.example.myapplication.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.ConceptLink
import com.example.myapplication.data.GlossaryTerm
import com.example.myapplication.data.SearchService
import com.example.myapplication.data.UmlsRepository
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.example.myapplication.ui.theme.MedGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appSurfaceVariant
import com.example.myapplication.ui.theme.MedOrange
import com.example.myapplication.ui.theme.MedPurple
import com.example.myapplication.ui.theme.MedTeal
import com.example.myapplication.ui.theme.appOnSurface
import com.example.myapplication.ui.theme.appTextSecondary
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlossaryBottomSheet(
    term: String,
    onDismissRequest: () -> Unit,
    onConceptLinkClicked: (source: String, id: String) -> Unit
) {
    val context = LocalContext.current
    var glossaryTerm by remember { mutableStateOf<GlossaryTerm?>(null) }
    var conceptLinks by remember { mutableStateOf<List<ConceptLink>>(emptyList()) }
    var umlsConcept by remember { mutableStateOf<UmlsRepository.UmlsConcept?>(null) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(term) {
        isLoading = true
        umlsConcept = null
        // UMLS concept (definition + ICD/SNOMED codes + synonyms) from umls_lite.
        umlsConcept = withContext(Dispatchers.IO) { UmlsRepository.concept(context, term) }
        // Fetch definition
        val gTerm = SearchService.getGlossaryDefinition(context, term)
        glossaryTerm = gTerm
        
        // Fetch concept links if we have source details
        val referenceLinks = SearchService.getReferenceLookupLinks(context, term)
        if (gTerm != null && gTerm.sourceId != null && gTerm.source != null) {
            conceptLinks = (referenceLinks + SearchService.getConceptLinks(context, gTerm.sourceId, gTerm.source))
                .distinctBy { "${it.sourceB}:${it.idB}:${it.titleB}" }
        } else {
            // Try fetching links using the term itself as sourceId/title match if no exact term row
            conceptLinks = (referenceLinks + SearchService.getConceptLinks(context, term, "glossary"))
                .distinctBy { "${it.sourceB}:${it.idB}:${it.titleB}" }
        }
        isLoading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 40.dp)
        ) {
            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MedTeal)
                }
            } else {
                val g = glossaryTerm
                if (g != null) {
                    Text(
                        text = g.term,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = MedTeal
                    )
                    
                    if (!g.expansion.isNullOrEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = g.expansion,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MedPurple
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = g.definition ?: "No definition details available.",
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        lineHeight = 22.sp
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Source: ${g.source?.uppercase() ?: "Unknown"}",
                        fontSize = 12.sp,
                        color = appTextSecondary
                    )
                } else if (umlsConcept == null) {
                    // ── Styled "not found" state ──────────────────────────────
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = appSurfaceVariant),
                        border = BorderStroke(1.dp, appBorder),
                        shape  = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier            = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.SearchOff,
                                contentDescription = null,
                                tint     = MedOrange,
                                modifier = Modifier.padding(bottom = 10.dp)
                            )
                            Text(
                                text       = "No definition found",
                                fontWeight = FontWeight.Bold,
                                fontSize   = 15.sp,
                                color      = appOnSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text     = "\"$term\" is not in the local glossary database.",
                                fontSize = 13.sp,
                                color    = appTextSecondary,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                lineHeight = 18.sp
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                val umls = umlsConcept
                if (umls != null) {
                    Spacer(modifier = Modifier.height(18.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("UMLS Concept", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MedGreen)
                        if (umls.semanticGroup.isNotBlank()) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                umls.semanticGroup.replaceFirstChar { it.uppercase() },
                                fontSize = 12.sp, color = MedPurple, fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    if (!umls.definition.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            umls.definition,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 20.sp
                        )
                    }
                    if (umls.codes.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            umls.codes.forEach { code ->
                                AssistChip(
                                    onClick = {},
                                    label = { Text("${code.vocab} ${code.code}", fontSize = 12.sp) }
                                )
                            }
                        }
                    }
                    if (umls.synonyms.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "Also known as: " + umls.synonyms.take(6).joinToString(", "),
                            fontSize = 12.sp, color = appTextSecondary, lineHeight = 18.sp
                        )
                    }
                }

                if (conceptLinks.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(20.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Related Concepts",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MedTeal
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(conceptLinks) { link ->
                            // Determine which side is the "other" side of the link
                            val displayTitle: String
                            val targetSource: String
                            val targetId: String

                            // Compare with term or glossaryTerm's sourceId
                            val isSourceA = glossaryTerm?.sourceId.equals(link.idA, ignoreCase = true) || 
                                            term.equals(link.titleA, ignoreCase = true)
                            
                            if (isSourceA) {
                                displayTitle = link.titleB
                                targetSource = link.sourceB
                                targetId = link.idB
                            } else {
                                displayTitle = link.titleA
                                targetSource = link.sourceA
                                targetId = link.idA
                            }

                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onConceptLinkClicked(targetSource, targetId)
                                    },
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = displayTitle,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = targetSource.uppercase(),
                                            fontSize = 11.sp,
                                            color = MedPurple,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text(
                                        text = "${(link.similarity * 100).toInt()}% match",
                                        fontSize = 12.sp,
                                        color = MedTeal,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
