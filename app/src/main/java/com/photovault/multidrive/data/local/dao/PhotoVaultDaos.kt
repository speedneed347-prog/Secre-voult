package com.photovault.multidrive.data.local.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import com.photovault.multidrive.data.local.entity.AccountEntity
import com.photovault.multidrive.data.local.entity.AlbumEntity
import com.photovault.multidrive.data.local.entity.AppSettingsEntity
import com.photovault.multidrive.data.local.entity.CloudFileEntity
import com.photovault.multidrive.data.local.entity.MediaItemEntity
import com.photovault.multidrive.data.local.entity.StorageInfoEntity
import com.photovault.multidrive.data.local.entity.UploadHistoryEntity
import com.photovault.multidrive.data.local.entity.UploadTaskEntity
import com.photovault.multidrive.domain.model.AuthStatus
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.CloudErrorCategory
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.ConnectionStatus
import com.photovault.multidrive.domain.model.UploadTaskStatus
import kotlinx.coroutines.flow.Flow

data class AccountWithStorage(
    @Embedded val account: AccountEntity,
    @Relation(
        parentColumn = "accountId",
        entityColumn = "accountId"
    )
    val storage: StorageInfoEntity?
)

@Dao
interface AccountDao {
    @Transaction
    @Query("SELECT * FROM accounts ORDER BY priority DESC, addedAt ASC")
    fun observeAccountsWithStorage(): Flow<List<AccountWithStorage>>

    @Transaction
    @Query("SELECT * FROM accounts ORDER BY priority DESC, addedAt ASC")
    suspend fun getAllAccountsWithStorage(): List<AccountWithStorage>

    @Query("SELECT * FROM accounts WHERE accountId = :accountId")
    suspend fun getAccountById(accountId: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE email = :email AND provider = :provider LIMIT 1")
    suspend fun findByEmailAndProvider(email: String, provider: CloudProvider): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAccount(account: AccountEntity)

    @Update
    suspend fun updateAccount(account: AccountEntity)

    @Query("UPDATE accounts SET priority = :priority, updatedAt = :now WHERE accountId = :accountId")
    suspend fun updatePriority(accountId: String, priority: Int, now: Long = System.currentTimeMillis())

    @Query("UPDATE accounts SET isEnabled = :enabled, updatedAt = :now WHERE accountId = :accountId")
    suspend fun updateEnabled(accountId: String, enabled: Boolean, now: Long = System.currentTimeMillis())

    @Query("UPDATE accounts SET connectionStatus = :connStatus, authStatus = :authStatus, updatedAt = :now WHERE accountId = :accountId")
    suspend fun updateStatuses(
        accountId: String,
        connStatus: ConnectionStatus,
        authStatus: AuthStatus,
        now: Long = System.currentTimeMillis()
    )

    @Query("UPDATE accounts SET driveRootFolderId = :folderId, updatedAt = :now WHERE accountId = :accountId")
    suspend fun updateDriveRootFolderId(accountId: String, folderId: String, now: Long = System.currentTimeMillis())

    @Query("""
        UPDATE accounts
        SET recentSuccessCount = recentSuccessCount + 1,
            consecutiveFailures = 0,
            lastSuccessfulUploadAt = :now,
            connectionStatus = 'CONNECTED',
            updatedAt = :now
        WHERE accountId = :accountId
    """)
    suspend fun recordUploadSuccess(accountId: String, now: Long = System.currentTimeMillis())

    @Query("""
        UPDATE accounts
        SET recentFailureCount = recentFailureCount + 1,
            consecutiveFailures = consecutiveFailures + 1,
            updatedAt = :now
        WHERE accountId = :accountId
    """)
    suspend fun recordUploadFailure(accountId: String, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM accounts WHERE accountId = :accountId")
    suspend fun deleteAccount(accountId: String)
}

@Dao
interface StorageInfoDao {
    @Query("SELECT * FROM storage_info WHERE accountId = :accountId")
    suspend fun getByAccountId(accountId: String): StorageInfoEntity?

    @Query("SELECT * FROM storage_info")
    fun observeAll(): Flow<List<StorageInfoEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(storageInfo: StorageInfoEntity)

    @Query("UPDATE storage_info SET isStorageFull = :isFull, lastSyncedAt = :now WHERE accountId = :accountId")
    suspend fun markStorageFull(accountId: String, isFull: Boolean, now: Long = System.currentTimeMillis())
}

@Dao
interface MediaItemDao {
    @Query("SELECT * FROM media_items ORDER BY dateTaken DESC, dateAdded DESC")
    fun observeAllMedia(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE mediaId = :mediaId")
    fun observeById(mediaId: String): Flow<MediaItemEntity?>

    @Query("SELECT * FROM media_items WHERE mediaId = :mediaId")
    suspend fun getById(mediaId: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE contentUri = :uri LIMIT 1")
    suspend fun findByContentUri(uri: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE sha256Hash = :sha256")
    suspend fun findAllBySha256(sha256: String): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE backupStatus = 'LOCAL_ONLY' OR backupStatus = 'FAILED' ORDER BY dateTaken DESC")
    suspend fun getPendingBackupMedia(): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE albumId = :albumId ORDER BY dateTaken DESC")
    fun observeByAlbum(albumId: String): Flow<List<MediaItemEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(item: MediaItemEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MediaItemEntity)

    @Query("UPDATE media_items SET isFavorite = :isFavorite WHERE mediaId = :mediaId")
    suspend fun setFavorite(mediaId: String, isFavorite: Boolean)

    @Query("UPDATE media_items SET albumId = :albumId WHERE mediaId IN (:mediaIds)")
    suspend fun assignAlbum(mediaIds: List<String>, albumId: String?)

    @Query("UPDATE media_items SET manualOverrideAccountId = :accountId WHERE mediaId = :mediaId")
    suspend fun setManualOverride(mediaId: String, accountId: String?)

    @Query("""
        UPDATE media_items
        SET backupStatus = :status,
            destinationAccountId = :accountId,
            destinationProvider = :provider,
            remoteFileId = :remoteFileId,
            lastError = :error
        WHERE mediaId = :mediaId
    """)
    suspend fun updateBackupResult(
        mediaId: String,
        status: BackupStatus,
        accountId: String?,
        provider: CloudProvider?,
        remoteFileId: String?,
        error: String?
    )

    @Query("UPDATE media_items SET backupStatus = :status, lastError = :error WHERE mediaId = :mediaId")
    suspend fun updateBackupStatus(mediaId: String, status: BackupStatus, error: String? = null)

    @Query("DELETE FROM media_items WHERE mediaId = :mediaId")
    suspend fun deleteById(mediaId: String)
}

@Dao
interface UploadTaskDao {
    @Query("SELECT * FROM upload_tasks ORDER BY createdAt DESC")
    fun observeAllTasks(): Flow<List<UploadTaskEntity>>

    @Query("SELECT * FROM upload_tasks WHERE status IN ('PENDING', 'RUNNING', 'PAUSED', 'FAILED') ORDER BY createdAt ASC")
    fun observeActiveAndFailedTasks(): Flow<List<UploadTaskEntity>>

    @Query("SELECT * FROM upload_tasks WHERE taskId = :taskId")
    suspend fun getById(taskId: String): UploadTaskEntity?

    @Query("SELECT * FROM upload_tasks WHERE mediaId = :mediaId AND status IN ('PENDING', 'RUNNING', 'PAUSED') LIMIT 1")
    suspend fun findActiveTaskForMedia(mediaId: String): UploadTaskEntity?

    @Query("SELECT * FROM upload_tasks WHERE sha256Hash = :sha256 AND status IN ('PENDING', 'RUNNING') LIMIT 1")
    suspend fun findActiveTaskForHash(sha256: String): UploadTaskEntity?

    @Query("SELECT COUNT(*) FROM upload_tasks WHERE assignedAccountId = :accountId AND status IN ('PENDING', 'RUNNING')")
    suspend fun countPendingForAccount(accountId: String): Int

    @Query("SELECT * FROM upload_tasks WHERE status = :status ORDER BY createdAt ASC")
    suspend fun getByStatus(status: UploadTaskStatus): List<UploadTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: UploadTaskEntity)

    @Query("UPDATE upload_tasks SET status = :status, updatedAt = :now WHERE taskId = :taskId")
    suspend fun updateStatus(taskId: String, status: UploadTaskStatus, now: Long = System.currentTimeMillis())

    @Query("UPDATE upload_tasks SET progressBytes = :progressBytes, updatedAt = :now WHERE taskId = :taskId")
    suspend fun updateProgress(taskId: String, progressBytes: Long, now: Long = System.currentTimeMillis())

    @Query("UPDATE upload_tasks SET resumableSessionUri = :sessionUri, updatedAt = :now WHERE taskId = :taskId")
    suspend fun updateSessionUri(taskId: String, sessionUri: String?, now: Long = System.currentTimeMillis())

    @Query("""
        UPDATE upload_tasks
        SET status = :status,
            assignedAccountId = :accountId,
            assignedProvider = :provider,
            excludedAccountIds = :excludedAccounts,
            resumableSessionUri = :sessionUri,
            attemptCount = :attemptCount,
            lastErrorCategory = :errorCategory,
            lastErrorMessage = :errorMessage,
            selectionReason = :selectionReason,
            updatedAt = :now
        WHERE taskId = :taskId
    """)
    suspend fun updateTaskState(
        taskId: String,
        status: UploadTaskStatus,
        accountId: String?,
        provider: CloudProvider?,
        excludedAccounts: String,
        sessionUri: String?,
        attemptCount: Int,
        errorCategory: CloudErrorCategory,
        errorMessage: String?,
        selectionReason: String?,
        now: Long = System.currentTimeMillis()
    )

    @Query("UPDATE upload_tasks SET status = 'PENDING', updatedAt = :now WHERE status = 'RUNNING'")
    suspend fun resetInterruptedRunningTasks(now: Long = System.currentTimeMillis()): Int

    @Query("UPDATE upload_tasks SET status = 'PAUSED', updatedAt = :now WHERE status IN ('PENDING', 'RUNNING')")
    suspend fun pauseAllActive(now: Long = System.currentTimeMillis()): Int

    @Query("UPDATE upload_tasks SET status = 'PENDING', updatedAt = :now WHERE status = 'PAUSED'")
    suspend fun resumeAllPaused(now: Long = System.currentTimeMillis()): Int

    @Query("DELETE FROM upload_tasks WHERE status IN ('COMPLETED', 'CANCELLED')")
    suspend fun clearFinishedTasks()
}

@Dao
interface CloudFileDao {
    @Query("SELECT * FROM cloud_files ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE sha256Hash = :sha256 LIMIT 1")
    suspend fun findBySha256(sha256: String): CloudFileEntity?

    @Query("SELECT * FROM cloud_files WHERE mediaId = :mediaId LIMIT 1")
    suspend fun findByMediaId(mediaId: String): CloudFileEntity?

    @Query("SELECT * FROM cloud_files WHERE accountId = :accountId")
    suspend fun findByAccountId(accountId: String): List<CloudFileEntity>

    @Query("SELECT COUNT(*) FROM cloud_files WHERE sha256Hash = :sha256")
    suspend fun countBySha256(sha256: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(cloudFile: CloudFileEntity)

    @Query("DELETE FROM cloud_files WHERE cloudFileId = :cloudFileId")
    suspend fun deleteById(cloudFileId: String)

    @Query("DELETE FROM cloud_files WHERE mediaId = :mediaId")
    suspend fun deleteByMediaId(mediaId: String)
}

@Dao
interface UploadHistoryDao {
    @Query("SELECT * FROM upload_history ORDER BY timestamp DESC LIMIT 200")
    fun observeRecent(): Flow<List<UploadHistoryEntity>>

    @Query("SELECT * FROM upload_history ORDER BY timestamp DESC")
    suspend fun getAll(): List<UploadHistoryEntity>

    @Insert
    suspend fun insert(entry: UploadHistoryEntity): Long

    @Query("DELETE FROM upload_history")
    suspend fun clearAll()
}

@Dao
interface AlbumDao {
    @Query("SELECT * FROM albums ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<AlbumEntity>>

    @Query("SELECT * FROM albums WHERE albumId = :albumId")
    suspend fun getById(albumId: String): AlbumEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(album: AlbumEntity)

    @Query("DELETE FROM albums WHERE albumId = :albumId")
    suspend fun deleteById(albumId: String)
}

@Dao
interface AppSettingsDao {
    @Query("SELECT * FROM app_settings WHERE id = 1")
    fun observeSettings(): Flow<AppSettingsEntity?>

    @Query("SELECT * FROM app_settings WHERE id = 1")
    suspend fun getSettings(): AppSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(settings: AppSettingsEntity)
}
