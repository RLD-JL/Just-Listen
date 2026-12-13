package com.rld.justlisten.viewmodel.artistprofile

import androidx.lifecycle.ViewModelStore
import com.rld.justlisten.database.settingsscreen.UserProfileOverrides
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.repositories.ArtistProfileRepository
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.SessionState
import com.rld.justlisten.datalayer.webservices.apis.authcalls.MeResponse
import com.rld.justlisten.datalayer.webservices.apis.authcalls.UserCoinModel
import com.rld.justlisten.datalayer.webservices.apis.authcalls.UserProfileModel
import com.rld.justlisten.navigation.Route
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ArtistProfileViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var repo: FakeArtistProfileRepo
    private lateinit var authRepo: FakeArtistAuthRepo
    private lateinit var favoritesRepo: FakeArtistFavoritesRepo
    private lateinit var viewModel: ArtistProfileViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        viewModelStore = ViewModelStore()
        repo = FakeArtistProfileRepo()
        authRepo = FakeArtistAuthRepo()
        favoritesRepo = FakeArtistFavoritesRepo()
        viewModel = ArtistProfileViewModel(repo, authRepo, favoritesRepo)
        viewModelStore.put("artistProfile", viewModel)
    }

    @AfterTest
    fun tearDown() {
        viewModelStore.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun loadPopulatesProfileTracksPlaylistsCoinsAndFavoriteFlags() = runTest(testDispatcher) {
        repo.profile = UserProfileModel(
            id = "artist-1",
            name = "Aurora",
            handle = "aurora",
            followerCount = 120,
            doesCurrentUserFollow = false,
        )
        repo.tracks = listOf(
            PlayListModel(id = "t1", title = "Track One", user = UserModel("Aurora", "artist-1")),
            PlayListModel(id = "t2", title = "Track Two", user = UserModel("Aurora", "artist-1")),
        )
        repo.playlists = listOf(
            PlayListModel(id = "pl1", title = "Live Sets", playlistTitle = "Live Sets", isPlaylist = true),
        )
        repo.coins = listOf(
            UserCoinModel(mint = "mint-a", ticker = "AUR", decimals = 6, ownerId = "artist-1", balance = "10", balanceUsd = 25.0)
        )
        repo.favoriteIds = setOf("t2")

        viewModel.load(Route.ArtistProfile(artistId = "artist-1", artistName = "Aurora"))
        advanceUntilIdle()

        val state = viewModel.artistProfileState.value
        assertFalse(state.isLoading)
        assertFalse(state.isCurrentUser)
        assertEquals("Aurora", state.artistProfile?.name)
        assertEquals(2, state.artistTracks.size)
        assertFalse(state.artistTracks[0].isFavorite)
        assertTrue(state.artistTracks[1].isFavorite)
        assertEquals(listOf("pl1"), state.artistPlaylists.map { it.id })
        assertEquals(1, state.userCoins.size)
        // Non-current user should not fetch local profile overrides
        assertEquals(0, repo.overridesRequests)
    }

    @Test
    fun loadForCurrentUserAppliesBatchedProfileOverridesAndHighestBalanceFlair() = runTest(testDispatcher) {
        authRepo.session.value = SessionState.Authenticated(
            MeResponse(userId = "me-1", name = "Original", handle = "me")
        )
        repo.profile = UserProfileModel(
            id = "me-1",
            name = "Original",
            handle = "me",
            bio = "Old bio",
        )
        repo.coins = listOf(
            UserCoinModel(mint = "mint-low", ticker = "LOW", decimals = 6, ownerId = "me-1", balance = "5", balanceUsd = 10.0),
            UserCoinModel(mint = "mint-high", ticker = "HIGH", decimals = 6, ownerId = "me-1", balance = "100", balanceUsd = 250.0),
        )
        repo.overrides = UserProfileOverrides(
            userId = "me-1",
            customName = "Custom Name",
            customBio = "Custom Bio",
            customProfilePic = "https://cdn.example/pic.jpg",
            customCoverPhoto = "https://cdn.example/cover.jpg",
            customLocation = "Berlin",
            xHandle = "custom_x",
            instagramHandle = "custom_ig",
            tiktokHandle = "custom_tt",
            website = "https://artist.example",
            fanClubFlair = "Highest Balance",
        )

        viewModel.load(Route.ArtistProfile(artistId = "me-1", artistName = "Original"))
        advanceUntilIdle()

        val state = viewModel.artistProfileState.value
        assertTrue(state.isCurrentUser)
        assertEquals(1, repo.overridesRequests)
        val profile = assertNotNull(state.artistProfile)
        assertEquals("Custom Name", profile.name)
        assertEquals("Custom Bio", profile.bio)
        assertEquals("https://cdn.example/pic.jpg", profile.profilePicture?.image480)
        assertEquals("https://cdn.example/cover.jpg", profile.coverPhoto?.image2000)
        assertEquals("Berlin", profile.location)
        assertEquals("custom_x", profile.twitterHandle)
        assertEquals("custom_ig", profile.instagramHandle)
        assertEquals("custom_tt", profile.tiktokHandle)
        assertEquals("https://artist.example", profile.website)
        assertEquals("mint-high", profile.coinFlairMint)
        assertEquals("Highest Balance", profile.fanClubFlair)
    }

    @Test
    fun followAndUnfollowUpdateStateAndRecoverGracefullyOnError() = runTest(testDispatcher) {
        repo.profile = UserProfileModel(
            id = "artist-1",
            name = "Aurora",
            followerCount = 10,
            doesCurrentUserFollow = false,
        )
        viewModel.load(Route.ArtistProfile("artist-1", "Aurora"))
        advanceUntilIdle()

        // Guest sees connect prompt
        viewModel.onFollowPressed()
        assertTrue(viewModel.artistProfileState.value.showConnectPrompt)
        viewModel.dismissConnectPrompt()
        assertFalse(viewModel.artistProfileState.value.showConnectPrompt)

        // Authenticated follow succeeds
        authRepo.session.value = SessionState.Authenticated(
            MeResponse(userId = "viewer", name = "Viewer", handle = "viewer")
        )
        viewModel.onFollowPressed()
        advanceUntilIdle()

        assertTrue(viewModel.artistProfileState.value.artistProfile!!.doesCurrentUserFollow)
        assertEquals(11, viewModel.artistProfileState.value.artistProfile!!.followerCount)

        // Authenticated unfollow succeeds
        viewModel.onFollowPressed()
        advanceUntilIdle()

        assertFalse(viewModel.artistProfileState.value.artistProfile!!.doesCurrentUserFollow)
        assertEquals(10, viewModel.artistProfileState.value.artistProfile!!.followerCount)

        // API exception does not crash and preserves state
        repo.throwOnFollow = true
        viewModel.onFollowPressed()
        advanceUntilIdle()

        assertFalse(viewModel.artistProfileState.value.artistProfile!!.doesCurrentUserFollow)
        assertEquals(10, viewModel.artistProfileState.value.artistProfile!!.followerCount)

        // API returning false preserves state
        repo.throwOnFollow = false
        repo.followResult = false
        viewModel.onFollowPressed()
        advanceUntilIdle()

        assertFalse(viewModel.artistProfileState.value.artistProfile!!.doesCurrentUserFollow)
        assertEquals(10, viewModel.artistProfileState.value.artistProfile!!.followerCount)
    }

    @Test
    fun socialSheetLoadsFollowersAndFollowingAndCancelsInFlightJob() = runTest(testDispatcher) {
        repo.profile = UserProfileModel(id = "artist-1", name = "Aurora")
        repo.followers = listOf(UserProfileModel(id = "f1", name = "Follower 1", followerCount = 5))
        repo.following = listOf(UserProfileModel(id = "g1", name = "Following 1", followerCount = 8))

        viewModel.load(Route.ArtistProfile("artist-1", "Aurora"))
        advanceUntilIdle()

        // Suspend followers request, then switch to following -> cancels followers job
        val followersGate = CompletableDeferred<Unit>()
        repo.followersGate = followersGate

        viewModel.onFollowersClicked()
        testDispatcher.scheduler.runCurrent()
        assertTrue(viewModel.artistProfileState.value.showSocialSheet)
        assertEquals("Followers", viewModel.artistProfileState.value.socialSheetTitle)
        assertTrue(viewModel.artistProfileState.value.isSocialLoading)

        viewModel.onFollowingClicked()
        testDispatcher.scheduler.runCurrent()
        assertEquals(1, repo.cancelledSocialCalls)

        followersGate.complete(Unit)
        advanceUntilIdle()

        val state = viewModel.artistProfileState.value
        assertEquals("Following", state.socialSheetTitle)
        assertFalse(state.isSocialLoading)
        assertEquals(listOf("g1"), state.socialUsersList.map { it.id })

        // Dismiss cancels active social load job
        val followingGate = CompletableDeferred<Unit>()
        repo.followingGate = followingGate
        viewModel.onFollowingClicked()
        testDispatcher.scheduler.runCurrent()

        viewModel.onDismissSocialSheet()
        testDispatcher.scheduler.runCurrent()
        assertFalse(viewModel.artistProfileState.value.showSocialSheet)
        assertEquals(2, repo.cancelledSocialCalls)
        followingGate.complete(Unit)
    }

    @Test
    fun socialFollowPressedUpdatesRowAndHandlesErrorsWithoutCrash() = runTest(testDispatcher) {
        authRepo.session.value = SessionState.Authenticated(
            MeResponse(userId = "viewer", name = "Viewer", handle = "viewer")
        )
        repo.profile = UserProfileModel(id = "artist-1", name = "Aurora")
        repo.followers = listOf(
            UserProfileModel(id = "f1", name = "Follower 1", followerCount = 2, doesCurrentUserFollow = false)
        )
        viewModel.load(Route.ArtistProfile("artist-1", "Aurora"))
        advanceUntilIdle()
        viewModel.onFollowersClicked()
        advanceUntilIdle()

        viewModel.onSocialFollowPressed("f1")
        advanceUntilIdle()

        val updated = viewModel.artistProfileState.value.socialUsersList.single()
        assertTrue(updated.doesCurrentUserFollow)
        assertEquals(3, updated.followerCount)

        repo.throwOnFollow = true
        viewModel.onSocialFollowPressed("f1")
        advanceUntilIdle()

        // Unchanged after error, no crash
        assertTrue(viewModel.artistProfileState.value.socialUsersList.single().doesCurrentUserFollow)
        assertEquals(3, viewModel.artistProfileState.value.socialUsersList.single().followerCount)
    }

    @Test
    fun loadErrorClearsLoadingStateGracefully() = runTest(testDispatcher) {
        repo.throwOnProfile = true

        viewModel.load(Route.ArtistProfile("artist-err", "Broken"))
        advanceUntilIdle()

        assertFalse(viewModel.artistProfileState.value.isLoading)
        assertEquals(null, viewModel.artistProfileState.value.artistProfile)
    }
}

private class FakeArtistProfileRepo : ArtistProfileRepository {
    var profile: UserProfileModel? = null
    var tracks: List<PlayListModel> = emptyList()
    var playlists: List<PlayListModel> = emptyList()
    var coins: List<UserCoinModel> = emptyList()
    var followers: List<UserProfileModel> = emptyList()
    var following: List<UserProfileModel> = emptyList()
    var overrides: UserProfileOverrides? = null
    var favoriteIds: Set<String> = emptySet()

    var overridesRequests = 0
    var followResult = true
    var throwOnFollow = false
    var throwOnProfile = false
    var followersGate: CompletableDeferred<Unit>? = null
    var followingGate: CompletableDeferred<Unit>? = null
    var cancelledSocialCalls = 0

    override suspend fun getUserProfile(userId: String): UserProfileModel? {
        if (throwOnProfile) throw RuntimeException("profile boom")
        return profile
    }

    override suspend fun getUserTracks(userId: String): List<PlayListModel> = tracks
    override suspend fun getUserPlaylists(userId: String): List<PlayListModel> = playlists
    override suspend fun getUserCoins(userId: String): List<UserCoinModel> = coins

    override suspend fun getUserFollowers(userId: String, limit: Int, offset: Int): List<UserProfileModel> {
        try {
            followersGate?.await()
            return followers
        } catch (e: CancellationException) {
            cancelledSocialCalls++
            throw e
        }
    }

    override suspend fun getUserFollowing(userId: String, limit: Int, offset: Int): List<UserProfileModel> {
        try {
            followingGate?.await()
            return following
        } catch (e: CancellationException) {
            cancelledSocialCalls++
            throw e
        }
    }

    override suspend fun followUser(userId: String): Boolean {
        if (throwOnFollow) throw RuntimeException("follow boom")
        return followResult
    }

    override suspend fun unfollowUser(userId: String): Boolean {
        if (throwOnFollow) throw RuntimeException("unfollow boom")
        return followResult
    }

    override suspend fun getUserProfileOverrides(userId: String): UserProfileOverrides? {
        overridesRequests++
        return overrides
    }

    override suspend fun getFavoriteIds(): Set<String> = favoriteIds
}

private class FakeArtistAuthRepo : AuthRepository {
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

private class FakeArtistFavoritesRepo : FavoritesRepository {
    override suspend fun saveSongToFavorites(
        id: String,
        title: String,
        user: UserModel,
        songImgList: SongIconList,
        playlistName: String,
        isFavorite: Boolean,
    ) = Unit
    override suspend fun getFavoritePlaylist(): List<PlayListModel> = emptyList()
    override suspend fun getFavoritePlaylistWithId(id: String): String? = null
    override fun getFavoritePlaylistFlow(): Flow<List<PlayListModel>> = flowOf(emptyList())
}
