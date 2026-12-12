@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.rld.justlisten.datalayer.webservices.apis.authcalls

import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.datalayer.webservices.TokenResponse
import com.rld.justlisten.datalayer.models.PlayListModel
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.Parameters
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import co.touchlab.kermit.Logger


object StringOrIntSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("StringOrIntSerializer", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: String) {
        encoder.encodeString(value)
    }

    override fun deserialize(decoder: Decoder): String {
        val jsonDecoder = decoder as? JsonDecoder
        if (jsonDecoder != null) {
            val element = jsonDecoder.decodeJsonElement()
            if (element is JsonPrimitive) {
                return element.content
            }
            return element.toString()
        }
        return decoder.decodeString()
    }
}

@Serializable
data class ProfileImages(
    @SerialName("150x150") val image150: String? = null,
    @SerialName("480x480") val image480: String? = null,
    @SerialName("1000x1000") val image1000: String? = null,
    @SerialName("640x") val image640: String? = null,
    @SerialName("2000x") val image2000: String? = null
)

@Serializable
data class MeResponse(
    @Serializable(with = StringOrIntSerializer::class)
    @SerialName("id")
    @JsonNames("userId", "user_id")
    val userId: String? = null,
    @SerialName("name") val name: String,
    @SerialName("handle") val handle: String,
    @SerialName("verified") val verified: Boolean = false,
    @SerialName("profile_picture")
    @JsonNames("profilePicture")
    val profilePicture: ProfileImages? = null
)

suspend fun ApiClient.exchangeCodeForTokens(
    code: String,
    codeVerifier: String,
    redirectUri: String
): TokenResponse? {
    return postResponse(
        "/oauth/token",
        FormDataContent(
            Parameters.build {
                append("grant_type", "authorization_code")
                append("code", code)
                append("code_verifier", codeVerifier)
                append("redirect_uri", redirectUri)
                append("client_id", apiKey)
            }
        )
    )
}

@Serializable
data class UserResponse(
    @SerialName("data") val data: MeResponse
)

suspend fun ApiClient.getMe(): MeResponse? {
    val response: UserResponse? = getResponse("/me")
    return response?.data
}

@Serializable
data class CloudFavorite(
    @SerialName("favorite_item_id") val itemId: String,
    @SerialName("favorite_type") val type: String,
    @SerialName("user_id") val userId: String,
    @SerialName("created_at") val createdAt: String
)

@Serializable
data class UserFavoritesResponse(
    @SerialName("data") val data: List<CloudFavorite>
)

suspend fun ApiClient.getUserFavorites(userId: String): List<CloudFavorite> {
    val encodedUserId = userId.encodeURLPathPart()
    val pageSize = 100
    val favorites = mutableListOf<CloudFavorite>()
    var offset = 0
    repeat(100) {
        val response: UserFavoritesResponse? =
            getResponse("/users/$encodedUserId/favorites?limit=$pageSize&offset=$offset")
        val page = response?.data.orEmpty()
        favorites += page
        if (page.size < pageSize) return favorites.distinctBy { it.type to it.itemId }
        offset += pageSize
    }
    error("Favorites pagination exceeded 10,000 entries for user $userId")
}

@Serializable
data class TrackDetailsResponse(
    @SerialName("data") val data: PlayListModel
)

suspend fun ApiClient.getTrackDetails(trackId: String): PlayListModel? {
    val response: TrackDetailsResponse? = getResponse("/tracks/${trackId.encodeURLPathPart()}")
    return response?.data
}

suspend fun ApiClient.getUserFavoriteTracks(userId: String): List<PlayListModel> {
    if (enableVerboseLogging) {
        Logger.d { "ApiClient: Requesting GET /users/$userId/favorites for tracks" }
    }
    return getFavoriteTracks(getUserFavorites(userId))
}

suspend fun ApiClient.getFavoriteTracks(favorites: List<CloudFavorite>): List<PlayListModel> =
    getFavoriteTrackDetailsByRemoteId(
        favorites.filter {
            it.type.equals("SaveType.track", ignoreCase = true) ||
                it.type.equals("track", ignoreCase = true)
        }.map { it.itemId }
    ).values.toList()

suspend fun ApiClient.getFavoriteTrackDetailsByRemoteId(
    trackIds: Collection<String>,
): Map<String, PlayListModel> = coroutineScope {
    val semaphore = Semaphore(4)
    val deferred = trackIds.distinct().map { trackId ->
        async {
            semaphore.withPermit {
                try {
                    getTrackDetails(trackId)?.let { trackId to it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.e(e) { "ApiClient: Error fetching track details for favorite $trackId" }
                    null
                }
            }
        }
    }
    val fetchedTracks = linkedMapOf<String, PlayListModel>()
    deferred.awaitAll().filterNotNull().forEach { (id, track) ->
        fetchedTracks[id] = track
    }
    fetchedTracks
}

suspend fun ApiClient.getUserPlaylists(userId: String): List<PlayListModel> {
    if (enableVerboseLogging) {
        Logger.d { "ApiClient: Requesting GET /users/$userId/playlists" }
    }
    val response: com.rld.justlisten.datalayer.webservices.apis.playlistcalls.PlayListResponse? =
        getResponse("/users/${userId.encodeURLPathPart()}/playlists")
    return response?.data ?: emptyList()
}

suspend fun ApiClient.getUserFavoritePlaylists(userId: String): List<PlayListModel> = coroutineScope {
    if (enableVerboseLogging) {
        Logger.d { "ApiClient: Requesting GET /users/$userId/favorites for playlists" }
    }
    val favorites = getUserFavorites(userId)
    val playlistIds = favorites.filter {
        it.type.equals("SaveType.playlist", ignoreCase = true) ||
        it.type.equals("SaveType.album", ignoreCase = true) ||
        it.type.equals("playlist", ignoreCase = true) ||
        it.type.equals("album", ignoreCase = true)
    }.map { it.itemId }.distinct()

    val semaphore = Semaphore(4)
    val deferredPlaylists = playlistIds.map { playlistId ->
        async {
            semaphore.withPermit {
                try {
                    val response: com.rld.justlisten.datalayer.webservices.apis.playlistcalls.PlayListResponse? =
                        getResponse("/playlists/${playlistId.encodeURLPathPart()}")
                    response?.data?.firstOrNull()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.e(e) { "ApiClient: Error fetching playlist details for favorite $playlistId" }
                    null
                }
            }
        }
    }
    deferredPlaylists.awaitAll().filterNotNull()
}

@Serializable
data class UserProfileModel(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("handle") val handle: String = "",
    @SerialName("bio") val bio: String? = null,
    @SerialName("location") val location: String? = null,
    @SerialName("profile_picture") val profilePicture: ProfileImages? = null,
    @SerialName("cover_photo") val coverPhoto: ProfileImages? = null,
    @SerialName("follower_count") val followerCount: Int = 0,
    @SerialName("followee_count") val followeeCount: Int = 0,
    @SerialName("track_count") val trackCount: Int = 0,
    @SerialName("playlist_count") val playlistCount: Int = 0,
    @SerialName("does_current_user_follow") val doesCurrentUserFollow: Boolean = false,
    @SerialName("is_verified") val isVerified: Boolean = false,
    @SerialName("twitter_handle") val twitterHandle: String? = null,
    @SerialName("instagram_handle") val instagramHandle: String? = null,
    @SerialName("tiktok_handle") val tiktokHandle: String? = null,
    @SerialName("website") val website: String? = null,
    @SerialName("coin_flair_mint") val coinFlairMint: String? = null,
    @SerialName("fan_club_flair") val fanClubFlair: String? = null
)

@Serializable
data class UserProfileResponse(
    @SerialName("data") val data: UserProfileModel
)

suspend fun ApiClient.getUserProfile(userId: String): UserProfileModel? {
    val response: UserProfileResponse? = getResponse("/users/${userId.encodeURLPathPart()}")
    return response?.data
}

@Serializable
data class FeedItemModel(
    @SerialName("type") val type: String,
    @SerialName("item") val item: PlayListModel
)

@Serializable
data class FeedResponse(
    @SerialName("data") val data: List<FeedItemModel>,
    @SerialName("err") val error: String? = null
)

suspend fun ApiClient.getUserFeed(
    userId: String,
    limit: Int = 20,
    offset: Int = 0,
    filter: String = "all",
    tracksOnly: Boolean? = null
): FeedResponse? {
    var url = "/users/${userId.encodeURLPathPart()}/feed?limit=$limit&offset=$offset"
    if (filter != "all") {
        url += "&filter=${filter.encodeURLParameter()}"
    }
    if (tracksOnly != null) {
        url += "&tracks_only=$tracksOnly"
    }
    return getResponse(url)
}

@Serializable
data class UsersListResponse(
    @SerialName("data") val data: List<UserProfileModel> = emptyList()
)

suspend fun ApiClient.getUserFollowers(
    userId: String,
    limit: Int = 50,
    offset: Int = 0,
): List<UserProfileModel> {
    val response: UsersListResponse? =
        getResponse("/users/${userId.encodeURLPathPart()}/followers?limit=$limit&offset=$offset")
    return response?.data ?: emptyList()
}

suspend fun ApiClient.getUserFollowing(
    userId: String,
    limit: Int = 50,
    offset: Int = 0,
): List<UserProfileModel> {
    val response: UsersListResponse? =
        getResponse("/users/${userId.encodeURLPathPart()}/following?limit=$limit&offset=$offset")
    return response?.data ?: emptyList()
}

@Serializable
data class UserCoinModel(
    @SerialName("mint") val mint: String,
    @SerialName("ticker") val ticker: String,
    @SerialName("decimals") val decimals: Int,
    @SerialName("owner_id") val ownerId: String,
    @SerialName("balance") val balance: String,
    @SerialName("balance_usd") val balanceUsd: Double? = null,
    @SerialName("logo_uri") val logoUri: String? = null,
    @SerialName("banner_image_url") val bannerImageUrl: String? = null,
    @SerialName("has_discord") val hasDiscord: Boolean = false
)

@Serializable
data class UserCoinsResponse(
    @SerialName("data") val data: List<UserCoinModel> = emptyList()
)

suspend fun ApiClient.getUserCoins(userId: String): List<UserCoinModel> {
    val response: UserCoinsResponse? = getResponse("/users/${userId.encodeURLPathPart()}/coins")
    return response?.data ?: emptyList()
}
