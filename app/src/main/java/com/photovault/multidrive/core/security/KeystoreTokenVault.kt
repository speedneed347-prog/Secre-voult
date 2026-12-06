package com.photovault.multidrive.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class OAuthTokenRecord(
    val accountId: String,
    val accessToken: String,
    val grantedScopes: List<String>,
    val issuedAtMs: Long,
    val expiresAtMs: Long
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis(), safetyBufferMs: Long = 60_000L): Boolean {
        return nowMs >= (expiresAtMs - safetyBufferMs)
    }
}

/**
 * Contract for secure token storage.
 * Raw OAuth access tokens are NEVER stored in Room database tables.
 */
interface TokenVault {
    fun saveToken(record: OAuthTokenRecord)
    fun getToken(accountId: String): OAuthTokenRecord?
    fun removeToken(accountId: String)
    fun hasValidToken(accountId: String, nowMs: Long = System.currentTimeMillis()): Boolean
    fun clearAll()
}

/**
 * Production Android Keystore-backed AES-256-GCM encrypted token vault.
 * Encrypts each account's OAuth token payload using a hardware-backed (where available)
 * KeyStore key before persisting to private SharedPreferences.
 */
class KeystoreTokenVault(
    context: Context,
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
    private val prefsName: String = DEFAULT_PREFS_NAME
) : TokenVault {

    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val memoryCache = ConcurrentHashMap<String, OAuthTokenRecord>()

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existingKey = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        if (existingKey != null) {
            return existingKey.secretKey
        }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    override fun saveToken(record: OAuthTokenRecord) {
        val plaintext = json.encodeToString(record).toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
        val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
        prefs.edit().putString(tokenPrefKey(record.accountId), encoded).apply()
        memoryCache[record.accountId] = record
    }

    override fun getToken(accountId: String): OAuthTokenRecord? {
        memoryCache[accountId]?.let { return it }
        val encoded = prefs.getString(tokenPrefKey(accountId), null) ?: return null
        return runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 14) return null
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen <= 0 || combined.size <= 1 + ivLen) return null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            val plaintext = cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
            json.decodeFromString<OAuthTokenRecord>(plaintext).also {
                memoryCache[accountId] = it
            }
        }.getOrNull()
    }

    override fun removeToken(accountId: String) {
        memoryCache.remove(accountId)
        prefs.edit().remove(tokenPrefKey(accountId)).apply()
    }

    override fun hasValidToken(accountId: String, nowMs: Long): Boolean {
        val token = getToken(accountId) ?: return false
        return token.accessToken.isNotBlank() && !token.isExpired(nowMs)
    }

    override fun clearAll() {
        memoryCache.clear()
        prefs.edit().clear().apply()
    }

    private fun tokenPrefKey(accountId: String): String = "enc_token_$accountId"

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "photovault_oauth_aes256_gcm_key"
        private const val DEFAULT_PREFS_NAME = "photovault_secure_token_vault"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

/**
 * In-memory TokenVault implementation for deterministic JVM/Robolectric unit tests
 * where hardware AndroidKeyStore is unavailable.
 */
class InMemoryTokenVault : TokenVault {
    private val store = ConcurrentHashMap<String, OAuthTokenRecord>()

    override fun saveToken(record: OAuthTokenRecord) {
        store[record.accountId] = record
    }

    override fun getToken(accountId: String): OAuthTokenRecord? = store[accountId]

    override fun removeToken(accountId: String) {
        store.remove(accountId)
    }

    override fun hasValidToken(accountId: String, nowMs: Long): Boolean {
        val token = store[accountId] ?: return false
        return token.accessToken.isNotBlank() && !token.isExpired(nowMs)
    }

    override fun clearAll() {
        store.clear()
    }
}
