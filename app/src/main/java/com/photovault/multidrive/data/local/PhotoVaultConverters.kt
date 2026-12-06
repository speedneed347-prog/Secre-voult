package com.photovault.multidrive.data.local

import androidx.room.TypeConverter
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

class PhotoVaultConverters {
    @TypeConverter fun fromCloudProvider(v: CloudProvider?): String? = v?.name
    @TypeConverter fun toCloudProvider(v: String?): CloudProvider? = v?.let { CloudProvider.valueOf(it) }

    @TypeConverter fun fromProviderPreference(v: ProviderPreference): String = v.name
    @TypeConverter fun toProviderPreference(v: String): ProviderPreference = ProviderPreference.valueOf(v)

    @TypeConverter fun fromConnectionStatus(v: ConnectionStatus): String = v.name
    @TypeConverter fun toConnectionStatus(v: String): ConnectionStatus = ConnectionStatus.valueOf(v)

    @TypeConverter fun fromAuthStatus(v: AuthStatus): String = v.name
    @TypeConverter fun toAuthStatus(v: String): AuthStatus = AuthStatus.valueOf(v)

    @TypeConverter fun fromMediaType(v: MediaType): String = v.name
    @TypeConverter fun toMediaType(v: String): MediaType = MediaType.valueOf(v)

    @TypeConverter fun fromBackupStatus(v: BackupStatus): String = v.name
    @TypeConverter fun toBackupStatus(v: String): BackupStatus = BackupStatus.valueOf(v)

    @TypeConverter fun fromUploadTaskStatus(v: UploadTaskStatus): String = v.name
    @TypeConverter fun toUploadTaskStatus(v: String): UploadTaskStatus = UploadTaskStatus.valueOf(v)

    @TypeConverter fun fromHistoryStatus(v: HistoryStatus): String = v.name
    @TypeConverter fun toHistoryStatus(v: String): HistoryStatus = HistoryStatus.valueOf(v)

    @TypeConverter fun fromThemeMode(v: ThemeMode): String = v.name
    @TypeConverter fun toThemeMode(v: String): ThemeMode = ThemeMode.valueOf(v)

    @TypeConverter fun fromCloudErrorCategory(v: CloudErrorCategory): String = v.name
    @TypeConverter fun toCloudErrorCategory(v: String): CloudErrorCategory = CloudErrorCategory.valueOf(v)
}
