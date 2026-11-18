package com.medos.desktop

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.res.useResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.medos.mobile.data.DesktopSettingsStorage
import com.medos.mobile.data.EmptyMedRepository
import com.medos.mobile.ui.MedApp

fun main() = application {
    val state = rememberWindowState(size = DpSize(1280.dp, 820.dp))
    val icon = BitmapPainter(useResource("icon-512.png", ::loadImageBitmap))
    Window(onCloseRequest = ::exitApplication, title = "MedOS", icon = icon, state = state) {
        MedApp(DesktopSettingsStorage(), EmptyMedRepository)
    }
}
