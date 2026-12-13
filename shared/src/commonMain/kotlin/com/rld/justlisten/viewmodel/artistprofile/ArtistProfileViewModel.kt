package com.rld.justlisten.viewmodel.artistprofile

import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.rld.justlisten.datalayer.repositories.ArtistProfileRepository
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.SessionState
import com.rld.justlisten.datalayer.webservices.apis.authcalls.ProfileImages
import com.rld.justlisten.navigation.Route
import com.rld.justlisten.viewmodel.BaseScreenViewModel
import com.rld.justlisten.viewmodel.screens.artistprofile.ArtistProfileState
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ArtistProfileViewModel(
    private val artistProfileRepository: ArtistProfileRepository,
    private val authRepository: AuthRepository,
    @Suppress("UNUSED_PARAMETER")
    private val favoritesRepository: FavoritesRepository,
) : BaseScreenViewModel() {

    private val _artistProfileState = MutableStateFlow(ArtistProfileState())
    val artistProfileState: StateFlow<ArtistProfileState> = _artistProfileState.asStateFlow()

    private var loadJob: Job? = null
    private var socialLoadJob: Job? = null

    fun load(args: Route.ArtistProfile) {
        val artistId = args.artistId
        loadJob?.cancel()
        socialLoadJob?.cancel()
        loadJob = viewModelScope.launch {
            _artistProfileState.update {
                it.copy(
                    isLoading = true,
                    artistProfile = null,
                    artistTracks = emptyList(),
                    artistPlaylists = emptyList(),
                    showConnectPrompt = false,
                    isCurrentUser = false
                )
            }
            try {
                val session = authRepository.sessionState.value
                val currentUserId = if (session is SessionState.Authenticated) session.userProfile.userId else null
                val isCurrentUser = currentUserId != null && currentUserId == artistId

                val (profile, tracks, playlists, coins, favoriteIds) = coroutineScope {
                    val profileDeferred = async { artistProfileRepository.getUserProfile(artistId) }
                    val tracksDeferred = async { artistProfileRepository.getUserTracks(artistId) }
                    val playlistsDeferred = async { artistProfileRepository.getUserPlaylists(artistId) }
                    val coinsDeferred = async { artistProfileRepository.getUserCoins(artistId) }
                    val favoriteIdsDeferred = async { artistProfileRepository.getFavoriteIds() }
                    val overridesDeferred = if (isCurrentUser) {
                        async { artistProfileRepository.getUserProfileOverrides(artistId) }
                    } else {
                        null
                    }

                    var resolvedProfile = profileDeferred.await()
                    val resolvedCoins = coinsDeferred.await()
                    val overrides = overridesDeferred?.await()

                    if (resolvedProfile != null && isCurrentUser && overrides != null) {
                        val customFanClubFlair = overrides.fanClubFlair
                        val resolvedFlairMint = when (customFanClubFlair) {
                            "Highest Balance" -> {
                                resolvedCoins.maxByOrNull { it.balanceUsd ?: it.balance.toDoubleOrNull() ?: 0.0 }?.mint
                            }
                            "None" -> null
                            null -> resolvedProfile.coinFlairMint
                            else -> customFanClubFlair
                        }

                        resolvedProfile = resolvedProfile.copy(
                            name = overrides.customName ?: resolvedProfile.name,
                            bio = overrides.customBio ?: resolvedProfile.bio,
                            profilePicture = if (!overrides.customProfilePic.isNullOrBlank()) {
                                ProfileImages(
                                    image150 = overrides.customProfilePic,
                                    image480 = overrides.customProfilePic,
                                    image1000 = overrides.customProfilePic
                                )
                            } else resolvedProfile.profilePicture,
                            coverPhoto = if (!overrides.customCoverPhoto.isNullOrBlank()) {
                                ProfileImages(
                                    image640 = overrides.customCoverPhoto,
                                    image2000 = overrides.customCoverPhoto
                                )
                            } else resolvedProfile.coverPhoto,
                            location = overrides.customLocation ?: resolvedProfile.location,
                            twitterHandle = overrides.xHandle ?: resolvedProfile.twitterHandle,
                            instagramHandle = overrides.instagramHandle ?: resolvedProfile.instagramHandle,
                            tiktokHandle = overrides.tiktokHandle ?: resolvedProfile.tiktokHandle,
                            website = overrides.website ?: resolvedProfile.website,
                            coinFlairMint = resolvedFlairMint,
                            fanClubFlair = customFanClubFlair ?: resolvedProfile.fanClubFlair
                        )
                    }

                    LoadedProfileBundle(
                        profile = resolvedProfile,
                        tracks = tracksDeferred.await(),
                        playlists = playlistsDeferred.await(),
                        coins = resolvedCoins,
                        favoriteIds = favoriteIdsDeferred.await(),
                    )
                }

                val playlistItems = tracks.map { track ->
                    PlaylistItem(track, favoriteIds.contains(track.id))
                }

                _artistProfileState.update {
                    it.copy(
                        isLoading = false,
                        artistProfile = profile,
                        artistTracks = playlistItems,
                        artistPlaylists = playlists,
                        isCurrentUser = isCurrentUser,
                        userCoins = coins
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(e) { "ArtistProfileViewModel: Error loading profile" }
                _artistProfileState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun onTabSelected(index: Int) {
        _artistProfileState.update { it.copy(selectedTabIndex = index) }
    }

    fun onFollowPressed() {
        val session = authRepository.sessionState.value
        if (session !is SessionState.Authenticated) {
            _artistProfileState.update { it.copy(showConnectPrompt = true) }
            return
        }

        val profile = _artistProfileState.value.artistProfile ?: return
        val currentlyFollowing = profile.doesCurrentUserFollow
        val artistId = profile.id

        viewModelScope.launch {
            try {
                val succeeded = if (currentlyFollowing) {
                    artistProfileRepository.unfollowUser(artistId)
                } else {
                    artistProfileRepository.followUser(artistId)
                }

                if (succeeded) {
                    _artistProfileState.update { state ->
                        val current = state.artistProfile
                        if (current != null && current.id == artistId) {
                            state.copy(
                                artistProfile = current.copy(
                                    doesCurrentUserFollow = !currentlyFollowing,
                                    followerCount = (if (currentlyFollowing) {
                                        current.followerCount - 1
                                    } else {
                                        current.followerCount + 1
                                    }).coerceAtLeast(0)
                                )
                            )
                        } else {
                            state
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(e) { "ArtistProfileViewModel: Error toggling follow for $artistId" }
            }
        }
    }

    fun dismissConnectPrompt() {
        _artistProfileState.update { it.copy(showConnectPrompt = false) }
    }

    fun onPlaylistClicked(playlistId: String, playlistIcon: String, createdBy: String, title: String) {
        navigate(
            Route.PlaylistDetail(
                playlistId = playlistId,
                playlistIcon = playlistIcon,
                playlistTitle = title,
                playlistCreatedBy = createdBy,
                playlistEnum = "CREATED_BY_USER"
            )
        )
    }

    fun onEditProfileSaved(
        name: String,
        bio: String?,
        profilePicUrl: String?,
        coverPhotoUrl: String?,
        location: String?,
        xHandle: String?,
        instagramHandle: String?,
        tiktokHandle: String?,
        website: String?,
        fanClubFlair: String?
    ) {
        val profile = _artistProfileState.value.artistProfile ?: return
        val artistId = profile.id
        authRepository.updateUserProfile(
            artistId, name, bio, profilePicUrl, coverPhotoUrl,
            location, xHandle, instagramHandle, tiktokHandle, website, fanClubFlair
        )

        val coins = _artistProfileState.value.userCoins
        val resolvedFlairMint = when (fanClubFlair) {
            "Highest Balance" -> {
                coins.maxByOrNull { it.balanceUsd ?: it.balance.toDoubleOrNull() ?: 0.0 }?.mint
            }
            "None" -> null
            null -> profile.coinFlairMint
            else -> fanClubFlair
        }

        val updatedProfile = profile.copy(
            name = name,
            bio = bio ?: profile.bio,
            profilePicture = if (!profilePicUrl.isNullOrBlank()) {
                ProfileImages(
                    image150 = profilePicUrl,
                    image480 = profilePicUrl,
                    image1000 = profilePicUrl
                )
            } else profile.profilePicture,
            coverPhoto = if (!coverPhotoUrl.isNullOrBlank()) {
                ProfileImages(
                    image640 = coverPhotoUrl,
                    image2000 = coverPhotoUrl
                )
            } else profile.coverPhoto,
            location = location ?: profile.location,
            twitterHandle = xHandle ?: profile.twitterHandle,
            instagramHandle = instagramHandle ?: profile.instagramHandle,
            tiktokHandle = tiktokHandle ?: profile.tiktokHandle,
            website = website ?: profile.website,
            coinFlairMint = resolvedFlairMint,
            fanClubFlair = fanClubFlair ?: profile.fanClubFlair
        )
        _artistProfileState.update {
            it.copy(artistProfile = updatedProfile)
        }
    }

    fun onFollowersClicked() {
        val profile = _artistProfileState.value.artistProfile ?: return
        val artistId = profile.id
        socialLoadJob?.cancel()
        _artistProfileState.update {
            it.copy(
                showSocialSheet = true,
                socialSheetTitle = "Followers",
                isSocialLoading = true,
                socialUsersList = emptyList()
            )
        }
        socialLoadJob = viewModelScope.launch {
            try {
                val followers = artistProfileRepository.getUserFollowers(artistId)
                _artistProfileState.update {
                    it.copy(
                        isSocialLoading = false,
                        socialUsersList = followers
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(e) { "ArtistProfileViewModel: Error fetching followers" }
                _artistProfileState.update { it.copy(isSocialLoading = false) }
            }
        }
    }

    fun onFollowingClicked() {
        val profile = _artistProfileState.value.artistProfile ?: return
        val artistId = profile.id
        socialLoadJob?.cancel()
        _artistProfileState.update {
            it.copy(
                showSocialSheet = true,
                socialSheetTitle = "Following",
                isSocialLoading = true,
                socialUsersList = emptyList()
            )
        }
        socialLoadJob = viewModelScope.launch {
            try {
                val following = artistProfileRepository.getUserFollowing(artistId)
                _artistProfileState.update {
                    it.copy(
                        isSocialLoading = false,
                        socialUsersList = following
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(e) { "ArtistProfileViewModel: Error fetching following" }
                _artistProfileState.update { it.copy(isSocialLoading = false) }
            }
        }
    }

    fun onDismissSocialSheet() {
        socialLoadJob?.cancel()
        _artistProfileState.update { it.copy(showSocialSheet = false) }
    }

    fun onNavigateToArtist(userId: String, name: String) {
        socialLoadJob?.cancel()
        _artistProfileState.update { it.copy(showSocialSheet = false) }
        navigate(Route.ArtistProfile(userId, name))
    }

    fun onSocialFollowPressed(userId: String) {
        val session = authRepository.sessionState.value
        if (session !is SessionState.Authenticated) {
            _artistProfileState.update { it.copy(showConnectPrompt = true) }
            return
        }

        val targetUser = _artistProfileState.value.socialUsersList.firstOrNull { it.id == userId } ?: return
        val currentlyFollowing = targetUser.doesCurrentUserFollow

        viewModelScope.launch {
            try {
                val succeeded = if (currentlyFollowing) {
                    artistProfileRepository.unfollowUser(userId)
                } else {
                    artistProfileRepository.followUser(userId)
                }

                if (succeeded) {
                    _artistProfileState.update { state ->
                        state.copy(
                            socialUsersList = state.socialUsersList.map { user ->
                                if (user.id == userId) {
                                    user.copy(
                                        doesCurrentUserFollow = !currentlyFollowing,
                                        followerCount = (if (currentlyFollowing) {
                                            user.followerCount - 1
                                        } else {
                                            user.followerCount + 1
                                        }).coerceAtLeast(0)
                                    )
                                } else {
                                    user
                                }
                            }
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(e) { "ArtistProfileViewModel: Error toggling social follow for $userId" }
            }
        }
    }

    fun popBack() {
        popBackStack()
    }

    private data class LoadedProfileBundle(
        val profile: com.rld.justlisten.datalayer.webservices.apis.authcalls.UserProfileModel?,
        val tracks: List<com.rld.justlisten.datalayer.models.PlayListModel>,
        val playlists: List<com.rld.justlisten.datalayer.models.PlayListModel>,
        val coins: List<com.rld.justlisten.datalayer.webservices.apis.authcalls.UserCoinModel>,
        val favoriteIds: Set<String>,
    )
}
