package com.rld.justlisten.datalayer.localdb.playback

import com.rld.justlisten.LocalDb
import com.rld.justlisten.database.playback.PlaybackSession
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.media.MediaMetadata
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class PersistedQueueItem(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val lowResArtworkUrl: String? = null,
    val isFavorite: Boolean = false,
    val isReposted: Boolean = false,
    val repostCount: Int = 0,
    val favoriteCount: Int = 0,
    val commentCount: Int = 0,
    val playCount: Int = 0,
    val artistId: String = "",
)

private val playbackSessionJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

fun MediaMetadata.toPersistedQueueItem(): PersistedQueueItem = PersistedQueueItem(
    id = id,
    title = title,
    artist = artist,
    durationMs = duration,
    artworkUrl = artworkUrl,
    lowResArtworkUrl = lowResArtworkUrl,
    isFavorite = isFavorite,
    isReposted = isReposted,
    repostCount = repostCount,
    favoriteCount = favoriteCount,
    commentCount = commentCount,
    playCount = playCount,
    artistId = artistId,
)

fun PersistedQueueItem.toPlaylistItem(): PlaylistItem = PlaylistItem(
    _data = PlayListModel(
        id = id,
        title = title,
        playlistTitle = title,
        songImgList = SongIconList(
            songImageURL150px = lowResArtworkUrl ?: artworkUrl ?: "",
            songImageURL480px = artworkUrl ?: lowResArtworkUrl ?: "",
            songImageURL1000px = artworkUrl ?: lowResArtworkUrl ?: "",
        ),
        user = UserModel(username = artist, id = artistId),
        isStreamable = true,
        repostCount = repostCount,
        favoriteCount = favoriteCount,
        hasCurrentUserReposted = isReposted,
        isFavorite = isFavorite,
        playCount = playCount,
        commentCount = commentCount,
        duration = (durationMs / 1000L).toInt(),
    ),
    isFavorite = isFavorite,
    isReposted = isReposted,
)

fun encodePersistedQueue(items: List<PersistedQueueItem>): String {
    return playbackSessionJson.encodeToString(ListSerializer(PersistedQueueItem.serializer()), items)
}

fun decodePersistedQueue(json: String): List<PersistedQueueItem> {
    if (json.isBlank()) return emptyList()
    return try {
        playbackSessionJson.decodeFromString(ListSerializer(PersistedQueueItem.serializer()), json)
    } catch (_: Exception) {
        emptyList()
    }
}

fun LocalDb.getPlaybackSession(): PlaybackSession? {
    return playbackSessionQueries.getPlaybackSession().executeAsOneOrNull()
}

fun LocalDb.savePlaybackSession(
    queueJson: String,
    currentIndex: Long,
    positionMs: Long,
    isShuffleEnabled: Boolean,
    repeatMode: String,
    playbackSpeed: Double,
    updatedAt: Long,
) {
    playbackSessionQueries.transaction {
        playbackSessionQueries.upsertPlaybackSession(
            queueJson = queueJson,
            currentIndex = currentIndex,
            positionMs = positionMs,
            isShuffleEnabled = isShuffleEnabled,
            repeatMode = repeatMode,
            playbackSpeed = playbackSpeed,
            updatedAt = updatedAt,
        )
    }
}

fun LocalDb.clearPlaybackSession() {
    playbackSessionQueries.transaction {
        playbackSessionQueries.clearPlaybackSession()
    }
}
