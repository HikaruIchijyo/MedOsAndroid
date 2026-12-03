package com.example.myapplication

import android.app.Application
import android.content.Context
import com.example.myapplication.data.CalculatorCatalogRepository
import com.example.myapplication.data.CompanionAccounts
import com.example.myapplication.data.ContentCredentials
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MedOSApplication : Application() {
    internal val contentCredentials by lazy { ContentCredentials(this) }

    override fun onCreate() {
        super.onCreate()
        // The imported calculator catalog takes seconds to build on a cold process. Build it
        // once here, off the main thread, so opening Calculators shows it at once.
        CoroutineScope(Dispatchers.IO).launch { CalculatorCatalogRepository.preload(this@MedOSApplication) }
    }
}

internal fun Context.contentCredentials(): ContentCredentials =
    (this as? com.example.myapplication.data.MediaReadContext)?.reader?.credentials ?:
    (CompanionAccounts.raw(this).applicationContext.let(CompanionAccounts::raw) as MedOSApplication).contentCredentials
