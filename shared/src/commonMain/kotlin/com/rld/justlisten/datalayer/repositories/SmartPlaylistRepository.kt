package com.rld.justlisten.datalayer.repositories

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.rld.justlisten.LocalDb
import com.rld.justlisten.database.smartplaylist.SmartPlaylistRule
import com.rld.justlisten.datalayer.localdb.libraryscreen.getCustomPlaylistSongs
import com.rld.justlisten.datalayer.localdb.libraryscreen.getFavoritePlaylist
import com.rld.justlisten.datalayer.localdb.libraryscreen.getMostPlayedSongs
import com.rld.justlisten.datalayer.localdb.libraryscreen.getMostPlayedSongsFromHistory
import com.rld.justlisten.datalayer.localdb.libraryscreen.getPlayLogsForInsights
import com.rld.justlisten.datalayer.localdb.libraryscreen.getPlayLogsSince
import com.rld.justlisten.datalayer.localdb.libraryscreen.getRecentPlayed
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class SmartPlaylistRuleType(val key: String, val label: String) {
    MOST_PLAYED("MOST_PLAYED", "Most Played"),
    FAVORITES("FAVORITES", "Favorites"),
    RECENT("RECENT", "Recent");

    companion object {
        fun fromKey(key: String): SmartPlaylistRuleType =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: MOST_PLAYED
    }
}

data class SmartPlaylist(
    val id: String,
    val name: String,
    val ruleType: SmartPlaylistRuleType,
    val minPlayCount: Int = 0,
    val favoritesOnly: Boolean = false,
    val recentDays: Int = 0,
    val genreFilter: String = "",
    val maxTracks: Int = 50,
    val createdAt: Long = 0L,
) {
    val isDefault: Boolean
        get() = id.startsWith(DEFAULT_ID_PREFIX)

    fun ruleSummary(): String = when (ruleType) {
        SmartPlaylistRuleType.MOST_PLAYED -> {
            val minPart = if (minPlayCount > 0) "Min $minPlayCount plays" else "Top played"
            val favPart = if (favoritesOnly) " • Favorites" else ""
            "$minPart$favPart • Up to $maxTracks"
        }
        SmartPlaylistRuleType.FAVORITES -> {
            val minPart = if (minPlayCount > 0) "Min $minPlayCount plays • " else ""
            "${minPart}Favorites • Up to $maxTracks"
        }
        SmartPlaylistRuleType.RECENT -> {
            val days = recentDays.coerceAtLeast(1)
            val favPart = if (favoritesOnly) " • Favorites" else ""
            "Last $days days$favPart • Up to $maxTracks"
        }
    }

    companion object {
        const val DEFAULT_ID_PREFIX = "default_"
    }
}

interface SmartPlaylistRepository {
    suspend fun getAllSmartPlaylists(): List<SmartPlaylist>
    fun observeSmartPlaylists(): Flow<List<SmartPlaylist>>
    suspend fun saveSmartPlaylist(playlist: SmartPlaylist)
    suspend fun deleteSmartPlaylist(id: String)
    suspend fun evaluateSmartPlaylist(playlist: SmartPlaylist): List<PlaylistItem>
}

class SmartPlaylistRepositoryImpl(
    private val localDb: LocalDb,
) : SmartPlaylistRepository {

    private val seedMutex = Mutex()
    private var hasCheckedSeed = false

    override suspend fun getAllSmartPlaylists(): List<SmartPlaylist> = withContext(Dispatchers.IO) {
        ensureDefaultsSeeded()
        localDb.smartPlaylistQueries.getAllSmartPlaylists().executeAsList().map { it.toDomain() }
    }

    override fun observeSmartPlaylists(): Flow<List<SmartPlaylist>> {
        return localDb.smartPlaylistQueries
            .getAllSmartPlaylists()
            .asFlow()
            .mapToList(Dispatchers.IO)
            .map { rows -> rows.map { it.toDomain() } }
    }

    override suspend fun saveSmartPlaylist(playlist: SmartPlaylist) {
        withContext(Dispatchers.IO) {
            val now = if (playlist.createdAt > 0L) playlist.createdAt else currentEpochSeconds()
            localDb.smartPlaylistQueries.upsertSmartPlaylist(
                id = playlist.id,
                name = playlist.name.trim(),
                ruleType = playlist.ruleType.key,
                minPlayCount = playlist.minPlayCount.coerceAtLeast(0).toLong(),
                favoritesOnly = playlist.favoritesOnly,
                recentDays = playlist.recentDays.coerceAtLeast(0).toLong(),
                genreFilter = playlist.genreFilter.trim(),
                maxTracks = playlist.maxTracks.coerceIn(1, 200).toLong(),
                createdAt = now,
            )
        }
    }

    override suspend fun deleteSmartPlaylist(id: String) {
        withContext(Dispatchers.IO) {
            localDb.smartPlaylistQueries.deleteSmartPlaylist(id)
        }
    }

    override suspend fun evaluateSmartPlaylist(playlist: SmartPlaylist): List<PlaylistItem> =
        withContext(Dispatchers.IO) {
            val favoriteIds = localDb.libraryQueries.getFavoriteIds().executeAsList().toSet()
            val maxTracks = playlist.maxTracks.coerceIn(1, 200)
            val minPlays = playlist.minPlayCount.coerceAtLeast(0)

            val models: List<PlayListModel> = when (playlist.ruleType) {
                SmartPlaylistRuleType.MOST_PLAYED -> evaluateMostPlayed(
                    minPlayCount = minPlays,
                    favoritesOnly = playlist.favoritesOnly,
                    favoriteIds = favoriteIds,
                    maxTracks = maxTracks,
                )

                SmartPlaylistRuleType.FAVORITES -> evaluateFavorites(
                    minPlayCount = minPlays,
                    recentDays = playlist.recentDays,
                    maxTracks = maxTracks,
                )

                SmartPlaylistRuleType.RECENT -> evaluateRecent(
                    recentDays = playlist.recentDays.coerceAtLeast(1),
                    minPlayCount = minPlays,
                    favoritesOnly = playlist.favoritesOnly,
                    favoriteIds = favoriteIds,
                    maxTracks = maxTracks,
                )
            }

            models
                .distinctBy { it.id }
                .take(maxTracks)
                .map { model ->
                    PlaylistItem(
                        _data = model,
                        isFavorite = model.id in favoriteIds,
                    )
                }
        }

    private fun evaluateMostPlayed(
        minPlayCount: Int,
        favoritesOnly: Boolean,
        favoriteIds: Set<String>,
        maxTracks: Int,
    ): List<PlayListModel> {
        val fromHistory = localDb.getMostPlayedSongsFromHistory(limit = 500L, offset = 0L)
        val combined = if (fromHistory.isNotEmpty()) {
            fromHistory
        } else {
            localDb.getMostPlayedSongs(500L)
        }
        return combined.filter { track ->
            val plays = track.songCounter.toIntOrNull() ?: 0
            val passesPlays = plays >= minPlayCount
            val passesFav = !favoritesOnly || track.id in favoriteIds
            passesPlays && passesFav
        }.take(maxTracks)
    }

    private fun evaluateFavorites(
        minPlayCount: Int,
        recentDays: Int,
        maxTracks: Int,
    ): List<PlayListModel> {
        val favorites = localDb.getFavoritePlaylist()
        if (favorites.isEmpty()) return emptyList()

        if (minPlayCount <= 0 && recentDays <= 0) {
            return favorites.take(maxTracks)
        }

        val nowSec = currentEpochSeconds()
        val cutoffSec = if (recentDays > 0) nowSec - recentDays.toLong() * SECONDS_PER_DAY else 0L
        val logs = if (cutoffSec > 0L) {
            localDb.getPlayLogsSince(cutoffSec)
        } else {
            localDb.getPlayLogsForInsights()
        }

        val completedCounts = mutableMapOf<String, Int>()
        val seenRecently = mutableSetOf<String>()
        for (log in logs) {
            seenRecently.add(log.songId)
            if (log.completed) {
                completedCounts[log.songId] = (completedCounts[log.songId] ?: 0) + 1
            }
        }

        return favorites
            .filter { track ->
                val passesRecent = recentDays <= 0 || track.id in seenRecently
                val passesMin = minPlayCount <= 0 || (completedCounts[track.id] ?: 0) >= minPlayCount
                passesRecent && passesMin
            }
            .sortedByDescending { completedCounts[it.id] ?: 0 }
            .take(maxTracks)
    }

    private fun evaluateRecent(
        recentDays: Int,
        minPlayCount: Int,
        favoritesOnly: Boolean,
        favoriteIds: Set<String>,
        maxTracks: Int,
    ): List<PlayListModel> {
        val cutoffSec = currentEpochSeconds() - recentDays.toLong() * SECONDS_PER_DAY
        val logs = localDb.getPlayLogsSince(cutoffSec)

        if (logs.isEmpty()) {
            return localDb.getRecentPlayed(maxTracks.toLong()).filter { track ->
                !favoritesOnly || track.id in favoriteIds
            }
        }

        val orderedIds = LinkedHashSet<String>()
        val completedCounts = mutableMapOf<String, Int>()
        for (log in logs) {
            orderedIds.add(log.songId)
            if (log.completed) {
                completedCounts[log.songId] = (completedCounts[log.songId] ?: 0) + 1
            }
        }

        val qualifyingIds = orderedIds.filter { songId ->
            val passesFav = !favoritesOnly || songId in favoriteIds
            val passesMin = minPlayCount <= 0 || (completedCounts[songId] ?: 0) >= minPlayCount
            passesFav && passesMin
        }
        if (qualifyingIds.isEmpty()) return emptyList()

        val metadataById = qualifyingIds
            .chunked(SQLITE_BIND_CHUNK_SIZE)
            .flatMap { chunk -> localDb.getCustomPlaylistSongs(chunk) }
            .associateBy { it.id }

        return qualifyingIds
            .mapNotNull { id -> metadataById[id] }
            .take(maxTracks)
    }

    private suspend fun ensureDefaultsSeeded() {
        if (hasCheckedSeed) return
        seedMutex.withLock {
            if (hasCheckedSeed) return
            val existing = localDb.smartPlaylistQueries.getAllSmartPlaylists().executeAsList()
            if (existing.isEmpty()) {
                val now = currentEpochSeconds()
                localDb.transaction {
                    DEFAULT_SMART_PLAYLISTS.forEachIndexed { index, rule ->
                        localDb.smartPlaylistQueries.upsertSmartPlaylist(
                            id = rule.id,
                            name = rule.name,
                            ruleType = rule.ruleType.key,
                            minPlayCount = rule.minPlayCount.toLong(),
                            favoritesOnly = rule.favoritesOnly,
                            recentDays = rule.recentDays.toLong(),
                            genreFilter = rule.genreFilter,
                            maxTracks = rule.maxTracks.toLong(),
                            createdAt = now - index,
                        )
                    }
                }
            }
            hasCheckedSeed = true
        }
    }

    private fun SmartPlaylistRule.toDomain(): SmartPlaylist = SmartPlaylist(
        id = id,
        name = name,
        ruleType = SmartPlaylistRuleType.fromKey(ruleType),
        minPlayCount = minPlayCount.toInt(),
        favoritesOnly = favoritesOnly,
        recentDays = recentDays.toInt(),
        genreFilter = genreFilter,
        maxTracks = maxTracks.toInt(),
        createdAt = createdAt,
    )

    private fun currentEpochSeconds(): Long = kotlin.time.Clock.System.now().epochSeconds

    companion object {
        private const val SECONDS_PER_DAY = 86_400L
        private const val SQLITE_BIND_CHUNK_SIZE = 500

        private val DEFAULT_SMART_PLAYLISTS = listOf(
            SmartPlaylist(
                id = "${SmartPlaylist.DEFAULT_ID_PREFIX}heavy_rotation",
                name = "Heavy Rotation",
                ruleType = SmartPlaylistRuleType.MOST_PLAYED,
                minPlayCount = 3,
                favoritesOnly = false,
                recentDays = 0,
                maxTracks = 30,
            ),
            SmartPlaylist(
                id = "${SmartPlaylist.DEFAULT_ID_PREFIX}favorites_mix",
                name = "Favorites Mix",
                ruleType = SmartPlaylistRuleType.FAVORITES,
                minPlayCount = 0,
                favoritesOnly = true,
                recentDays = 0,
                maxTracks = 50,
            ),
            SmartPlaylist(
                id = "${SmartPlaylist.DEFAULT_ID_PREFIX}recent_discoveries",
                name = "Recent Discoveries",
                ruleType = SmartPlaylistRuleType.RECENT,
                minPlayCount = 0,
                favoritesOnly = false,
                recentDays = 30,
                maxTracks = 40,
            ),
        )
    }
}
