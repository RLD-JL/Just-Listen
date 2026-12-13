package com.rld.justlisten.ui.playlistscreen.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rld.justlisten.datalayer.utils.Constants
import com.rld.justlisten.ui.theme.typography
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistState

private data class CollectionSection(
    val title: String,
    val subtitle: String,
    val actionText: String,
    val playListEnum: PlayListEnum,
    val query: String,
    val items: List<PlaylistItem>,
    val lastIndexReached: Boolean,
    val isFeatured: Boolean
)

@Composable
fun ListOfCollections(
    playlistState: PlaylistState,
    lasItemReached: (Int, PlayListEnum) -> Unit,
    onPlaylistClicked: (String, String, String, String, Boolean) -> Unit,
    onSeeAllClicked: (String, PlayListEnum, String) -> Unit,
    onArtistClicked: (String, String) -> Unit,
    currentPlayingSongId: String? = null,
    currentlyPlayingPlaylistId: String? = null,
    isPlaying: Boolean = false
) {
    val genre1 = Constants.list.getOrElse(playlistState.queryIndex) { Constants.list.first() }
    val genre2 = Constants.list.getOrElse(playlistState.queryIndex2) { Constants.list.last() }

    val sections = remember(
        playlistState.playlistItems,
        playlistState.remixPlaylist,
        playlistState.hotPlaylist,
        playlistState.lastFetchPlaylist,
        playlistState.lastFetchRemix,
        playlistState.lastFetchHot,
        genre1,
        genre2
    ) {
        listOf(
            CollectionSection(
                title = "Trending Now",
                subtitle = "Popular playlists on Audius",
                actionText = "See all",
                playListEnum = PlayListEnum.TOP_PLAYLIST,
                query = "",
                items = playlistState.playlistItems,
                lastIndexReached = playlistState.lastFetchPlaylist,
                isFeatured = true
            ),
            CollectionSection(
                title = "Essential $genre1",
                subtitle = "Curated $genre1 collections",
                actionText = "Explore",
                playListEnum = PlayListEnum.REMIX,
                query = genre1,
                items = playlistState.remixPlaylist,
                lastIndexReached = playlistState.lastFetchRemix,
                isFeatured = false
            ),
            CollectionSection(
                title = "Hot $genre2",
                subtitle = "Fresh $genre2 playlists",
                actionText = "Explore",
                playListEnum = PlayListEnum.HOT,
                query = genre2,
                items = playlistState.hotPlaylist,
                lastIndexReached = playlistState.lastFetchHot,
                isFeatured = false
            )
        )
    }

    sections.forEachIndexed { idx, section ->
        if (section.items.isEmpty()) return@forEachIndexed

        if (idx > 0) {
            Spacer(modifier = Modifier.height(18.dp))
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = section.title,
                    style = typography.titleLarge.copy(
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.2).sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = section.subtitle,
                    style = typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        onSeeAllClicked(section.title, section.playListEnum, section.query)
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = section.actionText,
                    style = typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = section.actionText,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        PlaylistRow(
            playlist = section.items,
            lasItemReached = lasItemReached,
            playlistEnum = section.playListEnum,
            onPlaylistClicked = onPlaylistClicked,
            lastIndexReached = section.lastIndexReached,
            onArtistClicked = onArtistClicked,
            currentPlayingSongId = currentPlayingSongId,
            currentlyPlayingPlaylistId = currentlyPlayingPlaylistId,
            isPlaying = isPlaying,
            isFeatured = section.isFeatured
        )
    }
}
