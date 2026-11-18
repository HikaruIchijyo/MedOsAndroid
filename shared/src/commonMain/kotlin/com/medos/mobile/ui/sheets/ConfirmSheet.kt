package com.medos.mobile.ui.sheets

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.Module
import com.medos.mobile.data.fmt
import com.medos.mobile.ui.components.*

@Composable
fun ConfirmRemoveSheet(module: Module, onCancel: () -> Unit, onConfirm: () -> Unit) {
    SheetColumn {
        SheetHeader("Remove ${module.name}?")
        MedCard {
            Text(
                "This frees ${module.sizeMb.toDouble().fmt(1)} MB on your device. You can install it again from Modules at any time.",
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onCancel, Modifier.weight(1f).height(48.dp)) { Text("Cancel") }
            Button(
                onConfirm, Modifier.weight(1f).height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.surface),
            ) { Text("Remove") }
        }
    }
}
