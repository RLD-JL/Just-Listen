package com.rld.justlisten.ui.bottombars.playbar.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.rld.justlisten.datalayer.repositories.ArtistProfileRepository
import com.rld.justlisten.datalayer.repositories.LyricsRepository
import com.rld.justlisten.datalayer.repositories.LyricsResult
import com.rld.justlisten.datalayer.repositories.PlaylistRepository
import com.rld.justlisten.media.MediaMetadata
import com.rld.justlisten.media.MusicPlayer
import com.rld.justlisten.ui.LocalMusicPlayer
import com.rld.justlisten.ui.bottombars.playbar.components.upnext.UpNextQueueView
import com.rld.justlisten.ui.utils.PlatformBackHandler
import com.rld.justlisten.ui.utils.showToast
import com.rld.justlisten.viewmodel.player.PlayerUiState
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.ui.actions.PlayerAction
import justlisten.shared.generated.resources.Res
import justlisten.shared.generated.resources.action_add_to_queue
import justlisten.shared.generated.resources.action_play_track
import justlisten.shared.generated.resources.action_retry
import justlisten.shared.generated.resources.lyrics_instrumental
import justlisten.shared.generated.resources.lyrics_instrumental_subtitle
import justlisten.shared.generated.resources.lyrics_loading
import justlisten.shared.generated.resources.lyrics_not_found
import justlisten.shared.generated.resources.lyrics_not_found_for_track
import justlisten.shared.generated.resources.lyrics_play_track_prompt
import justlisten.shared.generated.resources.lyrics_seek_to
import justlisten.shared.generated.resources.lyrics_unsynced
import justlisten.shared.generated.resources.player_added_to_queue
import justlisten.shared.generated.resources.player_tab_lyrics
import justlisten.shared.generated.resources.player_tab_related
import justlisten.shared.generated.resources.player_tab_up_next
import justlisten.shared.generated.resources.related_empty
import justlisten.shared.generated.resources.related_empty_subtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

enum class TabsSheetState {
    COLLAPSED,
    EXPANDED
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlayerBottomTabs(
    maxHeight: Dp,
    bottomPadding: Dp,
    uiState: PlayerUiState,
    onAction: (PlayerAction) -> Unit
) {
    val musicPlayer = LocalMusicPlayer.current
    var selectedTab by remember { mutableStateOf(0) }
    val tabs = listOf(
        stringResource(Res.string.player_tab_up_next),
        stringResource(Res.string.player_tab_lyrics),
        stringResource(Res.string.player_tab_related),
    )
    val playlist by musicPlayer.currentPlaylist.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    val density = LocalDensity.current
    val bottomSafeArea = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
    val startAnchor = with(density) { 120.dp.toPx() }
    val endAnchor = with(density) { (maxHeight - 56.dp - bottomSafeArea).toPx() }
    val decayAnimationSpec = rememberSplineBasedDecay<Float>()

    val anchoredDraggableState = remember {
        AnchoredDraggableState(
            initialValue = TabsSheetState.COLLAPSED
        )
    }

    SideEffect {
        anchoredDraggableState.updateAnchors(
            DraggableAnchors {
                TabsSheetState.EXPANDED at startAnchor
                TabsSheetState.COLLAPSED at endAnchor
            }
        )
    }

    PlatformBackHandler(
        enabled = anchoredDraggableState.currentValue == TabsSheetState.EXPANDED
    ) {
        coroutineScope.launch {
            anchoredDraggableState.animateTo(TabsSheetState.COLLAPSED)
        }
    }

    val flingBehavior = AnchoredDraggableDefaults.flingBehavior(
        state = anchoredDraggableState,
        positionalThreshold = { distance: Float -> distance * 0.3f },
        animationSpec = spring(stiffness = 300f, dampingRatio = 0.8f)
    )

    val nestedScrollConnection = remember(anchoredDraggableState, startAnchor, endAnchor, flingBehavior) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val delta = available.y
                val offset = anchoredDraggableState.offset
                if (!offset.isNaN()) {
                    val isIntermediate = offset > startAnchor && offset < endAnchor
                    if (isIntermediate || (delta < 0f && offset > startAnchor)) {
                        val consumed = anchoredDraggableState.dispatchRawDelta(delta)
                        return Offset(0f, consumed)
                    }
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                val delta = available.y
                if (delta > 0f) {
                    val consumedByDraggable = anchoredDraggableState.dispatchRawDelta(delta)
                    return Offset(0f, consumedByDraggable)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val offset = anchoredDraggableState.offset
                if (!offset.isNaN() && offset > startAnchor && offset < endAnchor) {
                    val scrollScope = object : ScrollScope {
                        override fun scrollBy(pixels: Float): Float {
                            return anchoredDraggableState.dispatchRawDelta(pixels)
                        }
                    }
                    with(flingBehavior) {
                        scrollScope.performFling(available.y)
                    }
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val scrollScope = object : ScrollScope {
                    override fun scrollBy(pixels: Float): Float {
                        return anchoredDraggableState.dispatchRawDelta(pixels)
                    }
                }
                with(flingBehavior) {
                    scrollScope.performFling(available.y)
                }
                return available
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(maxHeight - 120.dp - bottomSafeArea)
            .offset {
                val offset = anchoredDraggableState.offset
                IntOffset(
                    0,
                    if (offset.isNaN()) endAnchor.toInt() else offset.toInt()
                )
            }
            .nestedScroll(nestedScrollConnection)
            .anchoredDraggable(
                state = anchoredDraggableState,
                orientation = Orientation.Vertical,
                flingBehavior = flingBehavior
            )
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .background(Color.Black.copy(alpha = 0.95f))
            .clickable(enabled = false) {}
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Drag handle header
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clickable {
                        coroutineScope.launch {
                            val target =
                                if (anchoredDraggableState.currentValue == TabsSheetState.COLLAPSED)
                                    TabsSheetState.EXPANDED
                                else
                                    TabsSheetState.COLLAPSED
                            anchoredDraggableState.animateTo(target)
                        }
                    }
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.3f))
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        tabs.forEachIndexed { index, tab ->
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics {
                                        role = Role.Tab
                                        selected = selectedTab == index
                                    }
                                    .clickable {
                                        selectedTab = index
                                        if (anchoredDraggableState.currentValue == TabsSheetState.COLLAPSED) {
                                            coroutineScope.launch {
                                                anchoredDraggableState.animateTo(TabsSheetState.EXPANDED)
                                            }
                                        }
                                    }
                            ) {
                                Text(
                                    text = tab,
                                    color = if (selectedTab == index) Color.White else Color.White.copy(
                                        alpha = 0.6f
                                    ),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.1f), thickness = 1.dp)

            // Tab Content
            Box(modifier = Modifier.weight(1f)) {
                PlayerTabBody(
                    selectedTab = selectedTab,
                    playlist = playlist,
                    uiState = uiState,
                    musicPlayer = musicPlayer,
                    bottomPadding = bottomPadding,
                    onAction = onAction,
                )
            }
        }
    }
}

/**
 * Always-open side pane for unfolded foldables, tablets, and Surface Duo / Book mode
 * (Apple Music / YouTube Music style: live Up Next / Lyrics / Related alongside the player).
 */
@Composable
fun PlayerTabsSidePane(
    uiState: PlayerUiState,
    bottomPadding: Dp,
    onAction: (PlayerAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val musicPlayer = LocalMusicPlayer.current
    val playlist by musicPlayer.currentPlaylist.collectAsState()
    var selectedTab by remember { mutableStateOf(0) }
    val tabs = listOf(
        stringResource(Res.string.player_tab_up_next),
        stringResource(Res.string.player_tab_lyrics),
        stringResource(Res.string.player_tab_related),
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Color.Black.copy(alpha = 0.42f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, tab ->
                val isSelected = selectedTab == index
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics {
                            role = Role.Tab
                            selected = isSelected
                        }
                        .clickable { selectedTab = index }
                ) {
                    Text(
                        text = tab,
                        color = if (isSelected) Color.White else Color.White.copy(alpha = 0.58f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .width(28.dp)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary
                                else Color.Transparent
                            )
                    )
                }
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.12f), thickness = 1.dp)

        Box(modifier = Modifier.weight(1f)) {
            PlayerTabBody(
                selectedTab = selectedTab,
                playlist = playlist,
                uiState = uiState,
                musicPlayer = musicPlayer,
                bottomPadding = bottomPadding,
                onAction = onAction,
            )
        }
    }
}

@Composable
private fun PlayerTabBody(
    selectedTab: Int,
    playlist: List<MediaMetadata>,
    uiState: PlayerUiState,
    musicPlayer: MusicPlayer,
    bottomPadding: Dp,
    onAction: (PlayerAction) -> Unit,
) {
    when (selectedTab) {
        0 -> { // UP NEXT
            UpNextQueueView(
                playlist = playlist,
                uiState = uiState,
                onAction = onAction,
            )
        }

        1 -> { // LYRICS
            SyncedLyricsTab(
                currentMedia = uiState.playbackState?.currentMedia,
                musicPlayer = musicPlayer,
                bottomPadding = bottomPadding,
            )
        }

        2 -> { // RELATED
            RelatedTracksTab(
                currentMedia = uiState.playbackState?.currentMedia,
                recommendedSongs = uiState.recommendedSongs,
                musicPlayer = musicPlayer,
                onAction = onAction,
                bottomPadding = bottomPadding,
            )
        }
    }
}

@Composable
private fun SyncedLyricsTab(
    currentMedia: MediaMetadata?,
    musicPlayer: MusicPlayer,
    bottomPadding: Dp,
) {
    val lyricsRepository: LyricsRepository = koinInject()
    var isLoading by remember { mutableStateOf(false) }
    var lyricsResult by remember { mutableStateOf<LyricsResult?>(null) }
    var retryCount by remember { mutableStateOf(0) }

    LaunchedEffect(currentMedia?.id, currentMedia?.title, currentMedia?.artist, retryCount) {
        if (currentMedia == null || currentMedia.title.isBlank()) {
            lyricsResult = null
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        lyricsResult = try {
            val durationSec = (currentMedia.duration / 1000L).toInt().takeIf { it > 0 }
            lyricsRepository.getLyrics(
                trackTitle = currentMedia.title,
                artistName = currentMedia.artist,
                durationSeconds = durationSec,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            isLoading = false
        }
    }

    when {
        isLoading -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(32.dp)
                    )
                    Text(
                        text = stringResource(Res.string.lyrics_loading),
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 14.sp
                    )
                }
            }
        }

        lyricsResult?.syncedLines?.isNotEmpty() == true -> {
            val syncedLines = lyricsResult!!.syncedLines
            val playbackPosition by musicPlayer.playbackPosition.collectAsState()
            val listState = rememberLazyListState()

            val activeIndex = remember(syncedLines, playbackPosition) {
                syncedLines.indexOfLast { it.timeMs <= playbackPosition }
            }

            LaunchedEffect(activeIndex) {
                if (activeIndex >= 0 && !listState.isScrollInProgress) {
                    listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 24.dp,
                    end = 24.dp,
                    top = 20.dp,
                    bottom = maxOf(48.dp, bottomPadding + 32.dp)
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                itemsIndexed(
                    items = syncedLines,
                    key = { index, line -> "${line.timeMs}_$index" }
                ) { index, line ->
                    val isActive = index == activeIndex
                    val isPast = activeIndex >= 0 && index < activeIndex
                    val targetColor by animateColorAsState(
                        targetValue = when {
                            isActive -> Color.White
                            isPast -> Color.White.copy(alpha = 0.42f)
                            else -> Color.White.copy(alpha = 0.62f)
                        }
                    )

                    val seekToLyricDescription = stringResource(Res.string.lyrics_seek_to, line.text)
                    Text(
                        text = line.text,
                        color = targetColor,
                        fontSize = if (isActive) 21.sp else 17.sp,
                        lineHeight = if (isActive) 29.sp else 24.sp,
                        fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isActive) Color.White.copy(alpha = 0.08f) else Color.Transparent
                            )
                            .semantics {
                                role = Role.Button
                                contentDescription = seekToLyricDescription
                            }
                            .clickable { musicPlayer.seekTo(line.timeMs) }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }
        }

        !lyricsResult?.plainLyrics.isNullOrBlank() -> {
            val plainParagraphs = remember(lyricsResult?.plainLyrics) {
                lyricsResult?.plainLyrics.orEmpty().lines()
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 24.dp,
                    end = 24.dp,
                    top = 16.dp,
                    bottom = maxOf(48.dp, bottomPadding + 32.dp)
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Text(
                        text = stringResource(Res.string.lyrics_unsynced),
                        color = Color.White.copy(alpha = 0.45f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                itemsIndexed(plainParagraphs) { _, line ->
                    if (line.isBlank()) {
                        Spacer(Modifier.height(6.dp))
                    } else {
                        Text(
                            text = line,
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = 17.sp,
                            lineHeight = 25.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        lyricsResult?.instrumental == true -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.6f),
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = stringResource(Res.string.lyrics_instrumental),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(Res.string.lyrics_instrumental_subtitle),
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        else -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lyrics,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.45f),
                        modifier = Modifier.size(40.dp)
                    )
                    val notFoundDetail = if (currentMedia != null) {
                        stringResource(Res.string.lyrics_not_found_for_track, currentMedia.title)
                    } else {
                        stringResource(Res.string.lyrics_play_track_prompt)
                    }
                    Text(
                        text = stringResource(Res.string.lyrics_not_found),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = notFoundDetail,
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                    if (currentMedia != null) {
                        TextButton(onClick = { retryCount++ }) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(Res.string.action_retry),
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RelatedTracksTab(
    currentMedia: MediaMetadata?,
    recommendedSongs: List<PlaylistItem>,
    musicPlayer: MusicPlayer,
    onAction: (PlayerAction) -> Unit,
    bottomPadding: Dp,
) {
    val playlistRepository: PlaylistRepository = koinInject()
    val artistProfileRepository: ArtistProfileRepository = koinInject()
    val context = LocalPlatformContext.current

    var discoveryFallback by remember { mutableStateOf<List<PlaylistItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }

    val baseRecommended = remember(recommendedSongs, currentMedia?.id) {
        recommendedSongs.filter { it.id != currentMedia?.id }
    }

    LaunchedEffect(currentMedia?.id, currentMedia?.artistId, baseRecommended.size) {
        if (currentMedia == null || baseRecommended.size >= 5) {
            if (baseRecommended.size >= 5) discoveryFallback = emptyList()
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        val collected = mutableListOf<PlaylistItem>()
        try {
            if (currentMedia.artistId.isNotBlank()) {
                val artistTracks = runCatching {
                    artistProfileRepository.getUserTracks(currentMedia.artistId)
                }.getOrDefault(emptyList())
                artistTracks
                    .filter { it.id.isNotBlank() && it.id != currentMedia.id && it.isStreamable }
                    .take(8)
                    .forEach { collected.add(PlaylistItem(_data = it)) }
            }
            if (collected.size + baseRecommended.size < 10) {
                val trending = runCatching {
                    playlistRepository.getTracks(limit = 15, category = "All", timeRange = "week")
                }.getOrDefault(emptyList())
                trending
                    .filter { it.id.isNotBlank() && it.id != currentMedia.id }
                    .forEach { track ->
                        collected.add(
                            PlaylistItem(
                                _data = track._data,
                                isFavorite = track.isFavorite,
                                isReposted = track.isReposted,
                            )
                        )
                    }
            }
            discoveryFallback = collected.distinctBy { it.id }
        } catch (e: CancellationException) {
            throw e
        } finally {
            isLoading = false
        }
    }

    val relatedTracks = remember(baseRecommended, discoveryFallback, currentMedia?.id) {
        (baseRecommended + discoveryFallback)
            .filter { it.id != currentMedia?.id }
            .distinctBy { it.id }
    }

    val recommendedIds = remember(baseRecommended) {
        baseRecommended.map { it.id }.toSet()
    }

    when {
        isLoading && relatedTracks.isEmpty() -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(32.dp)
                )
            }
        }

        relatedTracks.isEmpty() -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.45f),
                        modifier = Modifier.size(38.dp)
                    )
                    Text(
                        text = stringResource(Res.string.related_empty),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(Res.string.related_empty_subtitle),
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        else -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = maxOf(40.dp, bottomPadding + 24.dp)
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(relatedTracks, key = { it.id }) { track ->
                    val artworkUrl = track.songIconList.songImageURL150px
                        .ifBlank { track.songIconList.songImageURL480px }
                    val painter = rememberAsyncImagePainter(
                        model = remember(artworkUrl, context) {
                            ImageRequest.Builder(context)
                                .data(artworkUrl)
                                .build()
                        }
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .clickable {
                                if (track.id in recommendedIds) {
                                    onAction(PlayerAction.PlayRecommendedTrack(track.id))
                                } else {
                                    musicPlayer.playMedia(track.id, relatedTracks)
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.1f)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (artworkUrl.isNotBlank()) {
                                Image(
                                    painter = painter,
                                    contentDescription = track.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.6f),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Spacer(Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title.ifBlank { track.playlistTitle },
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = track.user,
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val displayTitle = track.title.ifBlank { track.playlistTitle }
                        val playTrackDescription = stringResource(Res.string.action_play_track, displayTitle)
                        val addToQueueDescription = stringResource(Res.string.action_add_to_queue, displayTitle)
                        val addedToQueueMessage = stringResource(Res.string.player_added_to_queue, displayTitle)

                        IconButton(
                            onClick = {
                                if (track.id in recommendedIds) {
                                    onAction(PlayerAction.PlayRecommendedTrack(track.id))
                                } else {
                                    musicPlayer.playMedia(track.id, relatedTracks)
                                }
                            },
                            modifier = Modifier.semantics {
                                contentDescription = playTrackDescription
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                musicPlayer.addTracksToQueue(listOf(track))
                                showToast(addedToQueueMessage)
                            },
                            modifier = Modifier.semantics {
                                contentDescription = addToQueueDescription
                            }
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}