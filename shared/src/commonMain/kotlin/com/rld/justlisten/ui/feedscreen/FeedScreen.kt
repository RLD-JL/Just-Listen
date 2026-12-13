package com.rld.justlisten.ui.feedscreen

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import com.rld.justlisten.ui.components.MusicLoadingSpinner
import com.rld.justlisten.ui.components.NowPlayingIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.repositories.LibraryRepository
import com.rld.justlisten.media.MusicPlayer
import com.rld.justlisten.media.PlaybackStatus
import com.rld.justlisten.ui.LocalMusicPlayer
import com.rld.justlisten.ui.actions.FeedAction
import com.rld.justlisten.ui.artistprofile.components.ConnectPromptDialog
import com.rld.justlisten.ui.components.AnimatedShimmer
import com.rld.justlisten.ui.components.MusicLoadingScreen
import com.rld.justlisten.navigation.LocalNativeBottomOverlayPadding
import com.rld.justlisten.navigation.LocalUseNativeNavigation
import com.rld.justlisten.ui.seeallscreen.formatCount
import com.rld.justlisten.ui.theme.typography
import com.rld.justlisten.viewmodel.feed.FeedState
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.viewmodel.feed.FeedTab
import com.rld.justlisten.viewmodel.feed.FeedFilter
import com.rld.justlisten.viewmodel.feed.FeedFormat
import com.rld.justlisten.viewmodel.screens.playlist.getTrackCategory
import com.rld.justlisten.viewmodel.screens.playlist.getTimeRange
import com.rld.justlisten.viewmodel.screens.playlist.TimeRange
import com.rld.justlisten.viewmodel.screens.playlist.TracksCategory
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import org.jetbrains.compose.resources.painterResource
import justlisten.shared.generated.resources.Res
import justlisten.shared.generated.resources.ic_repost

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
    feedState: FeedState,
    musicPlayer: MusicPlayer,
    libraryRepository: LibraryRepository,
    onAction: (FeedAction) -> Unit
) {
    val playbackState by musicPlayer.playbackState.collectAsState()
    val currentPlayingSongId = playbackState.currentMedia?.id
    val isPlaying = playbackState.status == PlaybackStatus.PLAYING
    val useNativeNavigation = LocalUseNativeNavigation.current
    val bottomContentPadding = maxOf(80.dp, LocalNativeBottomOverlayPadding.current)
    if (feedState.showConnectPrompt) {
        ConnectPromptDialog(
            onDismissRequest = { onAction(FeedAction.DismissConnectPrompt) },
            onConnectClick = { onAction(FeedAction.ConnectAudiusPressed) }
        )
    }

    Scaffold(
        contentWindowInsets = if (useNativeNavigation) {
            WindowInsets(0, 0, 0, 0)
        } else {
            ScaffoldDefaults.contentWindowInsets
        },
        containerColor = if (useNativeNavigation) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                title = {
                    Text(
                        text = "Music Feed",
                        style = typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                actions = {
                    // Pull to refresh is used instead of a corner button
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            // Tab Selection (Following vs Trending)
            PrimaryTabRow(
                selectedTabIndex = feedState.selectedTab.ordinal,
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.primary,
                divider = { HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)) }
            ) {
                Tab(
                    selected = feedState.selectedTab == FeedTab.FOLLOWING,
                    onClick = { onAction(FeedAction.SelectTab(FeedTab.FOLLOWING)) },
                    text = { Text("Following", fontWeight = FontWeight.Bold) }
                )
                Tab(
                    selected = feedState.selectedTab == FeedTab.TRENDING,
                    onClick = { onAction(FeedAction.SelectTab(FeedTab.TRENDING)) },
                    text = { Text("Trending", fontWeight = FontWeight.Bold) }
                )
            }

            // Filter Chips Bar
            if (feedState.selectedTab == FeedTab.FOLLOWING && !feedState.isGuest) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    // Row 1: All/Originals/Reposts
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FeedFilter.values().forEach { filter ->
                            val isSelected = feedState.personalFilter == filter
                            val label = when (filter) {
                                FeedFilter.ALL -> "All Feed"
                                FeedFilter.ORIGINAL -> "Originals"
                                FeedFilter.REPOST -> "Reposts"
                            }
                            FilterPill(
                                text = label,
                                isSelected = isSelected,
                                onClick = { onAction(FeedAction.SetPersonalFilter(filter)) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Row 2: All/Tracks/Playlists/Albums
                    androidx.compose.foundation.lazy.LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(FeedFormat.values().toList(), key = { it.name }) { format ->
                            val isSelected = feedState.personalFormat == format
                            val label = when (format) {
                                FeedFormat.ALL -> "All Formats"
                                FeedFormat.TRACKS -> "Tracks"
                                FeedFormat.PLAYLISTS -> "Playlists"
                                FeedFormat.ALBUMS -> "Albums"
                            }
                            FilterPill(
                                text = label,
                                isSelected = isSelected,
                                onClick = { onAction(FeedAction.SetPersonalFormat(format)) }
                            )
                        }
                    }
                }
            } else if (feedState.selectedTab == FeedTab.TRENDING) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Compact segmented Time Frame control
                    val timeRanges = getTimeRange()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        timeRanges.forEach { range ->
                            val isSelected = feedState.trendingTimeRange == range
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
                                    .clickable { onAction(FeedAction.SetTrendingTimeRange(range)) }
                                    .padding(vertical = 7.dp),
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

                    // Slim Genres strip
                    val genres = getTrackCategory()
                    androidx.compose.foundation.lazy.LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(genres, key = { it.name }) { genre ->
                            val isSelected = feedState.trendingCategory == genre
                            FilterPill(
                                text = genre.value,
                                isSelected = isSelected,
                                onClick = { onAction(FeedAction.SetTrendingCategory(genre)) }
                            )
                        }
                    }
                }
            }

            // Main Content Area with Pull-to-refresh
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (feedState.selectedTab == FeedTab.FOLLOWING && feedState.isGuest) {
                    GuestFeedPrompt(onConnectClick = { onAction(FeedAction.ConnectAudiusPressed) })
                } else {
                    val pullState = rememberPullToRefreshState()
                    PullToRefreshBox(
                        isRefreshing = feedState.isRefreshing,
                        onRefresh = { onAction(FeedAction.Refresh) },
                        state = pullState,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (feedState.isLoading && feedState.items.isEmpty()) {
                            MusicLoadingScreen(showText = true)
                        } else if (feedState.items.isEmpty()) {
                            EmptyFeedScreen()
                        } else {
                            val listState = rememberLazyListState()
                            LaunchedEffect(
                                feedState.selectedTab,
                                feedState.trendingCategory,
                                feedState.trendingTimeRange,
                                feedState.personalFilter,
                                feedState.personalFormat
                            ) {
                                listState.scrollToItem(0)
                            }
                            LaunchedEffect(
                                listState,
                                feedState.isLoading,
                                feedState.lastItemReached,
                                feedState.items.size,
                                feedState.selectedTab
                            ) {
                                snapshotFlow {
                                    val totalItemsCount = listState.layoutInfo.totalItemsCount
                                    val lastVisibleItemIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                                    totalItemsCount > 0 && lastVisibleItemIndex >= totalItemsCount - 4
                                }.distinctUntilChanged().collect { shouldLoad ->
                                    if (shouldLoad && !feedState.lastItemReached && !feedState.isLoading) {
                                        onAction(FeedAction.LoadMore)
                                    }
                                }
                            }

                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    top = if (feedState.selectedTab == FeedTab.TRENDING) 4.dp else 8.dp,
                                    bottom = bottomContentPadding
                                )
                            ) {
                                if (feedState.selectedTab == FeedTab.TRENDING) {
                                    item(key = "trending_chart_header") {
                                        TrendingChartHeader(
                                            category = feedState.trendingCategory,
                                            timeRange = feedState.trendingTimeRange,
                                            onPlayAll = {
                                                feedState.items.firstOrNull()?.let { firstTrack ->
                                                    onAction(FeedAction.SongPressed(firstTrack.id))
                                                }
                                            }
                                        )
                                    }
                                    itemsIndexed(feedState.items, key = { _, item -> item.id }) { index, item ->
                                        val isPlayingThisSong = isPlaying && item.id == currentPlayingSongId
                                        TrendingChartRow(
                                            rank = index + 1,
                                            playlistItem = item,
                                            onAction = onAction,
                                            isPlaying = isPlayingThisSong
                                        )
                                        if (index < feedState.items.lastIndex) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(start = 104.dp, end = 16.dp),
                                                thickness = 0.5.dp,
                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                                            )
                                        }
                                    }
                                } else {
                                    itemsIndexed(feedState.items, key = { _, item -> item.id }) { index, item ->
                                        val isPlayingThisSong = isPlaying && item.id == currentPlayingSongId
                                        FeedTimelineRow(
                                            playlistItem = item,
                                            onAction = onAction,
                                            isLast = index == feedState.items.size - 1,
                                            feedState = feedState,
                                            isPlaying = isPlayingThisSong
                                        )
                                    }
                                }
                                if (feedState.isLoading && feedState.items.isNotEmpty()) {
                                    item(key = "feed_loading_more") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(72.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            MusicLoadingSpinner(size = 26.dp, color = MaterialTheme.colorScheme.primary)
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = "Loading more...",
                                                style = typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                } else if (feedState.selectedTab == FeedTab.TRENDING && feedState.lastItemReached && feedState.items.isNotEmpty()) {
                                    item(key = "trending_chart_end") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 20.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "End of chart · ${feedState.items.size} tracks",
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
    }
}

@Composable
fun GuestFeedPrompt(onConnectClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Lock,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(72.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Your Personalized Feed",
            style = typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Connect your Audius account to view updates, releases, and reposts from the artists you follow.",
            style = typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onConnectClick,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth(0.6f)
                .height(48.dp)
        ) {
            Text(text = "Connect Account", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun EmptyFeedScreen() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.MusicVideo,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(64.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Feed is empty",
            style = typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Follow artists to see their uploads and reposts in your personalized feed!",
            style = typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

@Composable
fun FeedTimelineRow(
    playlistItem: PlaylistItem,
    onAction: (FeedAction) -> Unit,
    isLast: Boolean,
    feedState: FeedState,
    isPlaying: Boolean = false
) {
    val isPlaylist = playlistItem._data.isPlaylist
    val isRepostActivity = playlistItem.isReposted || 
            playlistItem._data.followeeReposts.isNotEmpty() ||
            (feedState.selectedTab == FeedTab.FOLLOWING && feedState.personalFilter == FeedFilter.REPOST)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.Top
    ) {
        // Left side: Solid vertical connector timeline
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(36.dp)
                // Let's constrain height dynamically by placing timeline components
        ) {
            Spacer(modifier = Modifier.height(12.dp))
            // Action Badge
            val badgeTint = if (isRepostActivity) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary

            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(badgeTint.copy(alpha = 0.15f))
                    .border(1.5.dp, badgeTint, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isRepostActivity) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_repost),
                        contentDescription = null,
                        tint = badgeTint,
                        modifier = Modifier.size(14.dp)
                    )
                } else {
                    val badgeIcon = if (isPlaylist) Icons.AutoMirrored.Filled.QueueMusic else Icons.Default.PlayArrow
                    Icon(
                        imageVector = badgeIcon,
                        contentDescription = null,
                        tint = badgeTint,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            if (!isLast) {
                // Vertical Line
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(130.dp)
                        .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f))
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Right side: Premium activity feed card
        Card(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp)
                .clip(RoundedCornerShape(16.dp))
                .clickable {
                    if (playlistItem._data.isPlaylist) {
                        onAction(
                            FeedAction.PlaylistClicked(
                                playlistId = playlistItem.id,
                                playlistIcon = playlistItem.songIconList.songImageURL480px,
                                createdBy = playlistItem.user,
                                title = playlistItem.playlistTitle.ifBlank { playlistItem.title }
                            )
                        )
                    } else {
                        onAction(FeedAction.SongPressed(playlistItem.id))
                    }
                },
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            )
        ) {
            val context = LocalPlatformContext.current
            val imagePainter = rememberAsyncImagePainter(
                model = remember(playlistItem.songIconList.songImageURL480px, context) {
                    ImageRequest.Builder(context)
                        .data(playlistItem.songIconList.songImageURL480px)
                        .size(200, 200)
                        .build()
                }
            )
            val imageState by imagePainter.state.collectAsState()

            Column(modifier = Modifier.padding(12.dp)) {
                // 1. Activity Header (Artist Name + activity detail on left / Date on top right)
                val formattedDate = remember(playlistItem.releaseDate) { formatDate(playlistItem.releaseDate) }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val primaryColor = MaterialTheme.colorScheme.primary
                    val annotatedText = remember(playlistItem.user, isRepostActivity, isPlaylist, primaryColor) {
                        buildAnnotatedString {
                            withStyle(style = SpanStyle(fontWeight = FontWeight.Bold, color = primaryColor)) {
                                append(playlistItem.user)
                            }
                            append(" ")
                            append(if (isRepostActivity) "reposted" else "uploaded")
                            append(" ")
                            append(if (isPlaylist) "a playlist" else "a track")
                        }
                    }

                    val artistId = playlistItem._data.user.id
                    val artistClickAction = if (artistId.isNotBlank()) {
                        { onAction(FeedAction.ArtistClicked(artistId, playlistItem.user)) }
                    } else null

                    Text(
                        text = annotatedText,
                        style = typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (artistClickAction != null) {
                                    Modifier.clickable(onClick = artistClickAction)
                                } else {
                                    Modifier
                                }
                            )
                    )

                    if (formattedDate.isNotEmpty()) {
                        Text(
                            text = formattedDate,
                            style = typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 2. Card body (Image + Title)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(60.dp)
                            .clip(RoundedCornerShape(8.dp))
                    ) {
                        Image(
                            painter = imagePainter,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (imageState is AsyncImagePainter.State.Loading) {
                            AnimatedShimmer(60.dp, 60.dp)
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

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = playlistItem.playlistTitle.ifBlank { playlistItem.title },
                            style = typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "by ${playlistItem.user}",
                                style = typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (playlistItem.isVerified) {
                                Spacer(modifier = Modifier.width(3.dp))
                                Icon(
                                    imageVector = Icons.Default.Verified,
                                    contentDescription = "Verified",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 3. Footer Action buttons (repost, favorite, comment)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Repost button
                    Row(
                        modifier = Modifier
                            .clickable {
                                onAction(
                                    FeedAction.RepostPressed(
                                        playlistItem.id,
                                        !playlistItem.isReposted,
                                        isPlaylist
                                    )
                                )
                            }
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_repost),
                            contentDescription = null,
                            tint = if (playlistItem.isReposted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = formatCount(playlistItem.repostCount),
                            style = typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    // Favorite button
                    Row(
                        modifier = Modifier
                            .clickable {
                                onAction(
                                    FeedAction.FavoritePressed(
                                        playlistItem.id,
                                        playlistItem.title,
                                        playlistItem._data.user,
                                        playlistItem.songIconList,
                                        !playlistItem.isFavorite
                                    )
                                )
                            }
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (playlistItem.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = null,
                            tint = if (playlistItem.isFavorite) Color.Red else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = formatCount(playlistItem.favoriteCount),
                            style = typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    // Comment button
                    Row(
                        modifier = Modifier
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Comment,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = formatCount(playlistItem.commentCount),
                            style = typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    // Plays count text
                    Text(
                        text = "${formatCount(playlistItem.playCount)} ${if (playlistItem.playCount == 1) "Play" else "Plays"}",
                        style = typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun formatDate(dateStr: String?): String {
    if (dateStr.isNullOrBlank()) return ""
    return try {
        val instant = kotlinx.datetime.Instant.parse(dateStr)
        val localDate = instant.toLocalDateTime(TimeZone.currentSystemDefault()).date
        val month = localDate.month.name.lowercase().replaceFirstChar { it.uppercase() }.take(3)
        "$month ${localDate.day}, ${localDate.year}"
    } catch (e: Exception) {
        try {
            val parts = dateStr.substringBefore("T").split("-")
            if (parts.size == 3) {
                val year = parts[0]
                val monthInt = parts[1].toIntOrNull() ?: 1
                val day = parts[2].toIntOrNull() ?: 1
                val months = listOf("", "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
                val monthStr = months.getOrNull(monthInt) ?: "Jan"
                "$monthStr $day, $year"
            } else {
                dateStr
            }
        } catch (ex: Exception) {
            dateStr
        }
    }
}

@Composable
private fun TrendingChartHeader(
    category: TracksCategory,
    timeRange: TimeRange,
    onPlayAll: () -> Unit
) {
    val chartTitle = if (category == TracksCategory.ALL) "Top Tracks" else "Top ${category.value}"
    val timeLabel = when (timeRange) {
        TimeRange.WEEK -> "This Week"
        TimeRange.MONTH -> "This Month"
        TimeRange.ALLTIME -> "All Time"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = chartTitle,
                style = typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = timeLabel,
                style = typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Surface(
            onClick = onPlayAll,
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play All",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Play All",
                    style = typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}

@Composable
private fun TrendingChartRow(
    rank: Int,
    playlistItem: PlaylistItem,
    onAction: (FeedAction) -> Unit,
    isPlaying: Boolean = false
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val context = LocalPlatformContext.current
    val imagePainter = rememberAsyncImagePainter(
        model = remember(playlistItem.songIconList.songImageURL480px, context) {
            ImageRequest.Builder(context)
                .data(playlistItem.songIconList.songImageURL480px)
                .size(180, 180)
                .build()
        }
    )
    val imageState by imagePainter.state.collectAsState()

    val rowBackground = if (isPlaying) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    } else {
        Color.Transparent
    }

    val artistId = playlistItem._data.user.id
    val durationText = remember(playlistItem.duration) { formatTrackDuration(playlistItem.duration) }
    val metaLine = remember(playlistItem.playCount, durationText) {
        val plays = "${formatCount(playlistItem.playCount)} ${if (playlistItem.playCount == 1) "play" else "plays"}"
        if (durationText.isNotEmpty()) "$plays · $durationText" else plays
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(rowBackground)
            .clickable { onAction(FeedAction.SongPressed(playlistItem.id)) }
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Rank indicator
        Box(
            modifier = Modifier.width(34.dp),
            contentAlignment = Alignment.Center
        ) {
            if (rank in 1..3) {
                val (badgeTextColor, badgeBgColor) = when (rank) {
                    1 -> if (isDark) Color(0xFFFFD54F) to Color(0xFFFFD54F).copy(alpha = 0.16f)
                         else Color(0xFF8A5A00) to Color(0xFFFFC107).copy(alpha = 0.22f)
                    2 -> if (isDark) Color(0xFFE2E8F0) to Color(0xFFCBD5E1).copy(alpha = 0.16f)
                         else Color(0xFF334155) to Color(0xFF94A3B8).copy(alpha = 0.24f)
                    else -> if (isDark) Color(0xFFFDBA74) to Color(0xFFFB923C).copy(alpha = 0.16f)
                         else Color(0xFF9A3412) to Color(0xFFEA580C).copy(alpha = 0.18f)
                }
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(badgeBgColor),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "$rank",
                        style = typography.labelMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = badgeTextColor
                    )
                }
            } else {
                Text(
                    text = "$rank",
                    style = typography.bodySmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.width(6.dp))

        // Crisp Artwork
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Image(
                painter = imagePainter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (imageState is AsyncImagePainter.State.Loading) {
                AnimatedShimmer(52.dp, 52.dp)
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

        Spacer(modifier = Modifier.width(12.dp))

        // Track Title + Artist + Compact Metadata
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlistItem.title.ifBlank { playlistItem.playlistTitle },
                style = typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                ),
                color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = if (artistId.isNotBlank()) {
                    Modifier.clickable { onAction(FeedAction.ArtistClicked(artistId, playlistItem.user)) }
                } else {
                    Modifier
                }
            ) {
                Text(
                    text = playlistItem.user,
                    style = typography.bodySmall.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (playlistItem.isVerified) {
                    Spacer(modifier = Modifier.width(3.dp))
                    Icon(
                        imageVector = Icons.Default.Verified,
                        contentDescription = "Verified",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = metaLine,
                style = typography.labelSmall.copy(fontSize = 11.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        // Compact inline Favorite button
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable {
                    onAction(
                        FeedAction.FavoritePressed(
                            playlistItem.id,
                            playlistItem.title,
                            playlistItem._data.user,
                            playlistItem.songIconList,
                            !playlistItem.isFavorite
                        )
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (playlistItem.isFavorite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = if (playlistItem.isFavorite) "Remove from favorites" else "Add to favorites",
                tint = if (playlistItem.isFavorite) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        }

        // Compact inline Repost button
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable {
                    onAction(
                        FeedAction.RepostPressed(
                            playlistItem.id,
                            !playlistItem.isReposted,
                            playlistItem._data.isPlaylist
                        )
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_repost),
                contentDescription = if (playlistItem.isReposted) "Undo repost" else "Repost",
                tint = if (playlistItem.isReposted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

private fun formatTrackDuration(durationSeconds: Int): String {
    if (durationSeconds <= 0) return ""
    val minutes = durationSeconds / 60
    val seconds = durationSeconds % 60
    val secStr = if (seconds < 10) "0$seconds" else "$seconds"
    return "$minutes:$secStr"
}

@Composable
fun FilterPill(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val backgroundColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    }
    val textColor = if (isSelected) {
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
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(backgroundColor)
            .border(
                width = 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(16.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = typography.bodyMedium.copy(
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 12.sp
            ),
            color = textColor,
            maxLines = 1
        )
    }
}
