package com.photovault.multidrive.domain.upload

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.photovault.multidrive.core.network.NetworkClientFactory
import com.photovault.multidrive.core.security.InMemoryTokenVault
import com.photovault.multidrive.core.security.OAuthTokenRecord
import com.photovault.multidrive.data.auth.GoogleAuthManager
import com.photovault.multidrive.data.cloud.drive.GoogleDriveClient
import com.photovault.multidrive.data.cloud.photos.GooglePhotosClient
import com.photovault.multidrive.data.local.PhotoVaultDatabase
import com.photovault.multidrive.data.local.entity.AccountEntity
import com.photovault.multidrive.data.local.entity.AppSettingsEntity
import com.photovault.multidrive.data.local.entity.MediaItemEntity
import com.photovault.multidrive.data.local.entity.StorageInfoEntity
import com.photovault.multidrive.data.local.entity.UploadTaskEntity
import com.photovault.multidrive.domain.distribution.DistributionEngine
import com.photovault.multidrive.domain.media.DuplicateDetector
import com.photovault.multidrive.domain.media.MediaAnalyzer
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.CloudErrorCategory
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.HistoryStatus
import com.photovault.multidrive.domain.model.MediaType
import com.photovault.multidrive.domain.model.UploadTaskStatus
import com.photovault.multidrive.worker.UploadQueueManager
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FailoverAndWorkManagerRecoveryTest {

    private lateinit var context: Context
    private lateinit var db: PhotoVaultDatabase
    private lateinit var tokenVault: InMemoryTokenVault
    private lateinit var server: MockWebServer
    private lateinit var orchestrator: UploadOrchestrator
    private lateinit var queueManager: UploadQueueManager
    private lateinit var workManager: WorkManager

    private val sampleBytes = "photovault-real-photo-content-bytes-2026".toByteArray()
    private val sampleHash by lazy { MediaAnalyzer.computeSha256(ByteArrayInputStream(sampleBytes)).sha256Hex }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val wmConfig = Configuration.Builder()
            .setMinimumLoggingLevel(Log.DEBUG)
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, wmConfig)
        workManager = WorkManager.getInstance(context)

        db = Room.inMemoryDatabaseBuilder(context, PhotoVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tokenVault = InMemoryTokenVault()
        server = MockWebServer()
        server.start()

        val baseUrl = server.url("").toString().trimEnd('/')
        val okHttp = NetworkClientFactory.createClient(allowLocalhostForTests = true)
        val authManager = GoogleAuthManager(
            context = context,
            okHttpClient = okHttp,
            tokenVault = tokenVault,
            accountDao = db.accountDao(),
            storageInfoDao = db.storageInfoDao()
        )
        val driveClient = GoogleDriveClient(okHttp, apiBaseUrl = baseUrl, uploadBaseUrl = baseUrl)
        val photosClient = GooglePhotosClient(okHttp, libraryBaseUrl = baseUrl, pickerBaseUrl = baseUrl)
        val duplicateDetector = DuplicateDetector(
            db.cloudFileDao(), db.uploadTaskDao(), db.mediaItemDao(), db.uploadHistoryDao(), db.accountDao()
        )

        orchestrator = UploadOrchestrator(
            database = db,
            tokenVault = tokenVault,
            authManager = authManager,
            driveClient = driveClient,
            photosClient = photosClient,
            distributionEngine = DistributionEngine(driveSafetyMarginBytes = 0L),
            duplicateDetector = duplicateDetector,
            streamOpener = MediaStreamOpener { ByteArrayInputStream(sampleBytes) }
        )
        queueManager = UploadQueueManager(
            context = context,
            database = db,
            duplicateDetector = duplicateDetector,
            workManagerProvider = { workManager }
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        db.close()
    }

    private suspend fun seedAccount(
        id: String,
        email: String,
        provider: CloudProvider,
        priority: Int,
        availableBytes: Long? = null,
        totalBytes: Long? = null,
        folderId: String? = "folder_$id"
    ) {
        val now = System.currentTimeMillis()
        db.accountDao().upsertAccount(
            AccountEntity(
                accountId = id,
                email = email,
                displayName = email,
                provider = provider,
                priority = priority,
                driveRootFolderId = if (provider == CloudProvider.GOOGLE_DRIVE) folderId else null
            )
        )
        db.storageInfoDao().upsert(
            StorageInfoEntity(
                accountId = id,
                totalBytes = totalBytes,
                usedBytes = if (totalBytes != null && availableBytes != null) totalBytes - availableBytes else null,
                availableBytes = availableBytes,
                isCapacityKnown = totalBytes != null && availableBytes != null,
                isStorageFull = false
            )
        )
        tokenVault.saveToken(
            OAuthTokenRecord(
                accountId = id,
                accessToken = "tok_$id",
                grantedScopes = listOf("scope"),
                issuedAtMs = now,
                expiresAtMs = now + 3_600_000L
            )
        )
    }

    private suspend fun seedMediaAndTask(mediaId: String = "media_1", taskId: String = "task_1"): UploadTaskEntity {
        db.appSettingsDao().upsert(AppSettingsEntity(autoFailoverEnabled = true))
        db.mediaItemDao().upsert(
            MediaItemEntity(
                mediaId = mediaId,
                contentUri = "content://photovault/$mediaId",
                displayName = "beach.jpg",
                mimeType = "image/jpeg",
                mediaType = MediaType.PHOTO,
                sizeBytes = sampleBytes.size.toLong(),
                sha256Hash = sampleHash,
                dateTaken = 10000L
            )
        )
        val task = UploadTaskEntity(
            taskId = taskId,
            mediaId = mediaId,
            sha256Hash = sampleHash,
            status = UploadTaskStatus.PENDING,
            totalBytes = sampleBytes.size.toLong()
        )
        db.uploadTaskDao().upsert(task)
        return task
    }

    @Test
    fun `storage-full on primary Drive automatically fails over to Google Photos with exactly ONE cloud destination`() = runTest {
        val gb = 1024L * 1024L * 1024L
        // Primary Drive has highest score initially
        seedAccount("drive_a", "driveA@gmail.com", CloudProvider.GOOGLE_DRIVE, priority = 9, availableBytes = 10 * gb, totalBytes = 15 * gb)
        // Backup Google Photos account ready for failover
        seedAccount("photos_b", "photosB@gmail.com", CloudProvider.GOOGLE_PHOTOS, priority = 5)
        seedMediaAndTask()

        // Drive A: SHA-256 lookup returns empty, then resumable init returns 403 storageQuotaExceeded!
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"files":[]}"""))
        server.enqueue(
            MockResponse().setResponseCode(403).setBody(
                """{"error":{"code":403,"message":"Drive storage quota exceeded","errors":[{"reason":"storageQuotaExceeded"}]}}"""
            )
        )

        // Automatic Failover -> Google Photos B succeeds!
        server.enqueue(MockResponse().setResponseCode(200).setBody("PHOTOS_UPLOAD_TOK_1"))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"newMediaItemResults":[{"uploadToken":"PHOTOS_UPLOAD_TOK_1","status":{"code":0},"mediaItem":{"id":"gp_failover_ok","filename":"beach.jpg"}}]}"""
            )
        )

        val outcome = orchestrator.executeTask("task_1")
        assertTrue(outcome is UploadExecutionOutcome.Success)
        val success = outcome as UploadExecutionOutcome.Success
        assertEquals("photos_b", success.accountId)
        assertEquals(CloudProvider.GOOGLE_PHOTOS, success.provider)
        assertTrue(success.failoverOccurred)

        // Verify Drive A was marked storage full
        assertTrue(db.storageInfoDao().getByAccountId("drive_a")!!.isStorageFull)

        // Verify SINGLE DESTINATION POLICY: exactly 1 CloudFileEntity for this SHA-256!
        assertEquals(1, db.cloudFileDao().countBySha256(sampleHash))
        val media = db.mediaItemDao().getById("media_1")!!
        assertEquals(BackupStatus.BACKED_UP, media.backupStatus)
        assertEquals("photos_b", media.destinationAccountId)
        assertEquals("gp_failover_ok", media.remoteFileId)

        // Verify failover history + success history both recorded
        val history = db.uploadHistoryDao().getAll()
        assertTrue(history.any { it.status == HistoryStatus.FAILOVER && it.errorCategory == CloudErrorCategory.STORAGE_FULL })
        assertTrue(history.any { it.status == HistoryStatus.SUCCESS && it.accountId == "photos_b" })
    }

    @Test
    fun `network interruption preserves resumableSessionUri and retries cleanly to single destination`() = runTest {
        val gb = 1024L * 1024L * 1024L
        seedAccount("drive_a", "driveA@gmail.com", CloudProvider.GOOGLE_DRIVE, priority = 8, availableBytes = 12 * gb, totalBytes = 15 * gb)
        seedMediaAndTask()

        val sessionUrl = server.url("/upload/session/netdrop").toString()

        // Attempt 1: SHA-256 check empty -> init session OK -> network drops after request -> post-error SHA-256 check empty
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"files":[]}"""))
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Location", sessionUrl))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"files":[]}"""))

        val attempt1 = orchestrator.executeTask("task_1")
        assertTrue("Expected RetryLater but got $attempt1", attempt1 is UploadExecutionOutcome.RetryLater)
        val taskAfterDrop = db.uploadTaskDao().getById("task_1")!!
        assertEquals(sessionUrl, taskAfterDrop.resumableSessionUri)
        assertEquals(UploadTaskStatus.PENDING, taskAfterDrop.status)

        // Attempt 2: Resumes same session -> probe returns 308 -> chunk completes -> verified -> quota sync
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"files":[]}"""))
        server.enqueue(MockResponse().setResponseCode(308))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"drv_recovered","name":"beach.jpg","size":"${sampleBytes.size}"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"drv_recovered","name":"beach.jpg","trashed":false}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"storageQuota":{"limit":"16106127360","usage":"1000"}}"""))

        val attempt2 = orchestrator.executeTask("task_1")
        assertTrue(attempt2 is UploadExecutionOutcome.Success)
        assertEquals("drv_recovered", (attempt2 as UploadExecutionOutcome.Success).remoteFileId)
        assertEquals(1, db.cloudFileDao().countBySha256(sampleHash))
    }

    @Test
    fun `WorkManager upload queue supports unique enqueue, pause, resume, cancel, and restart recovery`() = runTest {
        db.appSettingsDao().upsert(AppSettingsEntity(wifiOnly = true, requireBatteryNotLow = true))
        db.mediaItemDao().upsert(
            MediaItemEntity(
                mediaId = "wm_media_1",
                contentUri = "content://photovault/wm1",
                displayName = "mountain.jpg",
                mimeType = "image/jpeg",
                mediaType = MediaType.PHOTO,
                sizeBytes = 2048L,
                sha256Hash = "wm_hash_1234",
                dateTaken = 50000L
            )
        )

        val task1 = queueManager.enqueueMedia("wm_media_1")
        assertNotNull(task1)
        // Re-enqueueing same media must NOT create a duplicate job
        val taskDuplicateAttempt = queueManager.enqueueMedia("wm_media_1")
        assertEquals(task1!!.taskId, taskDuplicateAttempt!!.taskId)

        // Verify unique WorkManager job was scheduled
        val workInfos = workManager.getWorkInfosForUniqueWork(UploadQueueManager.uniqueWorkName(task1.taskId)).get()
        assertEquals(1, workInfos.size)
        assertEquals(WorkInfo.State.ENQUEUED, workInfos.first().state)

        // Pause -> cancels work and marks task PAUSED
        queueManager.pauseTask(task1.taskId)
        assertEquals(UploadTaskStatus.PAUSED, db.uploadTaskDao().getById(task1.taskId)!!.status)

        // Resume -> marks task PENDING and re-enqueues
        queueManager.resumeTask(task1.taskId)
        assertEquals(UploadTaskStatus.PENDING, db.uploadTaskDao().getById(task1.taskId)!!.status)

        // Simulate app process crash leaving task stuck in RUNNING state
        db.uploadTaskDao().updateStatus(task1.taskId, UploadTaskStatus.RUNNING)
        val recovered = queueManager.recoverInterruptedUploads()
        assertTrue(recovered >= 1)
        assertEquals(UploadTaskStatus.PENDING, db.uploadTaskDao().getById(task1.taskId)!!.status)

        // Cancel -> resets media back to LOCAL_ONLY without deleting local media
        queueManager.cancelTask(task1.taskId)
        assertEquals(UploadTaskStatus.CANCELLED, db.uploadTaskDao().getById(task1.taskId)!!.status)
        assertEquals(BackupStatus.LOCAL_ONLY, db.mediaItemDao().getById("wm_media_1")!!.backupStatus)
    }
}
