package com.rld.justlisten.ui.playlistscreen.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.rld.justlisten.datalayer.repositories.SessionState
import com.rld.justlisten.media.PlaybackStatus
import com.rld.justlisten.navigation.LocalIosNavigationCallbacks
import com.rld.justlisten.navigation.LocalNativeBottomOverlayPadding
import com.rld.justlisten.ui.LocalMusicPlayer
import com.rld.justlisten.ui.actions.PlaylistScreenAction
import com.rld.justlisten.ui.components.AnimatedShimmer
import com.rld.justlisten.ui.components.MusicLoadingSpinner
import com.rld.justlisten.ui.components.NowPlayingIndicator
import com.rld.justlisten.ui.seeallscreen.formatCount
import com.rld.justlisten.ui.theme.typography
import com.rld.justlisten.ui.utils.getGreetingText
import com.rld.justlisten.viewmodel.screens.playlist.*
import com.rld.justlisten.viewmodel.screens.search.TrackItem

@Composable
fun ScrollableContent(
    lasItemReached: (Int, PlayListEnum) -> Unit,
    scrollState: ScrollState,
    playlistState: PlaylistState,
    onAction: (PlaylistScreenAction) -> Unit
) {
    val musicPlayer = LocalMusicPlayer.current
    val playbackState by musicPlayer.playbackState.collectAsState()
    val currentPlayingSongId = playbackState.currentMedia?.id
    val currentlyPlayingPlaylistId = musicPlayer.currentlyPlayingPlaylistId
    val isPlaying = playbackState.status == PlaybackStatus.PLAYING
    val bottomContentPadding = LocalNativeBottomOverlayPadding.current
    val isIosNativeNavigation = LocalIosNavigationCallbacks.current != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
    ) {
        // 1. Refined Greeting Header
        val greetingText = getGreetingText()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (playlistState.sessionState is SessionState.Authenticated) {
                    val avatarUrl = playlistState.sessionState.userProfile.profilePicture?.image150
                    val context = LocalPlatformContext.current
                    val painter = rememberAsyncImagePainter(
                        model = remember(avatarUrl, context) {
                            ImageRequest.Builder(context)
                                .data(avatarUrl)
                                .size(120, 120)
                                .build()
                        }
                    )
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                            .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (avatarUrl != null) {
                            Image(
                                painter = painter,
                                contentDescription = "User Avatar",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = "User Profile",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                Column {
                    Text(
                        text = greetingText,
                        style = typography.headlineSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.3).sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (playlistState.sessionState is SessionState.Authenticated) {
                        Text(
                            text = playlistState.sessionState.userProfile.name,
                            style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (playlistState.sessionState is SessionState.Authenticated) {
                    Surface(
                        onClick = { onAction(PlaylistScreenAction.NotificationsClicked) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Notifications,
                                contentDescription = "Notifications",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                if (!isIosNativeNavigation) {
                    Surface(
                        onClick = { onAction(PlaylistScreenAction.SearchClicked) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = "Search",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        // 2. Edge-to-Edge Genre Filter Strip
        val genres = getTrackCategory()
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 10.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(genres, key = { it.name }) { genre ->
                val isSelected = genre == playlistState.selectedCategory
                val containerColor = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                }
                val contentColor = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                val borderColor = if (isSelected) {
                    Color.Transparent
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(containerColor)
                        .border(1.dp, borderColor, RoundedCornerShape(18.dp))
                        .clickable {
                            onAction(PlaylistScreenAction.ChangeTracksCategory(genre, playlistState.selectedTimeRange))
                        }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = genre.value,
                        style = typography.labelLarge.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 13.sp
                        ),
                        color = contentColor,
                        maxLines = 1
                    )
                }
            }
        }

        // 3. Top Tracks Section Header + Segmented Timeframe + See All
        val tracksHeading = if (playlistState.selectedCategory == TracksCategory.ALL) {
            "Top Tracks"
        } else {
            "Top ${playlistState.selectedCategory.value}"
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = tracksHeading,
                style = typography.titleLarge.copy(
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.2).sp
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        onAction(
                            PlaylistScreenAction.SeeAllTracksClicked(
                                categoryName = "${playlistState.selectedCategory.value} Trending",
                                queryPlaylist = playlistState.selectedCategory.value,
                                selectedTimeRange = playlistState.selectedTimeRange
                            )
                        )
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "See all",
                    style = typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "See All Tracks",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Compact segmented Time Frame control
        val timeRanges = getTimeRange()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            timeRanges.forEach { range ->
                val isSelected = range == playlistState.selectedTimeRange
                val label = when (range) {
                    TimeRange.WEEK -> "This Week"
                    TimeRange.MONTH -> "This Month"
                    TimeRange.ALLTIME -> "All Time"
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent
                        )
                        .clickable {
                            onAction(PlaylistScreenAction.ChangeTracksCategory(playlistState.selectedCategory, range))
                        }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 12.sp
                        ),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1
                    )
                }
            }
        }

        // 4. Ranked 3-Row Horizontal Track Chart Carousel
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(216.dp)
                .padding(top = 10.dp, bottom = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            if (playlistState.tracksLoading) {
                MusicLoadingSpinner(size = 30.dp)
            } else if (playlistState.tracksList.isEmpty()) {
                Text(
                    text = "No tracks found",
                    style = typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val columns = remember(playlistState.tracksList) {
                    playlistState.tracksList.chunked(3)
                }
                LazyRow(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    itemsIndexed(
                        items = columns,
                        key = { colIndex, chunk -> "${colIndex}-${chunk.firstOrNull()?.id.orEmpty()}" }
                    ) { colIndex, columnTracks ->
                        Column(
                            modifier = Modifier.width(284.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            columnTracks.forEachIndexed { rowIndex, track ->
                                val rank = colIndex * 3 + rowIndex + 1
                                val isPlayingThis = isPlaying && track.id == currentPlayingSongId
                                TrackCardItem(
                                    track = track,
                                    rank = rank,
                                    onClick = {
                                        onAction(
                                            PlaylistScreenAction.SongPressed(
                                                track.id,
                                                track.title,
                                                track.user,
                                                track.songIconList
                                            )
                                        )
                                    },
                                    onArtistClicked = { id, name ->
                                        onAction(PlaylistScreenAction.ArtistClicked(id, name))
                                    },
                                    isPlaying = isPlayingThis
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 5. Curated Playlist Shelves (Trending Now, Essential <Genre>, Hot <Genre>)
        ListOfCollections(
            playlistState = playlistState,
            lasItemReached = lasItemReached,
            onPlaylistClicked = { id, icon, createdBy, title, _ ->
                onAction(PlaylistScreenAction.PlaylistClicked(id, icon, createdBy, title))
            },
            onSeeAllClicked = { item, playListEnum, query ->
                onAction(PlaylistScreenAction.SeeAllClicked(item, playListEnum, query))
            },
            onArtistClicked = { id, name ->
                onAction(PlaylistScreenAction.ArtistClicked(id, name))
            },
            currentPlayingSongId = currentPlayingSongId,
            currentlyPlayingPlaylistId = currentlyPlayingPlaylistId,
            isPlaying = isPlaying
        )

        Spacer(modifier = Modifier.height(maxOf(28.dp, bottomContentPadding)))
    }
}

@Composable
fun TrackCardItem(
    track: TrackItem,
    onClick: () -> Unit,
    onArtistClicked: (String, String) -> Unit,
    isPlaying: Boolean = false,
    rank: Int? = null
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val context = LocalPlatformContext.current
    val artworkUrl = track.songIconList.songImageURL150px.ifBlank {
        track.songIconList.songImageURL480px
    }
    val painter = rememberAsyncImagePainter(
        model = remember(artworkUrl, context) {
            ImageRequest.Builder(context)
                .data(artworkUrl)
                .size(160, 160)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .crossfade(false)
                .build()
        }
    )
    val state by painter.state.collectAsState()

    val containerColor = if (isPlaying) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    }
    val borderColor = if (isPlaying) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.10f)
    }

    val durationText = remember(track.duration) { formatCompactDuration(track.duration) }
    val playsText = remember(track.playCount) {
        if (track.playCount > 0) "${formatCount(track.playCount)} plays" else ""
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(62.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(containerColor)
            .border(0.75.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (rank != null) {
            Box(
                modifier = Modifier.width(24.dp),
                contentAlignment = Alignment.Center
            ) {
                val rankColor = when (rank) {
                    1 -> if (isDark) Color(0xFFFFD54F) else Color(0xFF8A5A00)
                    2 -> if (isDark) Color(0xFFE2E8F0) else Color(0xFF334155)
                    3 -> if (isDark) Color(0xFFFDBA74) else Color(0xFF9A3412)
                    else -> if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    text = "$rank",
                    style = typography.labelMedium.copy(
                        fontWeight = if (rank <= 3) FontWeight.ExtraBold else FontWeight.SemiBold,
                        fontSize = 12.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = rankColor
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
        }

        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (state is AsyncImagePainter.State.Loading) {
                AnimatedShimmer(48.dp, 48.dp)
            }
            if (isPlaying) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center
                ) {
                    NowPlayingIndicator(
                        size = 18.dp,
                        color = Color.White
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = track.title,
                style = typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp
                ),
                color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(2.dp))

            val artistId = track._data.user.id
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.then(
                    if (artistId.isNotBlank()) {
                        Modifier.clickable { onArtistClicked(artistId, track.user) }
                    } else Modifier
                )
            ) {
                Text(
                    text = track.user,
                    style = typography.bodySmall.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (track.isVerified) {
                    Spacer(modifier = Modifier.width(3.dp))
                    Icon(
                        imageVector = Icons.Default.Verified,
                        contentDescription = "Verified",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(12.dp)
                    )
                }
                if (playsText.isNotEmpty() || durationText.isNotEmpty()) {
                    val suffix = buildString {
                        if (playsText.isNotEmpty()) append(" · $playsText")
                        else if (durationText.isNotEmpty()) append(" · $durationText")
                    }
                    Text(
                        text = suffix,
                        style = typography.labelSmall.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

private fun formatCompactDuration(durationSeconds: Int): String {
    if (durationSeconds <= 0) return ""
    val minutes = durationSeconds / 60
    val seconds = durationSeconds % 60
    val secStr = if (seconds < 10) "0$seconds" else "$seconds"
    return "$minutes:$secStr"
}
