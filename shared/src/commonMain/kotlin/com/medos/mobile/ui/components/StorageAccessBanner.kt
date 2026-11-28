package com.medos.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.medos.mobile.rememberStorageAccess

/**
 * A slim, non-blocking prompt shown only when the plain-path pack store has no access. All-files
 * access is an explicit opt-in (SAF folder picking covers choosing a conversion source), so the user
 * is told plainly why packs cannot be read yet and given one button to grant it. Nothing is granted
 * or navigated to without that tap.
 */
@Composable
fun StorageAccessBanner(modifier: Modifier = Modifier) {
    val access = rememberStorageAccess()
    if (access.granted) return
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(shape)
            .statusBarsPadding()
            .background(MaterialTheme.colorScheme.errorContainer)
            .clickable { access.request() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Rounded.FolderOff, null, tint = MaterialTheme.colorScheme.onErrorContainer)
        Column(Modifier.weight(1f)) {
            Text("Pack storage is off", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(
                "Grant file access to read and install packs from shared storage.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
        TextButton(onClick = { access.request() }) {
            Text("Grant", color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}
