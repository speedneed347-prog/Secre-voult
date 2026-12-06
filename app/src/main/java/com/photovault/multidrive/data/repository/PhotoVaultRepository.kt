package com.photovault.multidrive.data.repository

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.room.withTransaction
import com.photovault.multidrive.data.auth.GoogleAuthManager
import com.photovault.multidrive.data.cloud.drive.GoogleDriveClient
import com.photovault.multidrive.data.cloud.photos.GooglePhotosClient
import com.photovault.multidrive.data.cloud.photos.PhotosPickerSession
import com.photovault.multidrive.data.local.PhotoVaultDatabase
import com.photovault.multidrive.data.local.dao.AccountWithStorage
import com.photovault.multidrive.data.local.entity.AlbumEntity
import com.photovault.multidrive.data.local.entity.AppSettingsEntity
import com.photovault.multidrive.data.local.entity.CloudFileEntity
import com.photovault.multidrive.data.local.entity.MediaItemEntity
import com.photovault.multidrive.data.local.entity.StorageInfoEntity
import com.photovault.multidrive.data.local.entity.UploadHistoryEntity
import com.photovault.multidrive.data.local.entity.UploadTaskEntity
import com.photovault.multidrive.domain.media.DuplicateCheckResult
import com.photovault.multidrive.domain.media.DuplicateDetector
import com.photovault.multidrive.domain.media.MediaAnalyzer
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.worker.UploadQueueManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class ImportSummary(
    val importedCount: Int,
    val duplicateSkippedCount: Int,
    val queuedCount: Int,
    val failedCount: Int
)

/**
 * Unified repository coordinating Room persistence, MediaAnalyzer, SHA-256 DuplicateDetector,
 * multi-account OAuth, Google Drive / Photos clients, and WorkManager queue operations.
 */
class PhotoVaultRepository(
    private val context: Context,
    private val database: PhotoVaultDatabase,
    private val authManager: GoogleAuthManager,
    private val driveClient: GoogleDriveClient,
    private val photosClient: GooglePhotosClient,
    private val mediaAnalyzer: MediaAnalyzer,
    private val duplicateDetector: DuplicateDetector,
    private val uploadQueueManager: UploadQueueManager
) {
    val accountsWithStorage: Flow<List<AccountWithStorage>> = database.accountDao().observeAccountsWithStorage()
    val allMedia: Flow<List<MediaItemEntity>> = database.mediaItemDao().observeAllMedia()
    val allUploadTasks: Flow<List<UploadTaskEntity>> = database.uploadTaskDao().observeAllTasks()
    val activeAndFailedTasks: Flow<List<UploadTaskEntity>> = database.uploadTaskDao().observeActiveAndFailedTasks()
    val allCloudFiles: Flow<List<CloudFileEntity>> = database.cloudFileDao().observeAll()
    val uploadHistory: Flow<List<UploadHistoryEntity>> = database.uploadHistoryDao().observeRecent()
    val albums: Flow<List<AlbumEntity>> = database.albumDao().observeAll()
    val settings: Flow<AppSettingsEntity> = database.appSettingsDao().observeSettings().map { it ?: AppSettingsEntity() }

    fun observeMediaById(mediaId: String): Flow<MediaItemEntity?> = database.mediaItemDao().observeById(mediaId)

    suspend fun ensureDefaultSettings(): AppSettingsEntity = withContext(Dispatchers.IO) {
        val current = database.appSettingsDao().getSettings()
        if (current != null) return@withContext current
        val defaults = AppSettingsEntity()
        database.appSettingsDao().upsert(defaults)
        defaults
    }

    suspend fun updateSettings(transform: (AppSettingsEntity) -> AppSettingsEntity) = withContext(Dispatchers.IO) {
        val current = ensureDefaultSettings()
        val updated = transform(current)
        database.appSettingsDao().upsert(updated)
        uploadQueueManager.schedulePeriodicSmartBackup(updated)
    }

    /**
     * Imports user-selected URIs from the zero-permission Android Photo Picker.
     * Computes streaming SHA-256 hashes, detects verified duplicates, and optionally enqueues
     * immediately when Smart Backup is enabled.
     */
    suspend fun importPickedMedia(
        uris: List<Uri>,
        autoQueueIfSmartBackup: Boolean = true
    ): ImportSummary = withContext(Dispatchers.IO) {
        val settings = ensureDefaultSettings()
        var imported = 0
        var dupSkipped = 0
        var queued = 0
        var failed = 0

        for (uri in uris) {
            val existingByUri = database.mediaItemDao().findByContentUri(uri.toString())
            if (existingByUri != null) {
                if (autoQueueIfSmartBackup && settings.smartBackupEnabled && existingByUri.backupStatus == BackupStatus.LOCAL_ONLY) {
                    if (uploadQueueManager.enqueueMedia(existingByUri.mediaId) != null) queued++
                }
                continue
            }

            val analyzedResult = mediaAnalyzer.analyzeUri(uri)
            if (analyzedResult.isFailure) {
                failed++
                continue
            }
            val analyzed = analyzedResult.getOrThrow()

            val dupCheck = duplicateDetector.checkBeforeUpload(analyzed.sha256Hash)
            val newId = UUID.randomUUID().toString()
            val entity = when (dupCheck) {
                is DuplicateCheckResult.VerifiedCloudDuplicate -> {
                    dupSkipped++
                    MediaItemEntity(
                        mediaId = newId,
                        contentUri = analyzed.contentUri,
                        displayName = analyzed.displayName,
                        mimeType = analyzed.mimeType,
                        mediaType = analyzed.mediaType,
                        sizeBytes = analyzed.sizeBytes,
                        width = analyzed.width,
                        height = analyzed.height,
                        durationMs = analyzed.durationMs,
                        sha256Hash = analyzed.sha256Hash,
                        dateTaken = analyzed.dateTaken,
                        backupStatus = BackupStatus.SKIPPED_DUPLICATE,
                        destinationAccountId = dupCheck.existingCloudFile.accountId,
                        destinationProvider = dupCheck.existingCloudFile.provider,
                        remoteFileId = dupCheck.existingCloudFile.remoteFileId
                    )
                }
                else -> {
                    MediaItemEntity(
                        mediaId = newId,
                        contentUri = analyzed.contentUri,
                        displayName = analyzed.displayName,
                        mimeType = analyzed.mimeType,
                        mediaType = analyzed.mediaType,
                        sizeBytes = analyzed.sizeBytes,
                        width = analyzed.width,
                        height = analyzed.height,
                        durationMs = analyzed.durationMs,
                        sha256Hash = analyzed.sha256Hash,
                        dateTaken = analyzed.dateTaken,
                        backupStatus = BackupStatus.LOCAL_ONLY
                    )
                }
            }

            database.mediaItemDao().upsert(entity)
            imported++

            if (dupCheck is DuplicateCheckResult.VerifiedCloudDuplicate) {
                duplicateDetector.recordSkippedDuplicate(entity, dupCheck.existingCloudFile)
            } else if (autoQueueIfSmartBackup && settings.smartBackupEnabled) {
                if (uploadQueueManager.enqueueMedia(entity.mediaId) != null) queued++
            }
        }

        ImportSummary(imported, dupSkipped, queued, failed)
    }

    suspend fun syncAccountStorage(accountId: String): Result<StorageInfoEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val account = database.accountDao().getAccountById(accountId)
                ?: throw IllegalStateException("Account not found")
            val now = System.currentTimeMillis()
            when (account.provider) {
                CloudProvider.GOOGLE_DRIVE -> {
                    val token = authManager.getValidAccessToken(accountId)
                        ?: throw IllegalStateException("Reauthorization required for ${account.email}")
                    val quota = driveClient.fetchStorageQuota(token)
                    val entity = StorageInfoEntity(
                        accountId = accountId,
                        totalBytes = quota.totalBytes,
                        usedBytes = quota.usedBytes,
                        usedInDriveBytes = quota.usedInDriveBytes,
                        availableBytes = quota.availableBytes,
                        isCapacityKnown = quota.isCapacityKnown,
                        isStorageFull = quota.isStorageFull,
                        lastSyncedAt = now
                    )
                    database.storageInfoDao().upsert(entity)
                    entity
                }
                CloudProvider.GOOGLE_PHOTOS -> {
                    // Honest API representation: Google Photos API does not expose account quota.
                    val existing = database.storageInfoDao().getByAccountId(accountId)
                    val entity = StorageInfoEntity(
                        accountId = accountId,
                        totalBytes = null,
                        usedBytes = null,
                        usedInDriveBytes = null,
                        availableBytes = null,
                        isCapacityKnown = false,
                        isStorageFull = existing?.isStorageFull ?: false,
                        lastSyncedAt = now
                    )
                    database.storageInfoDao().upsert(entity)
                    entity
                }
            }
        }
    }

    suspend fun updateAccountPriority(accountId: String, priority: Int) = withContext(Dispatchers.IO) {
        database.accountDao().updatePriority(accountId, priority.coerceIn(1, 10))
    }

    suspend fun updateAccountEnabled(accountId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        database.accountDao().updateEnabled(accountId, enabled)
    }

    suspend fun removeAccount(accountId: String) = authManager.removeAccount(accountId)

    suspend fun toggleFavorite(mediaId: String, isFavorite: Boolean) = withContext(Dispatchers.IO) {
        database.mediaItemDao().setFavorite(mediaId, isFavorite)
    }

    suspend fun setManualDestinationOverride(mediaId: String, accountId: String?) = withContext(Dispatchers.IO) {
        database.mediaItemDao().setManualOverride(mediaId, accountId)
    }

    suspend fun createAlbum(title: String): AlbumEntity = withContext(Dispatchers.IO) {
        val trimmed = title.trim().ifBlank { "Untitled Album" }
        val album = AlbumEntity(
            albumId = UUID.randomUUID().toString(),
            title = trimmed
        )
        database.albumDao().upsert(album)
        album
    }

    suspend fun deleteAlbum(albumId: String) = withContext(Dispatchers.IO) {
        database.albumDao().deleteById(albumId)
    }

    suspend fun addMediaToAlbum(mediaIds: List<String>, albumId: String) = withContext(Dispatchers.IO) {
        if (mediaIds.isEmpty()) return@withContext
        database.mediaItemDao().assignAlbum(mediaIds, albumId)
        val firstMedia = database.mediaItemDao().getById(mediaIds.first())
        val album = database.albumDao().getById(albumId)
        if (album != null && album.coverUri == null && firstMedia != null) {
            database.albumDao().upsert(
                album.copy(coverUri = firstMedia.contentUri, updatedAt = System.currentTimeMillis())
            )
        }
    }

    /**
     * Safely downloads a backed-up Google Drive managed file into the user's Downloads/PhotoVault folder.
     */
    suspend fun downloadCloudCopy(mediaId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val media = database.mediaItemDao().getById(mediaId)
                ?: throw IllegalStateException("Media item not found")
            val cloudFile = database.cloudFileDao().findByMediaId(mediaId)
                ?: database.cloudFileDao().findBySha256(media.sha256Hash)
                ?: throw IllegalStateException("No managed cloud copy found for this item")

            if (cloudFile.provider != CloudProvider.GOOGLE_DRIVE) {
                throw IllegalStateException("Direct binary download is supported for Google Drive copies. Google Photos append-only uploads can be viewed directly in Google Photos.")
            }

            val token = authManager.getValidAccessToken(cloudFile.accountId)
                ?: throw IllegalStateException("Reauthorization required to download from Google Drive.")

            val safeName = cloudFile.remoteFileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, "PhotoVault_$safeName")
                    put(MediaStore.Downloads.MIME_TYPE, cloudFile.mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/PhotoVault")
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Could not create destination in Downloads")
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    driveClient.downloadFile(token, cloudFile.remoteFileId, out)
                } ?: throw IllegalStateException("Unable to open output stream for download")
                "Downloads/PhotoVault/PhotoVault_$safeName"
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "PhotoVault").apply { mkdirs() }
                val dest = File(dir, "PhotoVault_$safeName")
                FileOutputStream(dest).use { out ->
                    driveClient.downloadFile(token, cloudFile.remoteFileId, out)
                }
                dest.absolutePath
            }
        }
    }

    /**
     * Confirmed deletion of a PhotoVault-managed cloud copy.
     * NEVER deletes the local original file on the device!
     */
    suspend fun deleteManagedCloudFile(mediaId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val media = database.mediaItemDao().getById(mediaId)
                ?: throw IllegalStateException("Media not found")
            val cloudFile = database.cloudFileDao().findByMediaId(mediaId)
                ?: database.cloudFileDao().findBySha256(media.sha256Hash)
                ?: throw IllegalStateException("No managed cloud copy exists for this file")

            when (cloudFile.provider) {
                CloudProvider.GOOGLE_DRIVE -> {
                    val token = authManager.getValidAccessToken(cloudFile.accountId)
                        ?: throw IllegalStateException("Reauthorization required before deleting from Google Drive.")
                    driveClient.deleteFile(token, cloudFile.remoteFileId)
                }
                CloudProvider.GOOGLE_PHOTOS -> {
                    // Google Photos Library API does not provide a delete endpoint; remove PhotoVault tracking record cleanly
                    // and inform user transparently.
                }
            }

            database.withTransaction {
                database.cloudFileDao().deleteById(cloudFile.cloudFileId)
                database.mediaItemDao().updateBackupResult(
                    mediaId = media.mediaId,
                    status = BackupStatus.LOCAL_ONLY,
                    accountId = null,
                    provider = null,
                    remoteFileId = null,
                    error = null
                )
            }
        }
    }

    suspend fun createGooglePhotosPickerSession(accountId: String): Result<PhotosPickerSession> = withContext(Dispatchers.IO) {
        runCatching {
            val token = authManager.getValidAccessToken(accountId)
                ?: throw IllegalStateException("Reauthorization required for Google Photos Picker.")
            photosClient.createPickerSession(token)
        }
    }

    suspend fun clearUploadHistory() = withContext(Dispatchers.IO) {
        database.uploadHistoryDao().clearAll()
    }
}
