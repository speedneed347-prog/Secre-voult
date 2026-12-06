package com.photovault.multidrive.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.example.R
import com.photovault.multidrive.PhotoVaultApplication
import com.photovault.multidrive.domain.upload.UploadExecutionOutcome

class MediaUploadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()
        val container = (applicationContext as? PhotoVaultApplication)?.container
            ?: return Result.failure()

        ensureNotificationChannel(applicationContext)
        runCatching {
            setForeground(
                createForegroundInfo(
                    title = applicationContext.getString(R.string.app_name),
                    text = applicationContext.getString(R.string.backup_smart_active),
                    progressPercent = 0
                )
            )
        }

        val outcome = container.uploadOrchestrator.executeTask(taskId) { uploaded, total, email ->
            val pct = if (total > 0L) ((uploaded * 100L) / total).toInt().coerceIn(0, 100) else 0
            runCatching {
                setForeground(
                    createForegroundInfo(
                        title = applicationContext.getString(R.string.notif_uploading_title, email),
                        text = "$pct%",
                        progressPercent = pct
                    )
                )
            }
        }

        return when (outcome) {
            is UploadExecutionOutcome.Success,
            is UploadExecutionOutcome.SkippedDuplicate,
            is UploadExecutionOutcome.PausedOrCancelled -> Result.success()
            is UploadExecutionOutcome.RetryLater -> Result.retry()
            is UploadExecutionOutcome.Failed -> Result.failure()
        }
    }

    private fun createForegroundInfo(
        title: String,
        text: String,
        progressPercent: Int
    ): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID_UPLOADS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPercent, progressPercent == 0)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID_UPLOAD,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID_UPLOAD, notification)
        }
    }

    companion object {
        const val KEY_TASK_ID = "task_id"
        const val CHANNEL_ID_UPLOADS = "photovault_uploads"
        const val NOTIFICATION_ID_UPLOAD = 4102

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return
                val channel = NotificationChannel(
                    CHANNEL_ID_UPLOADS,
                    context.getString(R.string.notif_channel_uploads_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.notif_channel_uploads_desc)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }
}

class SmartBackupPeriodicWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as? PhotoVaultApplication)?.container
            ?: return Result.success()
        val settings = container.database.appSettingsDao().getSettings()
        if (settings?.smartBackupEnabled == false) return Result.success()
        container.uploadQueueManager.recoverInterruptedUploads()
        container.uploadQueueManager.enqueueAllPendingMedia()
        return Result.success()
    }
}
