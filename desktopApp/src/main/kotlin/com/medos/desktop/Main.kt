package com.medos.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.medos.mobile.data.DesktopPilotRepository
import com.medos.mobile.data.DesktopSettingsStorage
import com.medos.mobile.ui.MedApp

fun main() = application {
    val state = rememberWindowState(size = DpSize(1280.dp, 820.dp))
    Window(onCloseRequest = ::exitApplication, title = "MedOS", state = state) {
        MedApp(DesktopSettingsStorage(), DesktopPilotRepository())
    }
}
