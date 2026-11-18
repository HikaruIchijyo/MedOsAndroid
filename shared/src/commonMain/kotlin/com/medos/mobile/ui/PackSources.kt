package com.medos.mobile.ui

import androidx.compose.runtime.staticCompositionLocalOf
import com.medos.mobile.data.packs.PackInstaller
import com.medos.mobile.data.packs.PackStore

/**
 * Where packs are installed and where the app looks for new `.zip` files.
 *
 * On the phone the store is `/sdcard/MedOs/packs` and zips are picked up from `/sdcard/MedOs`, so
 * the user can copy a pack over USB or download it and just tap import. On the desktop it is
 * `~/MedOs` with the same layout.
 */
class PackSources(
    val store: PackStore,
    val installer: PackInstaller,
    val importFolder: String,
)

val LocalPacks = staticCompositionLocalOf<PackSources?> { null }
