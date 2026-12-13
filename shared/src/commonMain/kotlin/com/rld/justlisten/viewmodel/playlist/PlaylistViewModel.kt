package com.rld.justlisten.viewmodel.playlist

import androidx.lifecycle.viewModelScope
import com.rld.justlisten.datalayer.repositories.PlaylistRepository
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.utils.Constants.list
import com.rld.justlisten.navigation.Route
import com.rld.justlisten.viewmodel.BaseScreenViewModel
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistState
import com.rld.justlisten.viewmodel.screens.playlist.TimeRange
import com.rld.justlisten.viewmodel.screens.playlist.TracksCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

class PlaylistViewModel(
    private val playlistRepository: PlaylistRepository,
    private val favoritesRepository: FavoritesRepository,
    private val authRepository: AuthRepository,
) : BaseScreenViewModel() {

    private val _playlistState = MutableStateFlow(PlaylistState(isLoading = true))
    val playlistState: StateFlow<PlaylistState> = _playlistState.asStateFlow()

    private var refreshJob: Job? = null
    private var tracksJob: Job? = null
    private val fetchPlaylistJobs = mutableMapOf<PlayListEnum, Job>()

    var currentPlaylistId: String = ""

    init {
        refreshScreen()
        viewModelScope.launch {
            authRepository.sessionState.collect { session ->
                _playlistState.update { it.copy(sessionState = session) }
            }
        }
        viewModelScope.launch {
            favoritesRepository.getFavoritePlaylistFlow().collect { favoriteList ->
                val favoriteIds = favoriteList.map { it.id }.toSet()
                _playlistState.update { state ->
                    val updatedTracks = state.tracksList.map { item ->
                        item.copy(isFavorite = favoriteIds.contains(item.id))
                    }
                    val updatedPlaylistItems = state.playlistItems.map { item ->
                        item.copy(isFavorite = favoriteIds.contains(item.id))
                    }
                    val updatedRemix = state.remixPlaylist.map { item ->
                        item.copy(isFavorite = favoriteIds.contains(item.id))
                    }
                    val updatedHot = state.hotPlaylist.map { item ->
                        item.copy(isFavorite = favoriteIds.contains(item.id))
                    }
                    state.copy(
                        tracksList = updatedTracks,
                        playlistItems = updatedPlaylistItems,
                        remixPlaylist = updatedRemix,
                        hotPlaylist = updatedHot
                    )
                }
            }
        }
    }

    fun refreshScreen() {
        getNewTracks(TracksCategory.ALL, TimeRange.WEEK)
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _playlistState.update { it.copy(isLoading = true) }
            val queryIndex = Random.nextInt(0, list.size)
            val queryIndex2 = Random.nextInt(0, list.size).let {
                if (it == queryIndex) if (it > 0) it - 1 else it + 1 else it
            }
            try {
                val (topItems, remixItems, hotItems) = coroutineScope {
                    val top = async { playlistRepository.getPlaylist(20, PlayListEnum.TOP_PLAYLIST) }
                    val remix = async {
                        playlistRepository.getPlaylist(20, PlayListEnum.REMIX, queryPlaylist = list[queryIndex])
                    }
                    val hot = async {
                        playlistRepository.getPlaylist(20, PlayListEnum.HOT, queryPlaylist = list[queryIndex2])
                    }
                    Triple(top.await().shuffled(), remix.await().shuffled(), hot.await().shuffled())
                }
                _playlistState.update {
                    it.copy(
                        remixPlaylist = remixItems,
                        isLoading = false,
                        queryIndex = queryIndex,
                        queryIndex2 = queryIndex2,
                        playlistItems = topItems,
                        hotPlaylist = hotItems,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _playlistState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun fetchPlaylist(index: Int, playlistEnum: PlayListEnum, queryPlaylist: String = "Rock") {
        fetchPlaylistJobs[playlistEnum]?.cancel()
        fetchPlaylistJobs[playlistEnum] = viewModelScope.launch {
            try {
                val items = when (playlistEnum) {
                    PlayListEnum.TOP_PLAYLIST -> playlistRepository.getPlaylist(index, playlistEnum)
                    PlayListEnum.REMIX, PlayListEnum.HOT ->
                        playlistRepository.getPlaylist(index, playlistEnum, queryPlaylist = queryPlaylist)
                    else -> return@launch
                }
                _playlistState.update { state ->
                    when (playlistEnum) {
                        PlayListEnum.TOP_PLAYLIST -> {
                            if (items.size == state.playlistItems.size) {
                                state.copy(lastFetchPlaylist = true)
                            } else {
                                state.copy(playlistItems = items)
                            }
                        }
                        PlayListEnum.REMIX -> {
                            if (items.size == state.remixPlaylist.size) {
                                state.copy(lastFetchRemix = true)
                            } else {
                                state.copy(remixPlaylist = items)
                            }
                        }
                        PlayListEnum.HOT -> {
                            if (items.size == state.hotPlaylist.size) {
                                state.copy(lastFetchHot = true)
                            } else {
                                state.copy(hotPlaylist = items)
                            }
                        }
                        else -> state
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep existing playlist state on fetch failure
            }
        }
    }

    fun getNewTracks(category: TracksCategory, timeRange: TimeRange) {
        tracksJob?.cancel()
        tracksJob = viewModelScope.launch {
            _playlistState.update { it.copy(tracksLoading = true, selectedCategory = category, selectedTimeRange = timeRange) }
            try {
                val time = when (timeRange) {
                    TimeRange.ALLTIME -> "allTime"
                    TimeRange.MONTH -> TimeRange.MONTH.value.lowercase()
                    TimeRange.WEEK -> TimeRange.WEEK.value.lowercase()
                }
                val searchCategory = if (category == TracksCategory.ALL) "All" else if (category == TracksCategory.RAP) "Hip-Hop/Rap" else category.value
                val tracks = playlistRepository.getTracks(18, searchCategory, time)
                _playlistState.update { it.copy(tracksList = tracks, tracksLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _playlistState.update { it.copy(tracksLoading = false) }
            }
        }
    }

    fun onPlaylistClicked(
        playlistId: String,
        playlistIcon: String,
        playlistCreatedBy: String,
        playlistTitle: String,
    ) {
        currentPlaylistId = playlistId
        navigate(
            Route.PlaylistDetail(
                playlistId = playlistId,
                playlistIcon = playlistIcon,
                playlistTitle = playlistTitle,
                playlistCreatedBy = playlistCreatedBy,
                playlistEnum = "CURRENT_PLAYLIST",
            ),
        )
    }

    fun onSearchClicked() {
        navigate(Route.Search)
    }

    fun onSeeAllClicked(categoryName: String, playlistEnum: PlayListEnum, queryPlaylist: String) {
        navigate(
            Route.SeeAll(
                categoryName = categoryName,
                playlistEnum = playlistEnum.name,
                queryPlaylist = queryPlaylist
            )
        )
    }

    fun onSeeAllTracksClicked(categoryName: String, queryPlaylist: String, selectedTimeRange: TimeRange) {
        navigate(
            Route.Feed(
                category = queryPlaylist,
                timeRange = selectedTimeRange.name
            )
        )
    }

    fun onArtistClicked(artistId: String, artistName: String) {
        if (artistId.isNotBlank()) {
            navigate(Route.ArtistProfile(artistId, artistName))
        }
    }
}
