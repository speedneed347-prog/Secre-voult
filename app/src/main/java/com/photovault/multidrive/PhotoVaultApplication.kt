package com.photovault.multidrive

import android.app.Application
import android.content.Context
import com.photovault.multidrive.core.network.NetworkClientFactory
import com.photovault.multidrive.core.security.KeystoreTokenVault
import com.photovault.multidrive.core.security.TokenVault
import com.photovault.multidrive.data.auth.GoogleAuthManager
import com.photovault.multidrive.data.cloud.drive.GoogleDriveClient
import com.photovault.multidrive.data.cloud.photos.GooglePhotosClient
import com.photovault.multidrive.data.local.PhotoVaultDatabase
import com.photovault.multidrive.data.repository.PhotoVaultRepository
import com.photovault.multidrive.domain.distribution.DistributionEngine
import com.photovault.multidrive.domain.media.DuplicateDetector
import com.photovault.multidrive.domain.media.MediaAnalyzer
import com.photovault.multidrive.domain.upload.ContentResolverMediaStreamOpener
import com.photovault.multidrive.domain.upload.UploadOrchestrator
import com.photovault.multidrive.worker.MediaUploadWorker
import com.photovault.multidrive.worker.UploadQueueManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Clean constructor-injected dependency container (no heavy DI framework boilerplate).
 */
class PhotoVaultContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: PhotoVaultDatabase by lazy { PhotoVaultDatabase.getInstance(appContext) }
    val tokenVault: TokenVault by lazy { KeystoreTokenVault(appContext) }
    val okHttpClient by lazy { NetworkClientFactory.createClient(allowLocalhostForTests = false) }

    val authManager: GoogleAuthManager by lazy {
        GoogleAuthManager(
            context = appContext,
            okHttpClient = okHttpClient,
            tokenVault = tokenVault,
            accountDao = database.accountDao(),
            storageInfoDao = database.storageInfoDao()
        )
    }

    val driveClient: GoogleDriveClient by lazy { GoogleDriveClient(okHttpClient) }
    val photosClient: GooglePhotosClient by lazy { GooglePhotosClient(okHttpClient) }
    val mediaAnalyzer: MediaAnalyzer by lazy { MediaAnalyzer(appContext) }
    val distributionEngine: DistributionEngine by lazy { DistributionEngine() }

    val duplicateDetector: DuplicateDetector by lazy {
        DuplicateDetector(
            cloudFileDao = database.cloudFileDao(),
            uploadTaskDao = database.uploadTaskDao(),
            mediaItemDao = database.mediaItemDao(),
            uploadHistoryDao = database.uploadHistoryDao(),
            accountDao = database.accountDao()
        )
    }

    val uploadOrchestrator: UploadOrchestrator by lazy {
        UploadOrchestrator(
            database = database,
            tokenVault = tokenVault,
            authManager = authManager,
            driveClient = driveClient,
            photosClient = photosClient,
            distributionEngine = distributionEngine,
            duplicateDetector = duplicateDetector,
            streamOpener = ContentResolverMediaStreamOpener(appContext)
        )
    }

    val uploadQueueManager: UploadQueueManager by lazy {
        UploadQueueManager(
            context = appContext,
            database = database,
            duplicateDetector = duplicateDetector
        )
    }

    val repository: PhotoVaultRepository by lazy {
        PhotoVaultRepository(
            context = appContext,
            database = database,
            authManager = authManager,
            driveClient = driveClient,
            photosClient = photosClient,
            mediaAnalyzer = mediaAnalyzer,
            duplicateDetector = duplicateDetector,
            uploadQueueManager = uploadQueueManager
        )
    }
}

class PhotoVaultApplication : Application() {
    lateinit var container: PhotoVaultContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = PhotoVaultContainer(this)
        MediaUploadWorker.ensureNotificationChannel(this)

        // Initialize default settings & recover any interrupted uploads safely on app restart
        appScope.launch {
            runCatching {
                val settings = container.repository.ensureDefaultSettings()
                container.uploadQueueManager.schedulePeriodicSmartBackup(settings)
                container.uploadQueueManager.recoverInterruptedUploads()
            }
        }
    }
}
