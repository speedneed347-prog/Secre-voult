package com.photovault.multidrive.worker

import android.content.Context
import androidx.room.withTransaction
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.photovault.multidrive.data.local.PhotoVaultDatabase
import com.photovault.multidrive.data.local.entity.AppSettingsEntity
import com.photovault.multidrive.data.local.entity.UploadTaskEntity
import com.photovault.multidrive.domain.media.DuplicateCheckResult
import com.photovault.multidrive.domain.media.DuplicateDetector
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.CloudErrorCategory
import com.photovault.multidrive.domain.model.UploadTaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Manages the persistent WorkManager upload queue using unique work requests and Room transactions
 * to guarantee zero duplicate upload jobs, battery/network constraints, pause/resume/cancel/retry,
 * and automatic restart recovery.
 */
class UploadQueueManager(
    private val context: Context,
    private val database: PhotoVaultDatabase,
    private val duplicateDetector: DuplicateDetector,
    private val workManagerProvider: () -> WorkManager = { WorkManager.getInstance(context) }
) {
    private val uploadTaskDao get() = database.uploadTaskDao()
    private val mediaItemDao get() = database.mediaItemDao()
    private val appSettingsDao get() = database.appSettingsDao()

    suspend fun enqueueMedia(
        mediaId: String,
        overrideAccountId: String? = null
    ): UploadTaskEntity? = withContext(Dispatchers.IO) {
        val media = mediaItemDao.getById(mediaId) ?: return@withContext null

        // Pre-check SHA-256 duplicate before creating any job
        when (val dup = duplicateDetector.checkBeforeUpload(media.sha256Hash)) {
            is DuplicateCheckResult.VerifiedCloudDuplicate -> {
                duplicateDetector.recordSkippedDuplicate(media, dup.existingCloudFile)
                return@withContext null
            }
            is DuplicateCheckResult.AlreadyQueuedDuplicate -> {
                return@withContext dup.existingTask
            }
            DuplicateCheckResult.Unique -> Unit
        }

        val settings = appSettingsDao.getSettings() ?: AppSettingsEntity()
        val task = database.withTransaction {
            val existingActive = uploadTaskDao.findActiveTaskForMedia(mediaId)
            if (existingActive != null) {
                return@withTransaction existingActive
            }
            val newTask = UploadTaskEntity(
                taskId = UUID.randomUUID().toString(),
                mediaId = media.mediaId,
                sha256Hash = media.sha256Hash,
                overrideAccountId = overrideAccountId ?: media.manualOverrideAccountId,
                status = UploadTaskStatus.PENDING,
                progressBytes = 0L,
                totalBytes = media.sizeBytes
            )
            uploadTaskDao.upsert(newTask)
            mediaItemDao.updateBackupStatus(media.mediaId, BackupStatus.QUEUED, null)
            newTask
        }

        scheduleUniqueUploadWork(task.taskId, settings)
        task
    }

    suspend fun enqueueAllPendingMedia(): Int = withContext(Dispatchers.IO) {
        val pending = mediaItemDao.getPendingBackupMedia()
        var count = 0
        for (item in pending) {
            if (enqueueMedia(item.mediaId) != null) count++
        }
        count
    }

    suspend fun pauseTask(taskId: String) = withContext(Dispatchers.IO) {
        uploadTaskDao.updateStatus(taskId, UploadTaskStatus.PAUSED)
        workManagerProvider().cancelUniqueWork(uniqueWorkName(taskId))
    }

    suspend fun resumeTask(taskId: String) = withContext(Dispatchers.IO) {
        val task = uploadTaskDao.getById(taskId) ?: return@withContext
        val settings = appSettingsDao.getSettings() ?: AppSettingsEntity()
        uploadTaskDao.updateStatus(taskId, UploadTaskStatus.PENDING)
        mediaItemDao.updateBackupStatus(task.mediaId, BackupStatus.QUEUED, null)
        scheduleUniqueUploadWork(taskId, settings)
    }

    suspend fun cancelTask(taskId: String) = withContext(Dispatchers.IO) {
        val task = uploadTaskDao.getById(taskId)
        uploadTaskDao.updateStatus(taskId, UploadTaskStatus.CANCELLED)
        workManagerProvider().cancelUniqueWork(uniqueWorkName(taskId))
        if (task != null) {
            mediaItemDao.updateBackupStatus(task.mediaId, BackupStatus.LOCAL_ONLY, null)
        }
    }

    suspend fun retryTask(taskId: String) = withContext(Dispatchers.IO) {
        val task = uploadTaskDao.getById(taskId) ?: return@withContext
        val settings = appSettingsDao.getSettings() ?: AppSettingsEntity()
        uploadTaskDao.updateTaskState(
            taskId = taskId,
            status = UploadTaskStatus.PENDING,
            accountId = null,
            provider = null,
            excludedAccounts = "",
            sessionUri = task.resumableSessionUri,
            attemptCount = 0,
            errorCategory = CloudErrorCategory.NONE,
            errorMessage = null,
            selectionReason = "Manual retry requested"
        )
        mediaItemDao.updateBackupStatus(task.mediaId, BackupStatus.QUEUED, null)
        scheduleUniqueUploadWork(taskId, settings)
    }

    suspend fun pauseAll() = withContext(Dispatchers.IO) {
        uploadTaskDao.pauseAllActive()
        workManagerProvider().cancelAllWorkByTag(TAG_MEDIA_UPLOAD)
    }

    suspend fun resumeAll() = withContext(Dispatchers.IO) {
        val settings = appSettingsDao.getSettings() ?: AppSettingsEntity()
        uploadTaskDao.resumeAllPaused()
        val pending = uploadTaskDao.getByStatus(UploadTaskStatus.PENDING)
        for (task in pending) {
            scheduleUniqueUploadWork(task.taskId, settings)
        }
    }

    suspend fun retryAllFailed(): Int = withContext(Dispatchers.IO) {
        val failed = uploadTaskDao.getByStatus(UploadTaskStatus.FAILED)
        for (task in failed) {
            retryTask(task.taskId)
        }
        failed.size
    }

    /**
     * Restart recovery: resets any stale RUNNING tasks interrupted by process death or reboot
     * back to PENDING (preserving resumableSessionUri) and re-enqueues them safely with KEEP policy.
     */
    suspend fun recoverInterruptedUploads(): Int = withContext(Dispatchers.IO) {
        val settings = appSettingsDao.getSettings() ?: AppSettingsEntity()
        val resetCount = uploadTaskDao.resetInterruptedRunningTasks()
        val pendingTasks = uploadTaskDao.getByStatus(UploadTaskStatus.PENDING)
        for (task in pendingTasks) {
            scheduleUniqueUploadWork(task.taskId, settings)
        }
        resetCount + pendingTasks.size
    }

    fun schedulePeriodicSmartBackup(settings: AppSettingsEntity) {
        val wm = workManagerProvider()
        if (!settings.smartBackupEnabled) {
            wm.cancelUniqueWork(PERIODIC_SMART_BACKUP_WORK)
            return
        }
        val hours = settings.scheduleIntervalHours.coerceAtLeast(1).toLong()
        val request = PeriodicWorkRequestBuilder<SmartBackupPeriodicWorker>(hours, TimeUnit.HOURS)
            .setConstraints(buildConstraints(settings))
            .addTag(TAG_SMART_BACKUP)
            .build()

        wm.enqueueUniquePeriodicWork(
            PERIODIC_SMART_BACKUP_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    private fun scheduleUniqueUploadWork(taskId: String, settings: AppSettingsEntity) {
        val request = OneTimeWorkRequestBuilder<MediaUploadWorker>()
            .setInputData(workDataOf(MediaUploadWorker.KEY_TASK_ID to taskId))
            .setConstraints(buildConstraints(settings))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG_MEDIA_UPLOAD)
            .addTag(uniqueWorkName(taskId))
            .build()

        workManagerProvider().enqueueUniqueWork(
            uniqueWorkName(taskId),
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun buildConstraints(settings: AppSettingsEntity): Constraints {
        return Constraints.Builder()
            .setRequiredNetworkType(
                if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .setRequiresBatteryNotLow(settings.requireBatteryNotLow)
            .setRequiresCharging(settings.requireCharging)
            .build()
    }

    companion object {
        const val TAG_MEDIA_UPLOAD = "photovault_media_upload"
        const val TAG_SMART_BACKUP = "photovault_smart_backup"
        const val PERIODIC_SMART_BACKUP_WORK = "photovault_periodic_smart_backup"

        fun uniqueWorkName(taskId: String): String = "photovault_upload_$taskId"
    }
}
