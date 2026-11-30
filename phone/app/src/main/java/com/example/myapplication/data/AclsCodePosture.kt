package com.example.myapplication.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

data class AclsNotificationPlatformAvailability(
    val notificationsEnabled: Boolean,
    val channelImportance: Int?,
)

/**
 * Composition-owned device posture + notification for a visible ACLS code screen.
 *
 * While the code composition is active, this helper best-effort raises media
 * volume, applies Do-Not-Disturb only when access was already granted, and
 * posts/updates a silent ongoing notification when notification permission is
 * available. Leaving the composition calls [restore], so this does not claim
 * foreground-service or background-survival behavior.
 */
object AclsCodePosture {
    private const val CHANNEL = "acls_code"
    private const val NOTIF_ID = 47021

    private var savedVolume: Int? = null
    private var changedDnd = false

    fun enter(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            if (savedVolume == null) {
                savedVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                // Raise toward max but leave a hair of headroom to avoid distortion.
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * 0.9f).toInt().coerceAtLeast(1), 0)
            }
        } catch (_: SecurityException) { /* volume locked by policy */ }

        // Only silence interruptions if the user already granted DnD access; never prompt.
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (nm != null && nm.isNotificationPolicyAccessGranted &&
                nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
            ) {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
                changedDnd = true
            }
        } catch (_: Exception) { /* ignore */ }
    }

    fun restore(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        savedVolume?.let { v ->
            try { am?.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) } catch (_: SecurityException) {}
            savedVolume = null
        }
        if (changedDnd) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            } catch (_: Exception) {}
            changedDnd = false
        }
        cancel(context)
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL) == null) {
            val ch = NotificationChannel(CHANNEL, "Active code", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Ongoing resuscitation timer"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    /** Current OS/app/channel availability. A missing channel has no blocked importance yet. */
    fun notificationAvailability(context: Context): AclsNotificationPlatformAvailability {
        val enabled = try {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        } catch (_: Exception) {
            false
        }
        val importance = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.getNotificationChannel(CHANNEL)?.importance
            } catch (_: Exception) {
                NotificationManager.IMPORTANCE_NONE
            }
        } else null
        return AclsNotificationPlatformAvailability(enabled, importance)
    }

    /** Post/update the composition-owned clock, returning false when Android rejects it. */
    fun update(context: Context, algoTitle: String, clock: String, line: String): Boolean {
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            ensureChannel(nm)
            val availability = notificationAvailability(context)
            if (!availability.notificationsEnabled ||
                availability.channelImportance == NotificationManager.IMPORTANCE_NONE
            ) return false
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val pi = launch?.let {
                PendingIntent.getActivity(
                    context,
                    0,
                    it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
            val notif = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_recent_history)
                .setContentTitle("$algoTitle · $clock")
                .setContentText(line)
                .setOngoing(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pi)
                .build()
            nm.notify(NOTIF_ID, notif)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun cancel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        try { nm?.cancel(NOTIF_ID) } catch (_: Exception) {}
    }
}
