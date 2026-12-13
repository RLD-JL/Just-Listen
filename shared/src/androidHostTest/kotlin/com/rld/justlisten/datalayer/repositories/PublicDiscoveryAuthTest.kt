package com.rld.justlisten.datalayer.repositories

import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.datalayer.webservices.ApiRequestException
import com.rld.justlisten.datalayer.webservices.SyncSession
import com.rld.justlisten.datalayer.webservices.apis.playlistcalls.fetchPlaylist
import com.rld.justlisten.datalayer.webservices.apis.playlistcalls.getTracks
import com.rld.justlisten.util.SecureStorage
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.*

class PublicDiscoveryAuthTest {
    private val values = mutableMapOf("user_id" to "user", "access_token" to "expired",
        "refresh_token" to "rejected-refresh")
    private val storage = object : SecureStorage {
        override fun getToken(key: String) = values[key]
        override fun saveToken(key: String, value: String) { values[key] = value }
        override fun clear() { values.clear() }
    }

    @Test
    fun publicCollectionsAndTracksLoadAsGuestAfterRejectedRefresh() =
        verifyPublicDiscovery(HttpStatusCode.BadRequest)

    @Test
    fun publicCollectionsAndTracksLoadAsGuestWhenRefreshIsForbidden() =
        verifyPublicDiscovery(HttpStatusCode.Forbidden)

    @Test
    fun publicCollectionsAndTracksLoadAsGuestWhenRefreshEndpointIsMissing() =
        verifyPublicDiscovery(HttpStatusCode.NotFound)

    @Test
    fun publicCollectionsAndTracksLoadAsGuestWhenRefreshIsRateLimited() =
        verifyPublicDiscovery(HttpStatusCode.TooManyRequests)

    @Test
    fun publicCollectionsAndTracksLoadWhenRenewedBearerIsRejected() =
        verifyPublicDiscovery(HttpStatusCode.OK)

    private fun verifyPublicDiscovery(refreshStatus: HttpStatusCode) = runBlocking {
        var guestRequests = 0
        val api = ApiClient(apiKey = "app-key", secureStorage = storage, httpClientEngine = MockEngine { request ->
            val status = when {
                request.url.encodedPath.endsWith("/oauth/token") -> refreshStatus
                request.headers[HttpHeaders.Authorization] != null -> HttpStatusCode.Unauthorized
                else -> {
                    guestRequests++
                    assertNull(request.url.parameters["user_id"])
                    assertEquals("app-key", request.headers["X-API-KEY"])
                    if (!request.url.encodedPath.endsWith("/tracks")) {
                        assertNotNull(request.url.parameters["limit"])
                    }
                    HttpStatusCode.OK
                }
            }
            val body = if (request.url.encodedPath.endsWith("/oauth/token") && status == HttpStatusCode.OK) {
                """{"access_token":"renewed","refresh_token":"renewed-refresh"}"""
            } else {
                """{"data":[{"id":"public","playlist_name":"Public playlist","is_streamable":true}]}"""
            }
            respond(body,
                status, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            for (kind in listOf(PlayListEnum.TOP_PLAYLIST, PlayListEnum.REMIX, PlayListEnum.HOT)) {
                assertEquals("public", api.fetchPlaylist(20, kind)!!.data.single().id)
            }
            assertEquals("public", api.getTracks(16, "All", "week")!!.data.single().id)
            assertEquals("public", api.fetchPlaylist(0, PlayListEnum.CURRENT_PLAYLIST,
                playlistId = "public-playlist")!!.data.single().id)
            assertEquals(5, guestRequests)
            assertEquals(if (refreshStatus == HttpStatusCode.OK) "renewed" else "expired", values["access_token"])
            assertEquals(if (refreshStatus == HttpStatusCode.OK) "renewed-refresh" else "rejected-refresh", values["refresh_token"])
        } finally { api.client.close() }
    }

    @Test
    fun accountRequestsDoNotFallBackToGuest() = verifyAccountRequest(HttpStatusCode.BadRequest)

    @Test
    fun accountRequestsPreserveSessionWhenRefreshIsUnavailable() =
        verifyAccountRequest(HttpStatusCode.Forbidden)

    @Test
    fun syncRequestsNeverFallBackToGuestEvenWhenOptedIn() =
        verifyAccountRequest(HttpStatusCode.Forbidden, sync = true)

    private fun verifyAccountRequest(refreshStatus: HttpStatusCode, sync: Boolean = false) = runBlocking {
        var guestRequests = 0
        val api = ApiClient(secureStorage = storage, httpClientEngine = MockEngine { request ->
            val refresh = request.url.encodedPath.endsWith("/oauth/token")
            if (!refresh && request.headers[HttpHeaders.Authorization] == null) guestRequests++
            respond("{}", if (refresh) refreshStatus else HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val failure = assertFailsWith<ApiRequestException> {
                if (sync) {
                    withContext(SyncSession.capture(storage, "user")) {
                        api.getResponse<String>("/users/user", allowGuestFallback = true)
                    }
                } else {
                    api.getResponse<String>("/users/user")
                }
            }
            assertEquals(401, failure.statusCode)
            assertEquals(refreshStatus != HttpStatusCode.BadRequest, failure.isTransient)
            assertEquals(0, guestRequests)
            assertEquals("expired", values["access_token"])
        } finally { api.client.close() }
    }
}
