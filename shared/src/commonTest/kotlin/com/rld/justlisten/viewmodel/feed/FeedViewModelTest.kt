package com.rld.justlisten.viewmodel.feed

import androidx.lifecycle.ViewModelStore
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.FeedRepository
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
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FeedViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var feedRepo: FakeFeedRepo
    private lateinit var playlistRepo: FakeFeedPlaylistRepo
    private lateinit var favoritesRepo: FakeFeedFavoritesRepo
    private lateinit var authRepo: FakeFeedAuthRepo
    private lateinit var viewModel: FeedViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        viewModelStore = ViewModelStore()
        feedRepo = FakeFeedRepo()
        playlistRepo = FakeFeedPlaylistRepo()
        favoritesRepo = FakeFeedFavoritesRepo()
        authRepo = FakeFeedAuthRepo()
        viewModel = FeedViewModel(feedRepo, playlistRepo, favoritesRepo, authRepo)
        viewModelStore.put("feed", viewModel)
    }

    @AfterTest
    fun tearDown() {
        viewModelStore.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun guestOnFollowingTabSetsGuestStateWithoutFetchingFeed() = runTest(testDispatcher) {
        advanceUntilIdle()

        val state = viewModel.feedState.value
        assertTrue(state.isGuest)
        assertEquals(FeedTab.FOLLOWING, state.selectedTab)
        assertTrue(state.items.isEmpty())
        assertEquals(0, feedRepo.calls.size)
    }

    @Test
    fun switchingBetweenFollowingAndTrendingTabsLoadsRespectiveSources() = runTest(testDispatcher) {
        feedRepo.pages[0] = listOf(playlistItem("feed-1", "Feed Track"))
        playlistRepo.trendingTracks = listOf(trackItem("trend-1", "Trending Track"))

        authenticate()
        advanceUntilIdle()

        assertFalse(viewModel.feedState.value.isGuest)
        assertEquals(FeedTab.FOLLOWING, viewModel.feedState.value.selectedTab)
        assertEquals(listOf("feed-1"), viewModel.feedState.value.items.map { it.id })

        viewModel.selectTab(FeedTab.TRENDING)
        advanceUntilIdle()

        val trendingState = viewModel.feedState.value
        assertEquals(FeedTab.TRENDING, trendingState.selectedTab)
        assertEquals(listOf("trend-1"), trendingState.items.map { it.id })
        assertTrue(trendingState.lastItemReached)
        assertEquals(Triple(20, "", "week"), playlistRepo.lastTracksRequest)

        viewModel.selectTab(FeedTab.FOLLOWING)
        advanceUntilIdle()

        assertEquals(FeedTab.FOLLOWING, viewModel.feedState.value.selectedTab)
        assertEquals(listOf("feed-1"), viewModel.feedState.value.items.map { it.id })
    }

    @Test
    fun filterAndFormatChangesUpdateParametersAndFilterItems() = runTest(testDispatcher) {
        val track = playlistItem("t1", "Track 1", isPlaylist = false, isAlbum = false)
        val playlist = playlistItem("p1", "Playlist 1", isPlaylist = true, isAlbum = false)
        val album = playlistItem("a1", "Album 1", isPlaylist = true, isAlbum = true)
        feedRepo.pages[0] = listOf(track, playlist, album)

        authenticate()
        advanceUntilIdle()
        assertEquals(listOf("t1", "p1", "a1"), viewModel.feedState.value.items.map { it.id })

        viewModel.setPersonalFilter(FeedFilter.ORIGINAL)
        advanceUntilIdle()
        assertEquals("original", feedRepo.calls.last().filter)

        viewModel.setPersonalFormat(FeedFormat.TRACKS)
        advanceUntilIdle()
        assertEquals(true, feedRepo.calls.last().tracksOnly)
        assertEquals(listOf("t1"), viewModel.feedState.value.items.map { it.id })

        viewModel.setPersonalFormat(FeedFormat.PLAYLISTS)
        advanceUntilIdle()
        assertEquals(null, feedRepo.calls.last().tracksOnly)
        assertEquals(listOf("p1"), viewModel.feedState.value.items.map { it.id })

        viewModel.setPersonalFormat(FeedFormat.ALBUMS)
        advanceUntilIdle()
        assertEquals(listOf("a1"), viewModel.feedState.value.items.map { it.id })

        playlistRepo.trendingTracks = listOf(trackItem("elec-1", "Electro"))
        viewModel.loadTrendingWithFilters("Electronic", "ALLTIME")
        advanceUntilIdle()
        assertEquals(FeedTab.TRENDING, viewModel.feedState.value.selectedTab)
        assertEquals(TracksCategory.ELECTRONIC, viewModel.feedState.value.trendingCategory)
        assertEquals(TimeRange.ALLTIME, viewModel.feedState.value.trendingTimeRange)
        assertEquals(Triple(20, "Electronic", "allTime"), playlistRepo.lastTracksRequest)
    }

    @Test
    fun rapidTabSwitchCancelsInFlightFeedFetch() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        feedRepo.gate = gate
        feedRepo.pages[0] = listOf(playlistItem("stale-feed", "Stale"))
        playlistRepo.trendingTracks = listOf(trackItem("fresh-trend", "Fresh"))

        authenticate()
        testDispatcher.scheduler.runCurrent()
        assertTrue(viewModel.feedState.value.isLoading)

        viewModel.selectTab(FeedTab.TRENDING)
        testDispatcher.scheduler.runCurrent()
        assertEquals(1, feedRepo.cancelledCalls)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(FeedTab.TRENDING, viewModel.feedState.value.selectedTab)
        assertEquals(listOf("fresh-trend"), viewModel.feedState.value.items.map { it.id })
        assertFalse(viewModel.feedState.value.isLoading)
    }

    @Test
    fun loadMorePaginatesFollowingFeedAndStopsAtLastPage() = runTest(testDispatcher) {
        feedRepo.pages[0] = (1..20).map { playlistItem("item-$it", "Track $it") }
        feedRepo.pages[20] = (21..25).map { playlistItem("item-$it", "Track $it") }

        authenticate()
        advanceUntilIdle()

        assertEquals(20, viewModel.feedState.value.items.size)
        assertFalse(viewModel.feedState.value.lastItemReached)

        // Suspend page 2 to verify duplicate loadMore calls are ignored while active
        val page2Gate = CompletableDeferred<Unit>()
        feedRepo.gate = page2Gate
        viewModel.loadMore()
        testDispatcher.scheduler.runCurrent()
        viewModel.loadMore()
        testDispatcher.scheduler.runCurrent()
        assertEquals(2, feedRepo.calls.size) // offset 0 + single offset 20 call

        page2Gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(25, viewModel.feedState.value.items.size)
        assertTrue(viewModel.feedState.value.lastItemReached)
        assertEquals(listOf(0, 20), feedRepo.calls.map { it.offset })

        // Further loadMore after lastItemReached is a no-op
        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(2, feedRepo.calls.size)
    }

    @Test
    fun loadMorePaginatesTrendingDeduplicatesAndStopsAtLastPage() = runTest(testDispatcher) {
        playlistRepo.trendingPages[0] = (1..20).map { trackItem("trend-$it", "Trending $it") }
        // Page 2 includes 1 overlapping track ("trend-20") + 19 new tracks = 20 returned
        playlistRepo.trendingPages[20] = listOf(trackItem("trend-20", "Trending 20")) +
            (21..39).map { trackItem("trend-$it", "Trending $it") }
        // Page 3 is final partial page (5 items)
        playlistRepo.trendingPages[40] = (40..44).map { trackItem("trend-$it", "Trending $it") }

        viewModel.selectTab(FeedTab.TRENDING)
        advanceUntilIdle()

        assertEquals(20, viewModel.feedState.value.items.size)
        assertFalse(viewModel.feedState.value.lastItemReached)
        assertEquals(listOf(0), playlistRepo.tracksRequests.map { it.offset })

        // Suspend page 2 to verify duplicate loadMore calls are ignored while active
        val page2Gate = CompletableDeferred<Unit>()
        playlistRepo.tracksGate = page2Gate
        viewModel.loadMore()
        testDispatcher.scheduler.runCurrent()
        viewModel.loadMore()
        testDispatcher.scheduler.runCurrent()
        assertEquals(listOf(0, 20), playlistRepo.tracksRequests.map { it.offset })

        page2Gate.complete(Unit)
        playlistRepo.tracksGate = null
        advanceUntilIdle()

        // 20 + 19 unique = 39 items, still not at last page since 20 raw items were returned
        assertEquals(39, viewModel.feedState.value.items.size)
        assertFalse(viewModel.feedState.value.lastItemReached)

        // Page 3 (offset 40) returns 5 items -> reaches end of chart
        viewModel.loadMore()
        advanceUntilIdle()

        assertEquals(44, viewModel.feedState.value.items.size)
        assertTrue(viewModel.feedState.value.lastItemReached)
        assertEquals(listOf(0, 20, 40), playlistRepo.tracksRequests.map { it.offset })

        // Further loadMore after lastItemReached is a no-op
        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(3, playlistRepo.tracksRequests.size)
    }

    @Test
    fun trendingRapCategoryMapsToHipHopRapAndFilterChangeResetsOffset() = runTest(testDispatcher) {
        playlistRepo.trendingPages[0] = (1..20).map { trackItem("all-$it", "All $it") }
        playlistRepo.trendingPages[20] = (21..40).map { trackItem("all-$it", "All $it") }

        viewModel.selectTab(FeedTab.TRENDING)
        advanceUntilIdle()
        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(40, viewModel.feedState.value.items.size)

        playlistRepo.trendingPages.clear()
        playlistRepo.trendingPages[0] = listOf(trackItem("rap-1", "Rap Track"))
        viewModel.setTrendingCategory(TracksCategory.RAP)
        advanceUntilIdle()

        val lastRequest = playlistRepo.tracksRequests.last()
        assertEquals("Hip-Hop/Rap", lastRequest.category)
        assertEquals(0, lastRequest.offset)
        assertEquals(listOf("rap-1"), viewModel.feedState.value.items.map { it.id })
        assertTrue(viewModel.feedState.value.lastItemReached)
    }

    @Test
    fun favoriteToggleUpdatesOptimisticallyAndPersists() = runTest(testDispatcher) {
        feedRepo.pages[0] = listOf(playlistItem("fav-1", "Starlight", favoriteCount = 4, isFavorite = false))
        authenticate()
        advanceUntilIdle()

        viewModel.onFavoritePressed(
            songId = "fav-1",
            title = "Starlight",
            user = UserModel(username = "Artist", id = "u1"),
            songIcon = SongIconList(),
            isFavorite = true,
        )

        // Optimistic update before coroutine finishes
        assertTrue(viewModel.feedState.value.items.single().isFavorite)
        assertEquals(5, viewModel.feedState.value.items.single().favoriteCount)

        advanceUntilIdle()
        assertEquals(listOf("fav-1" to true), favoritesRepo.savedFavorites)
    }

    @Test
    fun repostToggleShowsConnectPromptForGuestAndCanDismiss() = runTest(testDispatcher) {
        playlistRepo.trendingTracks = listOf(trackItem("t-guest", "Guest Track", repostCount = 2))
        viewModel.selectTab(FeedTab.TRENDING)
        advanceUntilIdle()

        viewModel.onRepostPressed("t-guest", isRepost = true, isPlaylist = false)
        advanceUntilIdle()

        assertTrue(viewModel.feedState.value.showConnectPrompt)
        assertEquals(0, playlistRepo.repostTrackCalls.size)
        assertFalse(viewModel.feedState.value.items.single().isReposted)

        viewModel.dismissConnectPrompt()
        assertFalse(viewModel.feedState.value.showConnectPrompt)
    }

    @Test
    fun repostToggleAuthenticatedSucceedsAndRevertsOnFailure() = runTest(testDispatcher) {
        feedRepo.pages[0] = listOf(
            playlistItem("t1", "Track 1", repostCount = 10, isReposted = false),
            playlistItem("p1", "Playlist 1", isPlaylist = true, repostCount = 3, isReposted = false),
        )
        authenticate()
        advanceUntilIdle()

        // Track repost succeeds
        viewModel.onRepostPressed("t1", isRepost = true, isPlaylist = false)
        assertTrue(viewModel.feedState.value.items.first { it.id == "t1" }.isReposted)
        assertEquals(11, viewModel.feedState.value.items.first { it.id == "t1" }.repostCount)
        advanceUntilIdle()
        assertEquals(listOf("t1"), playlistRepo.repostTrackCalls)
        assertTrue(viewModel.feedState.value.items.first { it.id == "t1" }.isReposted)

        // Playlist repost fails -> reverts optimistic state
        playlistRepo.repostShouldSucceed = false
        viewModel.onRepostPressed("p1", isRepost = true, isPlaylist = true)
        assertTrue(viewModel.feedState.value.items.first { it.id == "p1" }.isReposted)
        assertEquals(4, viewModel.feedState.value.items.first { it.id == "p1" }.repostCount)

        advanceUntilIdle()
        assertFalse(viewModel.feedState.value.items.first { it.id == "p1" }.isReposted)
        assertEquals(3, viewModel.feedState.value.items.first { it.id == "p1" }.repostCount)
    }

    private fun authenticate() {
        authRepo.session.value = SessionState.Authenticated(
            MeResponse(userId = "user-1", name = "Listener", handle = "listener")
        )
    }

    private fun playlistItem(
        id: String,
        title: String,
        isPlaylist: Boolean = false,
        isAlbum: Boolean = false,
        isFavorite: Boolean = false,
        isReposted: Boolean = false,
        favoriteCount: Int = 0,
        repostCount: Int = 0,
    ) = PlaylistItem(
        _data = PlayListModel(
            id = id,
            title = title,
            user = UserModel(username = "Artist", id = "artist-1"),
            isPlaylist = isPlaylist,
            isAlbum = isAlbum,
            favoriteCount = favoriteCount,
            repostCount = repostCount,
            hasCurrentUserReposted = isReposted,
        ),
        isFavorite = isFavorite,
        isReposted = isReposted,
        repostCount = repostCount,
        favoriteCount = favoriteCount,
    )

    private fun trackItem(
        id: String,
        title: String,
        repostCount: Int = 0,
    ) = TrackItem(
        _data = PlayListModel(
            id = id,
            title = title,
            user = UserModel(username = "Artist", id = "artist-1"),
            repostCount = repostCount,
        ),
        repostCount = repostCount,
    )
}

private data class FeedCall(
    val userId: String,
    val limit: Int,
    val offset: Int,
    val filter: String,
    val tracksOnly: Boolean?,
)

private class FakeFeedRepo : FeedRepository {
    val pages = mutableMapOf<Int, List<PlaylistItem>>()
    val calls = mutableListOf<FeedCall>()
    var gate: CompletableDeferred<Unit>? = null
    var cancelledCalls = 0

    override suspend fun getUserFeed(
        userId: String,
        limit: Int,
        offset: Int,
        filter: String,
        tracksOnly: Boolean?,
    ): List<PlaylistItem> {
        calls += FeedCall(userId, limit, offset, filter, tracksOnly)
        try {
            gate?.await()
            return pages[offset].orEmpty()
        } catch (e: CancellationException) {
            cancelledCalls++
            throw e
        }
    }
}

private data class TrendingRequest(
    val limit: Int,
    val category: String,
    val timeRange: String,
    val offset: Int,
)

private class FakeFeedPlaylistRepo : PlaylistRepository {
    private val _repostedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    override val repostedTrackIdsFlow: StateFlow<Set<String>> = _repostedTrackIds.asStateFlow()
    private val _repostedPlaylistIds = MutableStateFlow<Set<String>>(emptySet())
    override val repostedPlaylistIdsFlow: StateFlow<Set<String>> = _repostedPlaylistIds.asStateFlow()

    var trendingTracks: List<TrackItem> = emptyList()
    val trendingPages = mutableMapOf<Int, List<TrackItem>>()
    val tracksRequests = mutableListOf<TrendingRequest>()
    var tracksGate: CompletableDeferred<Unit>? = null
    var lastTracksRequest: Triple<Int, String, String>? = null
    var repostShouldSucceed = true
    val repostTrackCalls = mutableListOf<String>()

    override suspend fun getPlaylist(
        index: Int,
        playListEnum: PlayListEnum,
        playlistId: String,
        songsList: List<String>,
        queryPlaylist: String,
        offset: Int,
    ): List<PlaylistItem> = emptyList()

    override suspend fun getTracks(limit: Int, category: String, timeRange: String, offset: Int): List<TrackItem> {
        lastTracksRequest = Triple(limit, category, timeRange)
        tracksRequests += TrendingRequest(limit, category, timeRange, offset)
        tracksGate?.await()
        return if (trendingPages.isNotEmpty()) {
            trendingPages[offset].orEmpty()
        } else if (offset == 0) {
            trendingTracks
        } else {
            emptyList()
        }
    }

    override fun getSongWithId(songId: String): PlayListModel? = null
    override suspend fun fetchTrackDetails(trackId: String): PlayListModel? = null
    override fun isTrackReposted(id: String): Boolean = id in _repostedTrackIds.value
    override fun setTrackReposted(id: String, reposted: Boolean) {
        _repostedTrackIds.value = if (reposted) _repostedTrackIds.value + id else _repostedTrackIds.value - id
    }
    override fun isPlaylistReposted(id: String): Boolean = id in _repostedPlaylistIds.value
    override fun setPlaylistReposted(id: String, reposted: Boolean) {
        _repostedPlaylistIds.value = if (reposted) _repostedPlaylistIds.value + id else _repostedPlaylistIds.value - id
    }

    override suspend fun repostTrack(trackId: String): Boolean {
        repostTrackCalls += trackId
        if (!repostShouldSucceed) return false
        setTrackReposted(trackId, true)
        return true
    }

    override suspend fun unrepostTrack(trackId: String): Boolean {
        if (!repostShouldSucceed) return false
        setTrackReposted(trackId, false)
        return true
    }

    override suspend fun repostPlaylist(playlistId: String): Boolean {
        if (!repostShouldSucceed) return false
        setPlaylistReposted(playlistId, true)
        return true
    }

    override suspend fun unrepostPlaylist(playlistId: String): Boolean {
        if (!repostShouldSucceed) return false
        setPlaylistReposted(playlistId, false)
        return true
    }
}

private class FakeFeedFavoritesRepo : FavoritesRepository {
    private val _favorites = MutableStateFlow<List<PlayListModel>>(emptyList())
    val savedFavorites = mutableListOf<Pair<String, Boolean>>()

    override suspend fun saveSongToFavorites(
        id: String,
        title: String,
        user: UserModel,
        songImgList: SongIconList,
        playlistName: String,
        isFavorite: Boolean,
    ) {
        savedFavorites += id to isFavorite
        _favorites.value = if (isFavorite) {
            _favorites.value.filterNot { it.id == id } + PlayListModel(id = id, title = title, user = user)
        } else {
            _favorites.value.filterNot { it.id == id }
        }
    }

    override suspend fun getFavoritePlaylist(): List<PlayListModel> = _favorites.value
    override suspend fun getFavoritePlaylistWithId(id: String): String? = _favorites.value.find { it.id == id }?.id
    override fun getFavoritePlaylistFlow(): Flow<List<PlayListModel>> = _favorites.asStateFlow()
}

private class FakeFeedAuthRepo : AuthRepository {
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
