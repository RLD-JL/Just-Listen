package com.rld.justlisten.viewmodel.addplaylist

import androidx.lifecycle.ViewModelStore
import com.rld.justlisten.database.addplaylistscreen.AddPlaylist
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.repositories.LibraryRepository
import com.rld.justlisten.navigation.Route
import com.rld.justlisten.viewmodel.NavigationEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
class AddPlaylistViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var libraryRepo: FakeAddPlaylistLibraryRepo

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        viewModelStore = ViewModelStore()
        libraryRepo = FakeAddPlaylistLibraryRepo()
    }

    @AfterTest
    fun tearDown() {
        viewModelStore.clear()
        Dispatchers.resetMain()
    }

    private fun createViewModel(): AddPlaylistViewModel {
        return AddPlaylistViewModel(libraryRepo, ioDispatcher = testDispatcher).also {
            viewModelStore.put("addPlaylist", it)
        }
    }

    private suspend fun awaitCondition(timeoutMs: Long = 2_000L, predicate: () -> Boolean) {
        val deadline = TimeSource.Monotonic.markNow() + timeoutMs.milliseconds
        while (!predicate()) {
            testDispatcher.scheduler.runCurrent()
            if (predicate() || deadline.hasPassedNow()) break
            withContext(Dispatchers.Default) { delay(5) }
        }
        testDispatcher.scheduler.runCurrent()
    }

    @Test
    fun initListsExistingLocalAndRemotePlaylists() = runTest(testDispatcher) {
        libraryRepo.seed(
            AddPlaylist(
                playlistName = "Local Mix",
                playlistDescription = "Offline favorites",
                songsList = listOf("s1", "s2"),
                isRemote = false,
                isPrivate = false,
                playlistId = null,
            ),
            AddPlaylist(
                playlistName = "Cloud Mix",
                playlistDescription = "Synced to Audius",
                songsList = listOf("s3"),
                isRemote = true,
                isPrivate = true,
                playlistId = "remote-pl-42",
            ),
        )

        val viewModel = createViewModel()
        awaitCondition { !viewModel.addPlaylistState.value.isLoading }

        val state = viewModel.addPlaylistState.value
        assertFalse(state.isLoading)
        assertEquals(2, state.playlistsCreated.size)
        val local = state.playlistsCreated.first { it.playlistName == "Local Mix" }
        val remote = state.playlistsCreated.first { it.playlistName == "Cloud Mix" }
        assertFalse(local.isRemote)
        assertTrue(remote.isRemote)
        assertTrue(remote.isPrivate)
        assertEquals("remote-pl-42", remote.playlistId)
    }

    @Test
    fun onAddPlaylistClickedCreatesLocalPlaylistAndRefreshesState() = runTest(testDispatcher) {
        val viewModel = createViewModel()
        awaitCondition { !viewModel.addPlaylistState.value.isLoading }

        viewModel.onAddPlaylistClicked("Late Night Drive", "Synthwave essentials")
        awaitCondition {
            viewModel.addPlaylistState.value.playlistsCreated.any { it.playlistName == "Late Night Drive" }
        }

        val created = viewModel.addPlaylistState.value.playlistsCreated.single()
        assertEquals("Late Night Drive", created.playlistName)
        assertEquals("Synthwave essentials", created.playlistDescription)
        assertFalse(created.isRemote)
    }

    @Test
    fun creatingRemotePlaylistAndRefreshingSurfacesRemoteMetadata() = runTest(testDispatcher) {
        val viewModel = createViewModel()
        awaitCondition { !viewModel.addPlaylistState.value.isLoading }

        libraryRepo.savePlaylist(
            playlistName = "Audius Public",
            playlistDescription = "Public picks",
            isRemote = true,
            isPrivate = false,
            playlistId = "remote-99",
        )
        viewModel.refreshPlaylists()
        awaitCondition {
            viewModel.addPlaylistState.value.playlistsCreated.any { it.playlistName == "Audius Public" }
        }

        val remote = viewModel.addPlaylistState.value.playlistsCreated.single()
        assertTrue(remote.isRemote)
        assertFalse(remote.isPrivate)
        assertEquals("remote-99", remote.playlistId)
    }

    @Test
    fun updatePlaylistSongsPersistsTrackIdsAndRefreshes() = runTest(testDispatcher) {
        libraryRepo.seed(
            AddPlaylist(
                playlistName = "Workout",
                playlistDescription = "High BPM",
                songsList = listOf("track-1"),
                isRemote = true,
                isPrivate = false,
                playlistId = "pl-1",
            )
        )
        val viewModel = createViewModel()
        awaitCondition { !viewModel.addPlaylistState.value.isLoading }

        viewModel.updatePlaylistSongs("Workout", "High BPM", listOf("track-1", "track-2", "track-3"))
        awaitCondition {
            libraryRepo.currentPlaylists().firstOrNull { it.playlistName == "Workout" }?.songsList?.size == 3
        }

        viewModel.refreshPlaylists()
        awaitCondition {
            viewModel.addPlaylistState.value.playlistsCreated.firstOrNull()?.songsList?.size == 3
        }

        assertEquals(
            listOf("track-1", "track-2", "track-3"),
            viewModel.addPlaylistState.value.playlistsCreated.single().songsList,
        )
    }

    @Test
    fun onPlaylistItemClickedAndPopBackEmitNavigationEvents() = runTest(testDispatcher) {
        val viewModel = createViewModel()
        awaitCondition { !viewModel.addPlaylistState.value.isLoading }

        viewModel.onPlaylistItemClicked("Chill", "Desc", listOf("t1", "t2"))
        advanceUntilIdle()
        val nav = viewModel.navigationEvents.first() as NavigationEvent.NavigateTo
        val route = nav.route as Route.PlaylistDetail
        assertEquals("Chill", route.playlistTitle)
        assertEquals("CREATED_BY_USER", route.playlistEnum)
        assertEquals(listOf("t1", "t2"), route.songsList)

        viewModel.popBack()
        advanceUntilIdle()
        assertEquals(NavigationEvent.PopBackStack, viewModel.navigationEvents.first())
    }
}

private class FakeAddPlaylistLibraryRepo : LibraryRepository {
    private val _playlists = MutableStateFlow<List<AddPlaylist>>(emptyList())

    fun seed(vararg items: AddPlaylist) {
        _playlists.value = items.toList()
    }

    fun currentPlaylists(): List<AddPlaylist> = _playlists.value

    override suspend fun savePlaylist(
        playlistName: String,
        playlistDescription: String?,
        isRemote: Boolean,
        isPrivate: Boolean,
        playlistId: String?,
    ) {
        _playlists.update { list ->
            val existing = list.firstOrNull { it.playlistName == playlistName }
            val updated = AddPlaylist(
                playlistName = playlistName,
                playlistDescription = playlistDescription ?: "",
                songsList = existing?.songsList ?: emptyList(),
                isRemote = existing?.isRemote ?: isRemote,
                isPrivate = existing?.isPrivate ?: isPrivate,
                playlistId = existing?.playlistId ?: playlistId,
            )
            list.filterNot { it.playlistName == playlistName } + updated
        }
    }

    override suspend fun getAddPlaylist(): List<AddPlaylist> = _playlists.value

    override fun getAddPlaylistFlow(): Flow<List<AddPlaylist>> = _playlists.asStateFlow()

    override suspend fun updatePlaylistSongs(
        playlistName: String,
        playlistDescription: String?,
        songList: List<String>,
        isRemote: Boolean,
        isPrivate: Boolean,
        playlistId: String?,
    ) {
        _playlists.update { list ->
            val existing = list.firstOrNull { it.playlistName == playlistName }
            val updated = AddPlaylist(
                playlistName = playlistName,
                playlistDescription = playlistDescription ?: "",
                songsList = songList,
                isRemote = existing?.isRemote ?: isRemote,
                isPrivate = existing?.isPrivate ?: isPrivate,
                playlistId = existing?.playlistId ?: playlistId,
            )
            list.filterNot { it.playlistName == playlistName } + updated
        }
    }

    override suspend fun deletePlaylist(playlistName: String) {
        _playlists.update { list -> list.filterNot { it.playlistName == playlistName } }
    }

    override suspend fun updatePlaylistName(oldName: String, newName: String) {
        _playlists.update { list ->
            list.map { if (it.playlistName == oldName) it.copy(playlistName = newName) else it }
        }
    }

    override suspend fun saveSongToRecent(id: String, title: String, user: UserModel, songImgList: SongIconList, playlistName: String) = Unit
    override suspend fun saveSongToMostPlayed(id: String, title: String, user: UserModel, songImgList: SongIconList, playlistName: String) = Unit
    override suspend fun getMostPlayedSongs(numberOfLines: Long): List<PlayListModel> = emptyList()
    override suspend fun getRecentSongs(numberOfLines: Long): List<PlayListModel> = emptyList()
    override suspend fun getTimeCapsuleSongs(limit: Long): List<PlayListModel> = emptyList()
    override suspend fun insertPlayLog(songId: String, timestamp: Long, durationPlayedSec: Long, completed: Boolean) = Unit
    override suspend fun getTotalPlays(): Long = 0L
    override suspend fun getUniquePlays(): Long = 0L
    override suspend fun getTotalDurationPlayed(): Long = 0L
    override suspend fun getDurationPlayedForSong(songId: String): Long = 0L
    override suspend fun getDurationPlayedForArtist(user: UserModel): Long = 0L
    override suspend fun getMostPlayedSongsFromHistory(limit: Long, offset: Long): List<PlayListModel> = emptyList()
    override suspend fun getTopArtistFromHistory(): Triple<UserModel, Long, Long>? = null
    override fun getPlayHistoryFlow(): Flow<Unit> = flowOf(Unit)
}
