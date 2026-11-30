package com.example.myapplication.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.pdf.PdfDocument
import androidx.pdf.SandboxedPdfLoader
import androidx.pdf.compose.PdfViewer
import androidx.pdf.compose.PdfViewerState
import com.example.myapplication.ui.theme.appBg
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appOnBg
import com.example.myapplication.ui.theme.appTextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Minimal in-app PDF reader for the bundled AHA provider manuals — reuses the
 * same androidx.pdf viewer the Library uses, but standalone (no chapter DB),
 * so the ACLS module stays self-contained. Fully offline.
 */
@Composable
fun AclsPdfScreen(file: File, title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val loader = remember { SandboxedPdfLoader(context) }
    val state = remember(file.absolutePath) { PdfViewerState() }
    var doc by remember(file.absolutePath) { mutableStateOf<PdfDocument?>(null) }
    var error by remember(file.absolutePath) { mutableStateOf<String?>(null) }

    LaunchedEffect(file.absolutePath) {
        try {
            doc = withContext(Dispatchers.IO) { loader.openDocument(Uri.fromFile(file)) }
        } catch (e: Exception) {
            error = "Could not open this manual. Re-import the data bundle."
        }
    }
    DisposableEffect(file.absolutePath) {
        onDispose { try { doc?.close() } catch (_: Exception) {} }
    }

    Column(modifier = modifier.fillMaxSize().background(appBg)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(48.dp).testTag("acls-pdf-back"),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = appTextSecondary)
            }
            Spacer(Modifier.width(10.dp))
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = appOnBg, maxLines = 2, modifier = Modifier.weight(1f))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(appBorder))
        Box(modifier = Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
            val d = doc
            when {
                error != null -> Text(error!!, fontSize = 13.sp, color = appTextSecondary, modifier = Modifier.padding(24.dp))
                d == null -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(color = androidx.compose.ui.graphics.Color(0xFFE11D48))
                    Spacer(Modifier.height(12.dp))
                    Text("Opening manual…", fontSize = 12.sp, color = appTextSecondary)
                }
                else -> PdfViewer(pdfDocument = d, state = state, modifier = Modifier.fillMaxSize())
            }
        }
    }
}
