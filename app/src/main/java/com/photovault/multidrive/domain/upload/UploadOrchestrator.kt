package com.photovault.multidrive.domain.upload

import androidx.room.withTransaction
import com.photovault.multidrive.core.security.TokenVault
import com.photovault.multidrive.data.auth.GoogleAuthManager
import com.photovault.multidrive.data.cloud.CloudErrorClassifier
import com.photovault.multidrive.data.cloud.drive.GoogleDriveClient
import com.photovault.multidrive.data.cloud.photos.GooglePhotosClient
import com.photovault.multidrive.data.local.PhotoVaultDatabase
import com.photovault.multidrive.data.local.entity.AppSettingsEntity
import com.photovault.multidrive.data.local.entity.CloudFileEntity
import com.photovault.multidrive.data.local.entity.StorageInfoEntity
import com.photovault.multidrive.data.local.entity.UploadHistoryEntity
import com.photovault.multidrive.domain.distribution.AccountEvaluationInput
import com.photovault.multidrive.domain.distribution.DistributionDecision
import com.photovault.multidrive.domain.distribution.DistributionEngine
import com.photovault.multidrive.domain.distribution.DistributionWeights
import com.photovault.multidrive.domain.distribution.MediaUploadCandidate
import com.photovault.multidrive.domain.media.DuplicateCheckResult
import com.photovault.multidrive.domain.media.DuplicateDetector
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.CloudErrorCategory
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.HistoryStatus
import com.photovault.multidrive.domain.model.UploadTaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface UploadExecutionOutcome {
    data class Success(
        val accountId: String,
        val provider: CloudProvider,
        val remoteFileId: String,
        val failoverOccurred: Boolean
    ) : UploadExecutionOutcome

    data class SkippedDuplicate(val existingCloudFile: CloudFileEntity) : UploadExecutionOutcome
    data class PausedOrCancelled(val reason: String) : UploadExecutionOutcome
    data class RetryLater(val category: CloudErrorCategory, val message: String) : UploadExecutionOutcome
    data class Failed(val category: CloudErrorCategory, val message: String) : UploadExecutionOutcome
}

/**
 * Coordinates the full upload lifecycle, SHA-256 duplicate prevention, Single Destination Policy,
 * resumable uploads, verification, and 8-step automatic failover across multiple Google accounts.
 *
 * Guarantees:
 * - Each original media file (by SHA-256) gets at most ONE managed cloud destination.
 * - Never deletes local original files automatically.
 */
class UploadOrchestrator(
    private val database: PhotoVaultDatabase,
    private val tokenVault: TokenVault,
    private val authManager: GoogleAuthManager,
    private val driveClient: GoogleDriveClient,
    private val photosClient: GooglePhotosClient,
    private val distributionEngine: DistributionEngine,
    private val duplicateDetector: DuplicateDetector,
    private val streamOpener: MediaStreamOpener
) {
    private val accountDao get() = database.accountDao()
    private val storageInfoDao get() = database.storageInfoDao()
    private val mediaItemDao get() = database.mediaItemDao()
    private val uploadTaskDao get() = database.uploadTaskDao()
    private val cloudFileDao get() = database.cloudFileDao()
    private val uploadHistoryDao get() = database.uploadHistoryDao()
    private val appSettingsDao get() = database.appSettingsDao()

    suspend fun executeTask(
        taskId: String,
        onProgress: suspend (uploadedBytes: Long, totalBytes: Long, accountEmail: String) -> Unit = { _, _, _ -> }
    ): UploadExecutionOutcome = withContext(Dispatchers.IO) {
        val initialTask = uploadTaskDao.getById(taskId)
            ?: return@withContext UploadExecutionOutcome.Failed(CloudErrorCategory.FILE_NOT_FOUND, "Upload task not found")

        if (initialTask.status == UploadTaskStatus.PAUSED || initialTask.status == UploadTaskStatus.CANCELLED) {
            return@withContext UploadExecutionOutcome.PausedOrCancelled("Task is ${initialTask.status.name}")
        }

        val media = mediaItemDao.getById(initialTask.mediaId)
            ?: return@withContext UploadExecutionOutcome.Failed(CloudErrorCategory.FILE_NOT_FOUND, "Media record not found")

        // Step 1: SHA-256 duplicate prevention before any network upload
        when (val dup = duplicateDetector.checkBeforeUpload(media.sha256Hash, taskId)) {
            is DuplicateCheckResult.VerifiedCloudDuplicate -> {
                duplicateDetector.recordSkippedDuplicate(media, dup.existingCloudFile)
                uploadTaskDao.updateStatus(taskId, UploadTaskStatus.COMPLETED)
                return@withContext UploadExecutionOutcome.SkippedDuplicate(dup.existingCloudFile)
            }
            is DuplicateCheckResult.AlreadyQueuedDuplicate -> {
                uploadTaskDao.updateStatus(taskId, UploadTaskStatus.CANCELLED)
                return@withContext UploadExecutionOutcome.PausedOrCancelled("Already actively queued under task ${dup.existingTask.taskId}")
            }
            DuplicateCheckResult.Unique -> Unit
        }

        val settings = appSettingsDao.getSettings() ?: AppSettingsEntity()
        val excluded = initialTask.excludedAccountIds
            .split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toMutableSet()

        var sessionUri = initialTask.resumableSessionUri
        var attemptCount = initialTask.attemptCount
        var failoverOccurred = false
        val startTimeMs = System.currentTimeMillis()
        val maxFailoverHops = (accountDao.getAllAccountsWithStorage().size).coerceAtLeast(1)

        repeat(maxFailoverHops) {
            // Re-check pause/cancel before each hop
            val currentTask = uploadTaskDao.getById(taskId)
            if (currentTask == null || currentTask.status == UploadTaskStatus.PAUSED || currentTask.status == UploadTaskStatus.CANCELLED) {
                return@withContext UploadExecutionOutcome.PausedOrCancelled("Task paused or cancelled")
            }

            // Evaluate all accounts with live token & queue metrics
            val allAccounts = accountDao.getAllAccountsWithStorage()
            val evaluationInputs = allAccounts.map { accWithStorage ->
                val accId = accWithStorage.account.accountId
                AccountEvaluationInput(
                    accountWithStorage = accWithStorage,
                    hasValidToken = tokenVault.hasValidToken(accId),
                    pendingQueueCount = uploadTaskDao.countPendingForAccount(accId)
                )
            }

            val overrideAccountId = currentTask.overrideAccountId ?: media.manualOverrideAccountId
            val effectiveOverride = overrideAccountId?.takeIf { it !in excluded }

            val decision = distributionEngine.selectDestination(
                media = MediaUploadCandidate(
                    mediaId = media.mediaId,
                    mimeType = media.mimeType,
                    sizeBytes = media.sizeBytes,
                    manualOverrideAccountId = effectiveOverride
                ),
                candidates = evaluationInputs,
                excludedAccountIds = excluded,
                providerPreference = settings.providerPreference,
                weights = DistributionWeights.fromSettings(settings)
            )

            when (decision) {
                is DistributionDecision.NoEligibleDestination -> {
                    val category = inferCategoryFromRejection(decision.summary)
                    uploadTaskDao.updateTaskState(
                        taskId = taskId,
                        status = UploadTaskStatus.FAILED,
                        accountId = null,
                        provider = null,
                        excludedAccounts = excluded.joinToString(","),
                        sessionUri = null,
                        attemptCount = attemptCount,
                        errorCategory = category,
                        errorMessage = decision.summary,
                        selectionReason = null
                    )
                    mediaItemDao.updateBackupStatus(media.mediaId, BackupStatus.FAILED, decision.summary)
                    uploadHistoryDao.insert(
                        UploadHistoryEntity(
                            mediaId = media.mediaId,
                            mediaName = media.displayName,
                            sha256Hash = media.sha256Hash,
                            status = HistoryStatus.FAILED,
                            errorCategory = category,
                            errorMessage = decision.summary
                        )
                    )
                    return@withContext UploadExecutionOutcome.Failed(category, decision.summary)
                }

                is DistributionDecision.Selected -> {
                    val selectedAcc = decision.winner.account
                    val accId = selectedAcc.accountId
                    val provider = selectedAcc.provider

                    // If we switched accounts from a previous session, clear the old resumable URI
                    if (currentTask.assignedAccountId != null && currentTask.assignedAccountId != accId) {
                        sessionUri = null
                    }

                    attemptCount++
                    uploadTaskDao.updateTaskState(
                        taskId = taskId,
                        status = UploadTaskStatus.RUNNING,
                        accountId = accId,
                        provider = provider,
                        excludedAccounts = excluded.joinToString(","),
                        sessionUri = sessionUri,
                        attemptCount = attemptCount,
                        errorCategory = CloudErrorCategory.NONE,
                        errorMessage = null,
                        selectionReason = decision.breakdown.explanation
                    )
                    mediaItemDao.updateBackupStatus(media.mediaId, BackupStatus.UPLOADING, null)

                    val accessToken = authManager.getValidAccessToken(accId)
                    if (accessToken == null) {
                        excluded.add(accId)
                        failoverOccurred = true
                        recordFailoverHistory(
                            mediaId = media.mediaId,
                            mediaName = media.displayName,
                            sha256Hash = media.sha256Hash,
                            accountId = accId,
                            email = selectedAcc.email,
                            provider = provider,
                            category = CloudErrorCategory.AUTH_EXPIRED,
                            message = "OAuth token expired for ${selectedAcc.email}; failing over."
                        )
                        if (!settings.autoFailoverEnabled) {
                            return@withContext markFinalFailure(
                                taskId, media.mediaId, media.displayName, media.sha256Hash,
                                accId, selectedAcc.email, provider, excluded, attemptCount,
                                CloudErrorCategory.AUTH_EXPIRED, "Token expired and auto-failover is disabled."
                            )
                        }
                        return@repeat
                    }

                    try {
                        val uploaded = performProviderUpload(
                            taskId = taskId,
                            provider = provider,
                            accountId = accId,
                            accountEmail = selectedAcc.email,
                            existingFolderId = selectedAcc.driveRootFolderId,
                            accessToken = accessToken,
                            media = media,
                            existingSessionUri = sessionUri,
                            onSessionCreated = { newUri ->
                                sessionUri = newUri
                                uploadTaskDao.updateSessionUri(taskId, newUri)
                            },
                            onProgress = { uploadedBytes, totalBytes ->
                                uploadTaskDao.updateProgress(taskId, uploadedBytes)
                                onProgress(uploadedBytes, totalBytes, selectedAcc.email)
                            }
                        )

                        // Step 7 & 8: Transactional verification & Single Destination persistence
                        val durationMs = System.currentTimeMillis() - startTimeMs
                        val finalized = finalizeSingleDestination(
                            taskId = taskId,
                            media = media,
                            accountId = accId,
                            accountEmail = selectedAcc.email,
                            provider = provider,
                            remoteFileId = uploaded.remoteFileId,
                            remoteFolderId = uploaded.remoteFolderId,
                            remoteFileName = uploaded.remoteFileName,
                            durationMs = durationMs
                        )

                        // Refresh Drive storage quota after successful Drive upload (best effort)
                        if (provider == CloudProvider.GOOGLE_DRIVE) {
                            runCatching {
                                val quota = driveClient.fetchStorageQuota(accessToken)
                                storageInfoDao.upsert(
                                    StorageInfoEntity(
                                        accountId = accId,
                                        totalBytes = quota.totalBytes,
                                        usedBytes = quota.usedBytes,
                                        usedInDriveBytes = quota.usedInDriveBytes,
                                        availableBytes = quota.availableBytes,
                                        isCapacityKnown = quota.isCapacityKnown,
                                        isStorageFull = quota.isStorageFull,
                                        lastSyncedAt = System.currentTimeMillis()
                                    )
                                )
                            }
                        }

                        return@withContext if (finalized != null) {
                            UploadExecutionOutcome.SkippedDuplicate(finalized)
                        } else {
                            UploadExecutionOutcome.Success(
                                accountId = accId,
                                provider = provider,
                                remoteFileId = uploaded.remoteFileId,
                                failoverOccurred = failoverOccurred
                            )
                        }
                    } catch (throwable: Throwable) {
                        val apiError = CloudErrorClassifier.classifyThrowable(throwable)
                        accountDao.recordUploadFailure(accId)

                        // Step 1-3 of Failover: Classify error & update account/storage state
                        when (apiError.category) {
                            CloudErrorCategory.STORAGE_FULL -> {
                                storageInfoDao.markStorageFull(accId, true)
                            }
                            CloudErrorCategory.AUTH_EXPIRED -> {
                                authManager.markAccountExpired(accId)
                            }
                            CloudErrorCategory.AUTH_REVOKED -> {
                                authManager.markAccountRevoked(accId)
                            }
                            else -> Unit
                        }

                        // Check if Drive already created the file remotely right before a network drop
                        if (provider == CloudProvider.GOOGLE_DRIVE &&
                            (apiError.category == CloudErrorCategory.NETWORK_FAILURE || apiError.category == CloudErrorCategory.SERVER_ERROR)
                        ) {
                            val remoteExisting = runCatching {
                                driveClient.findExistingFileBySha256(accessToken, media.sha256Hash)
                            }.getOrNull()
                            if (remoteExisting != null) {
                                val durationMs = System.currentTimeMillis() - startTimeMs
                                finalizeSingleDestination(
                                    taskId = taskId,
                                    media = media,
                                    accountId = accId,
                                    accountEmail = selectedAcc.email,
                                    provider = provider,
                                    remoteFileId = remoteExisting.id,
                                    remoteFolderId = selectedAcc.driveRootFolderId,
                                    remoteFileName = remoteExisting.name ?: media.displayName,
                                    durationMs = durationMs
                                )
                                return@withContext UploadExecutionOutcome.Success(
                                    accountId = accId,
                                    provider = provider,
                                    remoteFileId = remoteExisting.id,
                                    failoverOccurred = failoverOccurred
                                )
                            }
                        }

                        // Step 4-6: Transient retry vs Automatic Failover to next eligible destination
                        if (CloudErrorClassifier.shouldFailoverDestination(apiError.category) && settings.autoFailoverEnabled) {
                            excluded.add(accId)
                            sessionUri = null
                            failoverOccurred = true
                            recordFailoverHistory(
                                mediaId = media.mediaId,
                                mediaName = media.displayName,
                                sha256Hash = media.sha256Hash,
                                accountId = accId,
                                email = selectedAcc.email,
                                provider = provider,
                                category = apiError.category,
                                message = "${apiError.message} — failing over to next eligible destination"
                            )
                            uploadTaskDao.updateTaskState(
                                taskId = taskId,
                                status = UploadTaskStatus.PENDING,
                                accountId = null,
                                provider = null,
                                excludedAccounts = excluded.joinToString(","),
                                sessionUri = null,
                                attemptCount = attemptCount,
                                errorCategory = apiError.category,
                                errorMessage = apiError.message,
                                selectionReason = "Failover triggered after ${apiError.category.name}"
                            )
                            // Continue repeat loop to select next eligible destination immediately!
                        } else if (CloudErrorClassifier.isRetryableTransient(apiError.category)) {
                            // Keep resumableSessionUri intact for WorkManager backoff retry!
                            val hasMoreEligible = allAccounts.any { it.account.accountId != accId && it.account.accountId !in excluded }
                            if (attemptCount >= 2 && settings.autoFailoverEnabled && hasMoreEligible) {
                                excluded.add(accId)
                                sessionUri = null
                                failoverOccurred = true
                                recordFailoverHistory(
                                    mediaId = media.mediaId,
                                    mediaName = media.displayName,
                                    sha256Hash = media.sha256Hash,
                                    accountId = accId,
                                    email = selectedAcc.email,
                                    provider = provider,
                                    category = apiError.category,
                                    message = "Repeated transient error (${apiError.message}) — failing over"
                                )
                            } else {
                                uploadTaskDao.updateTaskState(
                                    taskId = taskId,
                                    status = UploadTaskStatus.PENDING,
                                    accountId = accId,
                                    provider = provider,
                                    excludedAccounts = excluded.joinToString(","),
                                    sessionUri = sessionUri,
                                    attemptCount = attemptCount,
                                    errorCategory = apiError.category,
                                    errorMessage = apiError.message,
                                    selectionReason = decision.breakdown.explanation
                                )
                                mediaItemDao.updateBackupStatus(media.mediaId, BackupStatus.QUEUED, apiError.message)
                                return@withContext UploadExecutionOutcome.RetryLater(apiError.category, apiError.message)
                            }
                        } else {
                            return@withContext markFinalFailure(
                                taskId, media.mediaId, media.displayName, media.sha256Hash,
                                accId, selectedAcc.email, provider, excluded, attemptCount,
                                apiError.category, apiError.message
                            )
                        }
                    }
                }
            }
        }

        return@withContext markFinalFailure(
            taskId = taskId,
            mediaId = media.mediaId,
            mediaName = media.displayName,
            sha256Hash = media.sha256Hash,
            accountId = null,
            accountEmail = null,
            provider = null,
            excluded = excluded,
            attemptCount = attemptCount,
            category = CloudErrorCategory.UNKNOWN,
            message = "Exhausted all connected destinations during automatic failover."
        )
    }

    private data class ProviderUploadArtifact(
        val remoteFileId: String,
        val remoteFolderId: String?,
        val remoteFileName: String
    )

    private suspend fun performProviderUpload(
        taskId: String,
        provider: CloudProvider,
        accountId: String,
        accountEmail: String,
        existingFolderId: String?,
        accessToken: String,
        media: com.photovault.multidrive.data.local.entity.MediaItemEntity,
        existingSessionUri: String?,
        onSessionCreated: suspend (String) -> Unit,
        onProgress: suspend (Long, Long) -> Unit
    ): ProviderUploadArtifact {
        return when (provider) {
            CloudProvider.GOOGLE_DRIVE -> {
                val folderId = existingFolderId ?: driveClient.ensurePhotoVaultFolder(accessToken).also {
                    accountDao.updateDriveRootFolderId(accountId, it)
                }

                // Check if remote file with this SHA-256 already exists in this Drive account
                val existingRemote = driveClient.findExistingFileBySha256(accessToken, media.sha256Hash)
                if (existingRemote != null) {
                    onProgress(media.sizeBytes, media.sizeBytes)
                    return ProviderUploadArtifact(
                        remoteFileId = existingRemote.id,
                        remoteFolderId = folderId,
                        remoteFileName = existingRemote.name ?: media.displayName
                    )
                }

                val uploadResult = driveClient.uploadFileResumable(
                    accessToken = accessToken,
                    fileName = media.displayName,
                    mimeType = media.mimeType,
                    totalBytes = media.sizeBytes,
                    sha256Hash = media.sha256Hash,
                    folderId = folderId,
                    existingSessionUri = existingSessionUri,
                    openStream = { streamOpener.openInputStream(media.contentUri) },
                    onSessionUriCreated = onSessionCreated,
                    onProgress = onProgress
                )

                // Verify completion with Drive API
                val verified = driveClient.verifyFileExists(accessToken, uploadResult.remoteFileId)
                if (!verified) {
                    throw IllegalStateException("Uploaded Drive file ${uploadResult.remoteFileId} failed verification.")
                }

                ProviderUploadArtifact(
                    remoteFileId = uploadResult.remoteFileId,
                    remoteFolderId = folderId,
                    remoteFileName = uploadResult.remoteFileName
                )
            }

            CloudProvider.GOOGLE_PHOTOS -> {
                val result = photosClient.uploadMediaItem(
                    accessToken = accessToken,
                    fileName = media.displayName,
                    mimeType = media.mimeType,
                    totalBytes = media.sizeBytes,
                    sha256Hash = media.sha256Hash,
                    openStream = { streamOpener.openInputStream(media.contentUri) },
                    onProgress = onProgress
                )
                ProviderUploadArtifact(
                    remoteFileId = result.mediaItemId,
                    remoteFolderId = null,
                    remoteFileName = result.fileName
                )
            }
        }
    }

    /**
     * Atomically records the single managed cloud destination in Room.
     * Returns an existing CloudFileEntity if a concurrent job already persisted this SHA-256.
     */
    private suspend fun finalizeSingleDestination(
        taskId: String,
        media: com.photovault.multidrive.data.local.entity.MediaItemEntity,
        accountId: String,
        accountEmail: String,
        provider: CloudProvider,
        remoteFileId: String,
        remoteFolderId: String?,
        remoteFileName: String,
        durationMs: Long
    ): CloudFileEntity? {
        return database.withTransaction {
            val alreadyExists = cloudFileDao.findBySha256(media.sha256Hash)
            if (alreadyExists != null) {
                mediaItemDao.updateBackupResult(
                    mediaId = media.mediaId,
                    status = BackupStatus.SKIPPED_DUPLICATE,
                    accountId = alreadyExists.accountId,
                    provider = alreadyExists.provider,
                    remoteFileId = alreadyExists.remoteFileId,
                    error = null
                )
                uploadTaskDao.updateStatus(taskId, UploadTaskStatus.COMPLETED)
                return@withTransaction alreadyExists
            }

            val now = System.currentTimeMillis()
            cloudFileDao.insertStrict(
                CloudFileEntity(
                    cloudFileId = UUID.randomUUID().toString(),
                    mediaId = media.mediaId,
                    sha256Hash = media.sha256Hash,
                    accountId = accountId,
                    provider = provider,
                    remoteFileId = remoteFileId,
                    remoteFolderId = remoteFolderId,
                    remoteFileName = remoteFileName,
                    mimeType = media.mimeType,
                    sizeBytes = media.sizeBytes,
                    verifiedAt = now,
                    createdAt = now
                )
            )
            mediaItemDao.updateBackupResult(
                mediaId = media.mediaId,
                status = BackupStatus.BACKED_UP,
                accountId = accountId,
                provider = provider,
                remoteFileId = remoteFileId,
                error = null
            )
            uploadTaskDao.updateProgress(taskId, media.sizeBytes, now)
            uploadTaskDao.updateSessionUri(taskId, null, now)
            uploadTaskDao.updateStatus(taskId, UploadTaskStatus.COMPLETED, now)
            accountDao.recordUploadSuccess(accountId, now)
            uploadHistoryDao.insert(
                UploadHistoryEntity(
                    mediaId = media.mediaId,
                    mediaName = media.displayName,
                    sha256Hash = media.sha256Hash,
                    accountId = accountId,
                    accountEmail = accountEmail,
                    provider = provider,
                    remoteFileId = remoteFileId,
                    status = HistoryStatus.SUCCESS,
                    bytesTransferred = media.sizeBytes,
                    durationMs = durationMs,
                    timestamp = now
                )
            )
            null
        }
    }

    private suspend fun recordFailoverHistory(
        mediaId: String,
        mediaName: String,
        sha256Hash: String,
        accountId: String,
        email: String,
        provider: CloudProvider,
        category: CloudErrorCategory,
        message: String
    ) {
        uploadHistoryDao.insert(
            UploadHistoryEntity(
                mediaId = mediaId,
                mediaName = mediaName,
                sha256Hash = sha256Hash,
                accountId = accountId,
                accountEmail = email,
                provider = provider,
                status = HistoryStatus.FAILOVER,
                errorCategory = category,
                errorMessage = message
            )
        )
    }

    private suspend fun markFinalFailure(
        taskId: String,
        mediaId: String,
        mediaName: String,
        sha256Hash: String,
        accountId: String?,
        accountEmail: String?,
        provider: CloudProvider?,
        excluded: Set<String>,
        attemptCount: Int,
        category: CloudErrorCategory,
        message: String
    ): UploadExecutionOutcome.Failed {
        uploadTaskDao.updateTaskState(
            taskId = taskId,
            status = UploadTaskStatus.FAILED,
            accountId = accountId,
            provider = provider,
            excludedAccounts = excluded.joinToString(","),
            sessionUri = null,
            attemptCount = attemptCount,
            errorCategory = category,
            errorMessage = message,
            selectionReason = null
        )
        mediaItemDao.updateBackupStatus(mediaId, BackupStatus.FAILED, message)
        uploadHistoryDao.insert(
            UploadHistoryEntity(
                mediaId = mediaId,
                mediaName = mediaName,
                sha256Hash = sha256Hash,
                accountId = accountId,
                accountEmail = accountEmail,
                provider = provider,
                status = HistoryStatus.FAILED,
                errorCategory = category,
                errorMessage = message
            )
        )
        return UploadExecutionOutcome.Failed(category, message)
    }

    private fun inferCategoryFromRejection(summary: String): CloudErrorCategory {
        val lower = summary.lowercase()
        return when {
            lower.contains("storage") || lower.contains("full") -> CloudErrorCategory.STORAGE_FULL
            lower.contains("token") || lower.contains("auth") -> CloudErrorCategory.AUTH_EXPIRED
            lower.contains("unsupported") || lower.contains("format") -> CloudErrorCategory.UNSUPPORTED_FORMAT
            else -> CloudErrorCategory.UNKNOWN
        }
    }
}
