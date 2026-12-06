package com.photovault.multidrive.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.photovault.multidrive.domain.model.AuthStatus
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.CloudErrorCategory
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.ConnectionStatus
import com.photovault.multidrive.domain.model.HistoryStatus
import com.photovault.multidrive.domain.model.MediaType
import com.photovault.multidrive.domain.model.ProviderPreference
import com.photovault.multidrive.domain.model.ThemeMode
import com.photovault.multidrive.domain.model.UploadTaskStatus

/**
 * 1. Accounts table.
 * Raw OAuth access tokens are NEVER stored here; they live exclusively in KeystoreTokenVault.
 */
@Entity(
    tableName = "accounts",
    indices = [
        Index(value = ["email", "provider"], unique = true),
        Index(value = ["provider"]),
        Index(value = ["priority"])
    ]
)
data class AccountEntity(
    @PrimaryKey val accountId: String,
    val email: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val provider: CloudProvider,
    val priority: Int = 5, // 1..10
    val isEnabled: Boolean = true,
    val connectionStatus: ConnectionStatus = ConnectionStatus.CONNECTED,
    val authStatus: AuthStatus = AuthStatus.AUTHORIZED,
    val grantedScopes: String = "",
    val driveRootFolderId: String? = null,
    val lastSuccessfulUploadAt: Long? = null,
    val recentSuccessCount: Int = 0,
    val recentFailureCount: Int = 0,
    val consecutiveFailures: Int = 0,
    val addedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * 2. StorageInfo table.
 * For Google Photos, capacity fields remain null and isCapacityKnown = false unless exposed by API.
 */
@Entity(
    tableName = "storage_info",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["accountId"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["accountId"], unique = true)]
)
data class StorageInfoEntity(
    @PrimaryKey val accountId: String,
    val totalBytes: Long? = null,
    val usedBytes: Long? = null,
    val usedInDriveBytes: Long? = null,
    val availableBytes: Long? = null,
    val isCapacityKnown: Boolean = false,
    val isStorageFull: Boolean = false,
    val lastSyncedAt: Long = System.currentTimeMillis()
)

/**
 * 3. Albums table.
 */
@Entity(
    tableName = "albums",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["accountId"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["accountId"]),
        Index(value = ["title"])
    ]
)
data class AlbumEntity(
    @PrimaryKey val albumId: String,
    val title: String,
    val coverUri: String? = null,
    val isCloudAlbum: Boolean = false,
    val remoteAlbumId: String? = null,
    val accountId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * 4. MediaItems table.
 */
@Entity(
    tableName = "media_items",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["accountId"],
            childColumns = ["destinationAccountId"],
            onDelete = ForeignKey.SET_NULL
        ),
        ForeignKey(
            entity = AlbumEntity::class,
            parentColumns = ["albumId"],
            childColumns = ["albumId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["contentUri"], unique = true),
        Index(value = ["sha256Hash"]),
        Index(value = ["backupStatus"]),
        Index(value = ["destinationAccountId"]),
        Index(value = ["albumId"]),
        Index(value = ["dateTaken"])
    ]
)
data class MediaItemEntity(
    @PrimaryKey val mediaId: String,
    val contentUri: String,
    val displayName: String,
    val mimeType: String,
    val mediaType: MediaType,
    val sizeBytes: Long,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val sha256Hash: String,
    val dateTaken: Long,
    val dateAdded: Long = System.currentTimeMillis(),
    val isFavorite: Boolean = false,
    val albumId: String? = null,
    val backupStatus: BackupStatus = BackupStatus.LOCAL_ONLY,
    val destinationAccountId: String? = null,
    val destinationProvider: CloudProvider? = null,
    val manualOverrideAccountId: String? = null,
    val remoteFileId: String? = null,
    val lastError: String? = null
)

/**
 * 5. UploadTasks table.
 */
@Entity(
    tableName = "upload_tasks",
    foreignKeys = [
        ForeignKey(
            entity = MediaItemEntity::class,
            parentColumns = ["mediaId"],
            childColumns = ["mediaId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["accountId"],
            childColumns = ["assignedAccountId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["mediaId"]),
        Index(value = ["sha256Hash"]),
        Index(value = ["assignedAccountId"]),
        Index(value = ["status"])
    ]
)
data class UploadTaskEntity(
    @PrimaryKey val taskId: String,
    val mediaId: String,
    val sha256Hash: String,
    val assignedAccountId: String? = null,
    val assignedProvider: CloudProvider? = null,
    val overrideAccountId: String? = null,
    val status: UploadTaskStatus = UploadTaskStatus.PENDING,
    val progressBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val resumableSessionUri: String? = null,
    val attemptCount: Int = 0,
    val excludedAccountIds: String = "",
    val lastErrorCategory: CloudErrorCategory = CloudErrorCategory.NONE,
    val lastErrorMessage: String? = null,
    val selectionReason: String? = null,
    val workRequestId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * 6. CloudFiles table.
 * Enforces Single Destination Policy at the database level via UNIQUE index on sha256Hash!
 */
@Entity(
    tableName = "cloud_files",
    foreignKeys = [
        ForeignKey(
            entity = MediaItemEntity::class,
            parentColumns = ["mediaId"],
            childColumns = ["mediaId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["accountId"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["sha256Hash"], unique = true),
        Index(value = ["mediaId"]),
        Index(value = ["accountId"]),
        Index(value = ["remoteFileId"])
    ]
)
data class CloudFileEntity(
    @PrimaryKey val cloudFileId: String,
    val mediaId: String,
    val sha256Hash: String,
    val accountId: String,
    val provider: CloudProvider,
    val remoteFileId: String,
    val remoteFolderId: String? = null,
    val remoteFileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val verifiedAt: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * 7. UploadHistory table.
 */
@Entity(
    tableName = "upload_history",
    indices = [
        Index(value = ["mediaId"]),
        Index(value = ["sha256Hash"]),
        Index(value = ["accountId"]),
        Index(value = ["timestamp"])
    ]
)
data class UploadHistoryEntity(
    @PrimaryKey(autoGenerate = true) val historyId: Long = 0L,
    val mediaId: String,
    val mediaName: String,
    val sha256Hash: String,
    val accountId: String? = null,
    val accountEmail: String? = null,
    val provider: CloudProvider? = null,
    val remoteFileId: String? = null,
    val status: HistoryStatus,
    val bytesTransferred: Long = 0L,
    val durationMs: Long = 0L,
    val errorCategory: CloudErrorCategory = CloudErrorCategory.NONE,
    val errorMessage: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * 8. AppSettings table (singleton row id = 1).
 */
@Entity(tableName = "app_settings")
data class AppSettingsEntity(
    @PrimaryKey val id: Int = 1,
    val smartBackupEnabled: Boolean = true,
    val wifiOnly: Boolean = true,
    val requireCharging: Boolean = false,
    val requireBatteryNotLow: Boolean = true,
    val autoFailoverEnabled: Boolean = true,
    val providerPreference: ProviderPreference = ProviderPreference.AUTO,
    val weightStorage: Float = 0.50f,
    val weightReliability: Float = 0.25f,
    val weightHealth: Float = 0.15f,
    val weightPriority: Float = 0.10f,
    val languageCode: String = "en",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val scheduleIntervalHours: Int = 6,
    val notificationsEnabled: Boolean = true,
    val appLockEnabled: Boolean = false
)
