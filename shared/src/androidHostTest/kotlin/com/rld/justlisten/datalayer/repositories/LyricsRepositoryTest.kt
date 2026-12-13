package com.rld.justlisten.datalayer.repositories

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsRepositoryTest {

    private fun integrationTest(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        withTimeout(10_000L, block)
    }

    private fun createClient(handler: MockRequestHandler): HttpClient {
        return HttpClient(MockEngine(handler)) {
            install(ContentNegotiation) {
                json(
                    Json {
                        isLenient = true
                        ignoreUnknownKeys = true
                        useAlternativeNames = false
                    }
                )
            }
        }
    }

    private fun MockRequestHandleScope.json(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    @Test
    fun normalizeTrackQueryCleansLocalFilenamesAndAudiusNoise() {
        assertEquals(
            "Around the World" to "Daft Punk",
            LyricsRepositoryImpl.normalizeTrackQuery(
                "03 - Daft Punk - Around the World (Official Video).mp3",
                "<unknown>",
            ),
        )
        assertEquals(
            "Baila" to "RIXX",
            LyricsRepositoryImpl.normalizeTrackQuery(
                "Baila - Rixx (feat. Guest) [Remix]",
                "RIXX",
            ),
        )
        assertEquals(
            "Midnight City" to "M83",
            LyricsRepositoryImpl.normalizeTrackQuery(
                "M83 - Midnight City (Remastered 2021)",
                "M83",
            ),
        )
    }

    @Test
    fun getLyricsFallsBackToCleanedTitleAndFuzzySearch() = integrationTest {
        val seenUrls = mutableListOf<String>()
        val client = createClient { request ->
            seenUrls += request.url.toString()
            when {
                request.url.encodedPath == "/api/get" -> json("{}", HttpStatusCode.NotFound)
                request.url.encodedPath == "/api/search" && request.url.parameters["q"] != null -> {
                    json(
                        """
                        [
                          {
                            "id": 99,
                            "trackName": "Around the World",
                            "artistName": "Daft Punk",
                            "duration": 240.0,
                            "syncedLyrics": "[00:15.00]Around the world"
                          }
                        ]
                        """.trimIndent()
                    )
                }
                else -> json("[]")
            }
        }
        try {
            val repo = LyricsRepositoryImpl(client)
            val result = assertNotNull(
                repo.getLyrics("01 - Daft Punk - Around the World (Official Audio).mp3", "<unknown>", 242)
            )
            assertEquals(listOf(LyricLine(15_000L, "Around the world")), result.syncedLines)
            assertTrue(seenUrls.any { it.contains("q=Around+the+World+Daft+Punk") || it.contains("q=Around%20the%20World%20Daft%20Punk") })
        } finally {
            client.close()
        }
    }

    @Test
    fun parseSyncedLyricsSupportsTwoAndThreeDigitMillisMultiTimestampAndSortsByTimeMs() {
        val rawLrc = """
            [ar:Test Artist]
            [01:23.456]Third line with millis
            [01:23.45]Second line with centiseconds
            [00:10.00][02:05.5]Repeated chorus
            [00:05]Intro without fraction
            [00:08.00]
            Plain text without timestamp should be ignored
        """.trimIndent()

        val parsed = LyricsRepositoryImpl.parseSyncedLyrics(rawLrc)

        assertEquals(
            listOf(
                LyricLine(timeMs = 5_000L, text = "Intro without fraction"),
                LyricLine(timeMs = 10_000L, text = "Repeated chorus"),
                LyricLine(timeMs = 83_450L, text = "Second line with centiseconds"),
                LyricLine(timeMs = 83_456L, text = "Third line with millis"),
                LyricLine(timeMs = 125_500L, text = "Repeated chorus"),
            ),
            parsed,
        )
    }

    @Test
    fun getLyricsReturnsPlainTextFallbackWhenSyncedMissing() = integrationTest {
        val client = createClient { request ->
            assertEquals("/api/get", request.url.encodedPath)
            json(
                """
                {
                  "id": 1,
                  "trackName": "Acoustic Ballad",
                  "artistName": "Indie Folk",
                  "instrumental": false,
                  "syncedLyrics": null,
                  "plainLyrics": "  Verse one\nVerse two  "
                }
                """.trimIndent()
            )
        }
        try {
            val repo = LyricsRepositoryImpl(client)
            val result = assertNotNull(repo.getLyrics("Acoustic Ballad", "Indie Folk", 180))
            assertTrue(result.syncedLines.isEmpty())
            assertEquals("Verse one\nVerse two", result.plainLyrics)
            assertFalse(result.instrumental)
            assertTrue(result.hasLyrics)
        } finally {
            client.close()
        }
    }

    @Test
    fun getLyricsHandlesInstrumentalTrack() = integrationTest {
        val client = createClient {
            json(
                """
                {
                  "id": 2,
                  "trackName": "Ambient Drift",
                  "artistName": "Synth",
                  "instrumental": true,
                  "syncedLyrics": null,
                  "plainLyrics": null
                }
                """.trimIndent()
            )
        }
        try {
            val repo = LyricsRepositoryImpl(client)
            val result = assertNotNull(repo.getLyrics("Ambient Drift", "Synth"))
            assertTrue(result.instrumental)
            assertTrue(result.syncedLines.isEmpty())
            assertNull(result.plainLyrics)
            assertTrue(result.hasLyrics)
        } finally {
            client.close()
        }
    }

    @Test
    fun getLyricsFallsBackFrom404ToSearchAndPicksClosestSyncedCandidate() = integrationTest {
        val requestedPaths = mutableListOf<String>()
        val client = createClient { request ->
            requestedPaths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/api/get" -> json("""{"message":"Not Found"}""", HttpStatusCode.NotFound)
                "/api/search" -> json(
                    """
                    [
                      {
                        "id": 10,
                        "trackName": "Midnight City",
                        "artistName": "M83",
                        "duration": 243.0,
                        "plainLyrics": "Plain only",
                        "syncedLyrics": null
                      },
                      {
                        "id": 11,
                        "trackName": "Midnight City (Extended)",
                        "artistName": "M83",
                        "duration": 360.0,
                        "syncedLyrics": "[00:05.00]Extended version"
                      },
                      {
                        "id": 12,
                        "trackName": "Midnight City",
                        "artistName": "M83",
                        "duration": 244.0,
                        "syncedLyrics": "[00:12.50]Waiting in a car"
                      }
                    ]
                    """.trimIndent()
                )
                else -> error("Unexpected path: ${request.url.encodedPath}")
            }
        }
        try {
            val repo = LyricsRepositoryImpl(client)
            val result = assertNotNull(repo.getLyrics("Midnight City", "M83", durationSeconds = 243))
            assertEquals(listOf("/api/get", "/api/search"), requestedPaths)
            assertEquals(listOf(LyricLine(12_500L, "Waiting in a car")), result.syncedLines)
        } finally {
            client.close()
        }
    }

    @Test
    fun getLyricsCachesEntriesAndEvictsLeastRecentlyUsedOverCapacity() = integrationTest {
        val requestedTitles = mutableListOf<String>()
        val client = createClient { request ->
            val title = request.url.parameters["track_name"] ?: ""
            requestedTitles += title
            json("""{"id":1,"plainLyrics":"Lyrics for $title"}""")
        }
        try {
            val repo = LyricsRepositoryImpl(client)

            // Fetch track-0 twice -> second call is served from cache
            val first = assertNotNull(repo.getLyrics("track-0", "artist"))
            val cached = assertNotNull(repo.getLyrics("track-0", "artist"))
            assertEquals(first, cached)
            assertEquals(1, requestedTitles.size)

            // Fill cache to capacity (50 entries: track-0 .. track-49)
            for (i in 1 until 50) {
                assertNotNull(repo.getLyrics("track-$i", "artist"))
            }
            assertEquals(50, requestedTitles.size)

            // Touch track-0 so it becomes most recently used; track-1 is now LRU
            assertNotNull(repo.getLyrics("track-0", "artist"))
            assertEquals(50, requestedTitles.size)

            // Insert 51st entry (track-50) -> evicts track-1, retains track-0
            assertNotNull(repo.getLyrics("track-50", "artist"))
            assertEquals(51, requestedTitles.size)

            // track-0 must still be cached (no network call)
            assertNotNull(repo.getLyrics("track-0", "artist"))
            assertEquals(51, requestedTitles.size)

            // track-1 was evicted -> triggers a fresh network request
            assertNotNull(repo.getLyrics("track-1", "artist"))
            assertEquals(52, requestedTitles.size)
            assertEquals("track-1", requestedTitles.last())
        } finally {
            client.close()
        }
    }
}
