package com.rld.justlisten.ui.playlistscreen.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rld.justlisten.ui.components.MusicLoadingSpinner
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem

@Composable
fun PlaylistRow(
    playlist: List<PlaylistItem>,
    lasItemReached: (Int, PlayListEnum) -> Unit,
    playlistEnum: PlayListEnum,
    onPlaylistClicked: (String, String, String, String, Boolean) -> Unit,
    lastIndexReached: Boolean = false,
    onArtistClicked: ((String, String) -> Unit)? = null,
    currentPlayingSongId: String? = null,
    currentlyPlayingPlaylistId: String? = null,
    isPlaying: Boolean = false,
    isFeatured: Boolean = false
) {
    var requestedAtSize by remember(playlistEnum) { mutableStateOf(-1) }
    val isLoadingMore = requestedAtSize == playlist.size && playlist.isNotEmpty() && !lastIndexReached

    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(if (isFeatured) 14.dp else 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        itemsIndexed(items = playlist, key = { _, item -> item.id }) { index, playlistItem ->

            if (index == playlist.lastIndex && !lastIndexReached && requestedAtSize != playlist.size) {
                LaunchedEffect(key1 = playlist.size, key2 = lastIndexReached) {
                    requestedAtSize = playlist.size
                    lasItemReached(index + 20, playlistEnum)
                }
            }

            val isPlayingThisPlaylist = isPlaying &&
                (currentlyPlayingPlaylistId == playlistItem.id || currentPlayingSongId == playlistItem.id)

            PlaylistRowItem(
                playlistItem = playlistItem,
                onPlaylistClicked = onPlaylistClicked,
                onArtistClicked = onArtistClicked,
                isPlaying = isPlayingThisPlaylist,
                isFeatured = isFeatured
            )
        }
        if (isLoadingMore) {
            item(key = "loading_more_${playlistEnum.name}") {
                Box(
                    modifier = Modifier
                        .height(if (isFeatured) 164.dp else 148.dp)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    MusicLoadingSpinner(size = 26.dp)
                }
            }
        }
    }
}
