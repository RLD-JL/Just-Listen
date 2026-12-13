package com.rld.justlisten.viewmodel.player

import com.rld.justlisten.database.addplaylistscreen.AddPlaylist
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.LibraryRepository
import com.rld.justlisten.datalayer.repositories.PlaylistRepository
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.repositories.SessionState
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.viewmodel.screens.search.TrackItem
import com.rld.justlisten.media.MediaMetadata
import com.rld.justlisten.media.MusicPlayer
import com.rld.justlisten.media.PlaybackState
import com.rld.justlisten.media.PlaybackStatus
import com.rld.justlisten.media.RepeatMode
import com.rld.justlisten.ui.actions.PlayerAction
import com.rld.justlisten.datalayer.repositories.FeedRepository
import com.rld.justlisten.datalayer.repositories.SettingsRepository
import com.rld.justlisten.database.settingsscreen.SettingsInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.rld.justlisten.media.PlayHistoryTracker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val fakeFavoritesRepo = FakeFavoritesRepository()
    private val fakeLibraryRepo = FakeLibraryRepository()
    private val fakeMusicPlayer = FakeMusicPlayer()
    private val fakePlaylistRepo = FakePlaylistRepository()
    private val fakeAuthRepo = FakeAuthRepository()
    private val fakeFeedRepo = FakeFeedRepository()
    private val fakeSettingsRepo = FakeSettingsRepository()
    private val fakeSyncRepo = FakeSyncRepository()

    private lateinit var viewModel: PlayerViewModel
    private lateinit var playHistoryTracker: PlayHistoryTracker

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        playHistoryTracker = PlayHistoryTracker(fakeLibraryRepo, fakeMusicPlayer, kotlinx.coroutines.CoroutineScope(testDispatcher))
        playHistoryTracker.release() // Cancel background delay loops to prevent advanceUntilIdle hangs
        viewModel = PlayerViewModel(
            favoritesRepository = fakeFavoritesRepo,
            libraryRepository = fakeLibraryRepo,
            playlistRepository = fakePlaylistRepo,
            musicPlayer = fakeMusicPlayer,
            authRepository = fakeAuthRepo,
            feedRepository = fakeFeedRepo,
            settingsRepository = fakeSettingsRepo,
            syncRepository = fakeSyncRepo,
            ioDispatcher = testDispatcher,
        )
    }

    @AfterTest
    fun tearDown() {
        playHistoryTracker.release()
        Dispatchers.resetMain()
    }

    @Test
    fun testInitialState() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.playerUiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val uiState = viewModel.playerUiState.value
        assertEquals(emptyList(), uiState.addPlaylistList)
        assertEquals(PlaybackStatus.IDLE, uiState.playbackState?.status)

        collectJob.cancel()
    }

    @Test
    fun rapidTrackChangesCancelObsoleteRecommendations() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        fakePlaylistRepo.tracksGate = gate
        fakeMusicPlayer.setCurrentPlaylist(listOf(
            MediaMetadata("a", "A", "Artist", 1000L),
            MediaMetadata("b", "B", "Artist", 1000L),
            MediaMetadata("c", "C", "Artist", 1000L),
        ))
        fakeMusicPlayer.playMedia("a")
        testDispatcher.scheduler.advanceTimeBy(501)
        testDispatcher.scheduler.runCurrent()
        assertEquals(1, fakePlaylistRepo.trackRequests)
        fakeMusicPlayer.playMedia("b")
        testDispatcher.scheduler.runCurrent()
        assertEquals(1, fakePlaylistRepo.cancelledTrackRequests)
        fakeMusicPlayer.playMedia("c")
        testDispatcher.scheduler.runCurrent()
        fakePlaylistRepo.tracksGate = null
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, fakePlaylistRepo.trackRequests) // B was debounced.
    }

    @Test
    fun testLoadPlaylists() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.playerUiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val dummyPlaylist = AddPlaylist(
            playlistName = "My Playlist",
            playlistDescription = "Test desc",
            songsList = emptyList(),
            isRemote = false,
            isPrivate = false,
            playlistId = null
        )
        fakeLibraryRepo.addPlaylist(dummyPlaylist)

        viewModel.onAction(PlayerAction.LoadPlaylists)
        testDispatcher.scheduler.advanceUntilIdle()

        val uiState = viewModel.playerUiState.value
        assertEquals(1, uiState.addPlaylistList.size)
        assertEquals("My Playlist", uiState.addPlaylistList[0].playlistName)

        collectJob.cancel()
    }

    @Test
    fun testToggleFavorite() = runTest(testDispatcher) {
        val user = UserModel("Artist")
        val icon = SongIconList("img", "img", "img")
        val action = PlayerAction.ToggleFavorite(
            songId = "song123",
            title = "Starlight",
            user = user,
            songIcon = icon,
            isFavorite = true
        )

        viewModel.onAction(action)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(fakeFavoritesRepo.hasFavorite("song123"))
        assertTrue(fakeMusicPlayer.refreshMetadataCalled)
    }

    @Test
    fun testCreatePlaylist() = runTest(testDispatcher) {
        val action = PlayerAction.CreatePlaylist(
            name = "Gym Mix",
            description = "Workout music",
            isRemote = true,
            isPrivate = true
        )

        viewModel.onAction(action)
        testDispatcher.scheduler.advanceUntilIdle()

        val playlists = fakeLibraryRepo.getAddPlaylist()
        assertEquals(1, playlists.size)
        assertEquals("Gym Mix", playlists[0].playlistName)
        assertTrue(playlists[0].isRemote)
        assertTrue(playlists[0].isPrivate)
        assertEquals("Gym Mix", fakeSyncRepo.createdPlaylistName)
        assertTrue(fakeSyncRepo.createdPlaylistIsPrivate)
    }

    @Test
    fun testSkipNext() = runTest(testDispatcher) {
        viewModel.onAction(PlayerAction.SkipNext)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(fakeMusicPlayer.skipToNextCalled)
    }

    @Test
    fun testSkipPrevious() = runTest(testDispatcher) {
        viewModel.onAction(PlayerAction.SkipPrevious)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(fakeMusicPlayer.skipToPreviousCalled)
    }

    @Test
    fun testAddSongToPlaylist() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.playerUiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        // 1. Create a playlist in the repo first
        val dummyPlaylist = AddPlaylist(
            playlistName = "Running Mix",
            playlistDescription = "Workout tracks",
            songsList = emptyList(),
            isRemote = false,
            isPrivate = false,
            playlistId = null
        )
        fakeLibraryRepo.addPlaylist(dummyPlaylist)
        viewModel.onAction(PlayerAction.LoadPlaylists)
        testDispatcher.scheduler.advanceUntilIdle()

        // 2. Add a song to the playlist
        val action = PlayerAction.AddSongToPlaylist(
            playlistTitle = "Running Mix",
            playlistDescription = "Workout tracks",
            songs = listOf("song123")
        )
        viewModel.onAction(action)
        testDispatcher.scheduler.advanceUntilIdle()

        // 3. Verify that the UI state contains the updated playlist with the song!
        val playlists = viewModel.playerUiState.value.addPlaylistList
        assertEquals(1, playlists.size)
        assertEquals("Running Mix", playlists[0].playlistName)
        assertEquals(listOf("song123"), playlists[0].songsList)

        collectJob.cancel()
    }

    @Test
    fun testToggleRepostGuest() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.playerUiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        fakeAuthRepo.setSessionState(SessionState.Guest)

        viewModel.onAction(PlayerAction.ToggleRepost("song123", isRepost = true))
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.playerUiState.value.showConnectPrompt)
        assertFalse(fakePlaylistRepo.isTrackReposted("song123"))

        collectJob.cancel()
    }

    @Test
    fun testToggleRepostAuthenticated() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.playerUiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val dummyProfile = com.rld.justlisten.datalayer.webservices.apis.authcalls.MeResponse(
            userId = "user123",
            name = "Test User",
            handle = "testuser",
            verified = false
        )
        fakeAuthRepo.setSessionState(SessionState.Authenticated(dummyProfile))
        fakeMusicPlayer.setPlaybackMedia(
            MediaMetadata(
                id = "song123",
                title = "Song",
                artist = "Artist",
                duration = 180_000L,
                repostCount = 3,
            )
        )

        viewModel.onAction(PlayerAction.ToggleRepost("song123", isRepost = true))

        // The visible player state changes before the network coroutine runs.
        assertTrue(fakeMusicPlayer.playbackState.value.currentMedia?.isReposted == true)
        assertEquals(4, fakeMusicPlayer.playbackState.value.currentMedia?.repostCount)

        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(viewModel.playerUiState.value.showConnectPrompt)
        assertTrue(fakePlaylistRepo.isTrackReposted("song123"))
        assertTrue(fakeMusicPlayer.playbackState.value.currentMedia?.isReposted == true)
        assertEquals(4, fakeMusicPlayer.playbackState.value.currentMedia?.repostCount)

        // Now unrepost
        viewModel.onAction(PlayerAction.ToggleRepost("song123", isRepost = false))
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(fakePlaylistRepo.isTrackReposted("song123"))
        assertFalse(fakeMusicPlayer.playbackState.value.currentMedia?.isReposted == true)
        assertEquals(3, fakeMusicPlayer.playbackState.value.currentMedia?.repostCount)

        collectJob.cancel()
    }

    @Test
    fun testToggleRepostRollsBackWhenRequestFails() = runTest(testDispatcher) {
        fakeAuthRepo.setSessionState(
            SessionState.Authenticated(
                com.rld.justlisten.datalayer.webservices.apis.authcalls.MeResponse(
                    userId = "user123",
                    name = "Test User",
                    handle = "testuser",
                )
            )
        )
        fakePlaylistRepo.repostRequestSucceeds = false
        fakeMusicPlayer.setPlaybackMedia(
            MediaMetadata(
                id = "song123",
                title = "Song",
                artist = "Artist",
                duration = 180_000L,
                repostCount = 3,
            )
        )

        viewModel.onAction(PlayerAction.ToggleRepost("song123", isRepost = true))
        testDispatcher.scheduler.runCurrent()

        assertFalse(fakeMusicPlayer.playbackState.value.currentMedia?.isReposted == true)
        assertEquals(3, fakeMusicPlayer.playbackState.value.currentMedia?.repostCount)
    }

    @Test
    fun testToggleRepostAcceptsSecondTapWhileRequestIsRunning() = runTest(testDispatcher) {
        fakeAuthRepo.setSessionState(
            SessionState.Authenticated(
                com.rld.justlisten.datalayer.webservices.apis.authcalls.MeResponse(
                    userId = "user123",
                    name = "Test User",
                    handle = "testuser",
                )
            )
        )
        val repostGate = CompletableDeferred<Unit>()
        fakePlaylistRepo.repostRequestGate = repostGate
        fakeMusicPlayer.setPlaybackMedia(
            MediaMetadata(
                id = "song123",
                title = "Song",
                artist = "Artist",
                duration = 180_000L,
                repostCount = 3,
            )
        )

        viewModel.onAction(PlayerAction.ToggleRepost("song123", isRepost = true))
        testDispatcher.scheduler.runCurrent()
        assertTrue(fakeMusicPlayer.playbackState.value.currentMedia?.isReposted == true)

        viewModel.onAction(PlayerAction.ToggleRepost("song123", isRepost = false))
        assertFalse(fakeMusicPlayer.playbackState.value.currentMedia?.isReposted == true)
        assertEquals(3, fakeMusicPlayer.playbackState.value.currentMedia?.repostCount)

        repostGate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(fakePlaylistRepo.isTrackReposted("song123"))
        assertFalse(fakeMusicPlayer.playbackState.value.currentMedia?.isReposted == true)
        assertEquals(3, fakeMusicPlayer.playbackState.value.currentMedia?.repostCount)
    }

    @Test
    fun testToggleAutoplay() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.playerUiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        // Toggle OFF
        viewModel.onAction(PlayerAction.ToggleAutoplay(false))
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(viewModel.playerUiState.value.isAutoplayEnabled)
        assertFalse(fakeSettingsRepo.getSettingsInfo().isOngoingStreamEnabled)

        // Toggle ON
        viewModel.onAction(PlayerAction.ToggleAutoplay(true))
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.playerUiState.value.isAutoplayEnabled)
        assertTrue(fakeSettingsRepo.getSettingsInfo().isOngoingStreamEnabled)

        collectJob.cancel()
    }

    @Test
    fun testAutoplayTriggersAtQueueEnd() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.playerUiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        // Wait for PlayerViewModel init's Dispatchers.IO load to finish
        var initRetries = 100
        while (initRetries > 0) {
            delay(10)
            testDispatcher.scheduler.runCurrent()
            initRetries--
        }

        // 1. Enable autoplay
        viewModel.onAction(PlayerAction.ToggleAutoplay(true))
        testDispatcher.scheduler.advanceUntilIdle()

        var retries = 100
        while (!viewModel.playerUiState.value.isAutoplayEnabled && retries > 0) {
            delay(10)
            testDispatcher.scheduler.runCurrent()
            retries--
        }

        // 2. Set up recommendations in repository
        val mockData = com.rld.justlisten.datalayer.models.PlayListModel(
            id = "rec123",
            title = "Recommended Song",
            user = UserModel("Rec Artist"),
            songImgList = SongIconList("img", "img", "img")
        )
        val mockTrack = TrackItem(mockData, isFavorite = false, isReposted = false)
        fakePlaylistRepo.mockTracks = listOf(mockTrack)

        // 3. Set up queue with 1 song and start playing it
        val activeSong = MediaMetadata("song1", "Song 1", "Artist 1", 1000L)
        fakeMusicPlayer.setCurrentPlaylist(listOf(activeSong))
        fakeMusicPlayer.playMedia("song1")
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify recommendations got fetched
        assertEquals(1, viewModel.playerUiState.value.recommendedSongs.size)
        assertEquals("rec123", viewModel.playerUiState.value.recommendedSongs[0].id)

        // 4. Simulate queue finishing (STOPPED status while song1 was active)
        fakeMusicPlayer.stop()
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify recommended song got added to queue and started playing
        assertEquals("rec123", fakeMusicPlayer.playMediaCalledWithId)
        assertTrue(fakeMusicPlayer.addedTracksToQueue.any { it.id == "rec123" })

        collectJob.cancel()
    }

    @Test
    fun testPlayRecommendedTrackAction() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.playerUiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        // 1. Set up recommendations in repository
        val mockData = com.rld.justlisten.datalayer.models.PlayListModel(
            id = "rec123",
            title = "Recommended Song",
            user = UserModel("Rec Artist"),
            songImgList = SongIconList("img", "img", "img")
        )
        val mockTrack = TrackItem(mockData, isFavorite = false, isReposted = false)
        fakePlaylistRepo.mockTracks = listOf(mockTrack)

        // Set active track to load recommendations
        val activeSong = MediaMetadata("song1", "Song 1", "Artist 1", 1000L)
        fakeMusicPlayer.setCurrentPlaylist(listOf(activeSong))
        fakeMusicPlayer.playMedia("song1")
        testDispatcher.scheduler.advanceUntilIdle()

        // 2. Play recommended track
        viewModel.onAction(PlayerAction.PlayRecommendedTrack("rec123"))
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify it was queued and played
        assertEquals("rec123", fakeMusicPlayer.playMediaCalledWithId)
        assertTrue(fakeMusicPlayer.currentPlaylist.value.any { it.id == "rec123" })

        collectJob.cancel()
    }

    @Test
    fun testAutoplayPaginationAndReset() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.playerUiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        // Wait for PlayerViewModel init's Dispatchers.IO load to finish
        var initRetries = 100
        while (initRetries > 0) {
            delay(10)
            testDispatcher.scheduler.runCurrent()
            initRetries--
        }

        // 1. Enable autoplay
        viewModel.onAction(PlayerAction.ToggleAutoplay(true))
        testDispatcher.scheduler.advanceUntilIdle()

        var retries = 100
        while (!viewModel.playerUiState.value.isAutoplayEnabled && retries > 0) {
            delay(10)
            testDispatcher.scheduler.runCurrent()
            retries--
        }

        // 2. Mock 50 trending tracks for pagination
        val mockDataList = (1..50).map { i ->
            TrackItem(
                PlayListModel(
                    id = "rec_$i",
                    title = "Recommended Song $i",
                    user = UserModel("Rec Artist $i"),
                    songImgList = SongIconList("img", "img", "img")
                ),
                isFavorite = false,
                isReposted = false
            )
        }
        fakePlaylistRepo.mockTracks = mockDataList

        // Set active track to load recommendations
        val activeSong = MediaMetadata("song1", "Song 1", "Artist 1", 1000L)
        fakeMusicPlayer.setCurrentPlaylist(listOf(activeSong))
        fakeMusicPlayer.playMedia("song1")
        testDispatcher.scheduler.advanceUntilIdle()

        // Initially recommendations are loaded from offset 0
        var recommended = viewModel.playerUiState.value.recommendedSongs
        assertEquals(10, recommended.size)
        assertEquals("rec_1", recommended[0].id)

        // 3. Play recommended track "rec_1"
        viewModel.onAction(PlayerAction.PlayRecommendedTrack("rec_1"))
        testDispatcher.scheduler.advanceUntilIdle()

        // Now offset should have incremented by 10, so next recommendations should start from rec_11
        recommended = viewModel.playerUiState.value.recommendedSongs
        assertEquals(10, recommended.size)
        assertEquals("rec_11", recommended[0].id)

        // 4. Simulate queue finishing (play the last song in the playlist first, then stop)
        fakeMusicPlayer.playMedia("rec_10")
        testDispatcher.scheduler.advanceUntilIdle()
        fakeMusicPlayer.stop()
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify next autoplay song started playing ("rec_11")
        assertEquals("rec_11", fakeMusicPlayer.playMediaCalledWithId)
        
        // Offset should have incremented by another 10 (offset = 20), so recommendations start from rec_21
        recommended = viewModel.playerUiState.value.recommendedSongs
        assertEquals(10, recommended.size)
        assertEquals("rec_21", recommended[0].id)

        // 5. Play a manual track ("manualSong")
        val manualSong = MediaMetadata("manualSong", "Manual", "Artist", 1000L)
        fakeMusicPlayer.setCurrentPlaylist(listOf(manualSong))
        fakeMusicPlayer.playMedia("manualSong")
        testDispatcher.scheduler.advanceUntilIdle()

        // Offset should reset to 0, so recommendations should start from rec_1 again!
        recommended = viewModel.playerUiState.value.recommendedSongs
        assertEquals(10, recommended.size)
        assertEquals("rec_1", recommended[0].id)

        collectJob.cancel()
    }

    @Test
    fun testToggleAutoplayPreservesSavedEqPresetAndBands() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.playerUiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val savedEqBands = "4.0,2.0,-2.0,2.0,5.0"
        val current = fakeSettingsRepo.getSettingsInfo()
        fakeSettingsRepo.saveSettingsInfo(
            hasNavigationSupportOn = current.hasNavigationSupportOn,
            isDarkThemeOn = current.isDarkThemeOn,
            palletColor = current.palletColor,
            customPrimary = current.customPrimary,
            customSecondary = current.customSecondary,
            customBackground = current.customBackground,
            customSurface = current.customSurface,
            isFirstLaunch = current.isFirstLaunch,
            isOngoingStreamEnabled = true,
            isEqEnabled = true,
            eqPreset = "Rock",
            eqBands = savedEqBands,
        )

        // Toggle Autoplay OFF -> EQ settings must remain intact
        viewModel.onAction(PlayerAction.ToggleAutoplay(false))
        testDispatcher.scheduler.advanceUntilIdle()

        val afterOff = fakeSettingsRepo.getSettingsInfo()
        assertFalse(afterOff.isOngoingStreamEnabled)
        assertTrue(afterOff.isEqEnabled)
        assertEquals("Rock", afterOff.eqPreset)
        assertEquals(savedEqBands, afterOff.eqBands)

        // Toggle Autoplay ON -> EQ settings must still remain intact
        viewModel.onAction(PlayerAction.ToggleAutoplay(true))
        testDispatcher.scheduler.advanceUntilIdle()

        val afterOn = fakeSettingsRepo.getSettingsInfo()
        assertTrue(afterOn.isOngoingStreamEnabled)
        assertTrue(afterOn.isEqEnabled)
        assertEquals("Rock", afterOn.eqPreset)
        assertEquals(savedEqBands, afterOn.eqBands)

        collectJob.cancel()
    }

    @Test
    fun testSetPlaybackSpeedClampsAndUpdatesUiStateAndPlayer() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.playerUiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onAction(PlayerAction.SetPlaybackSpeed(1.5f))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1.5f, viewModel.playerUiState.value.playbackSpeed)
        assertEquals(1.5f, fakeMusicPlayer.lastPlaybackSpeed)
        assertEquals(1.5, fakeSettingsRepo.getSettingsInfo().playbackSpeed)

        // Below minimum clamps to 0.5f
        viewModel.onAction(PlayerAction.SetPlaybackSpeed(0.1f))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0.5f, viewModel.playerUiState.value.playbackSpeed)
        assertEquals(0.5f, fakeMusicPlayer.lastPlaybackSpeed)
        assertEquals(0.5, fakeSettingsRepo.getSettingsInfo().playbackSpeed)

        // Above maximum clamps to 2.0f
        viewModel.onAction(PlayerAction.SetPlaybackSpeed(3.25f))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(2.0f, viewModel.playerUiState.value.playbackSpeed)
        assertEquals(2.0f, fakeMusicPlayer.lastPlaybackSpeed)
        assertEquals(2.0, fakeSettingsRepo.getSettingsInfo().playbackSpeed)

        collectJob.cancel()
    }

    @Test
    fun testSkipBySeeksAccuratelyAndClampsAtZero() = runTest(testDispatcher) {
        fakeMusicPlayer.setPlaybackPosition(25_000L)

        viewModel.onAction(PlayerAction.SkipBy(15_000L))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(40_000L, fakeMusicPlayer.lastSeekPosition)

        viewModel.onAction(PlayerAction.SkipBy(-10_000L))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(30_000L, fakeMusicPlayer.lastSeekPosition)

        viewModel.onAction(PlayerAction.SkipBy(-60_000L))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0L, fakeMusicPlayer.lastSeekPosition)
    }
}

// ── FAKES IMPLEMENTATION ───────────────────────────────────────────

class FakeFavoritesRepository : FavoritesRepository {
    private val favoritesMap = mutableMapOf<String, PlayListModel>()

    fun hasFavorite(id: String): Boolean = favoritesMap.containsKey(id)

    override suspend fun saveSongToFavorites(
        id: String,
        title: String,
        user: UserModel,
        songImgList: SongIconList,
        playlistName: String,
        isFavorite: Boolean
    ) {
        if (isFavorite) {
            favoritesMap[id] = PlayListModel(
                id = id,
                title = title,
                playlistTitle = playlistName,
                songImgList = songImgList,
                user = user
            )
        } else {
            favoritesMap.remove(id)
        }
    }

    override suspend fun getFavoritePlaylist(): List<PlayListModel> = favoritesMap.values.toList()

    override suspend fun getFavoritePlaylistWithId(id: String): String? = favoritesMap[id]?.id

    override fun getFavoritePlaylistFlow(): Flow<List<PlayListModel>> = flowOf(favoritesMap.values.toList())
}

class FakeLibraryRepository : LibraryRepository {
    private val playlists = mutableListOf<AddPlaylist>()
    private val playlistsFlow = MutableStateFlow<List<AddPlaylist>>(emptyList())

    private fun updateFlow() {
        playlistsFlow.value = playlists.toList()
    }

    fun addPlaylist(playlist: AddPlaylist) {
        playlists.add(playlist)
        updateFlow()
    }

    override suspend fun savePlaylist(playlistName: String, playlistDescription: String?, isRemote: Boolean, isPrivate: Boolean, playlistId: String?) {
        playlists.add(AddPlaylist(playlistName, playlistDescription ?: "", songsList = emptyList(), isRemote = isRemote, isPrivate = isPrivate, playlistId = playlistId))
        updateFlow()
    }

    override suspend fun getAddPlaylist(): List<AddPlaylist> = playlists

    override fun getAddPlaylistFlow(): Flow<List<AddPlaylist>> = playlistsFlow

    override suspend fun updatePlaylistSongs(playlistName: String, playlistDescription: String?, songList: List<String>, isRemote: Boolean, isPrivate: Boolean, playlistId: String?) {
        val index = playlists.indexOfFirst { it.playlistName == playlistName }
        if (index >= 0) {
            playlists[index] = AddPlaylist(playlistName, playlistDescription ?: "", songsList = songList, isRemote = isRemote, isPrivate = isPrivate, playlistId = playlistId)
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


    // Unused by PlayerViewModel in tests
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

class FakeMusicPlayer : MusicPlayer {
    override var currentlyPlayingPlaylistId: String? = null
    override fun release() {}
    var skipToNextCalled = false
    var skipToPreviousCalled = false
    var refreshMetadataCalled = false
    var playMediaCalledWithId: String? = null
    var lastSeekPosition: Long? = null
    var lastPlaybackSpeed: Float? = null
    val addedTracksToQueue = mutableListOf<com.rld.justlisten.viewmodel.interfaces.Item>()

    private val _playbackState = MutableStateFlow(
        PlaybackState(
            status = PlaybackStatus.IDLE,
            currentPosition = 0L,
            currentMedia = null
        )
    )
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()
    private val _playbackPosition = MutableStateFlow(0L)
    override val playbackPosition: StateFlow<Long> = _playbackPosition.asStateFlow()

    private val _currentPlaylist = MutableStateFlow(emptyList<MediaMetadata>())
    override val currentPlaylist: StateFlow<List<MediaMetadata>> = _currentPlaylist.asStateFlow()

    override val isConnected: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()
    override val networkError: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

    override fun play() {}
    override fun pause() {}
    override fun stop() {
        setPlaybackStatus(PlaybackStatus.STOPPED)
    }
    override fun seekTo(position: Long) {
        lastSeekPosition = position
        _playbackPosition.value = position
    }
    override fun setPlaybackSpeed(speed: Float) {
        lastPlaybackSpeed = speed
    }
    override fun setShuffleModeEnabled(enabled: Boolean) {}
    override fun setRepeatMode(repeatMode: RepeatMode) {}
    override fun playMedia(mediaId: String) {
        playMediaCalledWithId = mediaId
        val song = _currentPlaylist.value.find { it.id == mediaId }
        _playbackState.value = _playbackState.value.copy(
            status = PlaybackStatus.PLAYING,
            currentMedia = song
        )
    }
    override fun updatePlaylist(list: List<com.rld.justlisten.viewmodel.interfaces.Item>) {
        _currentPlaylist.value = list.map {
            MediaMetadata(
                id = it.id,
                title = it.title,
                artist = it.user,
                duration = 0L,
                artworkUrl = it.songIconList.songImageURL480px,
                lowResArtworkUrl = it.songIconList.songImageURL150px
            )
        }
    }
    override fun removeTrack(index: Int) {}
    override fun moveTrack(fromIndex: Int, toIndex: Int) {}
    override fun addTracksToQueue(tracks: List<com.rld.justlisten.viewmodel.interfaces.Item>) {
        addedTracksToQueue.addAll(tracks)
        val newMeta = tracks.map {
            MediaMetadata(
                id = it.id,
                title = it.title,
                artist = it.user,
                duration = 0L,
                artworkUrl = it.songIconList.songImageURL480px,
                lowResArtworkUrl = it.songIconList.songImageURL150px
            )
        }
        _currentPlaylist.value = _currentPlaylist.value + newMeta
    }

    override fun skipToNext() {
        skipToNextCalled = true
    }

    override fun skipToPrevious() {
        skipToPreviousCalled = true
    }

    override fun refreshMetadata() {
        refreshMetadataCalled = true
    }

    override fun updateCurrentTrackRepostState(
        songId: String,
        isReposted: Boolean,
        repostCount: Int,
    ) {
        _playbackState.value = _playbackState.value.copy(
            currentMedia = _playbackState.value.currentMedia?.let { media ->
                if (media.id == songId) {
                    media.copy(isReposted = isReposted, repostCount = repostCount)
                } else {
                    media
                }
            }
        )
    }

    override fun updateTrackMetadata(
        songId: String,
        isReposted: Boolean,
        repostCount: Int,
        favoriteCount: Int,
        commentCount: Int,
        playCount: Int,
        artistId: String
    ) {
        _currentPlaylist.value = _currentPlaylist.value.map { media ->
            if (media.id == songId) {
                media.copy(
                    isReposted = isReposted,
                    repostCount = repostCount,
                    favoriteCount = favoriteCount,
                    commentCount = commentCount,
                    playCount = playCount,
                    artistId = artistId,
                )
            } else {
                media
            }
        }
        _playbackState.value = _playbackState.value.copy(
            currentMedia = _playbackState.value.currentMedia?.let { media ->
                if (media.id == songId) {
                    media.copy(
                        isReposted = isReposted,
                        repostCount = repostCount,
                        favoriteCount = favoriteCount,
                        commentCount = commentCount,
                        playCount = playCount,
                        artistId = artistId,
                    )
                } else {
                    media
                }
            }
        )
    }

    fun setPlaybackStatus(status: PlaybackStatus) {
        _playbackState.value = _playbackState.value.copy(status = status)
    }

    fun setPlaybackMedia(media: MediaMetadata?) {
        _playbackState.value = _playbackState.value.copy(currentMedia = media)
    }

    fun setCurrentPlaylist(list: List<MediaMetadata>) {
        _currentPlaylist.value = list
    }

    fun setPlaybackPosition(position: Long) {
        _playbackPosition.value = position
    }
}

class FakePlaylistRepository : PlaylistRepository {
    private val _repostedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    override val repostedTrackIdsFlow = _repostedTrackIds.asStateFlow()

    private val _repostedPlaylistIds = MutableStateFlow<Set<String>>(emptySet())
    override val repostedPlaylistIdsFlow = _repostedPlaylistIds.asStateFlow()

    var mockTracks: List<TrackItem> = emptyList()
    var tracksGate: CompletableDeferred<Unit>? = null
    var trackRequests = 0
    var cancelledTrackRequests = 0
    var repostRequestSucceeds = true
    var repostRequestGate: CompletableDeferred<Unit>? = null

    override fun isTrackReposted(id: String): Boolean = _repostedTrackIds.value.contains(id)
    override fun setTrackReposted(id: String, reposted: Boolean) {
        _repostedTrackIds.value = if (reposted) _repostedTrackIds.value + id else _repostedTrackIds.value - id
    }
    override fun isPlaylistReposted(id: String): Boolean = _repostedPlaylistIds.value.contains(id)
    override fun setPlaylistReposted(id: String, reposted: Boolean) {
        _repostedPlaylistIds.value = if (reposted) _repostedPlaylistIds.value + id else _repostedPlaylistIds.value - id
    }

    override suspend fun repostTrack(trackId: String): Boolean {
        repostRequestGate?.await()
        if (!repostRequestSucceeds) return false
        setTrackReposted(trackId, true)
        return true
    }
    override suspend fun unrepostTrack(trackId: String): Boolean {
        if (!repostRequestSucceeds) return false
        setTrackReposted(trackId, false)
        return true
    }
    override suspend fun repostPlaylist(playlistId: String): Boolean {
        setPlaylistReposted(playlistId, true)
        return true
    }
    override suspend fun unrepostPlaylist(playlistId: String): Boolean {
        setPlaylistReposted(playlistId, false)
        return true
    }

    override suspend fun getPlaylist(
        index: Int,
        playListEnum: PlayListEnum,
        playlistId: String,
        songsList: List<String>,
        queryPlaylist: String,
        offset: Int
    ): List<PlaylistItem> = emptyList()

    override suspend fun getTracks(limit: Int, category: String, timeRange: String, offset: Int): List<TrackItem> {
        trackRequests++
        try {
            tracksGate?.await()
            return mockTracks
        } catch (e: kotlinx.coroutines.CancellationException) {
            cancelledTrackRequests++
            throw e
        }
    }
    
    override fun getSongWithId(songId: String): PlayListModel? {
        return PlayListModel(id = songId)
    }

    override suspend fun fetchTrackDetails(trackId: String): PlayListModel? = null
}

class FakeAuthRepository : AuthRepository {
    private val _sessionState = MutableStateFlow<SessionState>(SessionState.Guest)
    override val sessionState: StateFlow<SessionState> = _sessionState.asStateFlow()

    fun setSessionState(state: SessionState) {
        _sessionState.value = state
    }

    override fun getAuthUrl(redirectUri: String): String = ""
    override suspend fun loginWithCode(code: String, redirectUri: String): Boolean = true
    override suspend fun refreshSession(): Boolean = true
    override fun logout() {}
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
    override val syncState = MutableStateFlow<com.rld.justlisten.datalayer.repositories.SyncState>(
        com.rld.justlisten.datalayer.repositories.SyncState.Synced
    )
    var createdPlaylistName: String? = null
    var createdPlaylistIsPrivate: Boolean = false

    override fun enqueueFavoriteTask(userId: String, trackId: String, isFavorite: Boolean) {}
    override fun enqueuePlaylistCreateTask(name: String, description: String?, isPrivate: Boolean) {
        createdPlaylistName = name
        createdPlaylistIsPrivate = isPrivate
    }
    override fun enqueuePlaylistUpdateTask(playlistId: String, songs: List<String>) {}
    override fun enqueuePlaylistDeleteTask(playlistId: String) {}
    override fun enqueuePlaylistDetailsUpdateTask(playlistId: String, name: String, description: String?) {}
    override fun triggerSync() {}
    override fun clearQueue() {}
    override suspend fun runPendingSync(): Boolean = true
    override suspend fun performInboundSync(userId: String) {}
}

class FakeFeedRepository : FeedRepository {
    override suspend fun getUserFeed(
        userId: String,
        limit: Int,
        offset: Int,
        filter: String,
        tracksOnly: Boolean?
    ): List<PlaylistItem> = emptyList()
}

class FakeSettingsRepository : SettingsRepository {
    private var info = SettingsInfo(
        id = 1L,
        hasNavigationSupportOn = true,
        isDarkThemeOn = true,
        palletColor = "Pink",
        customPrimary = null,
        customSecondary = null,
        customBackground = null,
        customSurface = null,
        isFirstLaunch = true,
        isOngoingStreamEnabled = false,
        isEqEnabled = false,
        eqPreset = "Flat",
        eqBands = "",
        isCrossfadeEnabled = false,
        crossfadeDurationSeconds = 5L,
        crossfadeStyle = "Smooth Blend",
        isVolumeNormalizationEnabled = false,
        wifiOnlyPreload = false,
        wifiOnlyDownload = true,
        playbackSpeed = 1.0
    )
    override fun saveSettingsInfo(
        hasNavigationSupportOn: Boolean,
        isDarkThemeOn: Boolean,
        palletColor: String,
        customPrimary: String?,
        customSecondary: String?,
        customBackground: String?,
        customSurface: String?,
        isFirstLaunch: Boolean,
        isOngoingStreamEnabled: Boolean,
        isEqEnabled: Boolean,
        eqPreset: String,
        eqBands: String
    ) {
        info = info.copy(
            hasNavigationSupportOn = hasNavigationSupportOn,
            isDarkThemeOn = isDarkThemeOn,
            palletColor = palletColor,
            customPrimary = customPrimary,
            customSecondary = customSecondary,
            customBackground = customBackground,
            customSurface = customSurface,
            isFirstLaunch = isFirstLaunch,
            isOngoingStreamEnabled = isOngoingStreamEnabled,
            isEqEnabled = isEqEnabled,
            eqPreset = eqPreset,
            eqBands = eqBands
        )
    }
    override var isCrossfadeEnabled: Boolean
        get() = info.isCrossfadeEnabled
        set(value) { info = info.copy(isCrossfadeEnabled = value) }
    override var crossfadeDurationSeconds: Double
        get() = info.crossfadeDurationSeconds.toDouble()
        set(value) { info = info.copy(crossfadeDurationSeconds = value.toLong()) }
    override var crossfadeStyle: String
        get() = info.crossfadeStyle
        set(value) { info = info.copy(crossfadeStyle = value) }
    override var isVolumeNormalizationEnabled: Boolean
        get() = info.isVolumeNormalizationEnabled
        set(value) { info = info.copy(isVolumeNormalizationEnabled = value) }
    override var wifiOnlyPreload: Boolean
        get() = info.wifiOnlyPreload
        set(value) { info = info.copy(wifiOnlyPreload = value) }
    override var wifiOnlyDownload: Boolean
        get() = info.wifiOnlyDownload
        set(value) { info = info.copy(wifiOnlyDownload = value) }
    override var playbackSpeed: Float
        get() = info.playbackSpeed.toFloat()
        set(value) { info = info.copy(playbackSpeed = value.toDouble()) }
    override fun getSettingsInfo(): SettingsInfo = info

    override fun blockUser(userId: String, username: String) {}
    override fun unblockUser(userId: String) {}
    override fun getBlockedUsers(): List<com.rld.justlisten.database.settingsscreen.BlockedUser> = emptyList()
    override fun hideComment(commentId: String) {}
    override fun unhideComment(commentId: String) {}
    override fun getHiddenComments(): List<String> = emptyList()
}
