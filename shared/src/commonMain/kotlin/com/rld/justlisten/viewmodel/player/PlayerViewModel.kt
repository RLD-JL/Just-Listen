package com.rld.justlisten.viewmodel.player

import androidx.lifecycle.viewModelScope
import com.rld.justlisten.LocalDb
import com.rld.justlisten.database.addplaylistscreen.AddPlaylist
import com.rld.justlisten.datalayer.localdb.playback.decodePersistedQueue
import com.rld.justlisten.datalayer.localdb.playback.encodePersistedQueue
import com.rld.justlisten.datalayer.localdb.playback.getPlaybackSession
import com.rld.justlisten.datalayer.localdb.playback.savePlaybackSession
import com.rld.justlisten.datalayer.localdb.playback.toPersistedQueueItem
import com.rld.justlisten.datalayer.localdb.playback.toPlaylistItem
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.FeedRepository
import com.rld.justlisten.datalayer.repositories.LibraryRepository
import com.rld.justlisten.datalayer.repositories.PlaylistRepository
import com.rld.justlisten.datalayer.repositories.SessionState
import com.rld.justlisten.datalayer.repositories.SettingsRepository
import com.rld.justlisten.datalayer.repositories.SyncRepository
import com.rld.justlisten.media.MusicPlayer
import com.rld.justlisten.media.PlaybackStatus
import com.rld.justlisten.media.RepeatMode
import com.rld.justlisten.ui.actions.PlayerAction
import com.rld.justlisten.ui.utils.getCurrentTimeMs
import com.rld.justlisten.viewmodel.BaseScreenViewModel
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlayerViewModel(
    private val favoritesRepository: FavoritesRepository,
    private val libraryRepository: LibraryRepository,
    private val playlistRepository: PlaylistRepository,
    private val musicPlayer: MusicPlayer,
    private val authRepository: AuthRepository,
    private val feedRepository: FeedRepository,
    private val settingsRepository: SettingsRepository,
    private val syncRepository: SyncRepository,
    private val ioDispatcher: CoroutineDispatcher,
    private val localDb: LocalDb? = null,
) : BaseScreenViewModel() {

    private var fetchDetailsJob: Job? = null
    private var recommendationsJob: Job? = null
    private var persistSessionJob: Job? = null
    private var recommendationsGeneration = 0L
    private val _recommendedSongs = MutableStateFlow<List<PlaylistItem>>(emptyList())
    private val _isAutoplayEnabled = MutableStateFlow(true)
    private val _playbackSpeed = MutableStateFlow(1.0f)
    private var userToggledAutoplay = false
    private var userChangedSpeed = false
    private var sessionRestoreAttempted = false
    private var lastSessionPersistTimeMs = 0L
    private var recommendedOffset = 0
    private val autoplayedTrackIds = mutableSetOf<String>()
    private var playNextWhenRecommendationsLoaded = false
    private data class RepostOperation(
        var desiredState: Boolean,
        var confirmedState: Boolean,
        var confirmedCount: Int,
    )

    private val repostOperations = mutableMapOf<String, RepostOperation>()

    init {
        viewModelScope.launch {
            val settings = withContext(ioDispatcher) {
                settingsRepository.getSettingsInfo()
            }
            if (!userToggledAutoplay) {
                _isAutoplayEnabled.value = settings.isOngoingStreamEnabled
            }
            val savedSpeed = settings.playbackSpeed.toFloat().coerceIn(0.5f, 2.0f)
            if (!userChangedSpeed) {
                _playbackSpeed.value = savedSpeed
                if (savedSpeed != 1.0f) {
                    musicPlayer.setPlaybackSpeed(savedSpeed)
                }
            }
            restorePlaybackSessionIfIdle()
        }

        viewModelScope.launch {
            var lastTrackId: String? = null
            var lastPlayedTrackId: String? = null
            var lastStatus: PlaybackStatus? = null
            var lastShuffle: Boolean? = null
            var lastRepeat: RepeatMode? = null
            musicPlayer.playbackState.collect { state ->
                val media = state.currentMedia
                val trackId = media?.id
                var shouldPersistSession = false
                if (trackId != null) {
                    lastPlayedTrackId = trackId
                    if (trackId != lastTrackId) {
                        lastTrackId = trackId
                        shouldPersistSession = true
                        fetchDetailsJob?.cancel()
                        fetchDetailsJob = viewModelScope.launch {
                            kotlinx.coroutines.delay(500)
                            try {
                                val details = playlistRepository.fetchTrackDetails(trackId)
                                if (details != null) {
                                    musicPlayer.updateTrackMetadata(
                                        songId = trackId,
                                        isReposted = details.hasCurrentUserReposted ||
                                            playlistRepository.isTrackReposted(trackId),
                                        repostCount = details.repostCount,
                                        favoriteCount = details.favoriteCount,
                                        commentCount = details.commentCount,
                                        playCount = details.playCount,
                                        artistId = details.user.id
                                    )
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // Ignore API fetch errors (e.g. offline)
                            }
                        }
                        if (!autoplayedTrackIds.contains(trackId)) {
                            recommendedOffset = 0
                            autoplayedTrackIds.clear()
                        }
                        fetchRecommendations(trackId)
                    }
                }

                if (
                    (state.status == PlaybackStatus.PAUSED || state.status == PlaybackStatus.STOPPED) &&
                    lastStatus != state.status
                ) {
                    shouldPersistSession = true
                }
                if (lastShuffle != null && lastShuffle != state.isShuffleModeEnabled) {
                    shouldPersistSession = true
                }
                if (lastRepeat != null && lastRepeat != state.repeatMode) {
                    shouldPersistSession = true
                }
                lastStatus = state.status
                lastShuffle = state.isShuffleModeEnabled
                lastRepeat = state.repeatMode

                if (shouldPersistSession) {
                    persistPlaybackSession(force = true)
                }

                if (state.status == PlaybackStatus.STOPPED) {
                    val playlist = musicPlayer.currentPlaylist.value
                    val lastTrackInPlaylist = playlist.lastOrNull()
                    val shouldTriggerAutoplay = _isAutoplayEnabled.value &&
                        state.repeatMode != RepeatMode.ALL &&
                        playlist.isNotEmpty() &&
                        (state.isShuffleModeEnabled || lastTrackInPlaylist?.id == lastPlayedTrackId)
                    if (shouldTriggerAutoplay) {
                        playNextAutoplaySong()
                    }
                }
            }
        }

        if (localDb != null) {
            viewModelScope.launch {
                musicPlayer.playbackPosition.collect {
                    if (musicPlayer.playbackState.value.status == PlaybackStatus.PLAYING) {
                        persistPlaybackSession(force = false)
                    }
                }
            }
        }
    }

    private suspend fun restorePlaybackSessionIfIdle() {
        val db = localDb ?: return
        try {
            val session = withContext(ioDispatcher) {
                db.getPlaybackSession()
            }
            if (session != null) {
                val persistedQueue = decodePersistedQueue(session.queueJson)
                val currentPlayback = musicPlayer.playbackState.value
                val isNothingPlaying = currentPlayback.status == PlaybackStatus.IDLE &&
                    currentPlayback.currentMedia == null &&
                    musicPlayer.currentPlaylist.value.isEmpty()
                if (persistedQueue.isNotEmpty() && isNothingPlaying) {
                    val safeIndex = session.currentIndex.toInt().coerceIn(0, persistedQueue.lastIndex)
                    val targetTrack = persistedQueue[safeIndex]
                    val items = persistedQueue.map { it.toPlaylistItem() }
                    val repeatMode = RepeatMode.entries.firstOrNull { it.name == session.repeatMode } ?: RepeatMode.NONE
                    val restoredSpeed = session.playbackSpeed.toFloat().coerceIn(0.5f, 2.0f)

                    musicPlayer.setShuffleModeEnabled(session.isShuffleEnabled)
                    musicPlayer.setRepeatMode(repeatMode)
                    if (!userChangedSpeed) {
                        _playbackSpeed.value = restoredSpeed
                        musicPlayer.setPlaybackSpeed(restoredSpeed)
                    }
                    musicPlayer.loadMedia(targetTrack.id, items)
                    if (session.positionMs > 0L) {
                        musicPlayer.seekTo(session.positionMs)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Ignore corrupted or unavailable session state
        } finally {
            sessionRestoreAttempted = true
        }
    }

    private fun persistPlaybackSession(force: Boolean = false) {
        val db = localDb ?: return
        if (!sessionRestoreAttempted) return
        val now = getCurrentTimeMs()
        if (!force && now - lastSessionPersistTimeMs < SESSION_PERSIST_INTERVAL_MS) return

        val playlist = musicPlayer.currentPlaylist.value
        if (playlist.isEmpty()) return

        val playbackState = musicPlayer.playbackState.value
        val currentMediaId = playbackState.currentMedia?.id
        val currentIndex = if (currentMediaId != null) {
            playlist.indexOfFirst { it.id == currentMediaId }.coerceAtLeast(0)
        } else {
            0
        }
        val positionMs = musicPlayer.playbackPosition.value.coerceAtLeast(0L)
        val isShuffle = playbackState.isShuffleModeEnabled
        val repeatMode = playbackState.repeatMode.name
        val speed = _playbackSpeed.value.toDouble()
        val persistedItems = playlist.take(MAX_PERSISTED_QUEUE_SIZE).map { it.toPersistedQueueItem() }

        lastSessionPersistTimeMs = now
        persistSessionJob?.cancel()
        persistSessionJob = viewModelScope.launch(ioDispatcher) {
            try {
                val queueJson = encodePersistedQueue(persistedItems)
                db.savePlaybackSession(
                    queueJson = queueJson,
                    currentIndex = currentIndex.toLong(),
                    positionMs = positionMs,
                    isShuffleEnabled = isShuffle,
                    repeatMode = repeatMode,
                    playbackSpeed = speed,
                    updatedAt = now,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort session persistence
            }
        }
    }

    private fun fetchRecommendations(currentTrackId: String) {
        recommendationsJob?.cancel()
        val generation = ++recommendationsGeneration
        recommendationsJob = viewModelScope.launch {
            try {
                kotlinx.coroutines.delay(500)
                val session = authRepository.sessionState.value
                val currentPlaylistIds = musicPlayer.currentPlaylist.value.map { it.id }.toSet()
                
                val recommendedTracks = if (session is SessionState.Authenticated) {
                    feedRepository.getUserFeed(
                        userId = session.userProfile.userId ?: "",
                        limit = 30,
                        offset = recommendedOffset,
                        tracksOnly = true
                    )
                } else {
                    playlistRepository.getTracks(
                        limit = 100,
                        category = "",
                        timeRange = "week"
                    ).map { PlaylistItem(it._data, it.isFavorite, it.isReposted) }
                     .drop(recommendedOffset % 100)
                }
                
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (generation != recommendationsGeneration || authRepository.sessionState.value != session) return@launch
                var filteredTracks = recommendedTracks.filter { 
                    it.id != currentTrackId && !currentPlaylistIds.contains(it.id) 
                }.take(10)
                
                if (filteredTracks.isEmpty() && recommendedOffset > 0) {
                    recommendedOffset = 0
                    val retryTracks = if (session is SessionState.Authenticated) {
                        feedRepository.getUserFeed(
                            userId = session.userProfile.userId ?: "",
                            limit = 30,
                            offset = 0,
                            tracksOnly = true
                        )
                    } else {
                        playlistRepository.getTracks(
                            limit = 100,
                            category = "",
                            timeRange = "week"
                        ).map { PlaylistItem(it._data, it.isFavorite, it.isReposted) }
                    }
                    filteredTracks = retryTracks.filter { 
                        it.id != currentTrackId && !currentPlaylistIds.contains(it.id) 
                    }.take(10)
                }
                
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (generation != recommendationsGeneration || authRepository.sessionState.value != session) return@launch
                _recommendedSongs.value = filteredTracks
                if (playNextWhenRecommendationsLoaded && filteredTracks.isNotEmpty()) {
                    playNextWhenRecommendationsLoaded = false
                    playNextAutoplaySong()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ignore or log error
            }
        }
    }

    private fun playNextAutoplaySong() {
        val tracks = _recommendedSongs.value
        if (tracks.isNotEmpty()) {
            autoplayedTrackIds.addAll(tracks.map { it.id })
            musicPlayer.addTracksToQueue(tracks)
            musicPlayer.playMedia(tracks.first().id)
            _recommendedSongs.value = emptyList()
            recommendedOffset += 10
            fetchRecommendations(tracks.first().id)
        } else {
            playNextWhenRecommendationsLoaded = true
        }
    }

    private val _addPlaylistList = MutableStateFlow(emptyList<AddPlaylist>())
    val addPlaylistList: StateFlow<List<AddPlaylist>> = _addPlaylistList.asStateFlow()

    private val _showConnectPrompt = MutableStateFlow(false)

    val playerUiState: StateFlow<PlayerUiState> = combine(
        _addPlaylistList,
        musicPlayer.playbackState.map { state ->
            state.copy(currentPosition = 0)
        }.distinctUntilChanged(),
        _showConnectPrompt,
        combine(_isAutoplayEnabled, _playbackSpeed) { autoplay, speed -> autoplay to speed },
        _recommendedSongs
    ) { addPlaylists, playbackState, showConnectPrompt, (autoplayEnabled, playbackSpeed), recommended ->
        PlayerUiState(
            addPlaylistList = addPlaylists,
            playbackState = playbackState,
            showConnectPrompt = showConnectPrompt,
            isAutoplayEnabled = autoplayEnabled,
            recommendedSongs = recommended,
            playbackSpeed = playbackSpeed,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PlayerUiState()
    )

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        userChangedSpeed = true
        _playbackSpeed.value = clamped
        musicPlayer.setPlaybackSpeed(clamped)
        viewModelScope.launch(ioDispatcher) {
            settingsRepository.updatePlaybackSpeed(clamped)
        }
        persistPlaybackSession(force = true)
    }

    fun skipBy(deltaMs: Long) {
        musicPlayer.skipBy(deltaMs)
    }

    fun onAction(action: PlayerAction) {
        when (action) {
            is PlayerAction.ToggleFavorite -> {
                saveSongToFavorites(
                    action.songId,
                    action.title,
                    action.user,
                    action.songIcon,
                    action.isFavorite
                )
            }
            is PlayerAction.ToggleRepost -> {
                toggleRepost(action.songId, action.isRepost)
            }
            PlayerAction.DismissConnectPrompt -> {
                _showConnectPrompt.value = false
            }
            is PlayerAction.CreatePlaylist -> {
                savePlaylist(action.name, action.description, action.isRemote, action.isPrivate)
            }
            is PlayerAction.AddSongToPlaylist -> {
                updatePlaylistSongs(action.playlistTitle, action.playlistDescription, action.songs)
            }
            PlayerAction.LoadPlaylists -> {
                loadAddPlaylists()
            }
            PlayerAction.SkipNext -> {
                val playbackState = musicPlayer.playbackState.value
                val playlist = musicPlayer.currentPlaylist.value
                val currentMedia = playbackState.currentMedia
                val currentIndex = playlist.indexOfFirst { it.id == currentMedia?.id }
                val isAtNaturalEnd = currentIndex >= 0 && currentIndex == playlist.size - 1
                val shouldAutoplay = _isAutoplayEnabled.value &&
                    isAtNaturalEnd &&
                    !playbackState.isShuffleModeEnabled &&
                    playbackState.repeatMode != RepeatMode.ALL
                if (shouldAutoplay) {
                    playNextAutoplaySong()
                } else {
                    musicPlayer.skipToNext()
                }
            }
            PlayerAction.SkipPrevious -> {
                musicPlayer.skipToPrevious()
            }
            is PlayerAction.ToggleAutoplay -> {
                // Update playback behavior immediately. Persistence should not
                // create a window where the UI says autoplay is enabled but an
                // ending queue still observes the previous database value.
                userToggledAutoplay = true
                _isAutoplayEnabled.value = action.enabled
                viewModelScope.launch(ioDispatcher) {
                    settingsRepository.updateAutoplayEnabled(action.enabled)
                }
            }
            is PlayerAction.PlayRecommendedTrack -> {
                val tracks = _recommendedSongs.value
                val index = tracks.indexOfFirst { it.id == action.songId }
                if (index != -1) {
                    musicPlayer.updatePlaylist(tracks)
                    _recommendedSongs.value = emptyList()
                    autoplayedTrackIds.clear()
                    autoplayedTrackIds.addAll(tracks.map { it.id })
                    recommendedOffset += 10
                    musicPlayer.playMedia(action.songId)
                    fetchRecommendations(action.songId)
                }
            }
            is PlayerAction.SetPlaybackSpeed -> {
                setPlaybackSpeed(action.speed)
            }
            is PlayerAction.SkipBy -> {
                skipBy(action.deltaMs)
            }
            else -> Unit
        }
    }

    fun loadAddPlaylists() {
        viewModelScope.launch {
            _addPlaylistList.value = libraryRepository.getAddPlaylist()
        }
    }

    fun saveSongToFavorites(
        id: String, title: String, user: UserModel, songIcon: SongIconList, isFavorite: Boolean
    ) {
        viewModelScope.launch {
            favoritesRepository.saveSongToFavorites(id, title, user, songIcon, "Favorite", isFavorite)
            musicPlayer.refreshMetadata()
        }
    }

    fun savePlaylist(name: String, description: String?, isRemote: Boolean, isPrivate: Boolean) {
        viewModelScope.launch {
            libraryRepository.savePlaylist(name, description, isRemote, isPrivate)
            if (isRemote) {
                syncRepository.enqueuePlaylistCreateTask(name, description, isPrivate)
            }
            loadAddPlaylists()
        }
    }

    fun updatePlaylistSongs(title: String, description: String?, songs: List<String>) {
        viewModelScope.launch {
            libraryRepository.updatePlaylistSongs(title, description, songs)
            loadAddPlaylists()
        }
    }

    fun toggleRepost(songId: String, isRepost: Boolean) {
        if (authRepository.sessionState.value !is SessionState.Authenticated) {
            if (authRepository.sessionState.value is SessionState.Guest) {
                _showConnectPrompt.value = true
            }
            return
        }

        val currentMedia = musicPlayer.playbackState.value.currentMedia
        val existingOperation = repostOperations[songId]
        val operation = existingOperation ?: RepostOperation(
            desiredState = isRepost,
            confirmedState = currentMedia?.isReposted ?: !isRepost,
            confirmedCount = currentMedia?.repostCount ?: 0,
        ).also { repostOperations[songId] = it }
        operation.desiredState = isRepost

        val optimisticRepostCount = currentMedia?.let { media ->
            if (media.isReposted == isRepost) {
                media.repostCount
            } else {
                (media.repostCount + if (isRepost) 1 else -1).coerceAtLeast(0)
            }
        } ?: operation.confirmedCount

        currentMedia?.takeIf { it.id == songId }?.let {
            musicPlayer.updateCurrentTrackRepostState(
                songId = songId,
                isReposted = isRepost,
                repostCount = optimisticRepostCount,
            )
        }

        // An existing worker will observe desiredState after its current request
        // finishes and perform the next operation if the user tapped again.
        if (existingOperation != null) return

        viewModelScope.launch {
            try {
                while (true) {
                    val activeOperation = repostOperations[songId] ?: break
                    val requestedState = activeOperation.desiredState

                    if (requestedState != activeOperation.confirmedState) {
                        val success = if (requestedState) {
                            playlistRepository.repostTrack(songId)
                        } else {
                            playlistRepository.unrepostTrack(songId)
                        }

                        if (success) {
                            activeOperation.confirmedCount = (
                                activeOperation.confirmedCount + if (requestedState) 1 else -1
                            ).coerceAtLeast(0)
                            activeOperation.confirmedState = requestedState
                        } else if (activeOperation.desiredState == requestedState) {
                            // No newer tap superseded the failed request, so return
                            // the visible control to the last server-confirmed state.
                            updateVisibleRepostState(songId, activeOperation)
                            break
                        }
                    }

                    if (activeOperation.desiredState == activeOperation.confirmedState) {
                        syncRepostStateToQueue(songId, activeOperation)
                        break
                    }
                }
            } finally {
                repostOperations.remove(songId)
            }
        }
    }

    private fun updateVisibleRepostState(songId: String, operation: RepostOperation) {
        musicPlayer.updateCurrentTrackRepostState(
            songId = songId,
            isReposted = operation.confirmedState,
            repostCount = operation.confirmedCount,
        )
    }

    private fun syncRepostStateToQueue(songId: String, operation: RepostOperation) {
        val media = musicPlayer.playbackState.value.currentMedia
        if (media?.id == songId) {
            musicPlayer.updateTrackMetadata(
                songId = songId,
                isReposted = operation.confirmedState,
                repostCount = operation.confirmedCount,
                favoriteCount = media.favoriteCount,
                commentCount = media.commentCount,
                playCount = media.playCount,
                artistId = media.artistId,
            )
        }
    }

    private companion object {
        const val SESSION_PERSIST_INTERVAL_MS = 5_000L
        const val MAX_PERSISTED_QUEUE_SIZE = 200
    }
}
