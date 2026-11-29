package com.medos.mobile

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.medos.mobile.data.packs.DeviceConverter
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.ui.ConverterController

/** Application context holder, set once by MainActivity so platform hooks can start services. */
object AndroidEnv {
    @Volatile
    var appContext: Context? = null

    /** The foreground Activity, so the confirmed Home-back prompt can finish it. */
    @Volatile
    var activity: Activity? = null

    /** Observed by the in-app storage prompt; updated by MainActivity whenever access may have changed. */
    val storageGranted = mutableStateOf(true)
    var requestStorageAccess: (() -> Unit)? = null

    /** Android 13+ notification permission state, refreshed by MainActivity after the request. */
    @Volatile
    var notificationsGranted = true
}

/**
 * Runs the on-device converter in the background (plan 7.5).
 *
 * A foreground service with an ongoing progress notification is the only way a multi-gigabyte,
 * multi-minute conversion survives the screen going off and the app being backgrounded. A partial
 * wake lock keeps the CPU on; every step reports into [ConverterController], which the Convert
 * screen and the notification both read. Cancel is an Intent action that flips a flag the engine
 * checks between steps, and the engine deletes its own temp tree when it sees it.
 */
class ConverterService : Service() {

    companion object {
        const val ACTION_START = "com.medos.mobile.converter.START"
        const val ACTION_CANCEL = "com.medos.mobile.converter.CANCEL"
        const val EXTRA_SOURCES = "sources"
        const val EXTRA_PACKS_ROOT = "packsRoot"
        private const val CHANNEL = "medos-conversion"
        private const val NOTIFICATION_ID = 4401
        @Volatile
        var cancelRequested = false
    }

    private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            cancelRequested = true
            ConverterController.line("Cancel requested — finishing the current step…")
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START || worker?.isAlive == true) return START_NOT_STICKY

        val sources = intent.getStringArrayExtra(EXTRA_SOURCES)?.toList().orEmpty()
        val packsRoot = intent.getStringExtra(EXTRA_PACKS_ROOT).orEmpty()
        if (sources.isEmpty() || packsRoot.isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }

        cancelRequested = false
        createChannel()
        notify("Starting conversion", 0, 0, false)
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MedOS:convert")?.apply {
                setReferenceCounted(false)
                acquire(10 * 60 * 60 * 1000L) // 10 h ceiling: a killed service must not hold a wakelock forever.
            }
        }.getOrNull()

        worker = Thread({ runConversion(sources, packsRoot) }, "medos-converter").apply { start() }
        return START_NOT_STICKY
    }

    private fun runConversion(sources: List<String>, packsRoot: String) {
        val store = JvmPackStore(packsRoot)
        val converter = DeviceConverter(store)
        var ok = 0
        try {
            sources.forEachIndexed { i, path ->
                if (cancelRequested) return@forEachIndexed
                val name = path.substringAfterLast('/')
                ConverterController.update(name, "starting", i, sources.size, 0, 0)
                notify("Converting $name", i, sources.size, true)
                val outcome = converter.convert(path, { p ->
                    ConverterController.update(p.file, p.stage, p.index, p.count, p.bytes, p.totalBytes)
                    if (p.totalBytes > 0) {
                        notify("${p.stage} · ${p.file}", p.bytes.toInt(), p.totalBytes.toInt(), false)
                    } else {
                        notify("${p.stage} · ${p.file}", p.index, p.count, true)
                    }
                }, { cancelRequested }, secret = ConverterController.secret)
                if (outcome.ok) ok++
                ConverterController.line("${if (outcome.ok) "OK" else "FAIL"} · ${outcome.message}")
            }
            val summary = if (cancelRequested) "Conversion cancelled · $ok of ${sources.size} done"
            else "$ok of ${sources.size} converted"
            ConverterController.finish(summary)
            notify(summary, 0, 0, false, done = true)
        } catch (t: Throwable) {
            val message = t.message ?: t::class.simpleName ?: "Conversion failed"
            ConverterController.finish("Conversion failed: $message")
            notify("Conversion failed: $message", 0, 0, false, done = true)
        } finally {
            runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
            wakeLock = null
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Pack conversion", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress of on-device pack conversion"
            },
        )
    }

    private fun notify(text: String, progress: Int, max: Int, indeterminate: Boolean, done: Boolean = false) {
        // The launcher activity lives in the app module, which shared code cannot reference; ask
        // PackageManager for the app's own launch intent instead.
        val openIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val open = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, ConverterService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MedOS converter")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(!done)
            .setOnlyAlertOnce(true)
            .setProgress(max, progress, indeterminate && !done)
        if (!done) builder.addAction(0, "Cancel", cancel)
        val notification = builder.build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        cancelRequested = true
        worker?.interrupt()
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        super.onDestroy()
    }
}
