package com.photovault.multidrive.data.auth

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.photovault.multidrive.core.network.HttpsOnlyInterceptor
import com.photovault.multidrive.core.network.NetworkClientFactory
import com.photovault.multidrive.core.network.TokenRedactingLoggingInterceptor
import com.photovault.multidrive.core.security.InMemoryTokenVault
import com.photovault.multidrive.data.local.PhotoVaultDatabase
import com.photovault.multidrive.domain.model.AuthStatus
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.ConnectionStatus
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OAuthSecurityAndMultiAccountTest {

    private lateinit var context: Context
    private lateinit var db: PhotoVaultDatabase
    private lateinit var tokenVault: InMemoryTokenVault
    private lateinit var server: MockWebServer
    private lateinit var authManager: GoogleAuthManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, PhotoVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tokenVault = InMemoryTokenVault()
        server = MockWebServer()
        server.start()

        val client = NetworkClientFactory.createClient(allowLocalhostForTests = true)
        authManager = GoogleAuthManager(
            context = context,
            okHttpClient = client,
            tokenVault = tokenVault,
            accountDao = db.accountDao(),
            storageInfoDao = db.storageInfoDao(),
            userInfoEndpoint = server.url("/oauth2/v3/userinfo").toString(),
            revokeEndpoint = server.url("/revoke").toString()
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        db.close()
    }

    @Test
    fun `enforces minimum OAuth scopes and excludes removed Google Photos scopes`() {
        val driveScopes = GoogleOAuthScopes.scopesForProvider(CloudProvider.GOOGLE_DRIVE)
        assertTrue(driveScopes.contains("https://www.googleapis.com/auth/drive.file"))
        assertFalse(driveScopes.contains("https://www.googleapis.com/auth/drive"))

        val photosScopes = GoogleOAuthScopes.scopesForProvider(CloudProvider.GOOGLE_PHOTOS, includePhotosPicker = false)
        assertTrue(photosScopes.contains("https://www.googleapis.com/auth/photoslibrary.appendonly"))
        assertFalse(photosScopes.contains("https://www.googleapis.com/auth/photoslibrary.readonly"))
        assertFalse(photosScopes.contains("https://www.googleapis.com/auth/photoslibrary"))
    }

    @Test
    fun `supports unlimited independent Drive and Photos accounts without storing raw tokens in Room`() = runTest {
        val emails = listOf("alice@gmail.com", "bob@gmail.com", "work@company.com")
        for (email in emails) {
            authManager.completeAccountConnection(
                provider = CloudProvider.GOOGLE_DRIVE,
                accessToken = "ya29.secret-drive-token-$email",
                grantedScopes = GoogleOAuthScopes.scopesForProvider(CloudProvider.GOOGLE_DRIVE),
                knownUserInfo = GoogleUserInfo(email = email, name = email.substringBefore("@"))
            ).getOrThrow()
        }
        for (email in emails.take(2)) {
            authManager.completeAccountConnection(
                provider = CloudProvider.GOOGLE_PHOTOS,
                accessToken = "ya29.secret-photos-token-$email",
                grantedScopes = GoogleOAuthScopes.scopesForProvider(CloudProvider.GOOGLE_PHOTOS),
                knownUserInfo = GoogleUserInfo(email = email, name = email.substringBefore("@"))
            ).getOrThrow()
        }

        val allAccounts = db.accountDao().getAllAccountsWithStorage()
        assertEquals(5, allAccounts.size)
        assertEquals(3, allAccounts.count { it.account.provider == CloudProvider.GOOGLE_DRIVE })
        assertEquals(2, allAccounts.count { it.account.provider == CloudProvider.GOOGLE_PHOTOS })

        // Verify token vault holds tokens while Room table has no accessToken column or token string
        val firstAcc = allAccounts.first().account
        assertTrue(tokenVault.hasValidToken(firstAcc.accountId))
        assertFalse(firstAcc.toString().contains("ya29.secret"))

        // Verify Google Photos accounts do not fabricate storage quota
        val photosStorage = allAccounts.first { it.account.provider == CloudProvider.GOOGLE_PHOTOS }.storage
        assertNotNull(photosStorage)
        assertFalse(photosStorage!!.isCapacityKnown)
        assertNull(photosStorage.totalBytes)
    }

    @Test
    fun `handles expired tokens, revoked permissions, and account removal cleanly`() = runTest {
        val acc = authManager.completeAccountConnection(
            provider = CloudProvider.GOOGLE_DRIVE,
            accessToken = "ya29.short-lived",
            grantedScopes = listOf(GoogleOAuthScopes.DRIVE_FILE),
            expiresInSeconds = 10L,
            knownUserInfo = GoogleUserInfo(email = "user@gmail.com", name = "User")
        ).getOrThrow()

        // Simulate time past expiry
        val futureMs = System.currentTimeMillis() + 120_000L
        val token = authManager.getValidAccessToken(acc.accountId, nowMs = futureMs)
        assertNull(token)

        val expiredRow = db.accountDao().getAccountById(acc.accountId)!!
        assertEquals(ConnectionStatus.EXPIRED, expiredRow.connectionStatus)
        assertEquals(AuthStatus.REAUTH_REQUIRED, expiredRow.authStatus)

        // Revoked state
        authManager.markAccountRevoked(acc.accountId)
        val revokedRow = db.accountDao().getAccountById(acc.accountId)!!
        assertEquals(ConnectionStatus.REVOKED, revokedRow.connectionStatus)
        assertEquals(AuthStatus.REVOKED, revokedRow.authStatus)
        assertNull(tokenVault.getToken(acc.accountId))

        // Removal revokes & deletes DB row
        server.enqueue(MockResponse().setResponseCode(200))
        authManager.removeAccount(acc.accountId)
        assertNull(db.accountDao().getAccountById(acc.accountId))
    }

    @Test
    fun `enforces HTTPS-only in production and redacts tokens in logs`() {
        val prodClient = OkHttpClient.Builder()
            .addInterceptor(HttpsOnlyInterceptor(allowLocalhostForTests = false))
            .build()

        var blocked = false
        try {
            prodClient.newCall(Request.Builder().url("http://example.com/drive/v3/files").build()).execute()
        } catch (e: IOException) {
            blocked = e.message?.contains("non-HTTPS") == true
        }
        assertTrue(blocked)

        val redacted = TokenRedactingLoggingInterceptor.redactSensitiveText(
            "Authorization: Bearer ya29.superSecretToken123 https://api.google.com/?access_token=abc999&alt=media"
        )
        assertFalse(redacted.contains("ya29.superSecretToken123"))
        assertFalse(redacted.contains("abc999"))
        assertTrue(redacted.contains("[REDACTED]"))
    }
}
