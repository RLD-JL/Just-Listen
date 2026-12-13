package com.rld.justlisten.viewmodel.library

import com.rld.justlisten.database.addplaylistscreen.AddPlaylist
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.LibraryRepository
import com.rld.justlisten.navigation.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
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
class LibraryViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val fakeFavoritesRepo = FakeFavoritesRepository()
    private val fakeLibraryRepo = FakeLibraryRepository()
    private val fakeAuthRepo = FakeAuthRepository()
    private val fakeSyncRepo = FakeSyncRepository()

    private lateinit var viewModel: LibraryViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        viewModel = LibraryViewModel(fakeLibraryRepo, fakeFavoritesRepo, fakeAuthRepo, fakeSyncRepo, ioDispatcher = testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testPlaylistCreatedClicked_WhenPlaylistDoesNotExist() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.libraryState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        // 1. Trigger clicked for a non-existent playlist
        val playlistName = "New Party Mix"
        val playlistDesc = "Party music"
        val songs = listOf("song1", "song2")

        viewModel.onPlaylistCreatedClicked(playlistName, playlistDesc, songs)
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify it was saved to repository
        assertTrue(fakeLibraryRepo.savePlaylistCalledWith.contains(playlistName))
        val playlists = fakeLibraryRepo.getAddPlaylist()
        assertTrue(playlists.any { it.playlistName == playlistName })

        collectJob.cancel()
    }

    @Test
    fun testPlaylistCreatedClicked_WhenPlaylistAlreadyExists() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.libraryState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        // 1. Pre-populate the playlist in the repo
        val playlistName = "Existing Chill Mix"
        val playlistDesc = "Relaxing tunes"
        val songs = listOf("chill1", "chill2")
        
        fakeLibraryRepo.savePlaylist(playlistName, playlistDesc)
        // Simulate adding songs to it
        fakeLibraryRepo.updatePlaylistSongs(playlistName, playlistDesc, songs)
        
        // Refresh the view model data
        testDispatcher.scheduler.advanceUntilIdle()
        
        // Reset the call tracker
        fakeLibraryRepo.savePlaylistCalledWith.clear()

        // 2. Trigger onPlaylistCreatedClicked for the existing playlist
        viewModel.onPlaylistCreatedClicked(playlistName, playlistDesc, songs)
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify that savePlaylist was NOT called (to prevent overwriting/wiping)
        assertFalse(fakeLibraryRepo.savePlaylistCalledWith.contains(playlistName))

        collectJob.cancel()
    }

    @Test
    fun testAddLocalTracksToNewAndExistingPlaylistDeduplicatesAndSavesMetadata() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.libraryState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val local1 = com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem(
            _data = PlayListModel(id = "local://song1.mp3", title = "Song 1", user = UserModel(username = "Local"))
        )
        val local2 = com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem(
            _data = PlayListModel(id = "local://song2.mp3", title = "Song 2", user = UserModel(username = "Local"))
        )
        val local3 = com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem(
            _data = PlayListModel(id = "local://song3.mp3", title = "Song 3", user = UserModel(username = "Local"))
        )

        // Create a new playlist from multiple selected local tracks
        viewModel.addTracksToPlaylist("Roadtrip Local", listOf(local1, local2), createNewPlaylist = true)
        testDispatcher.scheduler.advanceUntilIdle()

        val created = fakeLibraryRepo.getAddPlaylist().first { it.playlistName == "Roadtrip Local" }
        assertEquals(listOf("local://song1.mp3", "local://song2.mp3"), created.songsList)
        assertEquals(listOf("local://song1.mp3", "local://song2.mp3"), fakeLibraryRepo.savedMetadataTrackIds)

        // Add overlapping + new local track to existing playlist
        viewModel.addTracksToPlaylist("Roadtrip Local", listOf(local2, local3), createNewPlaylist = false)
        testDispatcher.scheduler.advanceUntilIdle()

        val updated = fakeLibraryRepo.getAddPlaylist().first { it.playlistName == "Roadtrip Local" }
        assertEquals(
            listOf("local://song1.mp3", "local://song2.mp3", "local://song3.mp3"),
            updated.songsList
        )

        collectJob.cancel()
    }

    // ── FAKES IMPLEMENTATION ───────────────────────────────────────────

    class FakeFavoritesRepository : FavoritesRepository {
        override suspend fun saveSongToFavorites(id: String, title: String, user: UserModel, songImgList: SongIconList, playlistName: String, isFavorite: Boolean) {}
        override suspend fun getFavoritePlaylist(): List<PlayListModel> = emptyList()
        override suspend fun getFavoritePlaylistWithId(id: String): String? = null
        override fun getFavoritePlaylistFlow(): Flow<List<PlayListModel>> = flowOf(emptyList())
    }

    class FakeAuthRepository : com.rld.justlisten.datalayer.repositories.AuthRepository {
        override val sessionState = MutableStateFlow<com.rld.justlisten.datalayer.repositories.SessionState>(com.rld.justlisten.datalayer.repositories.SessionState.Guest)
        override fun getAuthUrl(redirectUri: String): String = ""
        override suspend fun loginWithCode(code: String, redirectUri: String): Boolean = false
        override fun logout() {}
        override suspend fun refreshSession(): Boolean = false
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
        override fun updateUserProfile(userId: String, name: String, bio: String?, profilePicUrl: String?, coverPhotoUrl: String?, location: String?, xHandle: String?, instagramHandle: String?, tiktokHandle: String?, website: String?, fanClubFlair: String?) {}
    }

    class FakeSyncRepository : com.rld.justlisten.datalayer.repositories.SyncRepository {
        override val syncState = MutableStateFlow<com.rld.justlisten.datalayer.repositories.SyncState>(com.rld.justlisten.datalayer.repositories.SyncState.Synced)
        override fun enqueueFavoriteTask(userId: String, trackId: String, isFavorite: Boolean) {}
        override fun enqueuePlaylistCreateTask(name: String, description: String?, isPrivate: Boolean) {}
        override fun enqueuePlaylistUpdateTask(playlistId: String, songs: List<String>) {}
        override fun enqueuePlaylistDeleteTask(playlistId: String) {}
        override fun enqueuePlaylistDetailsUpdateTask(playlistId: String, name: String, description: String?) {}
        override fun triggerSync() {}
        override fun clearQueue() {}
        override suspend fun runPendingSync(): Boolean = true
        override suspend fun performInboundSync(userId: String) {}
    }

    class FakeLibraryRepository : LibraryRepository {
        private val playlists = mutableListOf<AddPlaylist>()
        private val playlistsFlow = MutableStateFlow<List<AddPlaylist>>(emptyList())
        val savePlaylistCalledWith = mutableListOf<String>()
        val savedMetadataTrackIds = mutableListOf<String>()

        override suspend fun saveTrackMetadata(tracks: List<PlayListModel>, playlistName: String) {
            savedMetadataTrackIds += tracks.map { it.id }
        }

        private fun updateFlow() {
            playlistsFlow.value = playlists.toList()
        }

        override suspend fun savePlaylist(playlistName: String, playlistDescription: String?, isRemote: Boolean, isPrivate: Boolean, playlistId: String?) {
            savePlaylistCalledWith.add(playlistName)
            if (playlists.none { it.playlistName == playlistName }) {
                playlists.add(AddPlaylist(playlistName, playlistDescription ?: "", songsList = emptyList(), isRemote = isRemote, isPrivate = isPrivate, playlistId = playlistId))
                updateFlow()
            }
        }

        override suspend fun getAddPlaylist(): List<AddPlaylist> = playlists

        override fun getAddPlaylistFlow(): Flow<List<AddPlaylist>> = playlistsFlow

        override suspend fun updatePlaylistSongs(playlistName: String, playlistDescription: String?, songList: List<String>, isRemote: Boolean, isPrivate: Boolean, playlistId: String?) {
            val index = playlists.indexOfFirst { it.playlistName == playlistName }
            val updated = AddPlaylist(playlistName, playlistDescription ?: "", songsList = songList, isRemote = isRemote, isPrivate = isPrivate, playlistId = playlistId)
            if (index >= 0) {
                playlists[index] = updated
            } else {
                playlists.add(updated)
            }
            updateFlow()
        }

        override suspend fun deletePlaylist(playlistName: String) {
            playlists.removeAll { it.playlistName == playlistName }
            updateFlow()
        }

        override suspend fun updatePlaylistName(oldName: String, newName: String) {
            val index = playlists.indexOfFirst { it.playlistName == oldName }
            if (index >= 0) {
                playlists[index] = playlists[index].copy(playlistName = newName)
            }
            updateFlow()
        }

        override suspend fun saveSongToRecent(id: String, title: String, user: UserModel, songImgList: SongIconList, playlistName: String) {}
        override suspend fun saveSongToMostPlayed(id: String, title: String, user: UserModel, songImgList: SongIconList, playlistName: String) {}
        override suspend fun getMostPlayedSongs(numberOfLines: Long): List<PlayListModel> = emptyList()
        override suspend fun getRecentSongs(numberOfLines: Long): List<PlayListModel> = emptyList()
        override suspend fun getTimeCapsuleSongs(limit: Long): List<PlayListModel> = emptyList()

        override suspend fun insertPlayLog(songId: String, timestamp: Long, durationPlayedSec: Long, completed: Boolean) {}
        override suspend fun getTotalPlays(): Long = 0L
        override suspend fun getUniquePlays(): Long = 0L
        override suspend fun getTotalDurationPlayed(): Long = 0L
        override suspend fun getDurationPlayedForSong(songId: String): Long = 0L
        override suspend fun getDurationPlayedForArtist(user: UserModel): Long = 0L
        override suspend fun getMostPlayedSongsFromHistory(limit: Long, offset: Long): List<PlayListModel> = emptyList()
        override suspend fun getTopArtistFromHistory(): Triple<UserModel, Long, Long>? = null
        override fun getPlayHistoryFlow(): Flow<Unit> = flowOf(Unit)
    }
}
