package com.rld.justlisten.viewmodel.playlistdetail

import androidx.lifecycle.ViewModelStore
import com.rld.justlisten.database.addplaylistscreen.AddPlaylist
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.LibraryRepository
import com.rld.justlisten.datalayer.repositories.PlaylistRepository
import com.rld.justlisten.datalayer.repositories.SessionState
import com.rld.justlisten.navigation.Route
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.viewmodel.screens.search.TrackItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistDetailEditingTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var store: ViewModelStore
    private lateinit var playlistRepo: FakeEditPlaylistRepo
    private lateinit var libraryRepo: FakeEditLibraryRepo
    private lateinit var viewModel: PlaylistDetailViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        store = ViewModelStore()
        playlistRepo = FakeEditPlaylistRepo()
        libraryRepo = FakeEditLibraryRepo()
        viewModel = PlaylistDetailViewModel(
            playlistRepository = playlistRepo,
            favoritesRepository = FakeEditFavoritesRepo(),
            libraryRepository = libraryRepo,
            authRepository = FakeEditAuthRepo(),
        )
        store.put("detail", viewModel)
    }

    @AfterTest
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun loadUsesLatestPersistedOrderAndReorderAndRemovePersistExactOrder() = runTest(testDispatcher) {
        libraryRepo.playlists += AddPlaylist(
            playlistName = "My Mix",
            playlistDescription = "Custom",
            songsList = listOf("s3", "s1", "s2"),
            isRemote = false,
            isPrivate = true,
            playlistId = null,
        )

        // Even if nav args carry stale order, ViewModel loads authoritative persisted order
        viewModel.load(
            Route.PlaylistDetail(
                playlistId = "",
                playlistIcon = "",
                playlistTitle = "My Mix",
                playlistCreatedBy = "ME",
                playlistEnum = "CREATED_BY_USER",
                songsList = listOf("s1", "s2", "s3"),
            )
        )
        advanceUntilIdle()
        assertEquals(listOf("s3", "s1", "s2"), viewModel.playlistDetailState.value.songPlaylist.map { it.id })

        // Reorder s2 from index 2 -> index 0
        viewModel.reorderSongs("My Mix", fromIndex = 2, toIndex = 0)
        // Optimistic immediate UI update
        assertEquals(listOf("s2", "s3", "s1"), viewModel.playlistDetailState.value.songPlaylist.map { it.id })

        advanceUntilIdle()
        assertEquals(listOf("s2", "s3", "s1"), libraryRepo.playlists.single().songsList)

        // Remove middle track s3 directly in edit mode
        viewModel.removeSongFromPlaylist("My Mix", "s3")
        assertEquals(listOf("s2", "s1"), viewModel.playlistDetailState.value.songPlaylist.map { it.id })

        advanceUntilIdle()
        assertEquals(listOf("s2", "s1"), libraryRepo.playlists.single().songsList)
    }

    @Test
    fun outOfBoundsOrSameIndexReorderIsIgnored() = runTest(testDispatcher) {
        libraryRepo.playlists += AddPlaylist("Solo", "", listOf("s1", "s2"), false, true, null)
        viewModel.load(Route.PlaylistDetail("", "", "Solo", "ME", "CREATED_BY_USER", listOf("s1", "s2")))
        advanceUntilIdle()

        viewModel.reorderSongs("Solo", 0, 0)
        viewModel.reorderSongs("Solo", -1, 1)
        viewModel.reorderSongs("Solo", 0, 5)
        advanceUntilIdle()

        assertEquals(listOf("s1", "s2"), viewModel.playlistDetailState.value.songPlaylist.map { it.id })
        assertEquals(0, libraryRepo.updateSongsCalls)
    }
}

private class FakeEditPlaylistRepo : PlaylistRepository {
    private val _repostedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    override val repostedTrackIdsFlow: StateFlow<Set<String>> = _repostedTrackIds.asStateFlow()
    private val _repostedPlaylistIds = MutableStateFlow<Set<String>>(emptySet())
    override val repostedPlaylistIdsFlow: StateFlow<Set<String>> = _repostedPlaylistIds.asStateFlow()

    override suspend fun getPlaylist(
        index: Int,
        playListEnum: PlayListEnum,
        playlistId: String,
        songsList: List<String>,
        queryPlaylist: String,
        offset: Int,
    ): List<PlaylistItem> = songsList.map { id ->
        PlaylistItem(_data = PlayListModel(id = id, title = "Track $id"))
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

private class FakeEditLibraryRepo : LibraryRepository {
    val playlists = mutableListOf<AddPlaylist>()
    var updateSongsCalls = 0

    override suspend fun getAddPlaylist(): List<AddPlaylist> = playlists.toList()
    override fun getAddPlaylistFlow(): Flow<List<AddPlaylist>> = flowOf(playlists.toList())
    override suspend fun updatePlaylistSongs(
        playlistName: String,
        playlistDescription: String?,
        songList: List<String>,
        isRemote: Boolean,
        isPrivate: Boolean,
        playlistId: String?,
    ) {
        updateSongsCalls++
        val idx = playlists.indexOfFirst { it.playlistName == playlistName }
        val updated = AddPlaylist(playlistName, playlistDescription ?: "", songList, isRemote, isPrivate, playlistId)
        if (idx >= 0) playlists[idx] = updated else playlists += updated
    }

    override suspend fun savePlaylist(playlistName: String, playlistDescription: String?, isRemote: Boolean, isPrivate: Boolean, playlistId: String?) = Unit
    override suspend fun deletePlaylist(playlistName: String) = Unit
    override suspend fun updatePlaylistName(oldName: String, newName: String) = Unit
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

private class FakeEditFavoritesRepo : FavoritesRepository {
    override suspend fun saveSongToFavorites(id: String, title: String, user: UserModel, songImgList: SongIconList, playlistName: String, isFavorite: Boolean) = Unit
    override suspend fun getFavoritePlaylist(): List<PlayListModel> = emptyList()
    override suspend fun getFavoritePlaylistWithId(id: String): String? = null
    override fun getFavoritePlaylistFlow(): Flow<List<PlayListModel>> = flowOf(emptyList())
}

private class FakeEditAuthRepo : AuthRepository {
    override val sessionState: StateFlow<SessionState> = MutableStateFlow<SessionState>(SessionState.Guest).asStateFlow()
    override fun getAuthUrl(redirectUri: String): String = ""
    override suspend fun loginWithCode(code: String, redirectUri: String): Boolean = false
    override fun logout() = Unit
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
    override fun updateUserProfile(userId: String, name: String, bio: String?, profilePicUrl: String?, coverPhotoUrl: String?, location: String?, xHandle: String?, instagramHandle: String?, tiktokHandle: String?, website: String?, fanClubFlair: String?) = Unit
}
