package com.rld.justlisten.datalayer.repositories

import com.rld.justlisten.LocalDb
import com.rld.justlisten.database.settingsscreen.UserProfileOverrides
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.datalayer.webservices.apis.authcalls.UserCoinModel
import com.rld.justlisten.datalayer.webservices.apis.authcalls.UserProfileModel
import com.rld.justlisten.datalayer.webservices.apis.authcalls.getUserCoins
import com.rld.justlisten.datalayer.webservices.apis.authcalls.getUserFollowers
import com.rld.justlisten.datalayer.webservices.apis.authcalls.getUserFollowing
import com.rld.justlisten.datalayer.webservices.apis.authcalls.getUserPlaylists
import com.rld.justlisten.datalayer.webservices.apis.authcalls.getUserProfile
import com.rld.justlisten.datalayer.webservices.apis.playlistcalls.PlayListResponse
import com.rld.justlisten.datalayer.webservices.apis.writecalls.followUser
import com.rld.justlisten.datalayer.webservices.apis.writecalls.unfollowUser
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

interface ArtistProfileRepository {
    suspend fun getUserProfile(userId: String): UserProfileModel?
    suspend fun getUserTracks(userId: String): List<PlayListModel>
    suspend fun getUserPlaylists(userId: String): List<PlayListModel>
    suspend fun getUserCoins(userId: String): List<UserCoinModel>
    suspend fun getUserFollowers(userId: String, limit: Int = 50, offset: Int = 0): List<UserProfileModel>
    suspend fun getUserFollowing(userId: String, limit: Int = 50, offset: Int = 0): List<UserProfileModel>
    suspend fun followUser(userId: String): Boolean
    suspend fun unfollowUser(userId: String): Boolean
    suspend fun getUserProfileOverrides(userId: String): UserProfileOverrides?
    suspend fun getFavoriteIds(): Set<String>
}

class ArtistProfileRepositoryImpl(
    private val apiClient: ApiClient,
    private val localDb: LocalDb,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ArtistProfileRepository {

    override suspend fun getUserProfile(userId: String): UserProfileModel? {
        return apiClient.getUserProfile(userId)
    }

    override suspend fun getUserTracks(userId: String): List<PlayListModel> {
        val response: PlayListResponse? = apiClient.getResponse(
            "/users/${userId.encodeURLPathPart()}/tracks",
            allowGuestFallback = true,
        )
        return response?.data ?: emptyList()
    }

    override suspend fun getUserPlaylists(userId: String): List<PlayListModel> {
        return apiClient.getUserPlaylists(userId)
    }

    override suspend fun getUserCoins(userId: String): List<UserCoinModel> {
        return apiClient.getUserCoins(userId)
    }

    override suspend fun getUserFollowers(
        userId: String,
        limit: Int,
        offset: Int,
    ): List<UserProfileModel> {
        return apiClient.getUserFollowers(userId, limit = limit, offset = offset)
    }

    override suspend fun getUserFollowing(
        userId: String,
        limit: Int,
        offset: Int,
    ): List<UserProfileModel> {
        return apiClient.getUserFollowing(userId, limit = limit, offset = offset)
    }

    override suspend fun followUser(userId: String): Boolean {
        val response = apiClient.followUser(userId)
        return response != null && response.error == null
    }

    override suspend fun unfollowUser(userId: String): Boolean {
        val response = apiClient.unfollowUser(userId)
        return response != null && response.error == null
    }

    override suspend fun getUserProfileOverrides(userId: String): UserProfileOverrides? =
        withContext(ioDispatcher) {
            localDb.settingsScreenQueries.getUserProfileOverride(userId).executeAsOneOrNull()
        }

    override suspend fun getFavoriteIds(): Set<String> = withContext(ioDispatcher) {
        localDb.libraryQueries.getFavoriteIds().executeAsList().toSet()
    }
}
