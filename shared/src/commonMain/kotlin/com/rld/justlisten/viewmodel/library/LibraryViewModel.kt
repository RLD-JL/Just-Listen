package com.rld.justlisten.viewmodel.library

import androidx.lifecycle.viewModelScope
import com.rld.justlisten.datalayer.repositories.LibraryRepository
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.navigation.Route
import com.rld.justlisten.viewmodel.BaseScreenViewModel
import com.rld.justlisten.viewmodel.screens.library.LibraryState
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LibraryViewModel(
    private val libraryRepository: LibraryRepository,
    private val favoritesRepository: FavoritesRepository,
    private val authRepository: com.rld.justlisten.datalayer.repositories.AuthRepository,
    private val syncRepository: com.rld.justlisten.datalayer.repositories.SyncRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BaseScreenViewModel() {

    private val _libraryState = MutableStateFlow(LibraryState(isLoading = true))
    val libraryState: StateFlow<LibraryState> = _libraryState.asStateFlow()

    private var libraryLoadJob: Job? = null
    private var statsLoadJob: Job? = null
    private var loadMoreMostPlayedJob: Job? = null
    private var loadMoreRecentJob: Job? = null

    init {
        loadLibraryData()
        
        viewModelScope.launch {
            authRepository.sessionState.collect { session ->
                _libraryState.update { it.copy(sessionState = session) }
            }
        }
        
        viewModelScope.launch {
            favoritesRepository.getFavoritePlaylistFlow().collect { favoriteList ->
                val mapped = favoriteList.map { PlaylistItem(it, it.isFavorite) }
                _libraryState.update { it.copy(favoritePlaylistItems = mapped) }
            }
        }
        viewModelScope.launch {
            libraryRepository.getAddPlaylistFlow().collect { playlistList ->
                _libraryState.update { it.copy(playlistsCreated = playlistList) }
            }
        }
        var debounceJob: kotlinx.coroutines.Job? = null
        viewModelScope.launch {
            libraryRepository.getPlayHistoryFlow().collect {
                debounceJob?.cancel()
                debounceJob = launch {
                    kotlinx.coroutines.delay(2000L)
                    loadPlayHistoryAndStats()
                }
            }
        }
    }

    private suspend fun fetchPlayHistoryStats(): PlayHistoryData {
        val recent = libraryRepository.getRecentSongs(20).map { PlaylistItem(it, it.isFavorite) }
        val mostPlayed = libraryRepository.getMostPlayedSongsFromHistory(20, 0)
            .map { PlaylistItem(it, it.isFavorite) }
        val totalPlays = libraryRepository.getTotalPlays().toInt()
        val uniquePlays = libraryRepository.getUniquePlays().toInt()
        val totalDurationSeconds = libraryRepository.getTotalDurationPlayed()
        val hoursPlayed = ((totalDurationSeconds / 3600.0) * 10).toInt() / 10.0
        val topArtistGroup = libraryRepository.getTopArtistFromHistory()
        val topArtistName = topArtistGroup?.first?.username ?: ""
        val topArtistPlays = topArtistGroup?.second?.toInt() ?: 0
        val topArtistDurationSec = topArtistGroup?.third ?: 0L
        val topArtistHours = ((topArtistDurationSec / 3600.0) * 10).toInt() / 10.0
        val timeCapsule = libraryRepository.getTimeCapsuleSongs(20).map { PlaylistItem(it, it.isFavorite) }

        return PlayHistoryData(
            recent = recent,
            mostPlayed = mostPlayed,
            totalPlays = totalPlays,
            uniquePlays = uniquePlays,
            hoursPlayed = hoursPlayed,
            topArtistName = topArtistName,
            topArtistPlays = topArtistPlays,
            topArtistHours = topArtistHours,
            timeCapsule = timeCapsule
        )
    }

    private fun loadPlayHistoryAndStats() {
        statsLoadJob?.cancel()
        statsLoadJob = viewModelScope.launch {
            try {
                val data = withContext(ioDispatcher) { fetchPlayHistoryStats() }
                _libraryState.update {
                    it.copy(
                        recentSongsItems = data.recent,
                        mostPlayedSongs = data.mostPlayed,
                        totalPlays = data.totalPlays,
                        uniquePlays = data.uniquePlays,
                        hoursPlayed = data.hoursPlayed,
                        topArtistName = data.topArtistName,
                        topArtistPlays = data.topArtistPlays,
                        topArtistHours = data.topArtistHours,
                        timeCapsuleSongs = data.timeCapsule,
                        lastMostPlayedIndexReached = data.mostPlayed.size < 20
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun loadLibraryData() {
        libraryLoadJob?.cancel()
        libraryLoadJob = viewModelScope.launch {
            try {
                val data = withContext(ioDispatcher) {
                    val stats = fetchPlayHistoryStats()
                    val favorites = favoritesRepository.getFavoritePlaylist().map { PlaylistItem(it, it.isFavorite) }
                    val playlistsCreated = libraryRepository.getAddPlaylist()
                    LibraryData(
                        stats = stats,
                        favorites = favorites,
                        playlistsCreated = playlistsCreated,
                    )
                }

                _libraryState.update {
                    it.copy(
                        isLoading = false,
                        recentSongsItems = data.stats.recent,
                        favoritePlaylistItems = data.favorites,
                        mostPlayedSongs = data.stats.mostPlayed,
                        playlistsCreated = data.playlistsCreated,
                        timeCapsuleSongs = data.stats.timeCapsule,
                        totalPlays = data.stats.totalPlays,
                        uniquePlays = data.stats.uniquePlays,
                        hoursPlayed = data.stats.hoursPlayed,
                        topArtistName = data.stats.topArtistName,
                        topArtistPlays = data.stats.topArtistPlays,
                        topArtistHours = data.stats.topArtistHours,
                        lastMostPlayedIndexReached = data.stats.mostPlayed.size < 20
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _libraryState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun loadMoreMostPlayedSongs(currentCount: Int) {
        if (loadMoreMostPlayedJob?.isActive == true || _libraryState.value.lastMostPlayedIndexReached) return
        loadMoreMostPlayedJob = viewModelScope.launch {
            try {
                val morePlayed = withContext(ioDispatcher) {
                    libraryRepository.getMostPlayedSongsFromHistory(20, currentCount.toLong())
                        .map { PlaylistItem(it, it.isFavorite) }
                }
                if (morePlayed.isEmpty()) {
                    _libraryState.update { it.copy(lastMostPlayedIndexReached = true) }
                } else {
                    _libraryState.update { state ->
                        val combined = (state.mostPlayedSongs + morePlayed).distinctBy { it.id }
                        state.copy(
                            mostPlayedSongs = combined,
                            lastMostPlayedIndexReached = morePlayed.size < 20
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ignore pagination load errors
            }
        }
    }

    fun onFavoritePlaylistClicked(
        playlistId: String,
        playlistIcon: String,
        playlistTitle: String,
        playlistCreatedBy: String,
    ) {
        navigate(
            Route.PlaylistDetail(
                playlistId = playlistId,
                playlistIcon = playlistIcon,
                playlistTitle = playlistTitle,
                playlistCreatedBy = playlistCreatedBy,
                playlistEnum = "FAVORITE",
            ),
        )
    }

    fun onMostPlayedPlaylistClicked(
        playlistId: String,
        playlistIcon: String,
        playlistTitle: String,
        playlistCreatedBy: String,
    ) {
        navigate(
            Route.PlaylistDetail(
                playlistId = playlistId,
                playlistIcon = playlistIcon,
                playlistTitle = playlistTitle,
                playlistCreatedBy = playlistCreatedBy,
                playlistEnum = "MOST_PLAYED",
            ),
        )
    }

    fun onTimeCapsuleClicked() {
        navigate(
            Route.PlaylistDetail(
                playlistId = "TimeCapsule",
                playlistIcon = "",
                playlistTitle = "Time Capsule",
                playlistCreatedBy = "You",
                playlistEnum = "TIME_CAPSULE",
            ),
        )
    }

    fun onExploreMusicClicked() {
        navigate(Route.Playlist)
    }

    fun onMusicInsightsClicked() {
        navigate(Route.MusicInsights)
    }

    fun onArtistDashboardClicked() {
        navigate(Route.ArtistDashboard)
    }

    fun popBack() {
        popBackStack()
    }

    fun onAddPlaylistClicked() {
        navigate(Route.AddPlaylist())
    }

    fun onPlaylistCreatedClicked(
        title: String, 
        description: String?, 
        songs: List<String>, 
        isRemote: Boolean = false, 
        isPrivate: Boolean = false
    ) {
        viewModelScope.launch {
            val exists = _libraryState.value.playlistsCreated.any { it.playlistName == title }
            if (!exists) {
                libraryRepository.savePlaylist(title, description, isRemote, isPrivate)
                if (isRemote) {
                    syncRepository.enqueuePlaylistCreateTask(title, description, isPrivate)
                }
            }
            navigate(
                Route.PlaylistDetail(
                    playlistId = "",
                    playlistIcon = "",
                    playlistTitle = title,
                    playlistCreatedBy = if (isRemote) "ME (Audius)" else "ME",
                    playlistEnum = "CREATED_BY_USER",
                    songsList = songs
                ),
            )
        }
    }

    fun deletePlaylist(playlistName: String) {
        viewModelScope.launch {
            libraryRepository.deletePlaylist(playlistName)
            loadLibraryData()
        }
    }

    fun loadMoreRecentSongs(currentCount: Int) {
        if (loadMoreRecentJob?.isActive == true || _libraryState.value.lastIndexReached) return
        loadMoreRecentJob = viewModelScope.launch {
            try {
                val recent = withContext(ioDispatcher) {
                    libraryRepository.getRecentSongs((currentCount + 20).toLong())
                        .map { PlaylistItem(it, it.isFavorite) }
                }
                if (recent.size == _libraryState.value.recentSongsItems.size) {
                    _libraryState.update { it.copy(lastIndexReached = true) }
                } else {
                    _libraryState.update { it.copy(recentSongsItems = recent) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Ignore pagination load errors
            }
        }
    }

    fun onArtistClicked(artistId: String, artistName: String) {
        if (artistId.isNotBlank()) {
            navigate(Route.ArtistProfile(artistId, artistName))
        }
    }

    fun addTracksToPlaylist(
        playlistName: String,
        tracks: List<PlaylistItem>,
        createNewPlaylist: Boolean = false
    ) {
        val trimmedName = playlistName.trim()
        if (trimmedName.isBlank() || tracks.isEmpty()) return
        viewModelScope.launch {
            libraryRepository.saveTrackMetadata(tracks.map { it._data }, trimmedName)
            val existing = libraryRepository.getAddPlaylist()
                .firstOrNull { it.playlistName == trimmedName }
            val incomingIds = tracks.map { it.id }.distinct()
            if (existing != null && !createNewPlaylist) {
                val mergedSongs = (existing.songsList.orEmpty() + incomingIds).distinct()
                libraryRepository.updatePlaylistSongs(
                    playlistName = existing.playlistName,
                    playlistDescription = existing.playlistDescription,
                    songList = mergedSongs,
                    isRemote = existing.isRemote,
                    isPrivate = existing.isPrivate,
                    playlistId = existing.playlistId
                )
            } else {
                val mergedSongs = if (existing != null) {
                    (existing.songsList.orEmpty() + incomingIds).distinct()
                } else {
                    incomingIds
                }
                libraryRepository.updatePlaylistSongs(
                    playlistName = trimmedName,
                    playlistDescription = existing?.playlistDescription ?: "Local music playlist",
                    songList = mergedSongs,
                    isRemote = existing?.isRemote ?: false,
                    isPrivate = existing?.isPrivate ?: true,
                    playlistId = existing?.playlistId
                )
            }
        }
    }
}

private data class LibraryData(
    val stats: PlayHistoryData,
    val favorites: List<PlaylistItem>,
    val playlistsCreated: List<com.rld.justlisten.database.addplaylistscreen.AddPlaylist>,
)

private data class PlayHistoryData(
    val recent: List<PlaylistItem>,
    val mostPlayed: List<PlaylistItem>,
    val totalPlays: Int,
    val uniquePlays: Int,
    val hoursPlayed: Double,
    val topArtistName: String,
    val topArtistPlays: Int,
    val topArtistHours: Double,
    val timeCapsule: List<PlaylistItem>
)
