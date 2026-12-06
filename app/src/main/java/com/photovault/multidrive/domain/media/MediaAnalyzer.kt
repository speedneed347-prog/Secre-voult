package com.photovault.multidrive.domain.media

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.photovault.multidrive.domain.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.security.MessageDigest

data class AnalyzedMedia(
    val contentUri: String,
    val displayName: String,
    val mimeType: String,
    val mediaType: MediaType,
    val sizeBytes: Long,
    val width: Int?,
    val height: Int?,
    val durationMs: Long?,
    val sha256Hash: String,
    val dateTaken: Long
)

data class StreamHashResult(
    val sha256Hex: String,
    val totalBytes: Long
)

/**
 * Analyzes selected photos and videos using safe streaming reads (64KB buffer) so multi-gigabyte
 * videos never exhaust RAM. Computes exact SHA-256 content hashes while preserving originals untouched.
 */
class MediaAnalyzer(
    private val context: Context
) {
    suspend fun analyzeUri(uri: Uri): Result<AnalyzedMedia> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver

            // Persist read access when supported by the picker / document provider
            runCatching {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val (queriedName, queriedSize) = queryDisplayNameAndSize(resolver, uri)
            val displayName = queriedName ?: "media_${System.currentTimeMillis()}"
            val mimeType = detectMimeType(resolver, uri, displayName)
            val mediaType = if (mimeType.startsWith("video/", ignoreCase = true)) {
                MediaType.VIDEO
            } else {
                MediaType.PHOTO
            }

            // Stream file to calculate exact SHA-256 and exact byte count
            val hashResult = resolver.openInputStream(uri)?.use { stream ->
                computeSha256(stream)
            } ?: throw IllegalStateException("Unable to open read stream for URI: $uri")

            val finalSize = if (hashResult.totalBytes > 0L) hashResult.totalBytes else (queriedSize ?: 0L)
            if (finalSize <= 0L) {
                throw IllegalArgumentException("Selected media file is empty (0 bytes).")
            }

            val dimensions = extractDimensionsAndDuration(resolver, uri, mediaType)

            AnalyzedMedia(
                contentUri = uri.toString(),
                displayName = displayName,
                mimeType = mimeType,
                mediaType = mediaType,
                sizeBytes = finalSize,
                width = dimensions.width,
                height = dimensions.height,
                durationMs = dimensions.durationMs,
                sha256Hash = hashResult.sha256Hex,
                dateTaken = System.currentTimeMillis()
            )
        }
    }

    private data class MediaDimensions(
        val width: Int? = null,
        val height: Int? = null,
        val durationMs: Long? = null
    )

    private fun extractDimensionsAndDuration(
        resolver: ContentResolver,
        uri: Uri,
        mediaType: MediaType
    ): MediaDimensions {
        return when (mediaType) {
            MediaType.PHOTO -> runCatching {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, options)
                }
                val w = options.outWidth.takeIf { it > 0 }
                val h = options.outHeight.takeIf { it > 0 }
                MediaDimensions(width = w, height = h, durationMs = null)
            }.getOrDefault(MediaDimensions())

            MediaType.VIDEO -> runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                    val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                    val d = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    MediaDimensions(width = w, height = h, durationMs = d)
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrDefault(MediaDimensions())
        }
    }

    private fun queryDisplayNameAndSize(
        resolver: ContentResolver,
        uri: Uri
    ): Pair<String?, Long?> {
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else null
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else null
                        name to size
                    } else {
                        null to null
                    }
                } ?: (null to null)
        }.getOrDefault(null to null)
    }

    private fun detectMimeType(resolver: ContentResolver, uri: Uri, displayName: String): String {
        val fromResolver = runCatching { resolver.getType(uri) }.getOrNull()
        if (!fromResolver.isNullOrBlank() && fromResolver != "application/octet-stream") {
            return fromResolver
        }
        val ext = displayName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "gif" -> "image/gif"
            "avif" -> "image/avif"
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "3gp" -> "video/3gpp"
            "avi" -> "video/x-msvideo"
            else -> "image/jpeg"
        }
    }

    companion object {
        private const val STREAM_BUFFER_SIZE = 64 * 1024

        /**
         * Streaming SHA-256 digest calculation (64KB buffer).
         * Pure function safe for unit tests and multi-GB files.
         */
        fun computeSha256(inputStream: InputStream): StreamHashResult {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(STREAM_BUFFER_SIZE)
            var totalBytes = 0L
            while (true) {
                val read = inputStream.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
                totalBytes += read
            }
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            return StreamHashResult(sha256Hex = hex, totalBytes = totalBytes)
        }
    }
}
