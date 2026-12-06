package com.photovault.multidrive.data.cloud.drive

import com.photovault.multidrive.data.cloud.CloudApiException
import com.photovault.multidrive.data.cloud.CloudErrorClassifier
import com.photovault.multidrive.domain.model.CloudErrorCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
import java.io.OutputStream
import kotlin.math.min

@Serializable
data class DriveAboutResponse(
    val storageQuota: DriveStorageQuota? = null,
    val user: DriveUser? = null
)

@Serializable
data class DriveStorageQuota(
    val limit: String? = null,
    val usage: String? = null,
    val usageInDrive: String? = null,
    val usageInDriveTrash: String? = null
)

@Serializable
data class DriveUser(
    val displayName: String? = null,
    val emailAddress: String? = null,
    val photoLink: String? = null
)

@Serializable
data class DriveFileMetadata(
    val id: String,
    val name: String? = null,
    val mimeType: String? = null,
    val size: String? = null,
    val trashed: Boolean? = null
)

@Serializable
data class DriveFileListResponse(
    val files: List<DriveFileMetadata> = emptyList()
)

@Serializable
private data class DriveCreateMetadataPayload(
    val name: String,
    val mimeType: String? = null,
    val parents: List<String>? = null,
    val appProperties: Map<String, String>? = null
)

data class DriveStorageSummary(
    val totalBytes: Long?,
    val usedBytes: Long?,
    val usedInDriveBytes: Long?,
    val availableBytes: Long?,
    val isCapacityKnown: Boolean,
    val isStorageFull: Boolean
)

data class DriveUploadResult(
    val remoteFileId: String,
    val remoteFolderId: String?,
    val remoteFileName: String,
    val verifiedSizeBytes: Long?
)

/**
 * Production Google Drive REST API v3 client.
 * Supports storage monitoring, PhotoVault folder management, SHA-256 remote lookup,
 * chunked resumable uploads with 308 offset recovery, upload verification, safe downloads,
 * rate-limit exponential backoff, and confirmed cloud deletion.
 */
class GoogleDriveClient(
    private val okHttpClient: OkHttpClient,
    private val apiBaseUrl: String = DEFAULT_API_BASE_URL,
    private val uploadBaseUrl: String = DEFAULT_UPLOAD_BASE_URL,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    suspend fun fetchStorageQuota(accessToken: String): DriveStorageSummary = withContext(Dispatchers.IO) {
        val url = "$apiBaseUrl/drive/v3/about".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "storageQuota,user")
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
            val parsed = json.decodeFromString<DriveAboutResponse>(body)
            val quota = parsed.storageQuota
            val limit = quota?.limit?.toLongOrNull()
            val usage = quota?.usage?.toLongOrNull()
            val usageInDrive = quota?.usageInDrive?.toLongOrNull()
            val known = limit != null && limit > 0L && usage != null
            val available = if (known) (limit!! - usage!!).coerceAtLeast(0L) else null
            DriveStorageSummary(
                totalBytes = limit,
                usedBytes = usage,
                usedInDriveBytes = usageInDrive,
                availableBytes = available,
                isCapacityKnown = known,
                isStorageFull = available != null && available <= 0L
            )
        }
    }

    suspend fun ensurePhotoVaultFolder(
        accessToken: String,
        folderName: String = PHOTOVAULT_FOLDER_NAME
    ): String = withContext(Dispatchers.IO) {
        val query = "name = '${escapeDriveQuery(folderName)}' and mimeType = '$FOLDER_MIME_TYPE' and trashed = false"
        val searchUrl = "$apiBaseUrl/drive/v3/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("fields", "files(id,name)")
            .addQueryParameter("pageSize", "1")
            .build()

        val searchReq = Request.Builder()
            .url(searchUrl)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        okHttpClient.newCall(searchReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudErrorClassifier.classifyHttpError(resp.code, body, resp.header("Retry-After"))
            }
            val existing = json.decodeFromString<DriveFileListResponse>(body).files.firstOrNull()
            if (existing != null) return@withContext existing.id
        }

        val createPayload = json.encodeToString(
            DriveCreateMetadataPayload(name = folderName, mimeType = FOLDER_MIME_TYPE)
        )
        val createUrl = "$apiBaseUrl/drive/v3/files".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id,name")
            .build()
        val createReq = Request.Builder()
            .url(createUrl)
            .header("Authorization", "Bearer $accessToken")
            .post(createPayload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        okHttpClient.newCall(createReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudErrorClassifier.classifyHttpError(resp.code, body, resp.header("Retry-After"))
            }
            json.decodeFromString<DriveFileMetadata>(body).id
        }
    }

    /**
     * Checks whether a PhotoVault-managed file with the given SHA-256 already exists in Drive
     * (within app's authorized drive.file scope) before uploading or during failover recovery.
     */
    suspend fun findExistingFileBySha256(
        accessToken: String,
        sha256Hash: String
    ): DriveFileMetadata? = withContext(Dispatchers.IO) {
        val query = "appProperties has { key='photovault_sha256' and value='${escapeDriveQuery(sha256Hash)}' } and trashed = false"
        val url = "$apiBaseUrl/drive/v3/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("fields", "files(id,name,size,mimeType,trashed)")
            .addQueryParameter("pageSize", "1")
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
            json.decodeFromString<DriveFileListResponse>(body).files.firstOrNull { it.trashed != true }
        }
    }

    /**
     * Performs a genuine Google Drive v3 resumable upload in 256KB-aligned chunks.
     * Supports resuming an interrupted session URI by probing current byte offset via HTTP 308.
     */
    suspend fun uploadFileResumable(
        accessToken: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        sha256Hash: String,
        folderId: String?,
        existingSessionUri: String?,
        openStream: () -> InputStream,
        onSessionUriCreated: suspend (String) -> Unit,
        onProgress: suspend (uploadedBytes: Long, totalBytes: Long) -> Unit
    ): DriveUploadResult = withContext(Dispatchers.IO) {
        require(totalBytes > 0L) { "Cannot upload an empty 0-byte file." }

        var sessionUri = existingSessionUri
        var uploadedOffset = 0L

        // If we have an existing resumable session URI, probe its current offset first
        if (!sessionUri.isNullOrBlank()) {
            val probe = probeResumableSession(accessToken, sessionUri, totalBytes)
            when (probe) {
                is ResumableProbeResult.AlreadyCompleted -> {
                    onProgress(totalBytes, totalBytes)
                    return@withContext DriveUploadResult(
                        remoteFileId = probe.file.id,
                        remoteFolderId = folderId,
                        remoteFileName = probe.file.name ?: fileName,
                        verifiedSizeBytes = probe.file.size?.toLongOrNull() ?: totalBytes
                    )
                }
                is ResumableProbeResult.ResumeAt -> {
                    uploadedOffset = probe.nextByteOffset
                    onProgress(uploadedOffset, totalBytes)
                }
                ResumableProbeResult.SessionExpired -> {
                    sessionUri = null
                    uploadedOffset = 0L
                }
            }
        }

        // Initiate a fresh resumable upload session if needed
        if (sessionUri.isNullOrBlank()) {
            sessionUri = initiateResumableSession(
                accessToken = accessToken,
                fileName = fileName,
                mimeType = mimeType,
                totalBytes = totalBytes,
                sha256Hash = sha256Hash,
                folderId = folderId
            )
            onSessionUriCreated(sessionUri)
        }

        // Stream chunks starting from uploadedOffset
        openStream().use { input ->
            skipFully(input, uploadedOffset)
            val buffer = ByteArray(chunkSizeBytes)

            while (uploadedOffset < totalBytes) {
                val remaining = (totalBytes - uploadedOffset).toInt().coerceAtMost(chunkSizeBytes)
                val bytesRead = readExact(input, buffer, remaining)
                if (bytesRead <= 0) break

                val chunkStart = uploadedOffset
                val chunkEnd = uploadedOffset + bytesRead - 1
                val chunkData = if (bytesRead == buffer.size) buffer else buffer.copyOf(bytesRead)

                val chunkResult = uploadChunkWithRetry(
                    accessToken = accessToken,
                    sessionUri = sessionUri,
                    mimeType = mimeType,
                    chunkData = chunkData,
                    chunkStart = chunkStart,
                    chunkEnd = chunkEnd,
                    totalBytes = totalBytes
                )

                when (chunkResult) {
                    is ChunkUploadOutcome.Incomplete -> {
                        uploadedOffset = chunkResult.nextOffset
                        onProgress(uploadedOffset, totalBytes)
                    }
                    is ChunkUploadOutcome.Completed -> {
                        onProgress(totalBytes, totalBytes)
                        return@withContext DriveUploadResult(
                            remoteFileId = chunkResult.file.id,
                            remoteFolderId = folderId,
                            remoteFileName = chunkResult.file.name ?: fileName,
                            verifiedSizeBytes = chunkResult.file.size?.toLongOrNull() ?: totalBytes
                        )
                    }
                }
            }
        }

        throw CloudApiException(
            httpCode = -1,
            errorReason = "incomplete_upload",
            message = "Resumable upload stream ended before Drive returned a completed file ID.",
            category = CloudErrorCategory.NETWORK_FAILURE
        )
    }

    suspend fun verifyFileExists(accessToken: String, remoteFileId: String): Boolean = withContext(Dispatchers.IO) {
        val url = "$apiBaseUrl/drive/v3/files/$remoteFileId".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id,name,size,trashed")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (resp.code == 404) return@withContext false
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudErrorClassifier.classifyHttpError(resp.code, body, resp.header("Retry-After"))
            }
            val file = json.decodeFromString<DriveFileMetadata>(body)
            file.id == remoteFileId && file.trashed != true
        }
    }

    suspend fun downloadFile(
        accessToken: String,
        remoteFileId: String,
        outputStream: OutputStream,
        onProgress: suspend (Long) -> Unit = {}
    ): Long = withContext(Dispatchers.IO) {
        val url = "$apiBaseUrl/drive/v3/files/$remoteFileId".toHttpUrl().newBuilder()
            .addQueryParameter("alt", "media")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty()
                throw CloudErrorClassifier.classifyHttpError(resp.code, errBody, resp.header("Retry-After"))
            }
            val bodyStream = resp.body?.byteStream()
                ?: throw CloudApiException(-1, "empty_body", "Empty download stream", CloudErrorCategory.SERVER_ERROR)
            val buffer = ByteArray(64 * 1024)
            var totalRead = 0L
            bodyStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    outputStream.write(buffer, 0, read)
                    totalRead += read
                    onProgress(totalRead)
                }
                outputStream.flush()
            }
            totalRead
        }
    }

    suspend fun deleteFile(accessToken: String, remoteFileId: String) = withContext(Dispatchers.IO) {
        val url = "$apiBaseUrl/drive/v3/files/$remoteFileId".toHttpUrl()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .delete()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (resp.code == 404 || resp.code == 204 || resp.isSuccessful) return@withContext
            val body = resp.body?.string().orEmpty()
            throw CloudErrorClassifier.classifyHttpError(resp.code, body, resp.header("Retry-After"))
        }
    }

    private fun initiateResumableSession(
        accessToken: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        sha256Hash: String,
        folderId: String?
    ): String {
        val url = "$uploadBaseUrl/upload/drive/v3/files".toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "resumable")
            .addQueryParameter("fields", "id,name,size,mimeType")
            .build()

        val metadata = json.encodeToString(
            DriveCreateMetadataPayload(
                name = fileName,
                parents = folderId?.let { listOf(it) },
                appProperties = mapOf("photovault_sha256" to sha256Hash)
            )
        )

        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .header("X-Upload-Content-Type", mimeType)
            .header("X-Upload-Content-Length", totalBytes.toString())
            .post(metadata.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudErrorClassifier.classifyHttpError(resp.code, body, resp.header("Retry-After"))
            }
            return resp.header("Location")
                ?: throw CloudApiException(
                    httpCode = resp.code,
                    errorReason = "missing_session_location",
                    message = "Drive did not return a resumable upload Location header.",
                    category = CloudErrorCategory.SERVER_ERROR
                )
        }
    }

    private sealed interface ResumableProbeResult {
        data class AlreadyCompleted(val file: DriveFileMetadata) : ResumableProbeResult
        data class ResumeAt(val nextByteOffset: Long) : ResumableProbeResult
        data object SessionExpired : ResumableProbeResult
    }

    private fun probeResumableSession(
        accessToken: String,
        sessionUri: String,
        totalBytes: Long
    ): ResumableProbeResult {
        val emptyBody = ByteArray(0).toRequestBody(null)
        val req = Request.Builder()
            .url(sessionUri)
            .header("Authorization", "Bearer $accessToken")
            .header("Content-Range", "bytes */$totalBytes")
            .put(emptyBody)
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            return when (resp.code) {
                200, 201 -> ResumableProbeResult.AlreadyCompleted(json.decodeFromString(body))
                308 -> {
                    val rangeHeader = resp.header("Range")
                    val nextOffset = parseNextOffsetFromRangeHeader(rangeHeader)
                    ResumableProbeResult.ResumeAt(nextOffset.coerceIn(0L, totalBytes))
                }
                404, 410 -> ResumableProbeResult.SessionExpired
                else -> throw CloudErrorClassifier.classifyHttpError(resp.code, body, resp.header("Retry-After"))
            }
        }
    }

    private sealed interface ChunkUploadOutcome {
        data class Incomplete(val nextOffset: Long) : ChunkUploadOutcome
        data class Completed(val file: DriveFileMetadata) : ChunkUploadOutcome
    }

    private suspend fun uploadChunkWithRetry(
        accessToken: String,
        sessionUri: String,
        mimeType: String,
        chunkData: ByteArray,
        chunkStart: Long,
        chunkEnd: Long,
        totalBytes: Long,
        maxRetries: Int = 2
    ): ChunkUploadOutcome {
        var attempt = 0
        while (true) {
            val body = object : RequestBody() {
                override fun contentType() = mimeType.toMediaType()
                override fun contentLength() = chunkData.size.toLong()
                override fun writeTo(sink: BufferedSink) {
                    sink.write(chunkData)
                }
            }
            val req = Request.Builder()
                .url(sessionUri)
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Range", "bytes $chunkStart-$chunkEnd/$totalBytes")
                .put(body)
                .build()

            okHttpClient.newCall(req).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                when (resp.code) {
                    200, 201 -> return ChunkUploadOutcome.Completed(json.decodeFromString(respBody))
                    308 -> {
                        val rangeHeader = resp.header("Range")
                        val nextOffset = if (rangeHeader != null) {
                            parseNextOffsetFromRangeHeader(rangeHeader)
                        } else {
                            chunkEnd + 1
                        }
                        return ChunkUploadOutcome.Incomplete(nextOffset)
                    }
                    429, 500, 502, 503, 504 -> {
                        val apiErr = CloudErrorClassifier.classifyHttpError(resp.code, respBody, resp.header("Retry-After"))
                        if (attempt < maxRetries) {
                            attempt++
                            val delayMs = min((apiErr.retryAfterSeconds ?: (1L shl attempt)) * 1000L, 4000L)
                            delay(delayMs)
                        } else {
                            throw apiErr
                        }
                    }
                    else -> throw CloudErrorClassifier.classifyHttpError(resp.code, respBody, resp.header("Retry-After"))
                }
            }
        }
    }

    private fun parseNextOffsetFromRangeHeader(rangeHeader: String?): Long {
        // Format: "bytes=0-262143" -> next offset is 262144
        if (rangeHeader.isNullOrBlank()) return 0L
        val lastByte = rangeHeader.substringAfter("-", missingDelimiterValue = "").trim().toLongOrNull()
        return if (lastByte != null && lastByte >= 0L) lastByte + 1L else 0L
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val skipBuf = ByteArray(16 * 1024)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = input.read(skipBuf, 0, min(remaining, skipBuf.size.toLong()).toInt())
                if (read == -1) break
                remaining -= read
            }
        }
    }

    private fun readExact(input: InputStream, buffer: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val read = input.read(buffer, total, length - total)
            if (read == -1) break
            total += read
        }
        return total
    }

    private fun escapeDriveQuery(value: String): String =
        value.replace("\\", "\\\\").replace("'", "\\'")

    companion object {
        const val DEFAULT_API_BASE_URL = "https://www.googleapis.com"
        const val DEFAULT_UPLOAD_BASE_URL = "https://www.googleapis.com"
        const val PHOTOVAULT_FOLDER_NAME = "PhotoVault"
        const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
        // 2 MB (8 * 256 KB) — strictly multiple of 256 KB as required by Google Drive Resumable Upload API
        const val DEFAULT_CHUNK_SIZE_BYTES = 2 * 1024 * 1024
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
