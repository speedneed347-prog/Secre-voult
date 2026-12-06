package com.photovault.multidrive.data.cloud

import com.photovault.multidrive.domain.model.CloudErrorCategory
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class CloudApiException(
    val httpCode: Int,
    val errorReason: String?,
    override val message: String,
    val category: CloudErrorCategory,
    val retryAfterSeconds: Long? = null,
    cause: Throwable? = null
) : Exception(message, cause)

@Serializable
private data class GoogleErrorEnvelope(
    val error: GoogleErrorBody? = null
)

@Serializable
private data class GoogleErrorBody(
    val code: Int? = null,
    val message: String? = null,
    val status: String? = null,
    val errors: List<GoogleErrorDetail>? = null
)

@Serializable
private data class GoogleErrorDetail(
    val reason: String? = null,
    val message: String? = null,
    val domain: String? = null
)

object CloudErrorClassifier {
    private val json = Json { ignoreUnknownKeys = true }

    fun classifyHttpError(
        httpCode: Int,
        responseBody: String?,
        retryAfterHeader: String? = null
    ): CloudApiException {
        val parsed = responseBody?.let {
            runCatching { json.decodeFromString<GoogleErrorEnvelope>(it) }.getOrNull()
        }
        val reason = parsed?.error?.errors?.firstOrNull()?.reason ?: parsed?.error?.status
        val message = parsed?.error?.message
            ?: responseBody?.take(220)?.ifBlank { null }
            ?: "HTTP error $httpCode"
        val lowerReason = (reason ?: "").lowercase()
        val lowerMsg = message.lowercase()
        val retryAfter = retryAfterHeader?.toLongOrNull()

        val category = when {
            httpCode == 507 ||
                lowerReason.contains("storagequotaexceeded") ||
                lowerReason.contains("storage_quota") ||
                lowerMsg.contains("storage quota") ||
                lowerMsg.contains("storage is full") ||
                lowerMsg.contains("insufficient storage") -> CloudErrorCategory.STORAGE_FULL

            httpCode == 401 ||
                lowerReason.contains("autherror") ||
                lowerReason.contains("unauthenticated") ||
                lowerMsg.contains("invalid credentials") ||
                lowerMsg.contains("token expired") -> CloudErrorCategory.AUTH_EXPIRED

            lowerReason.contains("invalid_grant") ||
                lowerReason.contains("insufficientpermissions") ||
                lowerReason.contains("permission_denied") ||
                (httpCode == 403 && (lowerMsg.contains("insufficient") || lowerMsg.contains("revoked") || lowerMsg.contains("scope"))) ->
                CloudErrorCategory.AUTH_REVOKED

            httpCode == 429 ||
                lowerReason.contains("ratelimitexceeded") ||
                lowerReason.contains("userratelimitexceeded") ||
                lowerReason.contains("resource_exhausted") ||
                lowerReason.contains("quotaexceeded") -> CloudErrorCategory.API_QUOTA_RATE_LIMIT

            httpCode == 415 ||
                (httpCode == 400 && (lowerMsg.contains("unsupported") || lowerMsg.contains("invalid image") || lowerMsg.contains("media type") || lowerMsg.contains("format"))) ->
                CloudErrorCategory.UNSUPPORTED_FORMAT

            httpCode == 404 -> CloudErrorCategory.FILE_NOT_FOUND

            httpCode in 500..599 -> CloudErrorCategory.SERVER_ERROR

            httpCode == 403 -> CloudErrorCategory.AUTH_REVOKED

            else -> CloudErrorCategory.UNKNOWN
        }

        return CloudApiException(
            httpCode = httpCode,
            errorReason = reason,
            message = message,
            category = category,
            retryAfterSeconds = retryAfter
        )
    }

    fun classifyThrowable(throwable: Throwable): CloudApiException {
        if (throwable is CloudApiException) return throwable
        return when (throwable) {
            is SocketTimeoutException,
            is UnknownHostException,
            is IOException -> CloudApiException(
                httpCode = -1,
                errorReason = "network_io",
                message = throwable.message ?: "Network connection interrupted",
                category = CloudErrorCategory.NETWORK_FAILURE,
                cause = throwable
            )
            else -> CloudApiException(
                httpCode = -1,
                errorReason = throwable::class.simpleName,
                message = throwable.message ?: "Unexpected upload error",
                category = CloudErrorCategory.UNKNOWN,
                cause = throwable
            )
        }
    }

    /**
     * Returns true when this error indicates the destination account is permanently ineligible
     * for the current upload task and failover should immediately select another destination.
     */
    fun shouldFailoverDestination(category: CloudErrorCategory): Boolean = when (category) {
        CloudErrorCategory.STORAGE_FULL,
        CloudErrorCategory.AUTH_EXPIRED,
        CloudErrorCategory.AUTH_REVOKED,
        CloudErrorCategory.UNSUPPORTED_FORMAT,
        CloudErrorCategory.API_QUOTA_RATE_LIMIT -> true
        else -> false
    }

    /**
     * Returns true when the error is transient and the same resumable session can be retried.
     */
    fun isRetryableTransient(category: CloudErrorCategory): Boolean = when (category) {
        CloudErrorCategory.NETWORK_FAILURE,
        CloudErrorCategory.SERVER_ERROR,
        CloudErrorCategory.API_QUOTA_RATE_LIMIT -> true
        else -> false
    }
}
