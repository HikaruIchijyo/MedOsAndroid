package com.medos.mobile

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.medos.mobile.data.AndroidPilotRepository
import com.medos.mobile.data.AndroidSettingsStorage
import com.medos.mobile.ui.MedApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        val storage = AndroidSettingsStorage(applicationContext)
        val pilot = AndroidPilotRepository(applicationContext)
        setContent { MedApp(storage, pilot) }
    }
}
