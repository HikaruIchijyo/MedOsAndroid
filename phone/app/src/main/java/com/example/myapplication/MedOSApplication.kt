package com.example.myapplication

import android.app.Application
import android.content.Context
import com.example.myapplication.data.CompanionAccounts
import com.example.myapplication.data.ContentCredentials

class MedOSApplication : Application() {
    internal val contentCredentials by lazy { ContentCredentials(this) }
}

internal fun Context.contentCredentials(): ContentCredentials =
    (this as? com.example.myapplication.data.MediaReadContext)?.reader?.credentials ?:
    (CompanionAccounts.raw(this).applicationContext.let(CompanionAccounts::raw) as MedOSApplication).contentCredentials
