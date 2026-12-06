package com.photovault.multidrive.domain.distribution

import com.photovault.multidrive.data.local.dao.AccountWithStorage
import com.photovault.multidrive.data.local.entity.AccountEntity
import com.photovault.multidrive.data.local.entity.StorageInfoEntity
import com.photovault.multidrive.domain.model.AuthStatus
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.ConnectionStatus
import com.photovault.multidrive.domain.model.ProviderPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DistributionEngineTest {

    private val engine = DistributionEngine(driveSafetyMarginBytes = 5L * 1024L * 1024L)
    private val samplePhoto = MediaUploadCandidate(
        mediaId = "m1",
        mimeType = "image/jpeg",
        sizeBytes = 10L * 1024L * 1024L // 10 MB
    )

    private fun makeInput(
        id: String,
        email: String,
        provider: CloudProvider,
        priority: Int = 5,
        enabled: Boolean = true,
        authStatus: AuthStatus = AuthStatus.AUTHORIZED,
        connectionStatus: ConnectionStatus = ConnectionStatus.CONNECTED,
        hasValidToken: Boolean = true,
        totalBytes: Long? = null,
        availableBytes: Long? = null,
        isCapacityKnown: Boolean = false,
        isStorageFull: Boolean = false,
        successCount: Int = 10,
        failureCount: Int = 0,
        consecutiveFailures: Int = 0,
        pendingQueueCount: Int = 0
    ): AccountEvaluationInput {
        val acc = AccountEntity(
            accountId = id,
            email = email,
            displayName = email.substringBefore("@"),
            provider = provider,
            priority = priority,
            isEnabled = enabled,
            authStatus = authStatus,
            connectionStatus = connectionStatus,
            recentSuccessCount = successCount,
            recentFailureCount = failureCount,
            consecutiveFailures = consecutiveFailures
        )
        val storage = StorageInfoEntity(
            accountId = id,
            totalBytes = totalBytes,
            usedBytes = if (totalBytes != null && availableBytes != null) totalBytes - availableBytes else null,
            availableBytes = availableBytes,
            isCapacityKnown = isCapacityKnown,
            isStorageFull = isStorageFull
        )
        return AccountEvaluationInput(
            accountWithStorage = AccountWithStorage(acc, storage),
            hasValidToken = hasValidToken,
            pendingQueueCount = pendingQueueCount
        )
    }

    @Test
    fun `excludes ineligible destinations before scoring`() {
        val gb = 1024L * 1024L * 1024L
        val candidates = listOf(
            // Disabled
            makeInput("a1", "disabled@gmail.com", CloudProvider.GOOGLE_DRIVE, enabled = false, totalBytes = 15 * gb, availableBytes = 14 * gb, isCapacityKnown = true),
            // Expired token
            makeInput("a2", "expired@gmail.com", CloudProvider.GOOGLE_DRIVE, hasValidToken = false, totalBytes = 15 * gb, availableBytes = 14 * gb, isCapacityKnown = true),
            // Revoked auth
            makeInput("a3", "revoked@gmail.com", CloudProvider.GOOGLE_DRIVE, authStatus = AuthStatus.REVOKED, connectionStatus = ConnectionStatus.REVOKED, totalBytes = 15 * gb, availableBytes = 14 * gb, isCapacityKnown = true),
            // Storage full
            makeInput("a4", "full@gmail.com", CloudProvider.GOOGLE_DRIVE, totalBytes = 15 * gb, availableBytes = 1024L, isCapacityKnown = true, isStorageFull = true),
            // Eligible healthy Drive
            makeInput("a5", "healthy@gmail.com", CloudProvider.GOOGLE_DRIVE, totalBytes = 15 * gb, availableBytes = 8 * gb, isCapacityKnown = true)
        )

        val decision = engine.selectDestination(samplePhoto, candidates)
        assertTrue(decision is DistributionDecision.Selected)
        val selected = decision as DistributionDecision.Selected
        assertEquals("a5", selected.winner.account.accountId)
        assertEquals(4, selected.rejected.size)
        assertEquals(1, selected.allScored.size)
    }

    @Test
    fun `default 50-25-15-10 weights prioritize abundant free Drive storage over nearly full Drive`() {
        val gb = 1024L * 1024L * 1024L
        val nearlyFullDrive = makeInput(
            id = "drive_low",
            email = "low@gmail.com",
            provider = CloudProvider.GOOGLE_DRIVE,
            priority = 9,
            totalBytes = 15 * gb,
            availableBytes = 1 * gb,
            isCapacityKnown = true
        )
        val spaciousDrive = makeInput(
            id = "drive_high",
            email = "spacious@gmail.com",
            provider = CloudProvider.GOOGLE_DRIVE,
            priority = 5,
            totalBytes = 15 * gb,
            availableBytes = 14 * gb,
            isCapacityKnown = true
        )

        val decision = engine.selectDestination(samplePhoto, listOf(nearlyFullDrive, spaciousDrive))
        val selected = decision as DistributionDecision.Selected
        assertEquals("drive_high", selected.winner.account.accountId)
        assertTrue(selected.breakdown.storageScore > 0.85)
    }

    @Test
    fun `Google Photos unknown capacity uses honest neutral baseline without fabricating bytes`() {
        val photosAccount = makeInput(
            id = "photos_1",
            email = "photos@gmail.com",
            provider = CloudProvider.GOOGLE_PHOTOS,
            isCapacityKnown = false,
            totalBytes = null,
            availableBytes = null
        )

        val decision = engine.selectDestination(samplePhoto, listOf(photosAccount))
        val selected = decision as DistributionDecision.Selected
        assertEquals("photos_1", selected.winner.account.accountId)
        assertEquals(0.50, selected.breakdown.storageScore, 0.001)
        assertTrue(selected.breakdown.explanation.contains("not exposed", ignoreCase = true))
    }

    @Test
    fun `excludes Google Photos for unsupported MIME formats and selects Google Drive`() {
        val rawArchive = MediaUploadCandidate("m2", "application/zip", 4L * 1024L * 1024L)
        val gb = 1024L * 1024L * 1024L
        val photosAcc = makeInput("photos_1", "photos@gmail.com", CloudProvider.GOOGLE_PHOTOS)
        val driveAcc = makeInput("drive_1", "drive@gmail.com", CloudProvider.GOOGLE_DRIVE, totalBytes = 15 * gb, availableBytes = 10 * gb, isCapacityKnown = true)

        val decision = engine.selectDestination(rawArchive, listOf(photosAcc, driveAcc))
        val selected = decision as DistributionDecision.Selected
        assertEquals("drive_1", selected.winner.account.accountId)
        assertEquals(1, selected.rejected.size)
        assertTrue(selected.rejected.first().reason.contains("Unsupported format"))
    }

    @Test
    fun `respects manual per-file destination override when account is eligible`() {
        val gb = 1024L * 1024L * 1024L
        val drive1 = makeInput("drive_1", "one@gmail.com", CloudProvider.GOOGLE_DRIVE, priority = 10, totalBytes = 15 * gb, availableBytes = 14 * gb, isCapacityKnown = true)
        val photos1 = makeInput("photos_1", "two@gmail.com", CloudProvider.GOOGLE_PHOTOS, priority = 2)

        val overriddenMedia = samplePhoto.copy(manualOverrideAccountId = "photos_1")
        val decision = engine.selectDestination(overriddenMedia, listOf(drive1, photos1))
        val selected = decision as DistributionDecision.Selected
        assertEquals("photos_1", selected.winner.account.accountId)
        assertTrue(selected.isManualOverride)
    }

    @Test
    fun `respects provider preference and user priority weights`() {
        val gb = 1024L * 1024L * 1024L
        val driveAcc = makeInput("drive_1", "d@gmail.com", CloudProvider.GOOGLE_DRIVE, totalBytes = 15 * gb, availableBytes = 7 * gb, isCapacityKnown = true)
        val photosAcc = makeInput("photos_1", "p@gmail.com", CloudProvider.GOOGLE_PHOTOS)

        val decision = engine.selectDestination(
            media = samplePhoto,
            candidates = listOf(driveAcc, photosAcc),
            providerPreference = ProviderPreference.GOOGLE_PHOTOS
        )
        val selected = decision as DistributionDecision.Selected
        assertEquals("photos_1", selected.winner.account.accountId)
        assertFalse(selected.isManualOverride)
    }
}
