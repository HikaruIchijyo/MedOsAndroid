package com.medos.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.medos.mobile.data.AndroidSettingsStorage
import com.medos.mobile.data.SqliteMedRepository
import com.medos.mobile.data.SqliteUserDataStore
import com.medos.mobile.data.packs.JvmPackInstaller
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.ui.MedApp
import com.medos.mobile.ui.PackSources
import com.medos.mobile.ui.StartupImport
import java.io.File

class MainActivity : ComponentActivity() {

    private val legacyStorage = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private lateinit var root: File
    private lateinit var store: JvmPackStore
    private lateinit var installer: JvmPackInstaller
    private lateinit var repo: SqliteMedRepository
    private var bootstrapped = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AndroidEnv.appContext = applicationContext
        AndroidEnv.activity = this
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false

        // Packs live on shared storage so they can be copied over USB or downloaded and imported:
        // /sdcard/MedOs/<pack>.zip is picked up, /sdcard/MedOs/packs/<id>/ is where they are installed.
        root = File(Environment.getExternalStorageDirectory(), "MedOs")
        store = JvmPackStore(File(root, "packs").absolutePath)
        installer = JvmPackInstaller(store)
        repo = SqliteMedRepository(store)

        // All user state now lives in a local SQLite DB under the MedOs root. The old prefs are
        // passed in only so their values can be migrated once on first launch.
        val storage = SqliteUserDataStore(root.absolutePath, AndroidSettingsStorage(applicationContext))

        // SAF folder picking is the non-scary primary path for choosing a conversion source.
        // All-files access stays an explicit opt-in: the in-app banner calls this only on a tap,
        // and on old Androids the ordinary runtime permission is requested up front.
        AndroidEnv.requestStorageAccess = { openAllFilesSettings() }
        AndroidEnv.storageGranted.value = hasStorageAccess()

        setContent {
            MedApp(storage, repo, PackSources(store, installer, root.absolutePath))
        }
        if (Build.VERSION.SDK_INT <= 29) legacyStorage.launch(
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
        )
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onStart() {
        super.onStart()
        // Packs can only be installed once the user has granted storage access. Refresh the prompt's
        // state on every return, and try the bootstrap again until it works.
        AndroidEnv.storageGranted.value = hasStorageAccess()
        if (!bootstrapped && hasStorageAccess()) {
            bootstrapped = true
            Thread(::bootstrap, "pack-bootstrap").start()
        }
    }

    /**
     * Hands the packs over, then lets the UI do the import:
     *
     * 1. any pack file Buddy copied into `Download/Buddy` is moved into `/sdcard/MedOs`;
     * 2. [StartupImport] is raised, so `MedApp` scans `/sdcard/MedOs` and imports whatever is new
     *    on the IO dispatcher with its log sheet open — never on this thread, never behind a still
     *    screen, and every step is written to `/sdcard/MedOs/import.log`.
     */
    private fun bootstrap() {
        try {
            root.mkdirs()
            val inbox = File(Environment.getExternalStorageDirectory(), "Download/Buddy")
            // Buddy can only write into Download/Buddy, the app only into its own folder: the hand-off
            // is a rename of every pack file, .zip packs and bare .db databases alike.
            val zips = inbox.listFiles { f ->
                f.isFile && listOf(".zip", ".db", ".sqlite", ".sqlite3").any { f.name.endsWith(it, ignoreCase = true) }
            }.orEmpty()
            for (zip in zips) {
                val dest = File(root, zip.name)
                if (!dest.exists()) zip.renameTo(dest)
            }
        } catch (_: Throwable) {
            // The import sheet reports what it finds; a move that fails just leaves the file behind.
        } finally {
            runOnUiThread { StartupImport.requested = true }
        }
    }

    private fun hasStorageAccess(): Boolean = if (Build.VERSION.SDK_INT >= 30) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    /** Opt-in all-files access on 30+ (packs are gigabytes, so they stay where the user put them). */
    private fun openAllFilesSettings() {
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                )
            }
        } else {
            legacyStorage.launch(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
            )
        }
    }
}
