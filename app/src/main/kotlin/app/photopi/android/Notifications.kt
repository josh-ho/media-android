package app.photopi.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object Notifications {
    const val CHANNEL_BACKUP = "backup"
    const val CHANNEL_ALERTS = "alerts"
    const val PROGRESS_ID = 1

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_BACKUP, "Backup progress", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows progress while photos upload to your Pi."
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Problems", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Backups stalled, your Pi's drive nearly full, or the certificate expiring."
            },
        )
    }

    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun progress(context: Context, progress: BackupProgress, cancel: PendingIntent): Notification {
        val left = progress.total - progress.done
        val percent = if (progress.total == 0) 0 else (((progress.done + progress.fraction) / progress.total) * 100).toInt()
        return NotificationCompat.Builder(context, CHANNEL_BACKUP)
            .setSmallIcon(R.drawable.ic_stat_backup)
            .setContentTitle("Backing up to your Pi")
            .setContentText(if (progress.total == 0) "Getting ready…" else if (left == 1) "1 item left" else "%,d items left".format(left))
            .setSubText(progress.name)
            .setProgress(100, percent, progress.total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context))
            .addAction(0, "Pause", cancel)
            .build()
    }

    fun canNotify(context: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // checked by canNotify()
    fun post(context: Context, id: Int, notification: Notification) {
        if (canNotify(context)) NotificationManagerCompat.from(context).notify(id, notification)
    }

    fun cancel(context: Context, id: Int) = NotificationManagerCompat.from(context).cancel(id)
}

/**
 * Notifications for problems that need you: backups stalled at home, the
 * Pi's drive nearly full, files held back or damaged, or this device's
 * certificate expiring. Each alert repeats at most once per interval.
 */
object Alerts {
    private const val DAY = 86_400_000L

    fun evaluate(context: Context, s: SyncState, settings: Settings) {
        if (!settings.value.alerts || !s.isReady) return
        val now = System.currentTimeMillis()
        fun notify(id: String, every: Long, title: String, body: String) {
            val key = "alert.$id"
            if (now - settings.getLong(key) < every) return
            settings.putLong(key, now)
            val notification = NotificationCompat.Builder(context, Notifications.CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_stat_backup)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(Notifications.openApp(context))
                .setAutoCancel(true)
                .build()
            Notifications.post(context, 100 + id.hashCode().and(0xFFFF), notification)
        }

        if (s.pending > 0 && !s.isAway) {
            val since = s.lastBackup ?: (settings.value.backupSince * 1000)
            if (now - since > 3 * DAY) {
                notify("stalled", 3 * DAY, "Backups haven't run for 3 days",
                    "%,d photos and videos are waiting. Open PhotoPi to see what's wrong.".format(s.pending))
            }
        }
        val free = s.freeBytes
        val total = s.totalBytes
        if (free != null && total != null && total > 0 && (free < 20_000_000_000L || free.toDouble() / total < 0.10)) {
            notify("disk", DAY, "Your Pi's drive is almost full",
                "Only ${Formatter.formatShortFileSize(context, free)} left. Free up space on the drive or move to a bigger one.")
        }
        if (s.quarantined > 0) {
            notify("quarantine", DAY, "Files held back on your Pi",
                "${s.quarantined} uploaded file(s) failed PhotoPi's safety checks and are kept aside. On the Pi, run ./photopi quarantine to review them.")
        }
        if (s.damaged > 0) {
            notify("damaged", DAY, "Damaged files on your Pi's drive",
                "${s.damaged} file(s) failed an integrity check. PhotoPi is re-uploading the ones still on this phone. Consider checking the drive.")
        }
        s.certExpires?.let { expires ->
            val days = ((expires - now) / DAY).toInt()
            if (days < 30) {
                notify("cert", 7 * DAY,
                    if (days < 0) "Device certificate expired" else "Device certificate expires soon",
                    if (days < 0) {
                        "Uploads have stopped. Run ./photopi add-device on your Pi and scan the new code."
                    } else {
                        "It expires in $days days. Run ./photopi add-device on your Pi to make a new one."
                    })
            }
        }
    }
}
