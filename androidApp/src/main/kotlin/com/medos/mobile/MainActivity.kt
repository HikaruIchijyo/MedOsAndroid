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
import com.medos.mobile.data.packs.JvmPackInstaller
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.ui.MedApp
import com.medos.mobile.ui.PackSources
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val legacyStorage = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    private lateinit var root: File
    private lateinit var store: JvmPackStore
    private lateinit var installer: JvmPackInstaller
    private lateinit var repo: SqliteMedRepository
    private var bootstrapped = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false

        // Packs live on shared storage so they can be copied over USB or downloaded and imported:
        // /sdcard/MedOs/<pack>.zip is picked up, /sdcard/MedOs/packs/<id>/ is where they are installed.
        root = File(Environment.getExternalStorageDirectory(), "MedOs")
        store = JvmPackStore(File(root, "packs").absolutePath)
        installer = JvmPackInstaller(store)
        repo = SqliteMedRepository(store)

        val storage = AndroidSettingsStorage(applicationContext)
        setContent {
            MedApp(storage, repo, PackSources(store, installer, root.absolutePath))
        }
        ensureStorageAccess()
    }

    override fun onStart() {
        super.onStart()
        // Packs can only be installed once the user has granted storage access, which happens in
        // Settings, so try again every time the app comes back to the front until it works.
        if (!bootstrapped && hasStorageAccess()) {
            bootstrapped = true
            Thread(::bootstrap, "pack-bootstrap").start()
        }
    }

    /**
     * Puts the packs where the user expects them and installs whatever is new:
     *
     * 1. any pack file Buddy copied into `Download/Buddy` is moved into `/sdcard/MedOs`;
     * 2. every pack file in `/sdcard/MedOs` that is new or a newer version is installed into
     *    `/sdcard/MedOs/packs/<id>/`, verified file by file against its manifest;
     * 3. a line per step is appended to `/sdcard/MedOs/import.log`.
     */
    private fun bootstrap() {
        val log = StringBuilder()
        fun line(text: String) {
            log.append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append(' ').append(text).append('\n')
        }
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
                when {
                    dest.exists() -> line("kept ${dest.name}; left ${zip.name} in Download/Buddy")
                    zip.renameTo(dest) -> line("moved ${zip.name} to ${dest.parent}")
                    else -> line("could not move ${zip.name}")
                }
            }

            val pending = installer.pending(root.absolutePath)
            if (pending.isEmpty()) line("no new packs")
            for (zip in pending) {
                line("importing ${zip.name} (${zip.bytes / 1_000_000} MB)")
                val result = installer.importFile(zip.path)
                line(
                    if (result.ok) "installed ${result.packId}: ${result.files} files, ${result.bytes / 1_000_000} MB"
                    else "failed ${result.packId}: ${result.message}",
                )
            }
            repo.invalidate()
        } catch (t: Throwable) {
            line("error: ${t.message ?: t::class.simpleName}")
        } finally {
            runCatching { File(root, "import.log").appendText(log.toString()) }
        }
    }

    private fun hasStorageAccess(): Boolean = if (Build.VERSION.SDK_INT >= 30) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    /** All-files access on 30+ (packs are gigabytes, so they stay where the user put them), legacy read on 29-. */
    private fun ensureStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) {
                runCatching {
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                    )
                }
            }
        } else {
            legacyStorage.launch(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
            )
        }
    }
}
