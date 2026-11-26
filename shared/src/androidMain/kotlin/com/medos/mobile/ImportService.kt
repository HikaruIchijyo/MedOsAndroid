package com.medos.mobile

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.medos.mobile.data.Diagnostics
import com.medos.mobile.ui.ImportForeground
import com.medos.mobile.ui.sizeLabel

/**
 * Keeps a pack import alive in the background (plan C1).
 *
 * The import itself runs in the application-scoped coroutine owned by [com.medos.mobile.ui.ImportController];
 * this service exists to raise the process to foreground importance (so Android will not kill it
 * mid-import) and to hold a partial wake lock (so the CPU stays on with the screen off). An ongoing
 * notification shows live progress and reopens the app on tap. No work is done on a service thread,
 * so there is no second engine to keep in sync with the controller.
 */
class ImportService : Service() {

    companion object {
        const val ACTION_START = "com.medos.mobile.import.START"
        const val ACTION_STOP = "com.medos.mobile.import.STOP"
        const val EXTRA_LABEL = "label"
        private const val CHANNEL = "medos-import"
        private const val NOTIFICATION_ID = 4402

        /** The live instance, so the controller's progress callback can refresh its notification. */
        @Volatile
        private var instance: ImportService? = null

        fun refresh() = instance?.refreshNotification()

        fun stop() {
            instance?.let { ctx ->
                runCatching { ctx.startService(Intent(ctx, ImportService::class.java).setAction(ACTION_STOP)) }
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                finish()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (started) {
                    refreshNotification()
                    return START_NOT_STICKY
                }
                started = true
                instance = this
                val label = Diagnostics.sanitizeFileName(intent.getStringExtra(EXTRA_LABEL).orEmpty())
                createChannel()
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = runCatching {
                    pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MedOS:import")?.apply {
                        setReferenceCounted(false)
                        // 10 h ceiling: a killed service must not hold a wake lock forever.
                        acquire(10 * 60 * 60 * 1000L)
                    }
                }.getOrNull()
                notify("Importing $label", indeterminate = true)
            }
            else -> return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Pack import", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress of pack imports running in the background"
            },
        )
    }

    private fun refreshNotification() {
        if (!started) return
        val f = ImportForeground
        val text = buildString {
            append(f.stage.replaceFirstChar { it.uppercase() })
            if (f.label.isNotBlank()) append(" · ${Diagnostics.sanitizeFileName(f.label)}")
            if (f.total > 0) append(" · ${sizeLabel(f.done)}/${sizeLabel(f.total)}")
            if (f.totalFiles > 0) append(" · ${f.doneFiles}/${f.totalFiles} files")
            if (f.speedBps > 0L) {
                append(" · ${sizeLabel(f.speedBps)}/s")
                if (f.etaSeconds >= 0L) append(" · ETA ${f.etaSeconds}s")
            }
        }
        val percent = if (f.total > 0) (f.done * 100 / f.total).toInt() else -1
        notify(text, percent = percent)
    }

    private fun notify(
        text: String,
        percent: Int = -1,
        indeterminate: Boolean = false,
    ) {
        val openIntent = (packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)).apply {
            // A notification tap must never replay the VIEW/SEND extras that originally started an
            // import: MainActivity would stage and import the file a second time.
            data = null
            removeExtra(Intent.EXTRA_STREAM)
        }
        val open = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MedOS import")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (percent >= 0) builder.setProgress(100, percent, false)
        else builder.setProgress(0, 0, indeterminate)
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

    private fun finish() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        started = false
        instance = null
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        instance = null
        super.onDestroy()
    }
}
