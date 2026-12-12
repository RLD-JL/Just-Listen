package com.rld.justlisten.datalayer.repositories

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

data class LyricLine(
    val timeMs: Long,
    val text: String,
)

data class LyricsResult(
    val syncedLines: List<LyricLine> = emptyList(),
    val plainLyrics: String? = null,
    val instrumental: Boolean = false,
) {
    val hasLyrics: Boolean
        get() = syncedLines.isNotEmpty() || !plainLyrics.isNullOrBlank() || instrumental
}

interface LyricsRepository {
    suspend fun getLyrics(
        trackTitle: String,
        artistName: String,
        durationSeconds: Int? = null,
    ): LyricsResult?
}

@Serializable
private data class LrcLibTrackResponse(
    val id: Long? = null,
    val trackName: String? = null,
    val artistName: String? = null,
    val duration: Double? = null,
    val instrumental: Boolean = false,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null,
)

private fun createDefaultLyricsHttpClient(): HttpClient = HttpClient {
    install(ContentNegotiation) {
        json(
            Json {
                isLenient = true
                ignoreUnknownKeys = true
                useAlternativeNames = false
            }
        )
    }
    install(HttpTimeout) {
        connectTimeoutMillis = 8_000
        socketTimeoutMillis = 10_000
        requestTimeoutMillis = 12_000
    }
}

class LyricsRepositoryImpl(
    private val httpClient: HttpClient = createDefaultLyricsHttpClient(),
) : LyricsRepository {

    private val cacheMutex = Mutex()
    private val cache = LinkedHashMap<String, LyricsResult>()

    override suspend fun getLyrics(
        trackTitle: String,
        artistName: String,
        durationSeconds: Int?,
    ): LyricsResult? {
        val cleanTitle = trackTitle.trim()
        val cleanArtist = artistName.trim()
        if (cleanTitle.isEmpty()) return null

        val cacheKey = buildCacheKey(cleanTitle, cleanArtist, durationSeconds)
        cacheMutex.withLock {
            cache.remove(cacheKey)?.let { cached ->
                cache[cacheKey] = cached
                return cached.takeIf { it.hasLyrics }
            }
        }

        val fetched = withContext(Dispatchers.IO) {
            fetchFromLrcLib(cleanTitle, cleanArtist, durationSeconds)
        }

        if (fetched != null) {
            cacheMutex.withLock {
                cache.remove(cacheKey)
                cache[cacheKey] = fetched
                if (cache.size > MAX_CACHE_ENTRIES) {
                    val oldestKey = cache.entries.firstOrNull()?.key
                    if (oldestKey != null) {
                        cache.remove(oldestKey)
                    }
                }
            }
        }

        return fetched?.takeIf { it.hasLyrics }
    }

    private suspend fun fetchFromLrcLib(
        trackTitle: String,
        artistName: String,
        durationSeconds: Int?,
    ): LyricsResult? {
        return try {
            val exactResult = fetchExact(trackTitle, artistName, durationSeconds)
            if (exactResult != null && exactResult.hasLyrics) {
                return exactResult
            }

            // Normalize noisy Audius & local-file titles (strip .mp3, track numbers,
            // "(feat. ...)", "[Remix]", "(Official Audio)", and redundant "Artist - " / " - Artist")
            val (cleanedTitle, cleanedArtist) = normalizeTrackQuery(trackTitle, artistName)
            if (cleanedTitle.isNotEmpty() &&
                (!cleanedTitle.equals(trackTitle, ignoreCase = true) ||
                    !cleanedArtist.equals(artistName, ignoreCase = true))
            ) {
                val cleanedExact = fetchExact(cleanedTitle, cleanedArtist, durationSeconds)
                if (cleanedExact != null && cleanedExact.hasLyrics) {
                    return cleanedExact
                }
            }

            val queryTitle = cleanedTitle.ifEmpty { trackTitle }
            val queryArtist = cleanedArtist.ifEmpty { artistName }
            val structured = searchFallback(queryTitle, queryArtist, durationSeconds)
            if (structured.hasLyrics) {
                return structured
            }

            // Final fuzzy fallback via Lrclib's full-text `?q=` endpoint
            fuzzySearchFallback(queryTitle, queryArtist, durationSeconds)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(e) { "LyricsRepository: failed to fetch lyrics for '$trackTitle' by '$artistName'" }
            null
        }
    }

    private suspend fun fetchExact(
        trackTitle: String,
        artistName: String,
        durationSeconds: Int?,
    ): LyricsResult? {
        val exactUrl = buildString {
            append("$LRCLIB_BASE_URL/api/get")
            append("?track_name=${trackTitle.encodeURLParameter()}")
            append("&artist_name=${artistName.encodeURLParameter()}")
            if (durationSeconds != null && durationSeconds > 0) {
                append("&duration=$durationSeconds")
            }
        }
        val exactResponse = httpClient.get(exactUrl) {
            header(HttpHeaders.UserAgent, USER_AGENT)
        }
        return when {
            exactResponse.status.isSuccess() -> {
                exactResponse.body<LrcLibTrackResponse>().toLyricsResult()
            }
            exactResponse.status == HttpStatusCode.NotFound -> null
            else -> {
                Logger.w { "LyricsRepository: /api/get returned HTTP ${exactResponse.status.value}" }
                null
            }
        }
    }

    private suspend fun searchFallback(
        trackTitle: String,
        artistName: String,
        durationSeconds: Int?,
    ): LyricsResult {
        val searchUrl = buildString {
            append("$LRCLIB_BASE_URL/api/search")
            append("?track_name=${trackTitle.encodeURLParameter()}")
            if (artistName.isNotBlank()) {
                append("&artist_name=${artistName.encodeURLParameter()}")
            }
        }
        return executeSearchAndPickBest(searchUrl, durationSeconds)
    }

    private suspend fun fuzzySearchFallback(
        trackTitle: String,
        artistName: String,
        durationSeconds: Int?,
    ): LyricsResult {
        val combinedQuery = listOf(trackTitle, artistName)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (combinedQuery.isBlank()) return LyricsResult()
        val searchUrl = "$LRCLIB_BASE_URL/api/search?q=${combinedQuery.encodeURLParameter()}"
        return executeSearchAndPickBest(searchUrl, durationSeconds, maxDurationDeltaSec = 35.0)
    }

    private suspend fun executeSearchAndPickBest(
        searchUrl: String,
        durationSeconds: Int?,
        maxDurationDeltaSec: Double? = null,
    ): LyricsResult {
        val response = httpClient.get(searchUrl) {
            header(HttpHeaders.UserAgent, USER_AGENT)
        }
        if (!response.status.isSuccess()) {
            return LyricsResult()
        }
        val candidates = response.body<List<LrcLibTrackResponse>>()
        if (candidates.isEmpty()) {
            return LyricsResult()
        }
        val filtered = if (maxDurationDeltaSec != null && durationSeconds != null && durationSeconds > 0) {
            candidates.filter { candidate ->
                candidate.duration == null || abs(candidate.duration - durationSeconds.toDouble()) <= maxDurationDeltaSec
            }
        } else {
            candidates
        }
        if (filtered.isEmpty()) return LyricsResult()

        val best = filtered
            .sortedWith(
                compareByDescending<LrcLibTrackResponse> { !it.syncedLyrics.isNullOrBlank() }
                    .thenByDescending { !it.plainLyrics.isNullOrBlank() }
                    .thenBy { candidate ->
                        if (durationSeconds != null && durationSeconds > 0 && candidate.duration != null) {
                            abs(candidate.duration - durationSeconds.toDouble())
                        } else {
                            0.0
                        }
                    }
            )
            .first()
        return best.toLyricsResult()
    }

    private fun LrcLibTrackResponse.toLyricsResult(): LyricsResult {
        val parsedSynced = syncedLyrics?.let { parseSyncedLyrics(it) }.orEmpty()
        val cleanedPlain = plainLyrics?.trim()?.takeIf { it.isNotEmpty() }
        return LyricsResult(
            syncedLines = parsedSynced,
            plainLyrics = cleanedPlain,
            instrumental = instrumental && parsedSynced.isEmpty() && cleanedPlain == null,
        )
    }

    private fun buildCacheKey(title: String, artist: String, durationSeconds: Int?): String =
        "${title.lowercase()}|${artist.lowercase()}|${durationSeconds ?: 0}"

    companion object {
        private const val LRCLIB_BASE_URL = "https://lrclib.net"
        private const val USER_AGENT = "JustListen/2.1"
        private const val MAX_CACHE_ENTRIES = 50
        private val TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:\.(\d{1,3}))?]""")
        private val FILE_EXT_REGEX = Regex("""\.(mp3|m4a|flac|wav|ogg|aac|opus)$""", RegexOption.IGNORE_CASE)
        private val TRACK_NUM_PREFIX_REGEX = Regex("""^\d{1,3}\s*[-.)]\s*""")
        private val NOISE_BRACKETS_REGEX = Regex(
            """[\(\[](?:feat\.?|ft\.?|featuring|official\s*(?:audio|video|music\s*video|lyric\s*video|visualizer)?|lyrics?|prod\.?[^)\]]*|remix|edit|vip|bootleg|flip|remaster(?:ed)?[^)\]]*|hd|hq|explicit|clean|radio\s*edit|extended\s*mix|original\s*mix)[^)\]]*[\)\]]""",
            RegexOption.IGNORE_CASE
        )
        private val INLINE_FEAT_REGEX = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*$""", RegexOption.IGNORE_CASE)
        private val MULTISPACE_REGEX = Regex("""\s+""")
        private val UNKNOWN_ARTISTS = setOf("", "<unknown>", "unknown", "unknown artist", "local audio", "local file")

        /**
         * Cleans noisy Audius titles (e.g. "Baila - Rixx (feat. X) [Remix]") and local filenames
         * (e.g. "03 - Daft Punk - Around the World (Official Video).mp3") for better lyrics matching.
         */
        fun normalizeTrackQuery(rawTitle: String, rawArtist: String): Pair<String, String> {
            var title = rawTitle.trim()
            var artist = rawArtist.trim()
            if (artist.lowercase() in UNKNOWN_ARTISTS) {
                artist = ""
            }

            title = FILE_EXT_REGEX.replace(title, "").trim()
            title = TRACK_NUM_PREFIX_REGEX.replace(title, "").trim()
            title = NOISE_BRACKETS_REGEX.replace(title, " ").trim()
            title = INLINE_FEAT_REGEX.replace(title, "").trim()

            // Split "Artist - Track" or strip redundant " - Artist" suffix
            val dashParts = title.split(" - ").map { it.trim() }.filter { it.isNotEmpty() }
            if (dashParts.size == 2) {
                val (left, right) = dashParts
                when {
                    artist.isEmpty() -> {
                        artist = left
                        title = right
                    }
                    left.equals(artist, ignoreCase = true) -> {
                        title = right
                    }
                    right.equals(artist, ignoreCase = true) -> {
                        title = left
                    }
                }
            }

            title = MULTISPACE_REGEX.replace(title, " ").trim(' ', '-', '_')
            artist = MULTISPACE_REGEX.replace(artist, " ").trim(' ', '-', '_')
            return title to artist
        }

        fun parseSyncedLyrics(rawLrc: String): List<LyricLine> {
            val result = mutableListOf<LyricLine>()
            rawLrc.lineSequence().forEach { rawLine ->
                val matches = TIMESTAMP_REGEX.findAll(rawLine).toList()
                if (matches.isEmpty()) return@forEach
                val text = TIMESTAMP_REGEX.replace(rawLine, "").trim()
                if (text.isEmpty()) return@forEach
                for (match in matches) {
                    val minutes = match.groupValues[1].toLongOrNull() ?: continue
                    val seconds = match.groupValues[2].toLongOrNull() ?: continue
                    val fracRaw = match.groupValues[3]
                    val millis = when (fracRaw.length) {
                        0 -> 0L
                        1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                        else -> fracRaw.take(3).toLongOrNull() ?: 0L
                    }
                    val totalMs = minutes * 60_000L + seconds * 1_000L + millis
                    result.add(LyricLine(timeMs = totalMs, text = text))
                }
            }
            return result.sortedBy { it.timeMs }
        }
    }
}
