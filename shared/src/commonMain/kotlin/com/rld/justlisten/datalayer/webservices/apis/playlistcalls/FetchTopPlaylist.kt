package com.rld.justlisten.datalayer.webservices.apis.playlistcalls

import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum.*
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

suspend fun ApiClient.fetchPlaylist(
    index: Int,
    playListEnum: PlayListEnum,
    playlistId: String = "",
    queryPlaylist: String = "Rock",
    offset: Int = 0
): PlayListResponse? {
    val offsetQuery = if (offset > 0) "&offset=$offset" else ""
    return when (playListEnum) {
        TOP_PLAYLIST   -> getResponse("/full/playlists/top?type=playlist&limit=$index$offsetQuery", allowGuestFallback = true)
        REMIX          -> getResponse("/playlists/search?query=${queryPlaylist.encodeURLParameter()}&limit=$index$offsetQuery", allowGuestFallback = true)
        CURRENT_PLAYLIST -> getResponse("/playlists/${playlistId.encodeURLPathPart()}/tracks", allowGuestFallback = true)
        HOT            -> getResponse("/playlists/search?query=${queryPlaylist.encodeURLParameter()}&limit=$index$offsetQuery", allowGuestFallback = true)
        FAVORITE, CREATED_BY_USER, MOST_PLAYED, TIME_CAPSULE -> null
    }
}

suspend fun ApiClient.getTracks(
    limit: Int,
    category: String,
    timeRange: String,
    offset: Int = 0
): PlayListResponse? {
    val genreQuery = if (category.isEmpty() || category == "All") "" else "&genre=${category.encodeURLParameter()}"
    val offsetQuery = if (offset > 0) "&offset=$offset" else ""
    val response: PlayListResponse? =
        getResponse(
            "/full/tracks/trending?limit=$limit&time=${timeRange.encodeURLParameter()}$genreQuery$offsetQuery",
            allowGuestFallback = true,
        )
    return response?.let {
        PlayListResponse(it.data.filter { track -> track.isStreamable })
    }
}

suspend fun ApiClient.fetchPlaylistDetails(playlistId: String): PlayListModel? {
    val response: PlayListResponse? = getResponse(
        "/playlists/${playlistId.encodeURLPathPart()}",
        allowGuestFallback = true,
    )
    return response?.data?.firstOrNull()
}

@Serializable
data class PlayListResponse(
    @SerialName("data") val data: List<PlayListModel>,
    @SerialName("err") val error: String? = null,
)
