package com.photovault.multidrive.core.network

import android.util.Log
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Enforces HTTPS-only network traffic in production.
 * Allows localhost/127.0.0.1 HTTP only when explicitly enabled for MockWebServer unit tests.
 */
class HttpsOnlyInterceptor(
    private val allowLocalhostForTests: Boolean = false
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        if (!url.isHttps) {
            val isLocalhost = url.host == "localhost" || url.host == "127.0.0.1"
            if (!(allowLocalhostForTests && isLocalhost)) {
                throw IOException("Blocked insecure non-HTTPS request to ${url.host}")
            }
        }
        return chain.proceed(request)
    }
}

/**
 * Logs request/response metadata while strictly redacting OAuth Authorization tokens,
 * Bearer headers, access_token query params, and upload tokens.
 */
class TokenRedactingLoggingInterceptor(
    private val logger: (String) -> Unit = { msg -> runCatching { Log.d("PhotoVaultHttp", msg) } }
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val safeUrl = redactSensitiveText(request.url.toString())
        val startNs = System.nanoTime()
        logger("--> ${request.method} $safeUrl")
        val response = chain.proceed(request)
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
        logger("<-- ${response.code} ${request.method} $safeUrl (${elapsedMs}ms)")
        return response
    }

    companion object {
        private val BEARER_REGEX = Regex("(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]+")
        private val ACCESS_TOKEN_REGEX = Regex("(?i)(access_token=)[^&\\s]+")
        private val AUTH_HEADER_REGEX = Regex("(?i)(Authorization\\s*:\\s*)[^\\r\\n]+")

        fun redactSensitiveText(input: String): String {
            return input
                .replace(BEARER_REGEX, "$1[REDACTED]")
                .replace(ACCESS_TOKEN_REGEX, "$1[REDACTED]")
                .replace(AUTH_HEADER_REGEX, "$1[REDACTED]")
        }
    }
}

object NetworkClientFactory {
    fun createClient(allowLocalhostForTests: Boolean = false): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(HttpsOnlyInterceptor(allowLocalhostForTests))
            .addInterceptor(TokenRedactingLoggingInterceptor())
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
