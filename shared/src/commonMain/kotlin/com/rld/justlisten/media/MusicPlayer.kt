package com.rld.justlisten.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val defaultPlaybackSpeedFlow: StateFlow<Float> = MutableStateFlow(1.0f)

data class MediaMetadata(
    val id: String,
    val title: String,
    val artist: String,
    val duration: Long,
    val artworkUrl: String? = null,
    val lowResArtworkUrl: String? = null,
    val isFavorite: Boolean = false,
    val isReposted: Boolean = false,
    val repostCount: Int = 0,
    val favoriteCount: Int = 0,
    val commentCount: Int = 0,
    val playCount: Int = 0,
    val artistId: String = "",
    val isDownloadable: Boolean = false
)

enum class PlaybackStatus {
    IDLE, BUFFERING, PLAYING, PAUSED, STOPPED, ERROR
}

data class PlaybackState(
    val status: PlaybackStatus,
    val currentPosition: Long,
    val currentMedia: MediaMetadata? = null,
    val isShuffleModeEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.NONE
)

enum class RepeatMode {
    NONE, ONE, ALL
}

interface MusicPlayer {
    val playbackState: StateFlow<PlaybackState>
    /** High-frequency progress isolated from structural playback state. */
    val playbackPosition: StateFlow<Long>
    val currentPlaylist: StateFlow<List<MediaMetadata>>
    val isConnected: StateFlow<Boolean>
    val networkError: StateFlow<Boolean>
    val playbackSpeed: StateFlow<Float>
        get() = defaultPlaybackSpeedFlow

    fun play()
    fun pause()
    fun stop()
    fun skipToNext()
    fun skipToPrevious()
    fun seekTo(position: Long)
    fun setPlaybackSpeed(speed: Float) {}
    fun skipBy(deltaMs: Long) {
        seekTo((playbackPosition.value + deltaMs).coerceAtLeast(0L))
    }
    fun setShuffleModeEnabled(enabled: Boolean)
    fun setRepeatMode(repeatMode: RepeatMode)
    fun playMedia(mediaId: String)
    fun playMedia(mediaId: String, playlist: List<com.rld.justlisten.viewmodel.interfaces.Item>) {
        if (playlist.isNotEmpty()) {
            updatePlaylist(playlist)
        }
        if (mediaId.isNotEmpty()) {
            playMedia(mediaId)
        }
    }
    fun loadMedia(mediaId: String, playlist: List<com.rld.justlisten.viewmodel.interfaces.Item>) {
        pause()
        if (playlist.isNotEmpty()) {
            updatePlaylist(playlist)
        }
    }
    fun updatePlaylist(list: List<com.rld.justlisten.viewmodel.interfaces.Item>)
    fun refreshMetadata()
    fun updateCurrentTrackRepostState(
        songId: String,
        isReposted: Boolean,
        repostCount: Int,
    )
    fun updateTrackMetadata(
        songId: String,
        isReposted: Boolean,
        repostCount: Int,
        favoriteCount: Int,
        commentCount: Int,
        playCount: Int,
        artistId: String
    )
    fun removeTrack(index: Int)
    fun moveTrack(fromIndex: Int, toIndex: Int)
    var currentlyPlayingPlaylistId: String?
    fun addTracksToQueue(tracks: List<com.rld.justlisten.viewmodel.interfaces.Item>)
    fun release()
}
