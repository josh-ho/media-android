package app.photopi.android

import android.app.Application
import android.content.Context
import android.content.pm.ServiceInfo
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration

/**
 * Runs a backup in the background. While there's a real backlog it becomes
 * a foreground "data sync" job with a progress notification (Android's
 * version of a Live Activity), so big videos finish even after you leave
 * the app.
 */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Graph.init(applicationContext as Application)
        val engine = Graph.engine
        val pending = engine.prepare()
        if (pending <= 0) return Result.success()
        if (pending >= 3) {
            // Allowed while the app or widget was just used; otherwise Android may refuse,
            // and the work simply continues within the normal background time limit.
            runCatching { setForeground(foregroundInfo(BackupProgress(0, pending, null, 0f))) }
        }
        engine.upload(isStopped = { isStopped }) { progress ->
            Notifications.post(applicationContext, Notifications.PROGRESS_ID, notification(progress))
        }
        Notifications.cancel(applicationContext, Notifications.PROGRESS_ID)
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(BackupProgress(0, 0, null, 0f))

    private fun notification(progress: BackupProgress) = Notifications.progress(
        applicationContext, progress, WorkManager.getInstance(applicationContext).createCancelPendingIntent(id),
    )

    private fun foregroundInfo(progress: BackupProgress) =
        ForegroundInfo(Notifications.PROGRESS_ID, notification(progress), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
}

/** Fires shortly after a new photo or video appears, then re-arms itself. */
class NewMediaWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        BackupScheduler.backUpNow(applicationContext, expedited = false)
        BackupScheduler.watchForNewMedia(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}

object BackupScheduler {
    private const val PERIODIC = "photopi-periodic"
    private const val NOW = "photopi-now"
    private const val WATCH = "photopi-new-media"

    private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Called at every app start; existing schedules are kept. */
    fun schedule(context: Context) {
        val periodic = PeriodicWorkRequestBuilder<BackupWorker>(Duration.ofMinutes(30))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic)
        watchForNewMedia(context, ExistingWorkPolicy.KEEP)
    }

    fun watchForNewMedia(context: Context, policy: ExistingWorkPolicy) {
        val constraints = Constraints.Builder()
            .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(Duration.ofSeconds(10))
            .setTriggerContentMaxDelay(Duration.ofMinutes(2))
            .build()
        val request = OneTimeWorkRequestBuilder<NewMediaWorker>().setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniqueWork(WATCH, policy, request)
    }

    fun backUpNow(context: Context, expedited: Boolean = true) {
        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(connected)
            .apply { if (expedited) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
    }

    fun cancelRunning(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(NOW)
    }
}
