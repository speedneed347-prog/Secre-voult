package com.photovault.multidrive.data.cloud.photos

import com.photovault.multidrive.data.cloud.CloudApiException
import com.photovault.multidrive.data.cloud.CloudErrorClassifier
import com.photovault.multidrive.domain.model.CloudErrorCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.InputStream

@Serializable
private data class BatchCreateRequest(
    val newMediaItems: List<NewMediaItemRequest>
)

@Serializable
private data class NewMediaItemRequest(
    val description: String,
    val simpleMediaItem: SimpleMediaItemPayload
)

@Serializable
private data class SimpleMediaItemPayload(
    val fileName: String,
    val uploadToken: String
)

@Serializable
private data class BatchCreateResponse(
    val newMediaItemResults: List<NewMediaItemResult> = emptyList()
)

@Serializable
private data class NewMediaItemResult(
    val uploadToken: String? = null,
    val status: PhotosRpcStatus? = null,
    val mediaItem: PhotosMediaItem? = null
)

@Serializable
private data class PhotosRpcStatus(
    val code: Int? = null,
    val message: String? = null
)

@Serializable
private data class PhotosMediaItem(
    val id: String,
    val filename: String? = null,
    val mimeType: String? = null,
    val productUrl: String? = null
)

data class PhotosUploadResult(
    val mediaItemId: String,
    val fileName: String,
    val productUrl: String?
)

// Google Photos Picker API models (https://photospicker.googleapis.com/v1)
@Serializable
data class PhotosPickerSession(
    val id: String,
    val pickerUri: String,
    val mediaItemsSet: Boolean = false
)

@Serializable
data class PickedMediaItemsResponse(
    val mediaItems: List<PickedMediaItem> = emptyList(),
    val nextPageToken: String? = null
)

@Serializable
data class PickedMediaItem(
    val id: String,
    val type: String? = null,
    val createTime: String? = null,
    val mediaFile: PickedMediaFile? = null
)

@Serializable
data class PickedMediaFile(
    val baseUrl: String? = null,
    val mimeType: String? = null,
    val filename: String? = null
)

/**
 * Production Google Photos API client using only currently supported APIs and scopes:
 * - photoslibrary.appendonly for app-created media uploads (POST /v1/uploads -> POST /v1/mediaItems:batchCreate).
 * - photospicker.mediaitems.readonly for Google Photos Picker API sessions when user chooses to pick existing Photos content.
 *
 * Explicitly respects API limitations:
 * - Does NOT claim unrestricted access to an existing Google Photos library.
 * - Does NOT fabricate storage capacity because Google Photos API does not expose quota.
 */
class GooglePhotosClient(
    private val okHttpClient: OkHttpClient,
    private val libraryBaseUrl: String = DEFAULT_LIBRARY_BASE_URL,
    private val pickerBaseUrl: String = DEFAULT_PICKER_BASE_URL
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    /**
     * Step 1: Streams raw media bytes directly to Google Photos upload endpoint to obtain an uploadToken.
     */
    suspend fun uploadBytesForToken(
        accessToken: String,
        mimeType: String,
        totalBytes: Long,
        openStream: () -> InputStream,
        onProgress: suspend (uploadedBytes: Long, totalBytes: Long) -> Unit
    ): String = withContext(Dispatchers.IO) {
        require(totalBytes > 0L) { "Cannot upload empty file to Google Photos." }

        var lastReportedBytes = 0L
        val streamingBody = object : RequestBody() {
            override fun contentType() = OCTET_STREAM_MEDIA_TYPE
            override fun contentLength() = totalBytes
            override fun writeTo(sink: BufferedSink) {
                openStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        sink.write(buffer, 0, read)
                        written += read
                        lastReportedBytes = written
                    }
                    sink.flush()
                }
            }
        }

        val req = Request.Builder()
            .url("$libraryBaseUrl/v1/uploads")
            .header("Authorization", "Bearer $accessToken")
            .header("X-Goog-Upload-Content-Type", mimeType)
            .header("X-Goog-Upload-Protocol", "raw")
            .post(streamingBody)
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty().trim()
            if (!resp.isSuccessful) {
                throw CloudErrorClassifier.classifyHttpError(resp.code, body, resp.header("Retry-After"))
            }
            if (body.isBlank()) {
                throw CloudApiException(
                    httpCode = resp.code,
                    errorReason = "empty_upload_token",
                    message = "Google Photos did not return an upload token.",
                    category = CloudErrorCategory.SERVER_ERROR
                )
            }
            onProgress(lastReportedBytes.coerceAtLeast(totalBytes), totalBytes)
            body
        }
    }

    /**
     * Step 2: Finalizes upload via mediaItems:batchCreate and verifies the returned mediaItem ID and RPC status.
     */
    suspend fun batchCreateMediaItem(
        accessToken: String,
        uploadToken: String,
        fileName: String,
        sha256Hash: String
    ): PhotosUploadResult = withContext(Dispatchers.IO) {
        val payload = BatchCreateRequest(
            newMediaItems = listOf(
                NewMediaItemRequest(
                    description = "PhotoVault SHA-256:$sha256Hash",
                    simpleMediaItem = SimpleMediaItemPayload(
                        fileName = fileName,
                        uploadToken = uploadToken
                    )
                )
            )
        )

        val req = Request.Builder()
            .url("$libraryBaseUrl/v1/mediaItems:batchCreate")
            .header("Authorization", "Bearer $accessToken")
            .post(json.encodeToString(payload).toRequestBody(JSON_MEDIA_TYPE))
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudErrorClassifier.classifyHttpError(resp.code, body, resp.header("Retry-After"))
            }
            val parsed = json.decodeFromString<BatchCreateResponse>(body)
            val result = parsed.newMediaItemResults.firstOrNull()
                ?: throw CloudApiException(
                    httpCode = resp.code,
                    errorReason = "empty_batch_result",
                    message = "Google Photos batchCreate returned no results.",
                    category = CloudErrorCategory.SERVER_ERROR
                )

            val rpcCode = result.status?.code ?: 0
            if (rpcCode != 0) {
                val msg = result.status?.message ?: "Google Photos batchCreate failed with RPC code $rpcCode"
                val category = classifyPhotosRpcCode(rpcCode, msg)
                throw CloudApiException(
                    httpCode = resp.code,
                    errorReason = "photos_rpc_$rpcCode",
                    message = msg,
                    category = category
                )
            }

            val created = result.mediaItem
                ?: throw CloudApiException(
                    httpCode = resp.code,
                    errorReason = "missing_media_item",
                    message = "Google Photos verified status OK but omitted mediaItem ID.",
                    category = CloudErrorCategory.SERVER_ERROR
                )

            PhotosUploadResult(
                mediaItemId = created.id,
                fileName = created.filename ?: fileName,
                productUrl = created.productUrl
            )
        }
    }

    /**
     * Full verified two-step upload for Google Photos (photoslibrary.appendonly).
     */
    suspend fun uploadMediaItem(
        accessToken: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        sha256Hash: String,
        openStream: () -> InputStream,
        onProgress: suspend (uploadedBytes: Long, totalBytes: Long) -> Unit
    ): PhotosUploadResult {
        val uploadToken = uploadBytesForToken(
            accessToken = accessToken,
            mimeType = mimeType,
            totalBytes = totalBytes,
            openStream = openStream,
            onProgress = { uploaded, total ->
                // Report up to 90% during raw byte upload; final 10% after batchCreate verification
                onProgress((uploaded * 9L) / 10L, total)
            }
        )
        val result = batchCreateMediaItem(
            accessToken = accessToken,
            uploadToken = uploadToken,
            fileName = fileName,
            sha256Hash = sha256Hash
        )
        onProgress(totalBytes, totalBytes)
        return result
    }

    /**
     * Google Photos Picker API: Creates an interactive selection session.
     * User opens session.pickerUri in Chrome Custom Tabs to select existing Google Photos content.
     */
    suspend fun createPickerSession(accessToken: String): PhotosPickerSession = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$pickerBaseUrl/v1/sessions")
            .header("Authorization", "Bearer $accessToken")
            .post("{}".toRequestBody(JSON_MEDIA_TYPE))
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudErrorClassifier.classifyHttpError(resp.code, body, resp.header("Retry-After"))
            }
            json.decodeFromString<PhotosPickerSession>(body)
        }
    }

    suspend fun getPickerSession(accessToken: String, sessionId: String): PhotosPickerSession = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$pickerBaseUrl/v1/sessions/$sessionId")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudErrorClassifier.classifyHttpError(resp.code, body, resp.header("Retry-After"))
            }
            json.decodeFromString<PhotosPickerSession>(body)
        }
    }

    suspend fun listPickedMediaItems(accessToken: String, sessionId: String): List<PickedMediaItem> = withContext(Dispatchers.IO) {
        val url = "$pickerBaseUrl/v1/mediaItems".toHttpUrl().newBuilder()
            .addQueryParameter("sessionId", sessionId)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudErrorClassifier.classifyHttpError(resp.code, body, resp.header("Retry-After"))
            }
            json.decodeFromString<PickedMediaItemsResponse>(body).mediaItems
        }
    }

    private fun classifyPhotosRpcCode(rpcCode: Int, message: String): CloudErrorCategory {
        val lower = message.lowercase()
        return when {
            lower.contains("storage") && (lower.contains("full") || lower.contains("quota")) ->
                CloudErrorCategory.STORAGE_FULL
            rpcCode == 8 -> CloudErrorCategory.API_QUOTA_RATE_LIMIT // RESOURCE_EXHAUSTED
            rpcCode == 3 -> CloudErrorCategory.UNSUPPORTED_FORMAT    // INVALID_ARGUMENT
            rpcCode == 7 -> CloudErrorCategory.AUTH_REVOKED          // PERMISSION_DENIED
            rpcCode == 16 -> CloudErrorCategory.AUTH_EXPIRED         // UNAUTHENTICATED
            rpcCode == 13 || rpcCode == 14 -> CloudErrorCategory.SERVER_ERROR // INTERNAL / UNAVAILABLE
            else -> CloudErrorCategory.UNKNOWN
        }
    }

    companion object {
        const val DEFAULT_LIBRARY_BASE_URL = "https://photoslibrary.googleapis.com"
        const val DEFAULT_PICKER_BASE_URL = "https://photospicker.googleapis.com"
        private val OCTET_STREAM_MEDIA_TYPE = "application/octet-stream".toMediaType()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        // Supported MIME prefixes/types accepted by Google Photos API
        val SUPPORTED_IMAGE_MIMES = setOf(
            "image/jpeg", "image/jpg", "image/png", "image/webp",
            "image/heic", "image/heif", "image/gif", "image/bmp", "image/avif"
        )
        val SUPPORTED_VIDEO_MIMES = setOf(
            "video/mp4", "video/quicktime", "video/3gpp", "video/x-matroska",
            "video/webm", "video/avi", "video/mpeg", "video/x-msvideo"
        )
        const val MAX_PHOTO_BYTES = 200L * 1024L * 1024L       // 200 MB
        const val MAX_VIDEO_BYTES = 10L * 1024L * 1024L * 1024L // 10 GB

        fun isFormatSupported(mimeType: String, sizeBytes: Long): Boolean {
            val lower = mimeType.lowercase()
            return when {
                lower in SUPPORTED_IMAGE_MIMES -> sizeBytes <= MAX_PHOTO_BYTES
                lower in SUPPORTED_VIDEO_MIMES -> sizeBytes <= MAX_VIDEO_BYTES
                else -> false
            }
        }
    }
}
