package com.rld.justlisten.datalayer.webservices

import com.rld.justlisten.datalayer.utils.Constants
import com.rld.justlisten.util.SecureStorage
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import io.ktor.client.engine.HttpClientEngine
import io.ktor.util.AttributeKey
import com.rld.justlisten.util.authSessionLock

@Serializable
data class TokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String
)

class ApiRequestException(
    val statusCode: Int,
    val isTransient: Boolean,
    message: String,
) : Exception(message)

@PublishedApi
internal enum class TokenRefreshResult {
    Success,
    Rejected,
    Unavailable,
}

open class ApiClient(
    val apiKey: String = "",
    val secureStorage: SecureStorage,
    httpClientEngine: HttpClientEngine? = null,
    val enableVerboseLogging: Boolean = false,
    val hostProvider: AudiusHostProvider = AudiusHostProvider(),
) {
    private val tokenMutex = Mutex()

    private val configureClient: HttpClientConfig<*>.() -> Unit = {
        install(ContentNegotiation) {
            json(Json {
                isLenient = true
                ignoreUnknownKeys = true
                useAlternativeNames = false
            })
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 10000
            socketTimeoutMillis = 15000
            requestTimeoutMillis = 30000
        }
        if (enableVerboseLogging) {
            install(io.ktor.client.plugins.logging.Logging) {
                logger = object : io.ktor.client.plugins.logging.Logger {
                    override fun log(message: String) {
                        co.touchlab.kermit.Logger.d { "KtorClient: ${sanitizeLogMessage(message)}" }
                    }
                }
                level = io.ktor.client.plugins.logging.LogLevel.HEADERS
                sanitizeHeader { name ->
                    name.equals("Authorization", ignoreCase = true) ||
                        name.equals("X-API-KEY", ignoreCase = true) ||
                        name.equals("Cookie", ignoreCase = true) ||
                        name.equals("Set-Cookie", ignoreCase = true)
                }
            }
        }
        install(HttpRequestRetry) {
            maxRetries = 3
            retryIf { _, response ->
                response.status.value in 500..599 ||
                    response.status == HttpStatusCode.TooManyRequests ||
                    response.status == HttpStatusCode.RequestTimeout
            }
            retryOnException(maxRetries = 3, retryOnTimeout = true)
            exponentialDelay(
                base = 2.0,
                baseDelayMs = 250L,
                maxDelayMs = 10_000L,
                randomizationMs = 250L,
                respectRetryAfterHeader = true,
            )
        }
        defaultRequest {
            if (apiKey.isNotBlank()) {
                header("X-API-KEY", apiKey)
            }
            val accessToken = if (attributes.contains(SYNC_CREDENTIALS)) null else secureStorage.getToken("access_token")
            if (!accessToken.isNullOrBlank()) {
                header("Authorization", "Bearer $accessToken")
            }
            val userId = if (attributes.contains(SYNC_CREDENTIALS)) null else secureStorage.getToken("user_id")
            if (!userId.isNullOrBlank() &&
                !url.encodedPath.endsWith("/oauth/token") &&
                url.parameters["user_id"].isNullOrBlank()
            ) {
                url.parameters.append("user_id", userId)
            }
        }
    }

    val client = (httpClientEngine?.let { HttpClient(it, configureClient) }
        ?: HttpClient(configureClient)).apply {
        sendPipeline.intercept(io.ktor.client.request.HttpSendPipeline.State) {
            if (context.attributes.contains(GUEST_CREDENTIALS)) {
                // Strip credentials after defaultRequest has merged its headers.
                context.headers.remove("Authorization")
                context.url.parameters.remove("user_id")
            }
            if (context.url.encodedPath.contains("/unsplash")) {
                context.headers.remove("Authorization")
                context.headers.remove("X-API-KEY")
                context.url.parameters.remove("user_id")
            }
        }
    }

    @PublishedApi
    internal fun resolveBaseUrl(endpoint: String): String {
        // Keep OAuth token exchange & refresh pinned to the primary Audius gateway.
        if (endpoint.startsWith("/oauth/token")) {
            return Constants.BASEURL
        }
        return hostProvider.currentHost()
    }

    @PublishedApi
    internal fun recordHostResult(
        host: String,
        statusCode: Int? = null,
        failedWithException: Boolean = false,
    ) {
        if (failedWithException || (statusCode != null && statusCode >= 500)) {
            hostProvider.recordFailure(host)
        } else if (statusCode != null && statusCode in 200..499) {
            hostProvider.recordSuccess(host)
        }
    }

    @PublishedApi
    internal suspend fun syncRequestCredentials(): SyncRequestCredentials? {
        val session = currentCoroutineContext()[SyncSession] ?: return null
        return authSessionLock.withLock {
            session.requireActive(secureStorage)
            SyncRequestCredentials(session.userId, secureStorage.getToken("access_token")!!)
        }
    }

    @PublishedApi
    internal suspend fun refreshTokenResult(failedToken: String? = null): TokenRefreshResult {
        val syncSession = currentCoroutineContext()[SyncSession]
        return tokenMutex.withLock {
            val (refreshIdentity, currentToken, refreshToken) = authSessionLock.withLock {
                syncSession?.requireActive(secureStorage)
                Triple(
                    secureStorage.getToken("auth_session_id") to secureStorage.getToken("user_id"),
                    secureStorage.getToken("access_token"),
                    secureStorage.getToken("refresh_token"),
                )
            }
            if (failedToken != null && !currentToken.isNullOrBlank() && currentToken != failedToken) {
                return TokenRefreshResult.Success
            }
            if (refreshToken.isNullOrBlank()) return TokenRefreshResult.Rejected
            val url = "${Constants.BASEURL}/v1/oauth/token"
            try {
                val response = client.post(url) {
                    applyGuestCredentials()
                    setBody(
                        FormDataContent(
                            Parameters.build {
                                append("grant_type", "refresh_token")
                                append("refresh_token", refreshToken)
                                append("client_id", apiKey)
                            }
                        )
                    )
                }
                if (response.status.isSuccess()) {
                    val tokenResponse = response.body<TokenResponse>()
                    authSessionLock.withLock {
                        if (refreshIdentity != (secureStorage.getToken("auth_session_id") to secureStorage.getToken("user_id"))) {
                            throw SyncSessionChanged()
                        }
                        syncSession?.requireActive(secureStorage)
                        secureStorage.saveToken("access_token", tokenResponse.accessToken)
                        secureStorage.saveToken("refresh_token", tokenResponse.refreshToken)
                    }
                    TokenRefreshResult.Success
                } else if (response.status == HttpStatusCode.BadRequest ||
                    response.status == HttpStatusCode.Unauthorized
                ) {
                    TokenRefreshResult.Rejected
                } else {
                    // A blocked or missing endpoint does not prove that the saved
                    // refresh token is invalid. Preserve it so a later retry can recover.
                    TokenRefreshResult.Unavailable
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Logger.e(e) { "Error refreshing token" }
                TokenRefreshResult.Unavailable
            }
        }
    }

    suspend fun refreshToken(failedToken: String? = null): Boolean =
        refreshTokenResult(failedToken) == TokenRefreshResult.Success

    @PublishedApi
    internal fun accountRequestCredentials(): SyncRequestCredentials? = authSessionLock.withLock {
        val token = secureStorage.getToken("access_token")?.takeIf { it.isNotBlank() }
            ?: return@withLock null
        SyncRequestCredentials(secureStorage.getToken("user_id").orEmpty(), token)
    }

    suspend inline fun <reified T : Any> getResponse(
        endpoint: String,
        allowGuestFallback: Boolean = false,
    ): T? {
        val baseHost = resolveBaseUrl(endpoint)
        val url = "$baseHost/v1$endpoint"
        if (enableVerboseLogging) {
            Logger.d { "ApiClient: GET request to: ${sanitizeLogMessage(url)}" }
        }
        return try {
            // Apply account context to the concrete URL, not only defaultRequest:
            // endpoint query construction can otherwise discard default parameters.
            var credentials = syncRequestCredentials() ?: accountRequestCredentials()
            val tokenBeforeRequest = credentials?.token ?: secureStorage.getToken("access_token")
            var response = client.get(url) { applySyncCredentials(credentials) }
            if (response.status == HttpStatusCode.Unauthorized) {
                val canUseGuest = allowGuestFallback && currentCoroutineContext()[SyncSession] == null
                when (refreshTokenResult(tokenBeforeRequest)) {
                    TokenRefreshResult.Success -> {
                        credentials = syncRequestCredentials() ?: accountRequestCredentials()
                        response = client.get(url) { applySyncCredentials(credentials) }
                        // The token endpoint accepted our refresh credential. A
                        // profile/discovery rejection must not erase that valid
                        // refresh token and force the user through login again.
                        if (response.status == HttpStatusCode.Unauthorized && !canUseGuest) {
                            throw ApiRequestException(
                                statusCode = response.status.value,
                                isTransient = true,
                                message = "Request rejected after successful token refresh; preserving session for retry",
                            )
                        }
                    }
                    TokenRefreshResult.Unavailable -> {
                        if (!canUseGuest) throw ApiRequestException(
                            statusCode = response.status.value,
                            isTransient = true,
                            message = "Authentication could not be refreshed while the service is unavailable",
                        )
                    }
                    TokenRefreshResult.Rejected -> Unit
                }
                // Public discovery must also work when refresh is temporarily
                // unavailable or the replacement token is rejected. Account-bound
                // synchronization must never be downgraded to a guest request.
                if (response.status == HttpStatusCode.Unauthorized && canUseGuest) {
                    response = client.get(url) { applyGuestCredentials() }
                }
            }
            recordHostResult(baseHost, statusCode = response.status.value)
            if (response.status.isSuccess()) {
                response.body<T>()
            } else {
                val statusCode = response.status.value
                throw ApiRequestException(
                    statusCode = statusCode,
                    isTransient = statusCode >= 500 ||
                        response.status == HttpStatusCode.RequestTimeout ||
                        response.status == HttpStatusCode.TooManyRequests,
                    message = "HTTP error $statusCode fetching ${sanitizeLogMessage(url)}",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiRequestException) {
            Logger.e(e) { "Error fetching ${sanitizeLogMessage(url)}" }
            throw e
        } catch (e: Exception) {
            recordHostResult(baseHost, failedWithException = true)
            Logger.e(e) { "Error fetching ${sanitizeLogMessage(url)}" }
            throw e
        }
    }

    suspend inline fun <reified T : Any> postResponse(endpoint: String): T? =
        postResponse<T, String>(endpoint, null)

    suspend inline fun <reified T : Any, reified B : Any> postResponse(endpoint: String, body: B?): T? {
        val baseHost = resolveBaseUrl(endpoint)
        val url = "$baseHost/v1$endpoint"
        val isOAuthTokenEndpoint = endpoint.startsWith("/oauth/token")
        if (enableVerboseLogging) {
            Logger.d { "ApiClient: POST request to: ${sanitizeLogMessage(url)}" }
        }
        return try {
            var credentials = if (isOAuthTokenEndpoint) null else (syncRequestCredentials() ?: accountRequestCredentials())
            val tokenBeforeRequest = if (isOAuthTokenEndpoint) null else (credentials?.token ?: secureStorage.getToken("access_token"))
            var response = client.post(url) {
                if (isOAuthTokenEndpoint) {
                    applyGuestCredentials()
                } else {
                    applySyncCredentials(credentials)
                }
                applyRequestBody(body)
            }
            if (!isOAuthTokenEndpoint && response.status == HttpStatusCode.Unauthorized) {
                when (refreshTokenResult(tokenBeforeRequest)) {
                    TokenRefreshResult.Success -> {
                        credentials = syncRequestCredentials() ?: accountRequestCredentials()
                        response = client.post(url) {
                            applySyncCredentials(credentials)
                            applyRequestBody(body)
                        }
                        if (response.status == HttpStatusCode.Unauthorized) {
                            throw ApiRequestException(
                                statusCode = response.status.value,
                                isTransient = true,
                                message = "Request rejected after successful token refresh; preserving session for retry",
                            )
                        }
                    }
                    TokenRefreshResult.Unavailable -> {
                        throw ApiRequestException(
                            statusCode = response.status.value,
                            isTransient = true,
                            message = "Authentication could not be refreshed while the service is unavailable",
                        )
                    }
                    TokenRefreshResult.Rejected -> Unit
                }
            }
            recordHostResult(baseHost, statusCode = response.status.value)
            if (response.status.isSuccess()) {
                response.body<T>()
            } else {
                val statusCode = response.status.value
                throw ApiRequestException(
                    statusCode = statusCode,
                    isTransient = statusCode >= 500 ||
                        response.status == HttpStatusCode.RequestTimeout ||
                        response.status == HttpStatusCode.TooManyRequests,
                    message = "HTTP error $statusCode posting to ${sanitizeLogMessage(url)}",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiRequestException) {
            Logger.e(e) { "Error posting to ${sanitizeLogMessage(url)}" }
            throw e
        } catch (e: Exception) {
            recordHostResult(baseHost, failedWithException = true)
            Logger.e(e) { "Error posting to ${sanitizeLogMessage(url)}" }
            throw e
        }
    }

    suspend inline fun <reified T : Any> putResponse(endpoint: String): T? =
        putResponse<T, String>(endpoint, null)

    suspend inline fun <reified T : Any, reified B : Any> putResponse(endpoint: String, body: B?): T? {
        val baseHost = resolveBaseUrl(endpoint)
        val url = "$baseHost/v1$endpoint"
        if (enableVerboseLogging) {
            Logger.d { "ApiClient: PUT request to: ${sanitizeLogMessage(url)}" }
        }
        return try {
            var credentials = syncRequestCredentials() ?: accountRequestCredentials()
            val tokenBeforeRequest = credentials?.token ?: secureStorage.getToken("access_token")
            var response = client.put(url) {
                applySyncCredentials(credentials)
                applyRequestBody(body)
            }
            if (response.status == HttpStatusCode.Unauthorized) {
                when (refreshTokenResult(tokenBeforeRequest)) {
                    TokenRefreshResult.Success -> {
                        credentials = syncRequestCredentials() ?: accountRequestCredentials()
                        response = client.put(url) {
                            applySyncCredentials(credentials)
                            applyRequestBody(body)
                        }
                        if (response.status == HttpStatusCode.Unauthorized) {
                            throw ApiRequestException(
                                statusCode = response.status.value,
                                isTransient = true,
                                message = "Request rejected after successful token refresh; preserving session for retry",
                            )
                        }
                    }
                    TokenRefreshResult.Unavailable -> {
                        throw ApiRequestException(
                            statusCode = response.status.value,
                            isTransient = true,
                            message = "Authentication could not be refreshed while the service is unavailable",
                        )
                    }
                    TokenRefreshResult.Rejected -> Unit
                }
            }
            recordHostResult(baseHost, statusCode = response.status.value)
            if (response.status.isSuccess()) {
                response.body<T>()
            } else {
                val statusCode = response.status.value
                throw ApiRequestException(
                    statusCode = statusCode,
                    isTransient = statusCode >= 500 ||
                        response.status == HttpStatusCode.RequestTimeout ||
                        response.status == HttpStatusCode.TooManyRequests,
                    message = "HTTP error $statusCode putting to ${sanitizeLogMessage(url)}",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiRequestException) {
            Logger.e(e) { "Error putting to ${sanitizeLogMessage(url)}" }
            throw e
        } catch (e: Exception) {
            recordHostResult(baseHost, failedWithException = true)
            Logger.e(e) { "Error putting to ${sanitizeLogMessage(url)}" }
            throw e
        }
    }

    suspend inline fun <reified T : Any> deleteResponse(endpoint: String): T? =
        deleteResponse<T, String>(endpoint, null)

    suspend inline fun <reified T : Any, reified B : Any> deleteResponse(
        endpoint: String,
        body: B?,
    ): T? {
        val baseHost = resolveBaseUrl(endpoint)
        val url = "$baseHost/v1$endpoint"
        if (enableVerboseLogging) {
            Logger.d { "ApiClient: DELETE request to: ${sanitizeLogMessage(url)}" }
        }
        return try {
            var credentials = syncRequestCredentials() ?: accountRequestCredentials()
            val tokenBeforeRequest = credentials?.token ?: secureStorage.getToken("access_token")
            var response = client.delete(url) {
                applySyncCredentials(credentials)
                applyRequestBody(body)
            }
            if (response.status == HttpStatusCode.Unauthorized) {
                when (refreshTokenResult(tokenBeforeRequest)) {
                    TokenRefreshResult.Success -> {
                        credentials = syncRequestCredentials() ?: accountRequestCredentials()
                        response = client.delete(url) {
                            applySyncCredentials(credentials)
                            applyRequestBody(body)
                        }
                        if (response.status == HttpStatusCode.Unauthorized) {
                            throw ApiRequestException(
                                statusCode = response.status.value,
                                isTransient = true,
                                message = "Request rejected after successful token refresh; preserving session for retry",
                            )
                        }
                    }
                    TokenRefreshResult.Unavailable -> {
                        throw ApiRequestException(
                            statusCode = response.status.value,
                            isTransient = true,
                            message = "Authentication could not be refreshed while the service is unavailable",
                        )
                    }
                    TokenRefreshResult.Rejected -> Unit
                }
            }
            recordHostResult(baseHost, statusCode = response.status.value)
            if (response.status.isSuccess()) {
                response.body<T>()
            } else {
                val statusCode = response.status.value
                throw ApiRequestException(
                    statusCode = statusCode,
                    isTransient = statusCode >= 500 ||
                        response.status == HttpStatusCode.RequestTimeout ||
                        response.status == HttpStatusCode.TooManyRequests,
                    message = "HTTP error $statusCode deleting from ${sanitizeLogMessage(url)}",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiRequestException) {
            Logger.e(e) { "Error deleting from ${sanitizeLogMessage(url)}" }
            throw e
        } catch (e: Exception) {
            recordHostResult(baseHost, failedWithException = true)
            Logger.e(e) { "Error deleting from ${sanitizeLogMessage(url)}" }
            throw e
        }
    }
}

@PublishedApi
internal data class SyncRequestCredentials(val userId: String, val token: String)

private val SYNC_CREDENTIALS = AttributeKey<Boolean>("sync-credentials")
private val GUEST_CREDENTIALS = AttributeKey<Boolean>("guest-credentials")

private val SENSITIVE_QUERY_PARAM_REGEX =
    Regex("([?&](?:code|code_verifier|refresh_token|access_token|client_id|state)=)[^&\\s]+", RegexOption.IGNORE_CASE)

@PublishedApi
internal fun sanitizeLogMessage(message: String): String =
    SENSITIVE_QUERY_PARAM_REGEX.replace(message, "$1***")

@PublishedApi
internal inline fun <reified B : Any> HttpRequestBuilder.applyRequestBody(body: B?) {
    if (body == null) return
    when (body) {
        is FormDataContent -> setBody<FormDataContent>(body)
        is String -> {
            contentType(ContentType.Application.FormUrlEncoded)
            setBody<String>(body)
        }
        else -> {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
    }
}

@PublishedApi
internal fun HttpRequestBuilder.applyGuestCredentials() {
    attributes.put(SYNC_CREDENTIALS, true)
    attributes.put(GUEST_CREDENTIALS, true)
    headers.remove("Authorization")
    url.parameters.remove("user_id")
}

@PublishedApi
internal fun HttpRequestBuilder.applySyncCredentials(credentials: SyncRequestCredentials?) {
    if (credentials == null) return
    attributes.put(SYNC_CREDENTIALS, true)
    headers.remove("Authorization")
    header("Authorization", "Bearer ${credentials.token}")
    if (credentials.userId.isNotBlank()) url.parameters["user_id"] = credentials.userId
}

