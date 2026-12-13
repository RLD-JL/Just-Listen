package com.rld.justlisten.ui.seeallscreen

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import com.rld.justlisten.media.PlaybackStatus
import com.rld.justlisten.navigation.LocalNativeBottomOverlayPadding
import com.rld.justlisten.navigation.LocalUseNativeNavigation
import com.rld.justlisten.ui.LocalMusicPlayer
import com.rld.justlisten.ui.actions.SeeAllAction
import com.rld.justlisten.ui.components.AnimatedShimmer
import com.rld.justlisten.ui.components.MusicLoadingScreen
import com.rld.justlisten.ui.components.MusicLoadingSpinner
import com.rld.justlisten.ui.components.NowPlayingIndicator
import com.rld.justlisten.ui.theme.typography
import com.rld.justlisten.viewmodel.interfaces.Item
import com.rld.justlisten.viewmodel.screens.playlist.PlayListEnum
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.viewmodel.screens.search.TrackItem
import com.rld.justlisten.viewmodel.seeall.SeeAllState
import justlisten.shared.generated.resources.Res
import justlisten.shared.generated.resources.ic_repost
import kotlinx.coroutines.flow.distinctUntilChanged
import org.jetbrains.compose.resources.painterResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeeAllScreen(
    seeAllState: SeeAllState,
    onAction: (SeeAllAction) -> Unit
) {
    val useNativeNavigation = LocalUseNativeNavigation.current
    val bottomContentPadding = LocalNativeBottomOverlayPadding.current
    val musicPlayer = LocalMusicPlayer.current
    val playbackState by musicPlayer.playbackState.collectAsState()
    val currentPlayingSongId = playbackState.currentMedia?.id
    val currentlyPlayingPlaylistId = musicPlayer.currentlyPlayingPlaylistId
    val isPlaying = playbackState.status == PlaybackStatus.PLAYING

    Scaffold(
        contentWindowInsets = if (useNativeNavigation) {
            WindowInsets(0, 0, 0, 0)
        } else {
            ScaffoldDefaults.contentWindowInsets
        },
        containerColor = if (useNativeNavigation) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = {
            if (!useNativeNavigation) {
                TopAppBar(
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    title = {
                        Text(
                            text = seeAllState.title,
                            style = typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { onAction(SeeAllAction.BackPressed) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            PullToRefreshBox(
                isRefreshing = seeAllState.isRefreshing,
                onRefresh = { onAction(SeeAllAction.Refresh) },
                modifier = Modifier.fillMaxSize()
            ) {
                if (seeAllState.isLoading && seeAllState.items.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MusicLoadingScreen(showText = true)
                    }
                } else if (seeAllState.items.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "No playlists found",
                            style = typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    val gridState = rememberLazyGridState()
                    LaunchedEffect(
                        gridState,
                        seeAllState.lastItemReached,
                        seeAllState.isLoading,
                        seeAllState.isRefreshing,
                        seeAllState.items.size
                    ) {
                        snapshotFlow {
                            val totalItemsCount = gridState.layoutInfo.totalItemsCount
                            val lastVisibleItemIndex = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                            totalItemsCount > 0 && lastVisibleItemIndex >= totalItemsCount - 4
                        }.distinctUntilChanged().collect { shouldLoad ->
                            if (shouldLoad && !seeAllState.lastItemReached && !seeAllState.isLoading && !seeAllState.isRefreshing) {
                                onAction(SeeAllAction.LoadMore(seeAllState.items.size))
                            }
                        }
                    }

                    val subtitle = remember(seeAllState.playlistEnum, seeAllState.queryPlaylist) {
                        when (seeAllState.playlistEnum) {
                            PlayListEnum.TOP_PLAYLIST.name -> "Popular playlists across Audius"
                            PlayListEnum.REMIX.name -> "Curated ${seeAllState.queryPlaylist} collections"
                            PlayListEnum.HOT.name -> "Fresh ${seeAllState.queryPlaylist} playlists"
                            else -> "Explore playlists"
                        }
                    }

                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 156.dp),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = maxOf(28.dp, bottomContentPadding)
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // Collection summary bar
                        item(key = "see_all_header", span = { GridItemSpan(maxLineSpan) }) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = subtitle,
                                    style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                val countLabel = if (seeAllState.lastItemReached) {
                                    "${seeAllState.items.size} playlists"
                                } else {
                                    "${seeAllState.items.size}+ playlists"
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = countLabel,
                                        style = typography.labelSmall.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 11.sp
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        items(
                            items = seeAllState.items,
                            key = { item -> item.id }
                        ) { item ->
                            val isPlayingThisItem = isPlaying &&
                                (currentPlayingSongId == item.id || currentlyPlayingPlaylistId == item.id)

                            SeeAllGridCard(
                                item = item,
                                isPlaying = isPlayingThisItem,
                                onClick = {
                                    onAction(
                                        SeeAllAction.PlaylistClicked(
                                            playlistId = item.id,
                                            playlistIcon = item.songIconList.songImageURL480px,
                                            createdBy = item.user,
                                            title = item.playlistTitle.ifBlank { item.title }
                                        )
                                    )
                                },
                                onArtistClicked = { id, name ->
                                    onAction(SeeAllAction.ArtistClicked(id, name))
                                }
                            )
                        }

                        if (seeAllState.isLoading && seeAllState.items.isNotEmpty()) {
                            item(key = "see_all_loading_more", span = { GridItemSpan(maxLineSpan) }) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(68.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    MusicLoadingSpinner(size = 24.dp, color = MaterialTheme.colorScheme.primary)
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = "Loading more playlists...",
                                        style = typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else if (seeAllState.lastItemReached && seeAllState.items.isNotEmpty()) {
                            item(key = "see_all_end", span = { GridItemSpan(maxLineSpan) }) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "End of results · ${seeAllState.items.size} playlists",
                                        style = typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeeAllGridCard(
    item: Item,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onArtistClicked: (String, String) -> Unit
) {
    val context = LocalPlatformContext.current
    val painter = rememberAsyncImagePainter(
        model = remember(item.songIconList.songImageURL480px, context) {
            ImageRequest.Builder(context)
                .data(item.songIconList.songImageURL480px)
                .size(360, 360)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .build()
        }
    )
    val state by painter.state.collectAsState()

    val badgeText = remember(item.playCount, item.favoriteCount) {
        when {
            item.playCount > 0 -> formatCount(item.playCount)
            item.favoriteCount > 0 -> formatCount(item.favoriteCount)
            else -> ""
        }
    }

    val artistId = when (item) {
        is PlaylistItem -> item._data.user.id
        is TrackItem -> item._data.user.id
        else -> ""
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        // 1:1 Square Artwork Card matching Playlists Home tab
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = if (isPlaying) 1.5.dp else 0.75.dp,
                    color = if (isPlaying) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                    },
                    shape = RoundedCornerShape(14.dp)
                )
        ) {
            Image(
                painter = painter,
                contentDescription = item.playlistTitle.ifBlank { item.title },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (state is AsyncImagePainter.State.Loading) {
                AnimatedShimmer(180.dp, 180.dp)
            }

            if (badgeText.isNotEmpty() || isPlaying) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.58f))
                            )
                        )
                )
            }

            if (badgeText.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (item.playCount > 0) Icons.Default.PlayArrow else Icons.Default.Favorite,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(11.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = badgeText,
                        style = typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }

            if (isPlaying) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    NowPlayingIndicator(
                        size = 16.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Playlist Title
        Text(
            text = item.playlistTitle.ifBlank { item.title },
            style = typography.bodyMedium.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp
            ),
            color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        // Creator + Verified
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(top = 2.dp)
                .then(
                    if (artistId.isNotBlank()) {
                        Modifier.clickable { onArtistClicked(artistId, item.user) }
                    } else Modifier
                )
        ) {
            Text(
                text = item.user,
                style = typography.bodySmall.copy(fontSize = 12.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (item.isVerified) {
                Spacer(modifier = Modifier.width(3.dp))
                Icon(
                    imageVector = Icons.Default.Verified,
                    contentDescription = "Verified",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(12.dp)
                )
            }
        }

        // Compact social stats line (reposts + favorites)
        if (item.repostCount > 0 || item.favoriteCount > 0) {
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (item.repostCount > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_repost),
                            contentDescription = "Reposts",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = formatCount(item.repostCount),
                            style = typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                        )
                    }
                }
                if (item.favoriteCount > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = "Favorites",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = formatCount(item.favoriteCount),
                            style = typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SeeAllListItem(
    item: Item,
    onClick: () -> Unit,
    onArtistClicked: (String, String) -> Unit
) {
    val musicPlayer = LocalMusicPlayer.current
    val playbackState by musicPlayer.playbackState.collectAsState()
    val isPlayingThisItem = playbackState.status == PlaybackStatus.PLAYING &&
        (playbackState.currentMedia?.id == item.id || musicPlayer.currentlyPlayingPlaylistId == item.id)

    val context = LocalPlatformContext.current
    val painter = rememberAsyncImagePainter(
        model = remember(item.songIconList.songImageURL480px, context) {
            ImageRequest.Builder(context)
                .data(item.songIconList.songImageURL480px)
                .size(200, 200)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .build()
        }
    )
    val state by painter.state.collectAsState()

    val artistId = when (item) {
        is PlaylistItem -> item._data.user.id
        is TrackItem -> item._data.user.id
        else -> ""
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = 0.75.dp,
                color = if (isPlayingThisItem) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
                },
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (isPlayingThisItem) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Image(
                    painter = painter,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (state is AsyncImagePainter.State.Loading) {
                    AnimatedShimmer(60.dp, 60.dp)
                }
                if (isPlayingThisItem) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.5f)),
                        contentAlignment = Alignment.Center
                    ) {
                        NowPlayingIndicator(size = 18.dp, color = Color.White)
                    }
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = item.playlistTitle.ifBlank { item.title },
                    style = typography.bodyMedium.copy(fontWeight = FontWeight.Bold, fontSize = 14.sp),
                    color = if (isPlayingThisItem) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.then(
                        if (artistId.isNotBlank()) {
                            Modifier.clickable { onArtistClicked(artistId, item.user) }
                        } else Modifier
                    )
                ) {
                    Text(
                        text = item.user,
                        style = typography.bodySmall.copy(fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (item.isVerified) {
                        Spacer(modifier = Modifier.width(3.dp))
                        Icon(
                            imageVector = Icons.Default.Verified,
                            contentDescription = "Verified",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_repost),
                            contentDescription = "Reposts",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = formatCount(item.repostCount),
                            style = typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = "Favorites",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = formatCount(item.favoriteCount),
                            style = typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

fun formatCount(count: Int): String {
    return when {
        count >= 1_000_000 -> "${(count / 100_000).toFloat() / 10}M"
        count >= 1_000 -> "${(count / 100).toFloat() / 10}K"
        else -> count.toString()
    }
}
