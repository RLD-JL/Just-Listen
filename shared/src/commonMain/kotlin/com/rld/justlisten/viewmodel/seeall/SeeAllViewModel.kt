package com.rld.justlisten.viewmodel.seeall

import androidx.lifecycle.viewModelScope
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.PlaylistRepository
import com.rld.justlisten.navigation.Route
import com.rld.justlisten.viewmodel.BaseScreenViewModel
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.viewmodel.screens.playlist.TimeRange
import com.rld.justlisten.viewmodel.screens.search.TrackItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SeeAllViewModel(
    private val playlistRepository: PlaylistRepository,
    private val favoritesRepository: FavoritesRepository,
) : BaseScreenViewModel() {

    private val _seeAllState = MutableStateFlow(SeeAllState(isLoading = true))
    val seeAllState: StateFlow<SeeAllState> = _seeAllState.asStateFlow()

    private var fetchJob: Job? = null
    private var nextOffset: Int = 0

    init {
        viewModelScope.launch {
            favoritesRepository.getFavoritePlaylistFlow().collect { favoriteList ->
                val favoriteIds = favoriteList.map { it.id }.toSet()
                _seeAllState.update { state ->
                    val updated = state.items.map { item ->
                        when (item) {
                            is PlaylistItem -> item.copy(isFavorite = favoriteIds.contains(item.id))
                            is TrackItem -> item.copy(isFavorite = favoriteIds.contains(item.id))
                            else -> item
                        }
                    }
                    state.copy(items = updated)
                }
            }
        }
    }

    fun load(args: Route.SeeAll) {
        val timeRange = try { TimeRange.valueOf(args.selectedTimeRange) } catch (_: Exception) { TimeRange.WEEK }
        if (_seeAllState.value.title == args.categoryName && _seeAllState.value.items.isNotEmpty()) {
            return
        }
        fetchJob?.cancel()
        nextOffset = 0
        _seeAllState.update {
            it.copy(
                isLoading = true,
                isRefreshing = false,
                title = args.categoryName,
                playlistEnum = args.playlistEnum,
                queryPlaylist = args.queryPlaylist,
                selectedTimeRange = timeRange,
                items = emptyList(),
                lastItemReached = false
            )
        }
        fetchPage(pageOffset = 0, replaceExisting = true)
    }

    fun refresh() {
        val currentState = _seeAllState.value
        if (currentState.playlistEnum.isBlank()) return
        fetchJob?.cancel()
        nextOffset = 0
        _seeAllState.update { it.copy(isRefreshing = true, lastItemReached = false) }
        fetchPage(pageOffset = 0, replaceExisting = true)
    }

    fun loadMore() {
        val currentState = _seeAllState.value
        if (fetchJob?.isActive == true || currentState.isLoading || currentState.isRefreshing || currentState.lastItemReached) {
            return
        }
        fetchPage(pageOffset = nextOffset, replaceExisting = false)
    }

    fun fetchItems(offset: Int) {
        loadMore()
    }

    private fun fetchPage(pageOffset: Int, replaceExisting: Boolean) {
        fetchJob?.cancel()
        _seeAllState.update { it.copy(isLoading = !replaceExisting || it.items.isEmpty()) }
        val currentState = _seeAllState.value
        fetchJob = viewModelScope.launch {
            try {
                val playListEnum = PlayListEnum.valueOf(currentState.playlistEnum)
                val items = playlistRepository.getPlaylist(
                    index = PAGE_SIZE,
                    playListEnum = playListEnum,
                    queryPlaylist = currentState.queryPlaylist,
                    offset = pageOffset
                )

                val favoriteList = favoritesRepository.getFavoritePlaylist()
                val favoriteIds = favoriteList.map { it.id }.toSet()
                val mappedItems = items.map { item ->
                    item.copy(isFavorite = favoriteIds.contains(item.id))
                }

                nextOffset = pageOffset + PAGE_SIZE

                _seeAllState.update { state ->
                    if (replaceExisting) {
                        val uniqueInitial = mappedItems.distinctBy { it.id }
                        state.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isHeaderLoading = false,
                            items = uniqueInitial,
                            lastItemReached = uniqueInitial.isEmpty()
                        )
                    } else {
                        val existingIds = state.items.mapTo(HashSet()) { it.id }
                        val uniqueNew = mappedItems.filter { existingIds.add(it.id) }
                        state.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isHeaderLoading = false,
                            items = state.items + uniqueNew,
                            lastItemReached = mappedItems.isEmpty() || uniqueNew.isEmpty()
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _seeAllState.update {
                    it.copy(isLoading = false, isRefreshing = false, isHeaderLoading = false)
                }
            }
        }
    }

    fun onPlaylistClicked(
        playlistId: String,
        playlistIcon: String,
        playlistCreatedBy: String,
        playlistTitle: String,
    ) {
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

    fun popBack() {
        popBackStack()
    }

    fun onArtistClicked(artistId: String, artistName: String) {
        if (artistId.isNotBlank()) {
            navigate(Route.ArtistProfile(artistId, artistName))
        }
    }

    private companion object {
        const val PAGE_SIZE = 20
    }
}
