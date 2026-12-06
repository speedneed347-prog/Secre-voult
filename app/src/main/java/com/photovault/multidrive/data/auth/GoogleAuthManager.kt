package com.photovault.multidrive.data.auth

import android.accounts.Account
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.photovault.multidrive.core.security.OAuthTokenRecord
import com.photovault.multidrive.core.security.TokenVault
import com.photovault.multidrive.data.local.dao.AccountDao
import com.photovault.multidrive.data.local.dao.StorageInfoDao
import com.photovault.multidrive.data.local.entity.AccountEntity
import com.photovault.multidrive.data.local.entity.StorageInfoEntity
import com.photovault.multidrive.domain.model.AuthStatus
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.ConnectionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Minimum required Google OAuth scopes.
 * Strictly avoids obsolete or removed Google Photos scopes.
 */
object GoogleOAuthScopes {
    const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    const val PHOTOS_APPEND_ONLY = "https://www.googleapis.com/auth/photoslibrary.appendonly"
    const val PHOTOS_PICKER_READONLY = "https://www.googleapis.com/auth/photospicker.mediaitems.readonly"
    const val USERINFO_EMAIL = "https://www.googleapis.com/auth/userinfo.email"
    const val USERINFO_PROFILE = "https://www.googleapis.com/auth/userinfo.profile"

    fun scopesForProvider(provider: CloudProvider, includePhotosPicker: Boolean = false): List<String> =
        when (provider) {
            CloudProvider.GOOGLE_DRIVE -> listOf(DRIVE_FILE, USERINFO_EMAIL, USERINFO_PROFILE)
            CloudProvider.GOOGLE_PHOTOS -> buildList {
                add(PHOTOS_APPEND_ONLY)
                if (includePhotosPicker) add(PHOTOS_PICKER_READONLY)
                add(USERINFO_EMAIL)
                add(USERINFO_PROFILE)
            }
        }
}

sealed interface OAuthInitiationResult {
    data class Authorized(
        val accessToken: String,
        val grantedScopes: List<String>,
        val provider: CloudProvider
    ) : OAuthInitiationResult

    data class ResolutionRequired(
        val intentSender: IntentSender,
        val provider: CloudProvider,
        val requestedScopes: List<String>
    ) : OAuthInitiationResult

    data class Error(val message: String, val cause: Throwable? = null) : OAuthInitiationResult
}

@Serializable
data class GoogleUserInfo(
    val sub: String? = null,
    val email: String,
    val name: String? = null,
    val picture: String? = null,
    @SerialName("email_verified") val emailVerified: Boolean? = null
)

/**
 * Manages original Google OAuth authorization via Google Identity Services (AuthorizationClient),
 * unlimited multi-account registration, encrypted token vaulting, expiry/revocation handling,
 * and OAuth token revocation. Never collects Google passwords.
 */
class GoogleAuthManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val tokenVault: TokenVault,
    private val accountDao: AccountDao,
    private val storageInfoDao: StorageInfoDao,
    private val userInfoEndpoint: String = DEFAULT_USERINFO_ENDPOINT,
    private val revokeEndpoint: String = DEFAULT_REVOKE_ENDPOINT
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Initiates real Google OAuth authorization using Android AuthorizationClient.
     * Supports targeting an existing account email for reauthorization or prompting account selection
     * to connect any number of Google Drive or Google Photos accounts.
     */
    suspend fun requestAuthorization(
        provider: CloudProvider,
        targetEmail: String? = null,
        includePhotosPicker: Boolean = false
    ): OAuthInitiationResult = withContext(Dispatchers.Main) {
        val requestedScopes = GoogleOAuthScopes.scopesForProvider(provider, includePhotosPicker)
        try {
            val requestBuilder = AuthorizationRequest.builder()
                .setRequestedScopes(requestedScopes.map { Scope(it) })
            if (!targetEmail.isNullOrBlank()) {
                requestBuilder.setAccount(Account(targetEmail, "com.google"))
            }
            val authClient = Identity.getAuthorizationClient(context)
            val result = suspendCancellableCoroutine { cont ->
                authClient.authorize(requestBuilder.build())
                    .addOnSuccessListener { authResult ->
                        if (cont.isActive) cont.resume(authResult)
                    }
                    .addOnFailureListener { exc ->
                        if (cont.isActive) cont.resumeWithException(exc)
                    }
            }

            if (result.hasResolution()) {
                val pendingIntent = result.pendingIntent
                if (pendingIntent != null) {
                    OAuthInitiationResult.ResolutionRequired(
                        intentSender = pendingIntent.intentSender,
                        provider = provider,
                        requestedScopes = requestedScopes
                    )
                } else {
                    OAuthInitiationResult.Error("Google OAuth resolution required, but no PendingIntent was provided.")
                }
            } else {
                val token = result.accessToken
                if (token.isNullOrBlank()) {
                    OAuthInitiationResult.Error("Google OAuth completed without returning an access token.")
                } else {
                    OAuthInitiationResult.Authorized(
                        accessToken = token,
                        grantedScopes = result.grantedScopes,
                        provider = provider
                    )
                }
            }
        } catch (e: Exception) {
            OAuthInitiationResult.Error(
                message = buildHelpfulOAuthErrorMessage(e),
                cause = e
            )
        }
    }

    /**
     * Extracts OAuth authorization result returned from StartIntentSenderForResult in Activity/Compose.
     */
    fun parseAuthorizationIntent(
        intent: Intent?,
        provider: CloudProvider
    ): OAuthInitiationResult {
        if (intent == null) {
            return OAuthInitiationResult.Error("OAuth sign-in was cancelled.")
        }
        return try {
            val authResult = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(intent)
            val token = authResult.accessToken
            if (token.isNullOrBlank()) {
                OAuthInitiationResult.Error("Authorization succeeded without an access token.")
            } else {
                OAuthInitiationResult.Authorized(
                    accessToken = token,
                    grantedScopes = authResult.grantedScopes,
                    provider = provider
                )
            }
        } catch (e: Exception) {
            OAuthInitiationResult.Error(buildHelpfulOAuthErrorMessage(e), e)
        }
    }

    /**
     * Completes account connection after obtaining a valid OAuth access token:
     * 1. Queries Google UserInfo over HTTPS to identify the account email and profile.
     * 2. Persists account metadata in Room (ZERO raw tokens in Room).
     * 3. Stores encrypted access token in Android Keystore TokenVault.
     * 4. Initializes honest StorageInfo (unknown capacity for Google Photos until/unless API exposes it).
     */
    suspend fun completeAccountConnection(
        provider: CloudProvider,
        accessToken: String,
        grantedScopes: List<String>,
        expiresInSeconds: Long = 3500L,
        knownUserInfo: GoogleUserInfo? = null
    ): Result<AccountEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val userInfo = knownUserInfo ?: fetchUserInfo(accessToken)
            val normalizedEmail = userInfo.email.trim().lowercase()
            val accountId = deterministicAccountId(normalizedEmail, provider)
            val existing = accountDao.getAccountById(accountId)
            val now = System.currentTimeMillis()

            val account = AccountEntity(
                accountId = accountId,
                email = normalizedEmail,
                displayName = userInfo.name?.ifBlank { null } ?: normalizedEmail.substringBefore("@"),
                avatarUrl = userInfo.picture,
                provider = provider,
                priority = existing?.priority ?: 5,
                isEnabled = existing?.isEnabled ?: true,
                connectionStatus = ConnectionStatus.CONNECTED,
                authStatus = AuthStatus.AUTHORIZED,
                grantedScopes = grantedScopes.joinToString(" "),
                driveRootFolderId = existing?.driveRootFolderId,
                lastSuccessfulUploadAt = existing?.lastSuccessfulUploadAt,
                recentSuccessCount = existing?.recentSuccessCount ?: 0,
                recentFailureCount = existing?.recentFailureCount ?: 0,
                consecutiveFailures = 0,
                addedAt = existing?.addedAt ?: now,
                updatedAt = now
            )

            accountDao.upsertAccount(account)

            // Encrypt and store token exclusively in KeystoreTokenVault
            tokenVault.saveToken(
                OAuthTokenRecord(
                    accountId = accountId,
                    accessToken = accessToken,
                    grantedScopes = grantedScopes,
                    issuedAtMs = now,
                    expiresAtMs = now + (expiresInSeconds * 1000L)
                )
            )

            // Initialize storage info record if not present
            val existingStorage = storageInfoDao.getByAccountId(accountId)
            if (existingStorage == null) {
                storageInfoDao.upsert(
                    StorageInfoEntity(
                        accountId = accountId,
                        totalBytes = null,
                        usedBytes = null,
                        usedInDriveBytes = null,
                        availableBytes = null,
                        isCapacityKnown = false,
                        isStorageFull = false,
                        lastSyncedAt = now
                    )
                )
            }

            account
        }
    }

    /**
     * Retrieves a valid non-expired access token for an account.
     * If expired, updates account status to EXPIRED / REAUTH_REQUIRED and returns null.
     */
    suspend fun getValidAccessToken(
        accountId: String,
        nowMs: Long = System.currentTimeMillis()
    ): String? = withContext(Dispatchers.IO) {
        val record = tokenVault.getToken(accountId)
        if (record == null) {
            accountDao.updateStatuses(accountId, ConnectionStatus.EXPIRED, AuthStatus.REAUTH_REQUIRED, nowMs)
            return@withContext null
        }
        if (record.isExpired(nowMs)) {
            accountDao.updateStatuses(accountId, ConnectionStatus.EXPIRED, AuthStatus.REAUTH_REQUIRED, nowMs)
            return@withContext null
        }
        record.accessToken
    }

    suspend fun markAccountExpired(accountId: String) = withContext(Dispatchers.IO) {
        tokenVault.removeToken(accountId)
        accountDao.updateStatuses(accountId, ConnectionStatus.EXPIRED, AuthStatus.REAUTH_REQUIRED)
    }

    suspend fun markAccountRevoked(accountId: String) = withContext(Dispatchers.IO) {
        tokenVault.removeToken(accountId)
        accountDao.updateStatuses(accountId, ConnectionStatus.REVOKED, AuthStatus.REVOKED)
    }

    /**
     * Disconnects and removes an account cleanly:
     * 1. Attempts OAuth token revocation with Google over HTTPS.
     * 2. Wipes encrypted token from KeystoreTokenVault.
     * 3. Removes account record from Room (cascades storage_info and cloud_files).
     */
    suspend fun removeAccount(accountId: String) = withContext(Dispatchers.IO) {
        val token = tokenVault.getToken(accountId)?.accessToken
        tokenVault.removeToken(accountId)
        if (!token.isNullOrBlank()) {
            runCatching {
                val form = FormBody.Builder().add("token", token).build()
                val req = Request.Builder().url(revokeEndpoint).post(form).build()
                okHttpClient.newCall(req).execute().close()
            }
        }
        accountDao.deleteAccount(accountId)
    }

    suspend fun fetchUserInfo(accessToken: String): GoogleUserInfo = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(userInfoEndpoint)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("Failed to fetch Google user profile (HTTP ${response.code})")
            }
            json.decodeFromString<GoogleUserInfo>(body)
        }
    }

    private fun buildHelpfulOAuthErrorMessage(e: Exception): String {
        val raw = e.message.orEmpty()
        return when {
            raw.contains("10:") || raw.contains("DEVELOPER_ERROR") ->
                "Google Cloud Android OAuth Client ID is not yet registered for package com.photovault.multidrive and this APK's SHA-1 fingerprint. Open Profile -> Google Cloud OAuth Setup Guide for exact steps."
            raw.contains("16:") || raw.contains("CANCELED") ->
                "Google authorization was cancelled."
            else -> raw.ifBlank { "Google OAuth authorization failed. Verify Google Play Services and OAuth configuration." }
        }
    }

    companion object {
        const val DEFAULT_USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v3/userinfo"
        const val DEFAULT_REVOKE_ENDPOINT = "https://oauth2.googleapis.com/revoke"

        fun deterministicAccountId(email: String, provider: CloudProvider): String {
            val input = "${email.trim().lowercase()}|${provider.name}"
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.take(12).joinToString("") { "%02x".format(it) }
        }
    }
}
