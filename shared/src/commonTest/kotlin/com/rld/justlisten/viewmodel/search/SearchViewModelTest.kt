package com.rld.justlisten.viewmodel.search

import androidx.lifecycle.ViewModelStore
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.repositories.AutocompleteSuggestions
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.SearchRepository
import com.rld.justlisten.datalayer.webservices.apis.searchcalls.AutocompleteUser
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.viewmodel.screens.search.SearchEnum
import com.rld.justlisten.viewmodel.screens.search.SearchSeeAllType
import com.rld.justlisten.viewmodel.screens.search.TrackItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var searchRepo: FakeSearchRepo
    private lateinit var favoritesRepo: FakeSearchFavoritesRepo
    private lateinit var viewModel: SearchViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        viewModelStore = ViewModelStore()
        searchRepo = FakeSearchRepo().apply {
            savedSearches.addAll(listOf("ambient", "techno"))
        }
        favoritesRepo = FakeSearchFavoritesRepo()
        viewModel = SearchViewModel(searchRepo, favoritesRepo)
        viewModelStore.put("search", viewModel)
    }

    @AfterTest
    fun tearDown() {
        viewModelStore.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun initLoadsRecentSearchesFromRepository() = runTest(testDispatcher) {
        advanceUntilIdle()
        assertEquals(listOf("ambient", "techno"), viewModel.searchState.value.listOfSearches)
    }

    @Test
    fun debouncedAutocompleteOnlyFetchesLatestQueryAfter300Ms() = runTest(testDispatcher) {
        advanceUntilIdle()
        searchRepo.autocompleteResponses["lo-fi"] = AutocompleteSuggestions(
            tracks = listOf(trackItem("t1", "Lo-Fi Study")),
            playlists = listOf(playlistItem("p1", "Chill Beats")),
            users = listOf(AutocompleteUser(id = "u1", name = "Lofi Girl", handle = "lofigirl")),
        )

        viewModel.onSearchQueryChanged("l")
        advanceTimeBy(150)
        runCurrent()
        assertTrue(searchRepo.autocompleteCalls.isEmpty())

        viewModel.onSearchQueryChanged("lo-fi")
        advanceTimeBy(299)
        runCurrent()
        assertTrue(searchRepo.autocompleteCalls.isEmpty())

        advanceTimeBy(1)
        advanceUntilIdle()

        assertEquals(listOf("lo-fi"), searchRepo.autocompleteCalls)
        val state = viewModel.searchState.value
        assertFalse(state.isAutocompleteLoading)
        assertEquals(listOf("t1"), state.autocompleteTracks.map { it.id })
        assertEquals(listOf("p1"), state.autocompletePlaylists.map { it.id })
        assertEquals(listOf("u1"), state.autocompleteUsers.map { it.id })
    }

    @Test
    fun blankQueryClearsResultsAndCancelsInFlightAutocomplete() = runTest(testDispatcher) {
        advanceUntilIdle()
        val gate = CompletableDeferred<Unit>()
        searchRepo.autocompleteGate = gate

        viewModel.onSearchQueryChanged("house")
        advanceTimeBy(300)
        runCurrent()
        assertTrue(viewModel.searchState.value.isAutocompleteLoading)

        viewModel.onSearchQueryChanged("   ")
        runCurrent()
        assertEquals(1, searchRepo.cancelledAutocompleteCalls)

        gate.complete(Unit)
        advanceUntilIdle()

        val state = viewModel.searchState.value
        assertFalse(state.isAutocompleteLoading)
        assertTrue(state.autocompleteTracks.isEmpty())
        assertTrue(state.searchResultTracks.isEmpty())
        assertEquals(SearchSeeAllType.NONE, state.seeAllType)
    }

    @Test
    fun searchSubmissionPersistsRecentSearchAndPopulatesResults() = runTest(testDispatcher) {
        advanceUntilIdle()
        searchRepo.autocompleteResponses["synthwave"] = AutocompleteSuggestions(
            tracks = listOf(trackItem("s1", "Nightcall")),
            playlists = listOf(playlistItem("sp1", "Outrun")),
            users = listOf(AutocompleteUser(id = "su1", name = "Kavinsky", handle = "kavinsky")),
        )

        // Blank submission does nothing
        viewModel.onSearchSubmitted("  ")
        advanceUntilIdle()
        assertTrue(searchRepo.autocompleteCalls.isEmpty())

        viewModel.onSearchSubmitted("synthwave")
        advanceUntilIdle()

        val state = viewModel.searchState.value
        assertFalse(state.isLoading)
        assertEquals("synthwave", state.searchFor)
        assertTrue(state.listOfSearches.contains("synthwave"))
        assertEquals(listOf("s1"), state.searchResultTracks.map { it.id })
        assertEquals(listOf("sp1"), state.searchResultPlaylist.map { it.id })
        assertEquals(listOf("su1"), state.searchResultUsers.map { it.id })
        assertTrue(state.autocompleteTracks.isEmpty())
    }

    @Test
    fun seeAllPaginationGuardsAgainstConcurrentLoadsAndDetectsEnd() = runTest(testDispatcher) {
        advanceUntilIdle()
        searchRepo.autocompleteResponses["jazz"] = AutocompleteSuggestions()
        searchRepo.trackPages[0] = (1..20).map { trackItem("j-$it", "Jazz $it") }
        searchRepo.trackPages[20] = (21..25).map { trackItem("j-$it", "Jazz $it") }

        viewModel.onSearchSubmitted("jazz")
        advanceUntilIdle()

        viewModel.onSeeAllClicked(SearchSeeAllType.SONGS)
        advanceUntilIdle()

        assertEquals(SearchSeeAllType.SONGS, viewModel.searchState.value.seeAllType)
        assertEquals(20, viewModel.searchState.value.seeAllTracks.size)
        assertEquals(20, viewModel.searchState.value.seeAllOffset)
        assertFalse(viewModel.searchState.value.seeAllLastItemReached)

        // Suspend page 2 to verify concurrency guard blocks overlapping calls
        val page2Gate = CompletableDeferred<Unit>()
        searchRepo.paginatedGate = page2Gate

        viewModel.loadMoreSeeAllItems()
        runCurrent()
        assertTrue(viewModel.searchState.value.isSeeAllLoading)

        viewModel.loadMoreSeeAllItems()
        viewModel.loadMoreSeeAllItems()
        runCurrent()
        assertEquals(listOf(0, 20), searchRepo.trackPageRequests)

        page2Gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(25, viewModel.searchState.value.seeAllTracks.size)
        assertEquals(40, viewModel.searchState.value.seeAllOffset)
        assertTrue(viewModel.searchState.value.seeAllLastItemReached)
        assertFalse(viewModel.searchState.value.isSeeAllLoading)

        // Additional call after end reached is ignored
        viewModel.loadMoreSeeAllItems()
        advanceUntilIdle()
        assertEquals(listOf(0, 20), searchRepo.trackPageRequests)

        // Clicking NONE resets SeeAll state
        viewModel.onSeeAllClicked(SearchSeeAllType.NONE)
        assertEquals(SearchSeeAllType.NONE, viewModel.searchState.value.seeAllType)
        assertTrue(viewModel.searchState.value.seeAllTracks.isEmpty())
    }

    @Test
    fun seeAllCancelsPreviousLoadWhenSwitchingTypeAndRecoversFromErrors() = runTest(testDispatcher) {
        advanceUntilIdle()
        searchRepo.autocompleteResponses["rock"] = AutocompleteSuggestions()
        searchRepo.playlistPages[0] = listOf(playlistItem("rp1", "Rock Classics"))
        searchRepo.userPages[0] = listOf(AutocompleteUser(id = "ru1", name = "Rocker", handle = "rocker"))

        viewModel.onSearchSubmitted("rock")
        advanceUntilIdle()

        val songsGate = CompletableDeferred<Unit>()
        searchRepo.paginatedGate = songsGate
        viewModel.onSeeAllClicked(SearchSeeAllType.SONGS)
        runCurrent()

        // Switch to PLAYLISTS while SONGS is suspended -> cancels SONGS coroutine cleanly
        searchRepo.paginatedGate = null
        viewModel.onSeeAllClicked(SearchSeeAllType.PLAYLISTS)
        runCurrent()
        assertEquals(1, searchRepo.cancelledPaginatedCalls)

        songsGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(SearchSeeAllType.PLAYLISTS, viewModel.searchState.value.seeAllType)
        assertEquals(listOf("rp1"), viewModel.searchState.value.seeAllPlaylists.map { it.id })

        // Test ARTISTS error recovery
        searchRepo.throwOnPaginated = true
        viewModel.onSeeAllClicked(SearchSeeAllType.ARTISTS)
        advanceUntilIdle()

        assertFalse(viewModel.searchState.value.isSeeAllLoading)
        assertTrue(viewModel.searchState.value.seeAllUsers.isEmpty())
    }

    @Test
    fun favoritesFlowUpdatesSearchResultTrackFlags() = runTest(testDispatcher) {
        advanceUntilIdle()
        searchRepo.autocompleteResponses["pop"] = AutocompleteSuggestions(
            tracks = listOf(trackItem("pop-1", "Pop Hit"))
        )
        viewModel.onSearchSubmitted("pop")
        advanceUntilIdle()
        assertFalse(viewModel.searchState.value.searchResultTracks.single().isFavorite)

        favoritesRepo.favorites.value = listOf(PlayListModel(id = "pop-1", title = "Pop Hit"))
        advanceUntilIdle()
        assertTrue(viewModel.searchState.value.searchResultTracks.single().isFavorite)
    }

    private fun trackItem(id: String, title: String) = TrackItem(
        _data = PlayListModel(id = id, title = title, user = UserModel("Artist", "a1"))
    )

    private fun playlistItem(id: String, title: String) = PlaylistItem(
        _data = PlayListModel(id = id, title = title, playlistTitle = title, isPlaylist = true)
    )
}

private class FakeSearchRepo : SearchRepository {
    val savedSearches = mutableListOf<String>()
    val autocompleteCalls = mutableListOf<String>()
    val autocompleteResponses = mutableMapOf<String, AutocompleteSuggestions>()
    val trackPages = mutableMapOf<Int, List<TrackItem>>()
    val playlistPages = mutableMapOf<Int, List<PlaylistItem>>()
    val userPages = mutableMapOf<Int, List<AutocompleteUser>>()
    val trackPageRequests = mutableListOf<Int>()

    var autocompleteGate: CompletableDeferred<Unit>? = null
    var paginatedGate: CompletableDeferred<Unit>? = null
    var cancelledAutocompleteCalls = 0
    var cancelledPaginatedCalls = 0
    var throwOnPaginated = false

    override fun saveSearch(search: String) {
        if (search !in savedSearches) savedSearches.add(0, search)
    }

    override fun getSearchList(): List<String> = savedSearches.toList()

    override suspend fun searchForPlaylist(search: String, searchEnum: SearchEnum): List<PlaylistItem> = emptyList()
    override suspend fun searchForTracks(search: String, searchEnum: SearchEnum): List<TrackItem> = emptyList()

    override suspend fun searchAutocomplete(query: String): AutocompleteSuggestions {
        autocompleteCalls += query
        try {
            autocompleteGate?.await()
            return autocompleteResponses[query] ?: AutocompleteSuggestions()
        } catch (e: CancellationException) {
            cancelledAutocompleteCalls++
            throw e
        }
    }

    override suspend fun searchForTracksPaginated(query: String, offset: Int, limit: Int): List<TrackItem> {
        trackPageRequests += offset
        try {
            paginatedGate?.await()
            if (throwOnPaginated) throw RuntimeException("tracks failed")
            return trackPages[offset].orEmpty()
        } catch (e: CancellationException) {
            cancelledPaginatedCalls++
            throw e
        }
    }

    override suspend fun searchForPlaylistsPaginated(query: String, offset: Int, limit: Int): List<PlaylistItem> {
        try {
            paginatedGate?.await()
            if (throwOnPaginated) throw RuntimeException("playlists failed")
            return playlistPages[offset].orEmpty()
        } catch (e: CancellationException) {
            cancelledPaginatedCalls++
            throw e
        }
    }

    override suspend fun searchForUsersPaginated(query: String, offset: Int, limit: Int): List<AutocompleteUser> {
        try {
            paginatedGate?.await()
            if (throwOnPaginated) throw RuntimeException("users failed")
            return userPages[offset].orEmpty()
        } catch (e: CancellationException) {
            cancelledPaginatedCalls++
            throw e
        }
    }
}

private class FakeSearchFavoritesRepo : FavoritesRepository {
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
