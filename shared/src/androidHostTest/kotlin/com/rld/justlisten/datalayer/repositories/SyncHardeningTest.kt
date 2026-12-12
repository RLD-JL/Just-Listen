package com.rld.justlisten.datalayer.repositories

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.rld.justlisten.LocalDb
import com.rld.justlisten.datalayer.Repository
import com.rld.justlisten.datalayer.localdb.addplaylistscreen.savePlaylist
import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.util.SecureStorage
import com.rld.justlisten.util.authSessionLock
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncHardeningTest {

    private fun integrationTest(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        withTimeout(15_000L, block)
    }

    private class InMemoryStorage : SecureStorage {
        private val values = mutableMapOf<String, String>()
        private var generation = 0

        override fun saveToken(key: String, value: String) { values[key] = value }
        override fun getToken(key: String): String? = values[key]
        override fun clear() { values.clear() }

        fun login(userId: String) = authSessionLock.withLock {
            saveToken("auth_session_id", "$userId-session-${generation++}")
            saveToken("user_id", userId)
            saveToken("access_token", "$userId-token")
            saveToken("refresh_token", "$userId-refresh")
        }
    }

    private class Fixture(
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        handler: MockRequestHandler,
    ) : AutoCloseable {
        val syncScope = CoroutineScope(SupervisorJob() + dispatcher)
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db: LocalDb
        val storage = InMemoryStorage().apply { login("A") }
        val api = ApiClient(
            secureStorage = storage,
            httpClientEngine = MockEngine(
                MockEngineConfig().apply {
                    this.dispatcher = dispatcher
                    addHandler(handler)
                }
            ),
        )
        val sync: SyncRepositoryImpl

        init {
            LocalDb.Schema.create(driver)
            db = LocalDb(
                driver,
                Repository.addPlaylistAdapter,
                Repository.libraryAdapter,
                Repository.playlistDetailAdapter,
                Repository.syncQueueAdapter,
            )
            sync = SyncRepositoryImpl(
                localDb = db,
                apiClient = api,
                secureStorage = storage,
                retryScheduler = NoOpSyncRetryScheduler(),
                scope = syncScope,
                ioDispatcher = dispatcher,
                startAutomatically = false,
            )
        }

        override fun close() {
            syncScope.cancel()
            api.client.close()
            driver.close()
        }
    }

    private fun MockRequestHandleScope.json(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    @Test
    fun permanentHttp400DeadLettersPoisonTaskWithoutBlockingSubsequentValidTasks() = integrationTest {
        val requestedPaths = mutableListOf<String>()
        Fixture { request ->
            requestedPaths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/v1/tracks/poison-400/favorites" -> json("""{"error":"invalid track"}""", HttpStatusCode.BadRequest)
                "/v1/tracks/valid-track/favorites" -> json("""{"status":"ok"}""")
                else -> error("Unexpected request: ${request.url.encodedPath}")
            }
        }.use { f ->
            f.sync.enqueueFavoriteTask("A", "poison-400", isFavorite = true)
            f.sync.enqueueFavoriteTask("A", "valid-track", isFavorite = true)

            assertTrue(f.sync.runPendingSync())
            assertEquals(
                listOf("/v1/tracks/poison-400/favorites", "/v1/tracks/valid-track/favorites"),
                requestedPaths,
            )
            assertTrue(f.db.syncQueueQueries.getPendingTasks("A").executeAsList().isEmpty())

            val deadLetters = f.db.syncQueueQueries.getDeadLetterTasks("A").executeAsList()
            assertEquals(1, deadLetters.size)
            assertEquals("poison-400", deadLetters.single().targetId)
            assertEquals("DEAD_LETTER", deadLetters.single().status)
            assertTrue(deadLetters.single().lastError.orEmpty().contains("400"))
        }
    }

    @Test
    fun transientFailuresDeadLetterAtMaxRetryCountAndUnblockSubsequentTasks() = integrationTest {
        val requestedPaths = mutableListOf<String>()
        Fixture { request ->
            requestedPaths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/v1/tracks/poison-retry/favorites" -> json("""{"error":"backend temporarily busy"}""")
                "/v1/tracks/valid-after-retry/favorites" -> json("""{"status":"ok"}""")
                else -> error("Unexpected request: ${request.url.encodedPath}")
            }
        }.use { f ->
            f.sync.enqueueFavoriteTask("A", "poison-retry", isFavorite = true)
            f.sync.enqueueFavoriteTask("A", "valid-after-retry", isFavorite = true)

            // Retries 1..(MAX_RETRY_COUNT - 1) fail transiently and stop the pass
            repeat(SyncRepository.MAX_RETRY_COUNT - 1) { attempt ->
                assertFalse(f.sync.runPendingSync())
                val pending = f.db.syncQueueQueries.getPendingTasks("A").executeAsList()
                assertEquals(2, pending.size)
                assertEquals(attempt + 1, pending.first().retryCount)
                assertTrue(f.db.syncQueueQueries.getDeadLetterTasks("A").executeAsList().isEmpty())
            }

            // Attempt MAX_RETRY_COUNT dead-letters the poison task and proceeds to drain valid-after-retry
            assertTrue(f.sync.runPendingSync())
            assertTrue(f.db.syncQueueQueries.getPendingTasks("A").executeAsList().isEmpty())

            val deadLetters = f.db.syncQueueQueries.getDeadLetterTasks("A").executeAsList()
            assertEquals(1, deadLetters.size)
            assertEquals("poison-retry", deadLetters.single().targetId)
            assertEquals(SyncRepository.MAX_RETRY_COUNT, deadLetters.single().retryCount)
            assertTrue(
                deadLetters.single().lastError.orEmpty()
                    .contains("Max retries (${SyncRepository.MAX_RETRY_COUNT}) exceeded")
            )
            assertTrue(requestedPaths.contains("/v1/tracks/valid-after-retry/favorites"))
        }
    }

    @Test
    fun corruptPayloadDeadLettersImmediatelyWithoutBlockingSubsequentTasks() = integrationTest {
        val requestedPaths = mutableListOf<String>()
        Fixture { request ->
            requestedPaths += request.url.encodedPath
            json("""{"status":"ok"}""")
        }.use { f ->
            f.db.syncQueueQueries.insertTask(
                actionType = "PLAYLIST_CREATE",
                targetId = "LOCAL_NAME:Broken",
                userId = "A",
                payload = "{not valid json",
                errorMessage = null,
                retryCount = 0,
            )
            f.sync.enqueueFavoriteTask("A", "good-track", isFavorite = true)

            assertTrue(f.sync.runPendingSync())
            assertEquals(listOf("/v1/tracks/good-track/favorites"), requestedPaths)
            assertTrue(f.db.syncQueueQueries.getPendingTasks("A").executeAsList().isEmpty())

            val deadLetters = f.db.syncQueueQueries.getDeadLetterTasks("A").executeAsList()
            assertEquals(1, deadLetters.size)
            assertEquals("LOCAL_NAME:Broken", deadLetters.single().targetId)
            assertEquals("DEAD_LETTER", deadLetters.single().status)
        }
    }

    @Test
    fun offlineCreatedPlaylistEditsResolveLocalNameTargetAfterPlaylistCreate() = integrationTest {
        val requests = mutableListOf<Pair<HttpMethod, String>>()
        Fixture { request ->
            requests += request.method to request.url.encodedPath
            when {
                request.method == HttpMethod.Post && request.url.encodedPath == "/v1/playlists" ->
                    json("""{"playlist_id":"remote-pl-99"}""")
                request.method == HttpMethod.Put && request.url.encodedPath == "/v1/playlists/remote-pl-99" ->
                    json("""{"status":"ok"}""")
                else -> error("Unexpected request: ${request.method} ${request.url.encodedPath}")
            }
        }.use { f ->
            val localTarget = "${SyncRepository.LOCAL_PLAYLIST_TARGET_PREFIX}Road Trip"
            f.db.savePlaylist(
                playlistName = "Road Trip",
                playlistDescription = "Highway jams",
                isRemote = true,
                isPrivate = false,
                playlistId = null,
            )

            f.sync.enqueuePlaylistCreateTask("Road Trip", "Highway jams", isPrivate = false)
            f.sync.enqueuePlaylistUpdateTask(localTarget, listOf("track-1", "track-2"))
            f.sync.enqueuePlaylistDetailsUpdateTask(localTarget, "Road Trip 2026", "Updated desc")

            assertTrue(f.sync.runPendingSync())
            assertEquals(
                listOf(
                    HttpMethod.Post to "/v1/playlists",
                    HttpMethod.Put to "/v1/playlists/remote-pl-99",
                    HttpMethod.Put to "/v1/playlists/remote-pl-99",
                ),
                requests,
            )
            assertTrue(requests.none { (_, path) -> path.contains(SyncRepository.LOCAL_PLAYLIST_TARGET_PREFIX) })
            assertTrue(f.db.syncQueueQueries.getPendingTasks("A").executeAsList().isEmpty())
            assertTrue(f.db.syncQueueQueries.getDeadLetterTasks("A").executeAsList().isEmpty())

            val updatedLocalRow = f.db.addPlaylistQueries.getPlaylistByName("Road Trip").executeAsOneOrNull()
            assertEquals("remote-pl-99", updatedLocalRow?.playlistId)
        }
    }

    @Test
    fun offlineCreateFollowedByDeleteCancelsPendingTasksWithoutNetworkCalls() = integrationTest {
        var networkCalls = 0
        Fixture {
            networkCalls++
            json("""{"status":"ok"}""")
        }.use { f ->
            val localTarget = "${SyncRepository.LOCAL_PLAYLIST_TARGET_PREFIX}Temp Mix"
            f.sync.enqueuePlaylistCreateTask("Temp Mix", null, isPrivate = true)
            f.sync.enqueuePlaylistUpdateTask(localTarget, listOf("t1"))
            f.sync.enqueuePlaylistDeleteTask(localTarget)

            assertTrue(f.db.syncQueueQueries.getPendingTasks("A").executeAsList().isEmpty())
            assertTrue(f.sync.runPendingSync())
            assertEquals(0, networkCalls)
        }
    }

    @Test
    fun userScopedClearQueuePreservesOtherUsersPendingRows() = integrationTest {
        Fixture { json("""{"status":"ok"}""") }.use { f ->
            f.sync.enqueueFavoriteTask("A", "track-a1", isFavorite = true)
            f.sync.enqueueFavoriteTask("A", "track-a2", isFavorite = false)

            f.storage.login("B")
            f.sync.enqueueFavoriteTask("B", "track-b1", isFavorite = true)

            f.sync.clearQueue("A")

            assertTrue(f.db.syncQueueQueries.getPendingTasks("A").executeAsList().isEmpty())
            val remainingForB = f.db.syncQueueQueries.getPendingTasks("B").executeAsList()
            assertEquals(listOf("track-b1"), remainingForB.map { it.targetId })
            assertEquals(listOf("B"), remainingForB.map { it.userId })
        }
    }
}
