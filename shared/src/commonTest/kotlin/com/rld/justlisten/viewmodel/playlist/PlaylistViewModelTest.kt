package com.rld.justlisten.viewmodel.playlist

import androidx.lifecycle.ViewModelStore
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.PlaylistRepository
import com.rld.justlisten.datalayer.repositories.SessionState
import com.rld.justlisten.datalayer.webservices.apis.authcalls.MeResponse
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.viewmodel.screens.playlist.TimeRange
import com.rld.justlisten.viewmodel.screens.playlist.TracksCategory
import com.rld.justlisten.viewmodel.screens.search.TrackItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var playlistRepo: FakeDiscoverPlaylistRepo
    private lateinit var favoritesRepo: FakeDiscoverFavoritesRepo
    private lateinit var authRepo: FakeDiscoverAuthRepo

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        viewModelStore = ViewModelStore()
        playlistRepo = FakeDiscoverPlaylistRepo()
        favoritesRepo = FakeDiscoverFavoritesRepo()
        authRepo = FakeDiscoverAuthRepo()
    }

    @AfterTest
    fun tearDown() {
        viewModelStore.clear()
        Dispatchers.resetMain()
    }

    private fun createViewModel(): PlaylistViewModel {
        return PlaylistViewModel(playlistRepo, favoritesRepo, authRepo).also {
            viewModelStore.put("playlist", it)
        }
    }

    @Test
    fun initLoadsPlaylistsAndTrendingTracksWithDistinctGenres() = runTest(testDispatcher) {
        playlistRepo.playlistsByEnum[PlayListEnum.TOP_PLAYLIST] = listOf(playlistItem("top-1"), playlistItem("top-2"))
        playlistRepo.playlistsByEnum[PlayListEnum.REMIX] = listOf(playlistItem("remix-1"))
        playlistRepo.playlistsByEnum[PlayListEnum.HOT] = listOf(playlistItem("hot-1"))
        playlistRepo.tracksHandler = { _, _, _ -> listOf(trackItem("tr-1"), trackItem("tr-2")) }

        val viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.playlistState.value
        assertFalse(state.isLoading)
        assertFalse(state.tracksLoading)
        assertEquals(setOf("top-1", "top-2"), state.playlistItems.map { it.id }.toSet())
        assertEquals(listOf("remix-1"), state.remixPlaylist.map { it.id })
        assertEquals(listOf("hot-1"), state.hotPlaylist.map { it.id })
        assertEquals(listOf("tr-1", "tr-2"), state.tracksList.map { it.id })
        assertNotEquals(state.queryIndex, state.queryIndex2)
    }

    @Test
    fun categoryAndTimeRangeSwitchingCancelsPreviousJobAndMapsParameters() = runTest(testDispatcher) {
        val firstGate = CompletableDeferred<Unit>()
        playlistRepo.tracksHandler = { _, category, timeRange ->
            if (category == "Electronic") {
                firstGate.await()
                listOf(trackItem("stale-electronic"))
            } else {
                listOf(trackItem("fresh-$category-$timeRange"))
            }
        }

        val viewModel = createViewModel()
        advanceUntilIdle()

        // Start slow Electronic request, then immediately switch to RAP + ALLTIME
        viewModel.getNewTracks(TracksCategory.ELECTRONIC, TimeRange.MONTH)
        runCurrent()
        assertTrue(viewModel.playlistState.value.tracksLoading)
        assertEquals(TracksCategory.ELECTRONIC, viewModel.playlistState.value.selectedCategory)

        viewModel.getNewTracks(TracksCategory.RAP, TimeRange.ALLTIME)
        runCurrent()
        assertEquals(1, playlistRepo.cancelledTrackRequests)

        firstGate.complete(Unit)
        advanceUntilIdle()

        val state = viewModel.playlistState.value
        assertFalse(state.tracksLoading)
        assertEquals(TracksCategory.RAP, state.selectedCategory)
        assertEquals(TimeRange.ALLTIME, state.selectedTimeRange)
        assertEquals(listOf("fresh-Hip-Hop/Rap-allTime"), state.tracksList.map { it.id })
        assertEquals(Triple(18, "Hip-Hop/Rap", "allTime"), playlistRepo.trackRequests.last())
    }

    @Test
    fun pullToRefreshReloadsPlaylistsAndTracks() = runTest(testDispatcher) {
        var generation = 1
        playlistRepo.playlistsByEnum[PlayListEnum.TOP_PLAYLIST] = listOf(playlistItem("v1-top"))
        playlistRepo.tracksHandler = { _, _, _ -> listOf(trackItem("v$generation-track")) }

        val viewModel = createViewModel()
        advanceUntilIdle()
        assertEquals(listOf("v1-top"), viewModel.playlistState.value.playlistItems.map { it.id })
        assertEquals(listOf("v1-track"), viewModel.playlistState.value.tracksList.map { it.id })

        generation = 2
        playlistRepo.playlistsByEnum[PlayListEnum.TOP_PLAYLIST] = listOf(playlistItem("v2-top"))
        viewModel.refreshScreen()
        advanceUntilIdle()

        assertFalse(viewModel.playlistState.value.isLoading)
        assertEquals(listOf("v2-top"), viewModel.playlistState.value.playlistItems.map { it.id })
        assertEquals(listOf("v2-track"), viewModel.playlistState.value.tracksList.map { it.id })
    }

    @Test
    fun fetchPlaylistPaginationUpdatesItemsAndMarksLastFetchWhenSizeUnchanged() = runTest(testDispatcher) {
        playlistRepo.playlistsByEnum[PlayListEnum.TOP_PLAYLIST] = listOf(playlistItem("p1"), playlistItem("p2"))
        val viewModel = createViewModel()
        advanceUntilIdle()

        // More items returned -> updates list
        playlistRepo.playlistsByEnum[PlayListEnum.TOP_PLAYLIST] = listOf(
            playlistItem("p1"), playlistItem("p2"), playlistItem("p3")
        )
        viewModel.fetchPlaylist(40, PlayListEnum.TOP_PLAYLIST)
        advanceUntilIdle()
        assertEquals(3, viewModel.playlistState.value.playlistItems.size)
        assertFalse(viewModel.playlistState.value.lastFetchPlaylist)

        // Same size returned -> sets lastFetchPlaylist = true
        viewModel.fetchPlaylist(60, PlayListEnum.TOP_PLAYLIST)
        advanceUntilIdle()
        assertTrue(viewModel.playlistState.value.lastFetchPlaylist)
    }

    @Test
    fun errorRecoveryClearsLoadingFlagsAndPreservesPreviousState() = runTest(testDispatcher) {
        playlistRepo.playlistsByEnum[PlayListEnum.TOP_PLAYLIST] = listOf(playlistItem("existing-pl"))
        playlistRepo.tracksHandler = { _, _, _ -> listOf(trackItem("existing-tr")) }

        val viewModel = createViewModel()
        advanceUntilIdle()

        playlistRepo.throwOnPlaylist = true
        playlistRepo.tracksHandler = { _, _, _ -> throw RuntimeException("network down") }

        viewModel.refreshScreen()
        advanceUntilIdle()

        val state = viewModel.playlistState.value
        assertFalse(state.isLoading)
        assertFalse(state.tracksLoading)
        assertEquals(listOf("existing-pl"), state.playlistItems.map { it.id })
        assertEquals(listOf("existing-tr"), state.tracksList.map { it.id })
    }

    @Test
    fun favoritesAndSessionStateFlowsSyncIntoPlaylistState() = runTest(testDispatcher) {
        playlistRepo.playlistsByEnum[PlayListEnum.TOP_PLAYLIST] = listOf(playlistItem("p1"))
        playlistRepo.tracksHandler = { _, _, _ -> listOf(trackItem("t1")) }

        val viewModel = createViewModel()
        advanceUntilIdle()

        favoritesRepo.favorites.value = listOf(PlayListModel(id = "t1"), PlayListModel(id = "p1"))
        authRepo.session.value = SessionState.Authenticated(
            MeResponse(userId = "u1", name = "User", handle = "user")
        )
        advanceUntilIdle()

        val state = viewModel.playlistState.value
        assertTrue(state.tracksList.single().isFavorite)
        assertTrue(state.playlistItems.single().isFavorite)
        assertTrue(state.sessionState is SessionState.Authenticated)
    }

    private fun playlistItem(id: String) = PlaylistItem(
        _data = PlayListModel(id = id, title = "Playlist $id", playlistTitle = "Playlist $id", isPlaylist = true)
    )

    private fun trackItem(id: String) = TrackItem(
        _data = PlayListModel(id = id, title = "Track $id", user = UserModel("Artist", "a1"))
    )
}

private class FakeDiscoverPlaylistRepo : PlaylistRepository {
    private val _repostedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    override val repostedTrackIdsFlow: StateFlow<Set<String>> = _repostedTrackIds.asStateFlow()
    private val _repostedPlaylistIds = MutableStateFlow<Set<String>>(emptySet())
    override val repostedPlaylistIdsFlow: StateFlow<Set<String>> = _repostedPlaylistIds.asStateFlow()

    val playlistsByEnum = mutableMapOf<PlayListEnum, List<PlaylistItem>>()
    val trackRequests = mutableListOf<Triple<Int, String, String>>()
    var tracksHandler: suspend (Int, String, String) -> List<TrackItem> = { _, _, _ -> emptyList() }
    var throwOnPlaylist = false
    var cancelledTrackRequests = 0

    override suspend fun getPlaylist(
        index: Int,
        playListEnum: PlayListEnum,
        playlistId: String,
        songsList: List<String>,
        queryPlaylist: String,
        offset: Int,
    ): List<PlaylistItem> {
        if (throwOnPlaylist) throw RuntimeException("playlist error")
        return playlistsByEnum[playListEnum].orEmpty()
    }

    override suspend fun getTracks(limit: Int, category: String, timeRange: String, offset: Int): List<TrackItem> {
        trackRequests += Triple(limit, category, timeRange)
        try {
            return tracksHandler(limit, category, timeRange)
        } catch (e: CancellationException) {
            cancelledTrackRequests++
            throw e
        }
    }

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

private class FakeDiscoverFavoritesRepo : FavoritesRepository {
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

private class FakeDiscoverAuthRepo : AuthRepository {
    val session = MutableStateFlow<SessionState>(SessionState.Guest)
    override val sessionState: StateFlow<SessionState> = session.asStateFlow()
    override fun getAuthUrl(redirectUri: String): String = ""
    override suspend fun loginWithCode(code: String, redirectUri: String): Boolean = false
    override suspend fun refreshSession(): Boolean = false
    override fun logout() { session.value = SessionState.Guest }
    override fun getCustomName(userId: String): String? = null
    override fun getCustomBio(userId: String): String? = null
    override fun getCustomProfilePic(userId: String): String? = null
    override fun getCustomCoverPhoto(userId: String): String? = null
    override fun getCustomLocation(userId: String): String? = null
    override fun getCustomXHandle(userId: String): String? = null
    override fun getCustomInstagramHandle(userId: String): String? = null
    override fun getCustomTikTokHandle(userId: String): String? = null
    override fun getCustomWebsite(userId: String): String? = null
    override fun getCustomFanClubFlair(userId: String): String? = null
    override fun updateUserProfile(
        userId: String,
        name: String,
        bio: String?,
        profilePicUrl: String?,
        coverPhotoUrl: String?,
        location: String?,
        xHandle: String?,
        instagramHandle: String?,
        tiktokHandle: String?,
        website: String?,
        fanClubFlair: String?,
    ) = Unit
}
