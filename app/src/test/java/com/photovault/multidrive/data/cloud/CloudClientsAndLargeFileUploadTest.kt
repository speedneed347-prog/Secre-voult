package com.photovault.multidrive.data.cloud

import com.photovault.multidrive.core.network.NetworkClientFactory
import com.photovault.multidrive.data.cloud.drive.GoogleDriveClient
import com.photovault.multidrive.data.cloud.photos.GooglePhotosClient
import com.photovault.multidrive.domain.model.CloudErrorCategory
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class CloudClientsAndLargeFileUploadTest {

    private lateinit var server: MockWebServer
    private lateinit var driveClient: GoogleDriveClient
    private lateinit var photosClient: GooglePhotosClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val baseUrl = server.url("").toString().trimEnd('/')
        val client = NetworkClientFactory.createClient(allowLocalhostForTests = true)
        // Use 256 KB chunk size in tests to verify true multi-chunk large file resumable transfers cleanly
        driveClient = GoogleDriveClient(
            okHttpClient = client,
            apiBaseUrl = baseUrl,
            uploadBaseUrl = baseUrl,
            chunkSizeBytes = 256 * 1024
        )
        photosClient = GooglePhotosClient(
            okHttpClient = client,
            libraryBaseUrl = baseUrl,
            pickerBaseUrl = baseUrl
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `Google Drive large file chunked resumable upload, verification, download, and deletion`() = runTest {
        // 600 KB payload -> splits across 3 chunks (256 KB, 256 KB, 88 KB)
        val payload = ByteArray(600 * 1024) { (it % 251).toByte() }
        val sessionUrl = server.url("/upload/session/abc123").toString()

        // 1. Initiate session -> 200 with Location header
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Location", sessionUrl))
        // 2. Chunk 1 -> 308 Resume Incomplete
        server.enqueue(MockResponse().setResponseCode(308).addHeader("Range", "bytes=0-262143"))
        // 3. Chunk 2 -> 308 Resume Incomplete
        server.enqueue(MockResponse().setResponseCode(308).addHeader("Range", "bytes=0-524287"))
        // 4. Final Chunk 3 -> 200 OK with created Drive file JSON
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"id":"drv_999","name":"large_video.mp4","size":"${payload.size}","mimeType":"video/mp4"}"""
            )
        )
        // 5. Verify file exists
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"id":"drv_999","name":"large_video.mp4","size":"${payload.size}","trashed":false}"""
            )
        )
        // 6. Download file
        server.enqueue(MockResponse().setResponseCode(200).setBody(okio.Buffer().write(payload)))
        // 7. Delete file
        server.enqueue(MockResponse().setResponseCode(204))

        var recordedSession: String? = null
        val progressEvents = mutableListOf<Long>()

        val result = driveClient.uploadFileResumable(
            accessToken = "tok_drive",
            fileName = "large_video.mp4",
            mimeType = "video/mp4",
            totalBytes = payload.size.toLong(),
            sha256Hash = "sha256_large_video",
            folderId = "folder_pv",
            existingSessionUri = null,
            openStream = { ByteArrayInputStream(payload) },
            onSessionUriCreated = { recordedSession = it },
            onProgress = { uploaded, _ -> progressEvents.add(uploaded) }
        )

        assertEquals("drv_999", result.remoteFileId)
        assertEquals(sessionUrl, recordedSession)
        assertEquals(listOf(262144L, 524288L, payload.size.toLong()), progressEvents)
        assertTrue(driveClient.verifyFileExists("tok_drive", "drv_999"))

        val downloaded = ByteArrayOutputStream()
        val bytesDownloaded = driveClient.downloadFile("tok_drive", "drv_999", downloaded)
        assertEquals(payload.size.toLong(), bytesDownloaded)
        assertArrayEquals(payload, downloaded.toByteArray())

        driveClient.deleteFile("tok_drive", "drv_999")
        assertEquals(7, server.requestCount)
    }

    @Test
    fun `Google Drive resumes interrupted session from exact 308 byte offset`() = runTest {
        val payload = ByteArray(400 * 1024) { (it % 127).toByte() }
        val sessionUrl = server.url("/upload/session/resumed").toString()

        // Probe returns 308 with first 256 KB already received
        server.enqueue(MockResponse().setResponseCode(308).addHeader("Range", "bytes=0-262143"))
        // Remaining 144 KB completes upload
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"id":"drv_resumed","name":"clip.mp4","size":"${payload.size}"}"""
            )
        )

        val result = driveClient.uploadFileResumable(
            accessToken = "tok_drive",
            fileName = "clip.mp4",
            mimeType = "video/mp4",
            totalBytes = payload.size.toLong(),
            sha256Hash = "sha_resumed",
            folderId = "folder_1",
            existingSessionUri = sessionUrl,
            openStream = { ByteArrayInputStream(payload) },
            onSessionUriCreated = {},
            onProgress = { _, _ -> }
        )

        assertEquals("drv_resumed", result.remoteFileId)
        val probeReq = server.takeRequest()
        assertEquals("bytes */${payload.size}", probeReq.getHeader("Content-Range"))
        val resumeChunkReq = server.takeRequest()
        assertEquals("bytes 262144-${payload.size - 1}/${payload.size}", resumeChunkReq.getHeader("Content-Range"))
    }

    @Test
    fun `Google Drive quota parsing and folder creation`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"storageQuota":{"limit":"16106127360","usage":"4294967296","usageInDrive":"2147483648"}}"""
            )
        )
        val quota = driveClient.fetchStorageQuota("tok_drive")
        assertTrue(quota.isCapacityKnown)
        assertEquals(16106127360L, quota.totalBytes)
        assertEquals(16106127360L - 4294967296L, quota.availableBytes)

        // Search returns empty -> creates folder
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"files":[]}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"folder_new","name":"PhotoVault"}"""))
        val folderId = driveClient.ensurePhotoVaultFolder("tok_drive")
        assertEquals("folder_new", folderId)
    }

    @Test
    fun `Google Photos appendonly uploadToken, batchCreate verification, and Photos Picker session`() = runTest {
        val imageBytes = "jpeg-binary-sample".toByteArray()

        // 1. POST /v1/uploads -> raw uploadToken
        server.enqueue(MockResponse().setResponseCode(200).setBody("UPLOAD_TOKEN_XYZ"))
        // 2. POST /v1/mediaItems:batchCreate -> verified mediaItem ID
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"newMediaItemResults":[{"uploadToken":"UPLOAD_TOKEN_XYZ","status":{"message":"Success"},"mediaItem":{"id":"gp_media_001","filename":"family.jpg","productUrl":"https://photos.google.com/lr/photo/gp_media_001"}}]}"""
            )
        )

        val result = photosClient.uploadMediaItem(
            accessToken = "tok_photos",
            fileName = "family.jpg",
            mimeType = "image/jpeg",
            totalBytes = imageBytes.size.toLong(),
            sha256Hash = "abc123sha",
            openStream = { ByteArrayInputStream(imageBytes) },
            onProgress = { _, _ -> }
        )

        assertEquals("gp_media_001", result.mediaItemId)
        assertEquals("family.jpg", result.fileName)

        // 3. Google Photos Picker API session creation
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"id":"sess_1","pickerUri":"https://photospicker.google.com/session/sess_1","mediaItemsSet":false}"""
            )
        )
        val session = photosClient.createPickerSession("tok_photos")
        assertEquals("sess_1", session.id)
        assertTrue(session.pickerUri.startsWith("https://"))
    }

    @Test
    fun `CloudErrorClassifier accurately classifies storage full, auth, quota, server, and unsupported format errors`() {
        val storageFull = CloudErrorClassifier.classifyHttpError(
            403,
            """{"error":{"code":403,"message":"The user's Drive storage quota has been exceeded.","errors":[{"reason":"storageQuotaExceeded"}]}}"""
        )
        assertEquals(CloudErrorCategory.STORAGE_FULL, storageFull.category)
        assertTrue(CloudErrorClassifier.shouldFailoverDestination(storageFull.category))

        val authExpired = CloudErrorClassifier.classifyHttpError(401, """{"error":{"message":"Invalid Credentials"}}""")
        assertEquals(CloudErrorCategory.AUTH_EXPIRED, authExpired.category)

        val authRevoked = CloudErrorClassifier.classifyHttpError(
            403,
            """{"error":{"message":"Insufficient Permission","errors":[{"reason":"insufficientPermissions"}]}}"""
        )
        assertEquals(CloudErrorCategory.AUTH_REVOKED, authRevoked.category)

        val rateLimited = CloudErrorClassifier.classifyHttpError(429, """{"error":{"message":"Rate Limit Exceeded"}}""", "5")
        assertEquals(CloudErrorCategory.API_QUOTA_RATE_LIMIT, rateLimited.category)
        assertEquals(5L, rateLimited.retryAfterSeconds)

        val serverErr = CloudErrorClassifier.classifyHttpError(503, "Backend unavailable")
        assertEquals(CloudErrorCategory.SERVER_ERROR, serverErr.category)
        assertTrue(CloudErrorClassifier.isRetryableTransient(serverErr.category))

        val unsupported = CloudErrorClassifier.classifyHttpError(415, "Unsupported media type")
        assertEquals(CloudErrorCategory.UNSUPPORTED_FORMAT, unsupported.category)
    }
}
