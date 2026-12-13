package com.rld.justlisten.viewmodel.feed

import androidx.lifecycle.viewModelScope
import com.rld.justlisten.datalayer.repositories.FeedRepository
import com.rld.justlisten.datalayer.repositories.PlaylistRepository
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.repositories.SessionState
import com.rld.justlisten.viewmodel.BaseScreenViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.rld.justlisten.navigation.Route
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.viewmodel.screens.playlist.TimeRange
import com.rld.justlisten.viewmodel.screens.playlist.TracksCategory

class FeedViewModel(
    private val feedRepository: FeedRepository,
    private val playlistRepository: PlaylistRepository,
    private val favoritesRepository: FavoritesRepository,
    private val authRepository: AuthRepository
) : BaseScreenViewModel() {

    private val _feedState = MutableStateFlow(FeedState())
    val feedState: StateFlow<FeedState> = _feedState.asStateFlow()

    private var activeFeedJob: Job? = null
    private var loadMoreJob: Job? = null
    private var trendingOffset: Int = 0

    init {
        // Observe auth state to fetch or clear the feed
        viewModelScope.launch {
            authRepository.sessionState.collect { session ->
                when (session) {
                    is SessionState.Authenticated -> {
                        _feedState.update { it.copy(isGuest = false) }
                        refreshActiveTab()
                    }
                    is SessionState.Guest -> {
                        _feedState.update { it.copy(isGuest = true) }
                        refreshActiveTab()
                    }
                    is SessionState.Restoring -> {
                        _feedState.update { it.copy(isGuest = false) }
                    }
                }
            }
        }

        // Observe favorites to keep items in sync
        viewModelScope.launch {
            favoritesRepository.getFavoritePlaylistFlow().collect { favoriteList ->
                val favoriteIds = favoriteList.map { it.id }.toSet()
                _feedState.update { state ->
                    val updatedRaw = state.rawItems.map { item ->
                        val isFav = favoriteIds.contains(item.id)
                        val favDiff = if (isFav != item.isFavorite) {
                            if (isFav) 1 else -1
                        } else 0
                        item.copy(
                            isFavorite = isFav,
                            favoriteCount = (item.favoriteCount + favDiff).coerceAtLeast(0)
                        )
                    }
                    val updatedItems = state.items.map { item ->
                        val isFav = favoriteIds.contains(item.id)
                        val favDiff = if (isFav != item.isFavorite) {
                            if (isFav) 1 else -1
                        } else 0
                        item.copy(
                            isFavorite = isFav,
                            favoriteCount = (item.favoriteCount + favDiff).coerceAtLeast(0)
                        )
                    }
                    state.copy(rawItems = updatedRaw, items = updatedItems)
                }
            }
        }

        // Observe reposts to keep items in sync
        viewModelScope.launch {
            playlistRepository.repostedTrackIdsFlow.collect { repostedIds ->
                _feedState.update { state ->
                    val updatedRaw = state.rawItems.map { item ->
                        val isRep = repostedIds.contains(item.id)
                        val repDiff = if (isRep != item.isReposted) {
                            if (isRep) 1 else -1
                        } else 0
                        item.copy(
                            isReposted = isRep,
                            repostCount = (item.repostCount + repDiff).coerceAtLeast(0)
                        )
                    }
                    val updatedItems = state.items.map { item ->
                        val isRep = repostedIds.contains(item.id)
                        val repDiff = if (isRep != item.isReposted) {
                            if (isRep) 1 else -1
                        } else 0
                        item.copy(
                            isReposted = isRep,
                            repostCount = (item.repostCount + repDiff).coerceAtLeast(0)
                        )
                    }
                    state.copy(rawItems = updatedRaw, items = updatedItems)
                }
            }
        }
    }

    private fun filterFeedItems(items: List<PlaylistItem>, format: FeedFormat): List<PlaylistItem> {
        return when (format) {
            FeedFormat.ALL -> items
            FeedFormat.TRACKS -> items.filter { !it._data.isPlaylist }
            FeedFormat.PLAYLISTS -> items.filter { it._data.isPlaylist && !it._data.isAlbum }
            FeedFormat.ALBUMS -> items.filter { it._data.isPlaylist && it._data.isAlbum }
        }
    }

    fun fetchFeed(userId: String) {
        activeFeedJob?.cancel()
        loadMoreJob?.cancel()
        activeFeedJob = viewModelScope.launch {
            _feedState.update { it.copy(isLoading = true, lastItemReached = false, items = emptyList(), rawItems = emptyList()) }
            try {
                val currentState = _feedState.value
                val tracksOnly = if (currentState.personalFormat == FeedFormat.TRACKS) true else null
                val feedItems = feedRepository.getUserFeed(
                    userId = userId,
                    limit = 20,
                    offset = 0,
                    filter = currentState.personalFilter.value,
                    tracksOnly = tracksOnly
                )
                val filteredItems = filterFeedItems(feedItems, currentState.personalFormat)
                _feedState.update { 
                    it.copy(
                        rawItems = feedItems,
                        items = filteredItems,
                        isLoading = false,
                        isRefreshing = false,
                        lastItemReached = feedItems.size < 20
                    ) 
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _feedState.update { it.copy(isLoading = false, isRefreshing = false) }
            }
        }
    }

    private fun resolveTrendingGenre(category: TracksCategory): String = when (category) {
        TracksCategory.ALL -> ""
        TracksCategory.RAP -> "Hip-Hop/Rap"
        else -> category.value
    }

    private fun resolveTrendingTime(timeRange: TimeRange): String = when (timeRange) {
        TimeRange.ALLTIME -> "allTime"
        TimeRange.MONTH -> "month"
        TimeRange.WEEK -> "week"
    }

    fun fetchTrending(category: TracksCategory, timeRange: TimeRange) {
        activeFeedJob?.cancel()
        loadMoreJob?.cancel()
        trendingOffset = 0
        activeFeedJob = viewModelScope.launch {
            _feedState.update { it.copy(isLoading = true, lastItemReached = false, items = emptyList(), rawItems = emptyList()) }
            try {
                val genre = resolveTrendingGenre(category)
                val time = resolveTrendingTime(timeRange)
                val tracks = playlistRepository.getTracks(
                    limit = PAGE_SIZE,
                    category = genre,
                    timeRange = time,
                    offset = 0
                )
                trendingOffset = tracks.size
                val playlistItems = tracks
                    .distinctBy { it.id }
                    .map { track ->
                        PlaylistItem(_data = track._data, isFavorite = track.isFavorite, isReposted = track.isReposted)
                    }
                _feedState.update {
                    it.copy(
                        rawItems = playlistItems,
                        items = playlistItems,
                        isLoading = false,
                        isRefreshing = false,
                        lastItemReached = tracks.size < PAGE_SIZE
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _feedState.update { it.copy(isLoading = false, isRefreshing = false) }
            }
        }
    }

    fun selectTab(tab: FeedTab) {
        _feedState.update { it.copy(selectedTab = tab) }
        refreshActiveTab()
    }

    fun setPersonalFilter(filter: FeedFilter) {
        _feedState.update { it.copy(personalFilter = filter) }
        val session = authRepository.sessionState.value
        if (session is SessionState.Authenticated) {
            fetchFeed(session.userProfile.userId ?: "")
        }
    }

    fun setPersonalFormat(format: FeedFormat) {
        _feedState.update { it.copy(personalFormat = format) }
        val session = authRepository.sessionState.value
        if (session is SessionState.Authenticated) {
            fetchFeed(session.userProfile.userId ?: "")
        }
    }

    fun setTrendingCategory(category: TracksCategory) {
        _feedState.update { it.copy(trendingCategory = category) }
        fetchTrending(category, _feedState.value.trendingTimeRange)
    }

    fun setTrendingTimeRange(timeRange: TimeRange) {
        _feedState.update { it.copy(trendingTimeRange = timeRange) }
        fetchTrending(_feedState.value.trendingCategory, timeRange)
    }

    fun loadTrendingWithFilters(categoryName: String?, timeRangeName: String?) {
        val category = com.rld.justlisten.viewmodel.screens.playlist.getTrackCategory().firstOrNull { it.value == categoryName || it.name == categoryName } ?: TracksCategory.ALL
        val timeRange = com.rld.justlisten.viewmodel.screens.playlist.getTimeRange().firstOrNull { it.value == timeRangeName || it.name == timeRangeName } ?: TimeRange.WEEK
        
        _feedState.update {
            it.copy(
                selectedTab = FeedTab.TRENDING,
                trendingCategory = category,
                trendingTimeRange = timeRange
            )
        }
        fetchTrending(category, timeRange)
    }

    fun refreshActiveTab() {
        val currentState = _feedState.value
        if (currentState.selectedTab == FeedTab.FOLLOWING) {
            val session = authRepository.sessionState.value
            if (session is SessionState.Authenticated) {
                fetchFeed(session.userProfile.userId ?: "")
            } else {
                _feedState.update { it.copy(isGuest = true, items = emptyList(), rawItems = emptyList(), isLoading = false) }
            }
        } else {
            fetchTrending(currentState.trendingCategory, currentState.trendingTimeRange)
        }
    }

    fun loadMore() {
        val currentState = _feedState.value
        if (loadMoreJob?.isActive == true || currentState.isLoading || currentState.lastItemReached) {
            return
        }
        if (currentState.selectedTab == FeedTab.TRENDING) {
            val category = currentState.trendingCategory
            val timeRange = currentState.trendingTimeRange
            val offsetToFetch = trendingOffset
            loadMoreJob = viewModelScope.launch {
                _feedState.update { it.copy(isLoading = true) }
                try {
                    val genre = resolveTrendingGenre(category)
                    val time = resolveTrendingTime(timeRange)
                    val newTracks = playlistRepository.getTracks(
                        limit = PAGE_SIZE,
                        category = genre,
                        timeRange = time,
                        offset = offsetToFetch
                    )
                    trendingOffset = offsetToFetch + newTracks.size
                    val newPlaylistItems = newTracks.map { track ->
                        PlaylistItem(_data = track._data, isFavorite = track.isFavorite, isReposted = track.isReposted)
                    }
                    _feedState.update { state ->
                        val existingIds = state.rawItems.mapTo(HashSet()) { it.id }
                        val uniqueNew = newPlaylistItems.filter { existingIds.add(it.id) }
                        val updated = state.rawItems + uniqueNew
                        state.copy(
                            rawItems = updated,
                            items = updated,
                            isLoading = false,
                            lastItemReached = newTracks.size < PAGE_SIZE || uniqueNew.isEmpty()
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _feedState.update { it.copy(isLoading = false) }
                }
            }
            return
        }
        val session = authRepository.sessionState.value
        if (session !is SessionState.Authenticated) {
            return
        }
        val userId = session.userProfile.userId ?: ""
        loadMoreJob = viewModelScope.launch {
            _feedState.update { it.copy(isLoading = true) }
            try {
                val currentOffset = currentState.rawItems.size
                val limit = PAGE_SIZE
                val tracksOnly = if (currentState.personalFormat == FeedFormat.TRACKS) true else null
                val newItems = feedRepository.getUserFeed(
                    userId = userId,
                    limit = limit,
                    offset = currentOffset,
                    filter = currentState.personalFilter.value,
                    tracksOnly = tracksOnly
                )
                _feedState.update { state ->
                    val updatedRaw = state.rawItems + newItems
                    val filteredItems = filterFeedItems(updatedRaw, state.personalFormat)
                    state.copy(
                        rawItems = updatedRaw,
                        items = filteredItems,
                        isLoading = false,
                        lastItemReached = newItems.size < limit
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _feedState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun onFavoritePressed(
        songId: String,
        title: String,
        user: com.rld.justlisten.datalayer.models.UserModel,
        songIcon: com.rld.justlisten.datalayer.models.SongIconList,
        isFavorite: Boolean
    ) {
        // Optimistically update counts and states instantly
        _feedState.update { state ->
            val updateItem = { item: PlaylistItem ->
                if (item.id == songId) {
                    val currentFavorite = item.isFavorite
                    if (currentFavorite != isFavorite) {
                        val diff = if (isFavorite) 1 else -1
                        val newCount = (item.favoriteCount + diff).coerceAtLeast(0)
                        item.copy(isFavorite = isFavorite, favoriteCount = newCount)
                    } else item
                } else item
            }
            val updatedRaw = state.rawItems.map(updateItem)
            val updatedItems = state.items.map(updateItem)
            state.copy(rawItems = updatedRaw, items = updatedItems)
        }

        viewModelScope.launch {
            favoritesRepository.saveSongToFavorites(songId, title, user, songIcon, "Favorite", isFavorite)
        }
    }

    fun onRepostPressed(itemId: String, isRepost: Boolean, isPlaylist: Boolean) {
        if (authRepository.sessionState.value is SessionState.Guest) {
            _feedState.update { it.copy(showConnectPrompt = true) }
            return
        }

        // Optimistically update counts and states instantly
        _feedState.update { state ->
            val updateItem = { item: PlaylistItem ->
                if (item.id == itemId) {
                    val currentRepost = item.isReposted
                    if (currentRepost != isRepost) {
                        val diff = if (isRepost) 1 else -1
                        val newCount = (item.repostCount + diff).coerceAtLeast(0)
                        item.copy(isReposted = isRepost, repostCount = newCount)
                    } else item
                } else item
            }
            val updatedRaw = state.rawItems.map(updateItem)
            val updatedItems = state.items.map(updateItem)
            state.copy(rawItems = updatedRaw, items = updatedItems)
        }

        viewModelScope.launch {
            val success = if (isPlaylist) {
                if (isRepost) {
                    playlistRepository.repostPlaylist(itemId)
                } else {
                    playlistRepository.unrepostPlaylist(itemId)
                }
            } else {
                if (isRepost) {
                    playlistRepository.repostTrack(itemId)
                } else {
                    playlistRepository.unrepostTrack(itemId)
                }
            }

            if (!success) {
                // Revert optimistic update on failure
                _feedState.update { state ->
                    val updateItem = { item: PlaylistItem ->
                        if (item.id == itemId) {
                            val diff = if (isRepost) -1 else 1
                            val newCount = (item.repostCount + diff).coerceAtLeast(0)
                            item.copy(isReposted = !isRepost, repostCount = newCount)
                        } else item
                    }
                    val updatedRaw = state.rawItems.map(updateItem)
                    val updatedItems = state.items.map(updateItem)
                    state.copy(rawItems = updatedRaw, items = updatedItems)
                }
            }
        }
    }

    fun dismissConnectPrompt() {
        _feedState.update { it.copy(showConnectPrompt = false) }
    }

    fun refreshFeed() {
        _feedState.update { it.copy(isRefreshing = true) }
        refreshActiveTab()
    }

    fun onPlaylistClicked(playlistId: String, playlistIcon: String, createdBy: String, title: String) {
        navigate(
            Route.PlaylistDetail(
                playlistId = playlistId,
                playlistIcon = playlistIcon,
                playlistTitle = title,
                playlistCreatedBy = createdBy,
                playlistEnum = "CURRENT_PLAYLIST"
            )
        )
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
