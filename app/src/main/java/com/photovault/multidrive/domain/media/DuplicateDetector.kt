package com.photovault.multidrive.domain.media

import com.photovault.multidrive.data.local.dao.AccountDao
import com.photovault.multidrive.data.local.dao.CloudFileDao
import com.photovault.multidrive.data.local.dao.MediaItemDao
import com.photovault.multidrive.data.local.dao.UploadHistoryDao
import com.photovault.multidrive.data.local.dao.UploadTaskDao
import com.photovault.multidrive.data.local.entity.CloudFileEntity
import com.photovault.multidrive.data.local.entity.MediaItemEntity
import com.photovault.multidrive.data.local.entity.UploadHistoryEntity
import com.photovault.multidrive.data.local.entity.UploadTaskEntity
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.HistoryStatus

sealed interface DuplicateCheckResult {
    data object Unique : DuplicateCheckResult
    data class VerifiedCloudDuplicate(val existingCloudFile: CloudFileEntity) : DuplicateCheckResult
    data class AlreadyQueuedDuplicate(val existingTask: UploadTaskEntity) : DuplicateCheckResult
}

/**
 * SHA-256 content-based duplicate detector enforcing the Single Destination Policy.
 * Never relies on filenames alone.
 */
class DuplicateDetector(
    private val cloudFileDao: CloudFileDao,
    private val uploadTaskDao: UploadTaskDao,
    private val mediaItemDao: MediaItemDao,
    private val uploadHistoryDao: UploadHistoryDao,
    private val accountDao: AccountDao
) {
    suspend fun checkBeforeUpload(
        sha256Hash: String,
        currentTaskId: String? = null
    ): DuplicateCheckResult {
        val existingCloud = cloudFileDao.findBySha256(sha256Hash)
        if (existingCloud != null) {
            return DuplicateCheckResult.VerifiedCloudDuplicate(existingCloud)
        }
        val activeTask = uploadTaskDao.findActiveTaskForHash(sha256Hash)
        if (activeTask != null && activeTask.taskId != currentTaskId) {
            return DuplicateCheckResult.AlreadyQueuedDuplicate(activeTask)
        }
        return DuplicateCheckResult.Unique
    }

    /**
     * Records a skipped duplicate cleanly by linking the local media record to the already-verified
     * single cloud destination without triggering any duplicate upload.
     */
    suspend fun recordSkippedDuplicate(
        mediaItem: MediaItemEntity,
        existingCloudFile: CloudFileEntity
    ) {
        val account = accountDao.getAccountById(existingCloudFile.accountId)
        mediaItemDao.updateBackupResult(
            mediaId = mediaItem.mediaId,
            status = BackupStatus.SKIPPED_DUPLICATE,
            accountId = existingCloudFile.accountId,
            provider = existingCloudFile.provider,
            remoteFileId = existingCloudFile.remoteFileId,
            error = null
        )
        uploadHistoryDao.insert(
            UploadHistoryEntity(
                mediaId = mediaItem.mediaId,
                mediaName = mediaItem.displayName,
                sha256Hash = mediaItem.sha256Hash,
                accountId = existingCloudFile.accountId,
                accountEmail = account?.email,
                provider = existingCloudFile.provider,
                remoteFileId = existingCloudFile.remoteFileId,
                status = HistoryStatus.SKIPPED_DUPLICATE,
                bytesTransferred = 0L,
                durationMs = 0L,
                errorMessage = "Verified SHA-256 already backed up to ${account?.email ?: existingCloudFile.accountId}"
            )
        )
    }
}
