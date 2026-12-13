package com.rld.justlisten.viewmodel.seeall

import androidx.lifecycle.ViewModelStore
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.PlaylistRepository
import com.rld.justlisten.navigation.Route
import com.rld.justlisten.viewmodel.NavigationEvent
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.viewmodel.screens.playlist.TimeRange
import com.rld.justlisten.viewmodel.screens.search.TrackItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SeeAllViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var playlistRepo: FakeSeeAllPlaylistRepo
    private lateinit var favoritesRepo: FakeSeeAllFavoritesRepo
    private lateinit var viewModel: SeeAllViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        viewModelStore = ViewModelStore()
        playlistRepo = FakeSeeAllPlaylistRepo()
        favoritesRepo = FakeSeeAllFavoritesRepo()
        viewModel = SeeAllViewModel(playlistRepo, favoritesRepo)
        viewModelStore.put("seeAll", viewModel)
    }

    @AfterTest
    fun tearDown() {
        viewModelStore.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun loadFetchesInitialPageAndMarksFavoriteItems() = runTest(testDispatcher) {
        favoritesRepo.favorites.value = listOf(PlayListModel(id = "pl-2"))
        playlistRepo.responseByOffset[0] = (1..20).map { playlistItem("pl-$it") }

        viewModel.load(
            Route.SeeAll(
                categoryName = "Top Playlists",
                playlistEnum = "TOP_PLAYLIST",
                queryPlaylist = "",
                selectedTimeRange = "MONTH",
            )
        )
        advanceUntilIdle()

        val state = viewModel.seeAllState.value
        assertFalse(state.isLoading)
        assertEquals("Top Playlists", state.title)
        assertEquals(TimeRange.MONTH, state.selectedTimeRange)
        assertEquals(20, state.items.size)
        assertFalse(state.lastItemReached)
        assertTrue(state.items.first { it.id == "pl-2" }.isFavorite)
        assertFalse(state.items.first { it.id == "pl-1" }.isFavorite)

        // Calling load again for same already-loaded category does not refetch
        viewModel.load(
            Route.SeeAll(
                categoryName = "Top Playlists",
                playlistEnum = "TOP_PLAYLIST",
                queryPlaylist = "",
                selectedTimeRange = "MONTH",
            )
        )
        advanceUntilIdle()
        assertEquals(listOf(20 to 0), playlistRepo.requestedPages)
    }

    @Test
    fun paginationContinuesAcrossPartialAudiusPagesAndStopsOnEmptyOrDuplicatePage() = runTest(testDispatcher) {
        // Audius playlist search frequently returns 18-19 valid items per 20-item page
        playlistRepo.responseByOffset[0] = (1..19).map { playlistItem("pl-$it") }
        // Page 2 overlaps 1 item ("pl-19") and adds 17 new items
        playlistRepo.responseByOffset[20] = listOf(playlistItem("pl-19")) +
            (20..36).map { playlistItem("pl-$it") }
        // Page 3 returns empty -> truly reached end
        playlistRepo.responseByOffset[40] = emptyList()

        viewModel.load(Route.SeeAll("Hot Rock", "HOT", "Rock", "WEEK"))
        advanceUntilIdle()
        assertEquals(19, viewModel.seeAllState.value.items.size)
        assertFalse(viewModel.seeAllState.value.lastItemReached)

        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(36, viewModel.seeAllState.value.items.size)
        assertFalse(viewModel.seeAllState.value.lastItemReached)

        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(36, viewModel.seeAllState.value.items.size)
        assertTrue(viewModel.seeAllState.value.lastItemReached)
        assertEquals(listOf(20 to 0, 20 to 20, 20 to 40), playlistRepo.requestedPages)

        // Further loadMore after lastItemReached is a no-op
        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(3, playlistRepo.requestedPages.size)

        // Duplicate-only page also terminates cleanly
        playlistRepo.requestedPages.clear()
        playlistRepo.responseByOffset.clear()
        playlistRepo.responseByOffset[0] = (1..18).map { playlistItem("rem-$it") }
        playlistRepo.responseByOffset[20] = (1..18).map { playlistItem("rem-$it") }
        viewModel.load(Route.SeeAll("Remixes", "REMIX", "Rock", "WEEK"))
        advanceUntilIdle()
        assertFalse(viewModel.seeAllState.value.lastItemReached)

        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(18, viewModel.seeAllState.value.items.size)
        assertTrue(viewModel.seeAllState.value.lastItemReached)
    }

    @Test
    fun refreshResetsOffsetAndReplacesItems() = runTest(testDispatcher) {
        playlistRepo.responseByOffset[0] = (1..19).map { playlistItem("old-$it") }
        playlistRepo.responseByOffset[20] = (20..35).map { playlistItem("old-$it") }

        viewModel.load(Route.SeeAll("Top Playlists", "TOP_PLAYLIST", "", "WEEK"))
        advanceUntilIdle()
        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(35, viewModel.seeAllState.value.items.size)

        playlistRepo.responseByOffset[0] = (1..20).map { playlistItem("fresh-$it") }
        viewModel.refresh()
        advanceUntilIdle()

        assertFalse(viewModel.seeAllState.value.isRefreshing)
        assertEquals(20, viewModel.seeAllState.value.items.size)
        assertEquals("fresh-1", viewModel.seeAllState.value.items.first().id)
        assertFalse(viewModel.seeAllState.value.lastItemReached)
        assertEquals(0, playlistRepo.requestedPages.last().second)
    }

    @Test
    fun errorHandlingClearsLoadingOnInvalidEnumOrRepositoryFailure() = runTest(testDispatcher) {
        // Invalid timeRange falls back to WEEK, invalid playlistEnum caught cleanly
        viewModel.load(Route.SeeAll("Broken", "NOT_A_VALID_ENUM", "", "INVALID_RANGE"))
        advanceUntilIdle()

        assertFalse(viewModel.seeAllState.value.isLoading)
        assertFalse(viewModel.seeAllState.value.isHeaderLoading)
        assertEquals(TimeRange.WEEK, viewModel.seeAllState.value.selectedTimeRange)

        // Repository exception clears loading without crash
        playlistRepo.throwOnGet = true
        viewModel.load(Route.SeeAll("Top", "TOP_PLAYLIST", "", "WEEK"))
        advanceUntilIdle()

        assertFalse(viewModel.seeAllState.value.isLoading)
        assertTrue(viewModel.seeAllState.value.items.isEmpty())
    }

    @Test
    fun favoritesFlowUpdatesItemsAndNavigationEventsEmit() = runTest(testDispatcher) {
        playlistRepo.responseByOffset[0] = listOf(playlistItem("item-1"))
        viewModel.load(Route.SeeAll("Top", "TOP_PLAYLIST"))
        advanceUntilIdle()

        assertFalse(viewModel.seeAllState.value.items.single().isFavorite)
        favoritesRepo.favorites.value = listOf(PlayListModel(id = "item-1"))
        advanceUntilIdle()
        assertTrue(viewModel.seeAllState.value.items.single().isFavorite)

        viewModel.onPlaylistClicked("pl-9", "icon", "Creator", "Title")
        advanceUntilIdle()
        val nav = viewModel.navigationEvents.first()
        assertTrue(nav is NavigationEvent.NavigateTo)
        val route = nav.route as Route.PlaylistDetail
        assertEquals("pl-9", route.playlistId)
        assertEquals("CURRENT_PLAYLIST", route.playlistEnum)
    }

    private fun playlistItem(id: String) = PlaylistItem(
        _data = PlayListModel(id = id, title = "Title $id", playlistTitle = "Title $id", isPlaylist = true)
    )
}

private class FakeSeeAllPlaylistRepo : PlaylistRepository {
    private val _repostedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    override val repostedTrackIdsFlow: StateFlow<Set<String>> = _repostedTrackIds.asStateFlow()
    private val _repostedPlaylistIds = MutableStateFlow<Set<String>>(emptySet())
    override val repostedPlaylistIdsFlow: StateFlow<Set<String>> = _repostedPlaylistIds.asStateFlow()

    val responseByOffset = mutableMapOf<Int, List<PlaylistItem>>()
    val requestedPages = mutableListOf<Pair<Int, Int>>()
    var throwOnGet = false

    override suspend fun getPlaylist(
        index: Int,
        playListEnum: PlayListEnum,
        playlistId: String,
        songsList: List<String>,
        queryPlaylist: String,
        offset: Int,
    ): List<PlaylistItem> {
        requestedPages += index to offset
        if (throwOnGet) throw RuntimeException("failed to load")
        return responseByOffset[offset].orEmpty()
    }

    override suspend fun getTracks(limit: Int, category: String, timeRange: String, offset: Int): List<TrackItem> = emptyList()
    override fun getSongWithId(songId: String): PlayListModel? = null
    override suspend fun fetchTrackDetails(trackId: String): PlayListModel? = null
    override fun isTrackReposted(id: String): Boolean = false
    override fun setTrackReposted(id: String, reposted: Boolean) = Unit
    override fun isPlaylistReposted(id: String): Boolean = false
    override fun setPlaylistReposted(id: String, reposted: Boolean) = Unit
    override suspend fun repostTrack(trackId: String): Boolean = true
    override suspend fun unrepostTrack(trackId: String): Boolean = true
    override suspend fun repostPlaylist(playlistId: String): Boolean = true
    override suspend fun unrepostPlaylist(playlistId: String): Boolean = true
}

private class FakeSeeAllFavoritesRepo : FavoritesRepository {
    val favorites = MutableStateFlow<List<PlayListModel>>(emptyList())
    override suspend fun saveSongToFavorites(
        id: String,
        title: String,
        user: UserModel,
        songImgList: SongIconList,
        playlistName: String,
        isFavorite: Boolean,
    ) = Unit
    override suspend fun getFavoritePlaylist(): List<PlayListModel> = favorites.value
    override suspend fun getFavoritePlaylistWithId(id: String): String? = favorites.value.find { it.id == id }?.id
    override fun getFavoritePlaylistFlow(): Flow<List<PlayListModel>> = favorites.asStateFlow()
}
