package com.rld.justlisten.datalayer.repositories

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.rld.justlisten.LocalDb
import com.rld.justlisten.datalayer.Repository
import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.util.PkceCrypto
import com.rld.justlisten.util.SecureStorage
import com.rld.justlisten.viewmodel.settings.FakeSyncRepository
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class AuthSessionValidationTest {
    @Test
    fun rejectedCredentialsDoNotResurrectCachedLogin() = verifyFailure(HttpStatusCode.Unauthorized, true)

    @Test
    fun temporaryServiceFailurePreservesCachedLogin() = verifyFailure(HttpStatusCode.ServiceUnavailable, false)

    @Test
    fun forbiddenProfileDoesNotDiscardCredentials() = verifyFailure(HttpStatusCode.Forbidden, false)

    @Test
    fun forbiddenRefreshDoesNotDiscardCredentials() =
        verifyFailure(HttpStatusCode.Unauthorized, false, HttpStatusCode.Forbidden)

    @Test
    fun missingRefreshEndpointDoesNotDiscardCredentials() =
        verifyFailure(HttpStatusCode.Unauthorized, false, HttpStatusCode.NotFound)

    @Test
    fun rateLimitedRefreshDoesNotDiscardCredentials() =
        verifyFailure(HttpStatusCode.Unauthorized, false, HttpStatusCode.TooManyRequests)

    @Test
    fun unauthorizedRefreshInvalidatesCredentials() =
        verifyFailure(HttpStatusCode.Unauthorized, true, HttpStatusCode.Unauthorized)

    @Test
    fun profileRejectionAfterSuccessfulRefreshDoesNotEraseRenewedCredentials() =
        verifyFailure(HttpStatusCode.Unauthorized, false, HttpStatusCode.OK)

    private fun verifyFailure(
        status: HttpStatusCode,
        rejected: Boolean,
        refreshStatus: HttpStatusCode = HttpStatusCode.BadRequest,
    ) = runBlocking {
        val values = mutableMapOf("access_token" to "expired", "refresh_token" to "refresh",
            "user_id" to "user", "auth_session_id" to "original",
            "cached_user_id" to "user", "cached_user_name" to "Listener", "cached_user_handle" to "listener")
        val storage = object : SecureStorage {
            override fun getToken(key: String) = values[key]
            override fun saveToken(key: String, value: String) { values[key] = value }
            override fun clear() { values.clear() }
        }
        val api = ApiClient(secureStorage = storage, httpClientEngine = MockEngine { request ->
            val refresh = request.url.encodedPath.endsWith("/oauth/token")
            val body = if (refresh && refreshStatus == HttpStatusCode.OK) {
                """{"access_token":"renewed","refresh_token":"renewed-refresh"}"""
            } else "{}"
            respond(body, if (refresh) refreshStatus else status,
                headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        LocalDb.Schema.create(driver)
        val db = LocalDb(driver, Repository.addPlaylistAdapter, Repository.libraryAdapter,
            Repository.playlistDetailAdapter, Repository.syncQueueAdapter)
        val crypto = object : PkceCrypto {
            override fun generateCodeVerifier() = "verifier"
            override fun generateCodeChallenge(verifier: String) = "challenge"
        }
        fun repository() = AuthRepositoryImpl(api, storage, crypto, FakeSyncRepository(), db)
        try {
            val auth = repository()
            assertIs<SessionState.Authenticated>(auth.sessionState.value)
            assertFalse(auth.refreshSession())
            if (rejected) {
                assertIs<SessionState.Guest>(auth.sessionState.value)
                assertIs<SessionState.Guest>(repository().sessionState.value)
                assertEquals("", values["access_token"])
                assertEquals("", values["refresh_token"])
                assertNotEquals("original", values["auth_session_id"])
            } else {
                assertIs<SessionState.Authenticated>(auth.sessionState.value)
                assertEquals(if (refreshStatus == HttpStatusCode.OK) "renewed" else "expired", values["access_token"])
                assertEquals(if (refreshStatus == HttpStatusCode.OK) "renewed-refresh" else "refresh", values["refresh_token"])
                assertEquals("original", values["auth_session_id"])
                assertIs<SessionState.Authenticated>(repository().sessionState.value)
            }
            assertEquals("Listener", values["cached_user_name"])
        } finally {
            api.client.close()
            driver.close()
        }
    }
}
