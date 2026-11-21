package com.medos.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.medos.mobile.AppLock
import com.medos.mobile.data.AppViewModel
import com.medos.mobile.ui.components.MedButton
import com.medos.mobile.ui.components.MedLogo
import com.medos.mobile.ui.theme.Med

/** Shown once, the first time the app is installed and opened. The name stays local to the device. */
@Composable
fun OnboardingScreen(vm: AppViewModel, onDone: () -> Unit, onImport: () -> Unit = {}) {
    var name by remember { mutableStateOf(vm.settings.profileName) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        MedLogo(logoSize = 72.dp)
        Spacer(Modifier.height(20.dp))
        Text("Welcome to MedOS", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "Your offline medical library. MedOS ships with no patient data — content appears only when you import a pack.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            name, { name = it },
            label = { Text("Your name (optional)") },
            placeholder = { Text("e.g. Alex") },
            singleLine = true, maxLines = 1,
            modifier = Modifier.fillMaxWidth(0.85f),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Only used to greet you on this device. Nothing is sent anywhere.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        MedButton(
            "Get started",
            {
                vm.setProfileName(name.trim())
                vm.finishOnboarding()
                onDone()
            },
            primary = true, icon = Icons.Rounded.MedicalServices,
        )
        Spacer(Modifier.height(10.dp))
        // A fresh install ships with no medical data. Let the user bring in the full content ZIP
        // straight away instead of hunting for Settings › Modules after onboarding.
        MedButton(
            "Import full app data (.zip)",
            {
                vm.setProfileName(name.trim())
                vm.finishOnboarding()
                onImport()
            },
            icon = Icons.Rounded.FolderZip,
        )
    }
}

/** Gate in front of the app when App lock is enabled: the OS owns authentication. */
@Composable
fun AppLockScreen(lock: AppLock, onUnlocked: () -> Unit) {
    var message by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.Lock, null, Modifier.size(64.dp), tint = Med.extras.teal.fg)
        Spacer(Modifier.height(18.dp))
        Text("MedOS is locked", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Use your device's fingerprint, face or screen lock to continue.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        message?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = Med.extras.rose.fg, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(28.dp))
        if (lock.available) {
            MedButton(
                "Unlock",
                { lock.authenticate(onUnlocked) { err -> message = err } },
                primary = true, icon = Icons.Rounded.Fingerprint,
            )
        } else {
            Text(
                "No device lock is configured. Set a PIN, pattern or password in Android settings, or turn App lock off in MedOS settings.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            MedButton("Continue without locking", onUnlocked)
        }
    }
}
