package com.photovault.multidrive.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class CloudProvider {
    GOOGLE_DRIVE,
    GOOGLE_PHOTOS
}

@Serializable
enum class ProviderPreference {
    AUTO,
    GOOGLE_DRIVE,
    GOOGLE_PHOTOS
}

@Serializable
enum class ConnectionStatus {
    CONNECTED,
    EXPIRED,
    REVOKED,
    ERROR,
    DISCONNECTED
}

@Serializable
enum class AuthStatus {
    AUTHORIZED,
    REAUTH_REQUIRED,
    REVOKED,
    PENDING
}

@Serializable
enum class MediaType {
    PHOTO,
    VIDEO
}

@Serializable
enum class BackupStatus {
    LOCAL_ONLY,
    QUEUED,
    UPLOADING,
    BACKED_UP,
    FAILED,
    SKIPPED_DUPLICATE
}

@Serializable
enum class UploadTaskStatus {
    PENDING,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

@Serializable
enum class HistoryStatus {
    SUCCESS,
    FAILED,
    FAILOVER,
    SKIPPED_DUPLICATE,
    CANCELLED
}

@Serializable
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

@Serializable
enum class CloudErrorCategory {
    NONE,
    STORAGE_FULL,
    NETWORK_FAILURE,
    AUTH_EXPIRED,
    AUTH_REVOKED,
    API_QUOTA_RATE_LIMIT,
    SERVER_ERROR,
    UNSUPPORTED_FORMAT,
    FILE_NOT_FOUND,
    UNKNOWN
}
