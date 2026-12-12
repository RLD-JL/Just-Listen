package com.rld.justlisten.ui.bottombars.playbar.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.rld.justlisten.ui.components.AnimatedShimmer
import com.rld.justlisten.ui.utils.heightSize
import com.rld.justlisten.ui.utils.lerp
import com.rld.justlisten.ui.utils.offsetX
import com.rld.justlisten.ui.utils.offsetY
import com.rld.justlisten.ui.utils.widthSize
import com.rld.justlisten.ui.utils.image.getImageDominantColor
import com.rld.justlisten.ui.LocalMusicPlayer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text


@Composable
fun PlayBarSwipeActions(
    songIcon: String,
    highResIcon: String,
    currentFractionProvider: () -> Float,
    constraints: BoxWithConstraintsScope,
    title: String,
    onSkipNextPressed: () -> Unit,
    onSkipPreviousPressed: () -> Unit,
    painterLoaded: (Painter) -> Unit,
    newDominantColor: (Int) -> Unit,
    playBarMinimizedClicked: () -> Unit,
    playbackState: com.rld.justlisten.media.PlaybackState,
    expandedArtworkSizeOverride: Float? = null,
    expandedArtworkXOverride: Float? = null,
    expandedArtworkYOverride: Float? = null,
    onToggleFavorite: () -> Unit = {},
) {
    var swipeOffset by remember { mutableStateOf(0f) }
    var controlsWidthPx by remember { mutableIntStateOf(0) }
    val animatableOffset = remember { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current

    val isMinimized = remember(currentFractionProvider) {
        derivedStateOf { currentFractionProvider() < 0.15f }
    }
    val isClickable = remember(currentFractionProvider) {
        derivedStateOf { currentFractionProvider() < 0.1f }
    }
    val isExpandedOrExpanding = remember(currentFractionProvider) {
        derivedStateOf { currentFractionProvider() > 0.15f }
    }
    val isExpanded = remember(currentFractionProvider) {
        derivedStateOf { currentFractionProvider() > 0.85f }
    }

    // Reset swipeOffset if user starts expanding the player
    LaunchedEffect(isExpandedOrExpanding.value) {
        if (isExpandedOrExpanding.value && swipeOffset != 0f) {
            swipeOffset = 0f
        }
    }

    val screenWidth = constraints.maxWidth.value
    val screenHeight = constraints.maxHeight.value
    val controlsGap = 8.dp
    val controlsWidth = with(density) { controlsWidthPx.toDp().value }
    val swipeableWidth = if (controlsWidthPx == 0) {
        0f
    } else {
        (screenWidth - controlsWidth - controlsGap.value).coerceAtLeast(0f)
    }

    // Fetch next and previous tracks from playlist queue
    val musicPlayer = LocalMusicPlayer.current
    val playlist by musicPlayer.currentPlaylist.collectAsState()
    val currentMedia = playbackState.currentMedia

    val currentIndex = remember(playlist, currentMedia) {
        playlist.indexOfFirst { it.id == currentMedia?.id }
    }
    val pagerState = rememberPagerState(
        initialPage = currentIndex.coerceAtLeast(0),
        pageCount = { playlist.size }
    )

    LaunchedEffect(currentIndex, isExpanded.value, playlist.size) {
        if (isExpanded.value &&
            currentIndex in playlist.indices &&
            pagerState.currentPage != currentIndex
        ) {
            // A playback transition is authoritative. In particular, a
            // crossfade can complete while the pager is still settling from an
            // earlier gesture/animation. Skipping here left the expanded
            // artwork permanently on the outgoing track because none of these
            // keys changed again. scrollToPage cancels that stale motion and
            // synchronizes the image immediately with currentMedia.
            pagerState.scrollToPage(currentIndex)
        }
    }

    val settledPage = pagerState.settledPage
    // React only when the pager itself settles on another page. Including
    // expansion or playlist updates as keys made opening the full player race
    // with the currentMedia -> pager synchronization above: the stale visible
    // page could start the outgoing song again and produce a back-and-forth
    // flicker between tracks.
    LaunchedEffect(settledPage) {
        if (isExpanded.value && currentIndex in playlist.indices) {
            playlist.getOrNull(settledPage)?.let { track ->
                if (track.id != currentMedia?.id) {
                    musicPlayer.playMedia(track.id)
                }
            }
        }
    }
    val nextSong = remember(playlist, currentIndex) {
        if (currentIndex != -1 && currentIndex < playlist.size - 1) {
            playlist.getOrNull(currentIndex + 1)
        } else if (currentIndex == playlist.size - 1 && playlist.isNotEmpty()) {
            playlist.firstOrNull()
        } else {
            null
        }
    }
    val prevSong = remember(playlist, currentIndex) {
        if (currentIndex > 0) {
            playlist.getOrNull(currentIndex - 1)
        } else if (currentIndex == 0 && playlist.isNotEmpty()) {
            playlist.lastOrNull()
        } else {
            null
        }
    }

    // Horizontal drag modifier to support swiping left/right to skip next/back
    val minimizedDragModifier = if (isMinimized.value) {
        Modifier.pointerInput(currentMedia?.id) {
            detectHorizontalDragGestures(
            onDragEnd = {
                val swipeableWidthPx = with(density) { swipeableWidth.dp.toPx() }
                val thresholdPx = swipeableWidthPx * 0.30f
                val currentOffset = swipeOffset
                coroutineScope.launch {
                    if (currentOffset > thresholdPx) {
                        // Swipe right -> Previous song
                        // Animate remaining distance to fully center the previous track
                        animatableOffset.snapTo(currentOffset)
                        animatableOffset.animateTo(swipeableWidthPx, spring()) {
                            swipeOffset = this.value
                        }
                        // Perform track transition and reset offset instantly
                        onSkipPreviousPressed()
                        swipeOffset = 0f
                    } else if (currentOffset < -thresholdPx) {
                        // Swipe left -> Next song
                        // Animate remaining distance to fully center the next track
                        animatableOffset.snapTo(currentOffset)
                        animatableOffset.animateTo(-swipeableWidthPx, spring()) {
                            swipeOffset = this.value
                        }
                        // Perform track transition and reset offset instantly
                        onSkipNextPressed()
                        swipeOffset = 0f
                    } else {
                        animatableOffset.snapTo(currentOffset)
                        animatableOffset.animateTo(0f, spring()) {
                            swipeOffset = this.value
                        }
                    }
                }
            },
            onDragCancel = {
                coroutineScope.launch {
                    animatableOffset.snapTo(swipeOffset)
                    animatableOffset.animateTo(0f, spring()) {
                        swipeOffset = this.value
                    }
                }
            },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    swipeOffset += dragAmount
                }
            )
        }
    } else {
        Modifier
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopStart   // anchor to top-left so offset math is predictable
    ) {
        val context = LocalPlatformContext.current
        val painter = rememberAsyncImagePainter(
            model = remember(highResIcon, songIcon, context) {
                ImageRequest.Builder(context)
                    .data(highResIcon.ifEmpty { songIcon })
                    .placeholderMemoryCacheKey(songIcon)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(false)
                    .build()
            }
        )

        val state by painter.state.collectAsState()

        LaunchedEffect(state) {
            val successState = state as? coil3.compose.AsyncImagePainter.State.Success
            if (successState != null) {
                painterLoaded(successState.painter)
                val image = successState.result.image
                getImageDominantColor(image)?.let { colorInt ->
                    newDominantColor(colorInt)
                }
            }
        }

        Box(
            modifier = Modifier
                .layout { measurable, constraints ->
                    val fraction = currentFractionProvider()
                    val eased = FastOutSlowInEasing.transform(fraction)
                    val widthPx = lerp(swipeableWidth, screenWidth, eased).dp.toPx().toInt()
                    val heightPx = lerp(65f, screenHeight, eased).dp.toPx().toInt()
                    val placeable = measurable.measure(
                        Constraints.fixed(widthPx, heightPx)
                    )
                    layout(widthPx, heightPx) {
                        placeable.place(0, 0)
                    }
                }
                .clickable(
                    enabled = isClickable.value,
                    onClick = playBarMinimizedClicked
                )
                .then(minimizedDragModifier)
                .clipToBounds()
        ) {
            // Next and Previous tracks are only visible and layout-computed when minimized
            if (isMinimized.value) {
                if (prevSong != null) {
                    MinibarTrackRow(
                        title = prevSong.title,
                        artist = prevSong.artist,
                        artworkUrl = prevSong.artworkUrl,
                        lowResArtworkUrl = prevSong.lowResArtworkUrl,
                        modifier = Modifier
                            .width(swipeableWidth.dp)
                            .fillMaxHeight()
                            .offset {
                                IntOffset(
                                    x = -swipeableWidth.dp.roundToPx() + swipeOffset.toInt(),
                                    y = 0
                                )
                            }
                    )
                }

                if (nextSong != null) {
                    MinibarTrackRow(
                        title = nextSong.title,
                        artist = nextSong.artist,
                        artworkUrl = nextSong.artworkUrl,
                        lowResArtworkUrl = nextSong.lowResArtworkUrl,
                        modifier = Modifier
                            .width(swipeableWidth.dp)
                            .fillMaxHeight()
                            .offset {
                                IntOffset(
                                    x = swipeableWidth.dp.roundToPx() + swipeOffset.toInt(),
                                    y = 0
                                )
                            }
                    )
                }
            }

            // Current Track artwork image
            Box(
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val fraction = currentFractionProvider()
                        val eased = FastOutSlowInEasing.transform(fraction)
                        val targetSize = expandedArtworkSizeOverride
                            ?: widthSize(1f, screenWidth, screenHeight)
                        val targetX = expandedArtworkXOverride
                            ?: offsetX(1f, screenWidth, screenHeight)
                        val targetY = expandedArtworkYOverride
                            ?: offsetY(1f, screenWidth, screenHeight)
                        val sizeDp = lerp(49f, targetSize, eased)
                        val w = sizeDp.dp.toPx().toInt()
                        val h = sizeDp.dp.toPx().toInt()
                        val placeable = measurable.measure(
                            Constraints.fixed(w, h)
                        )
                        val x = lerp(8f, targetX, eased).dp.toPx().toInt()
                        val y = lerp(8f, targetY, eased).dp.toPx().toInt()
                        layout(w, h) {
                            placeable.place(x, y)
                        }
                    }
                    .graphicsLayer {
                        val fraction = currentFractionProvider()
                        val eased = FastOutSlowInEasing.transform(fraction)
                        val cornerRadiusPx = lerp(6f, 16f, eased).dp.toPx()
                        shape = RoundedCornerShape(cornerRadiusPx)
                        clip = true
                        translationX = swipeOffset * (1f - fraction).coerceIn(0f, 1f)
                    }
            ) {
                if (isExpanded.value && playlist.isNotEmpty()) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        pageSpacing = offsetX(1f, screenWidth, screenHeight).dp,
                        beyondViewportPageCount = 1,
                        key = { page -> playlist[page].id },
                    ) { page ->
                        val track = playlist[page]
                        val pageImageUrl = track.artworkUrl ?: track.lowResArtworkUrl ?: ""
                        val pagePainter = rememberAsyncImagePainter(
                            model = remember(pageImageUrl, track.lowResArtworkUrl, context) {
                                ImageRequest.Builder(context)
                                    .data(pageImageUrl)
                                    .placeholderMemoryCacheKey(track.lowResArtworkUrl)
                                    .memoryCachePolicy(CachePolicy.ENABLED)
                                    .diskCachePolicy(CachePolicy.ENABLED)
                                    .crossfade(false)
                                    .build()
                            }
                        )
                        val pagePainterState by pagePainter.state.collectAsState()
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(16.dp))
                            ) {
                                Image(
                                    painter = pagePainter,
                                    contentDescription = "${track.title} artwork",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                if (pagePainterState is coil3.compose.AsyncImagePainter.State.Loading) {
                                    AnimatedShimmer(modifier = Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                } else {
                    Image(
                        painter = painter,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (state is coil3.compose.AsyncImagePainter.State.Loading) {
                        AnimatedShimmer(modifier = Modifier.fillMaxSize())
                    }
                }
            }

            // Current Track text metadata (only shown when minimized, slides with swipeOffset)
            if (isMinimized.value) {
                Column(
                    modifier = Modifier
                        .width((swipeableWidth - 65f).dp)
                        .fillMaxHeight()
                        .offset {
                            IntOffset(
                                x = 65.dp.roundToPx() + swipeOffset.toInt(),
                                y = 0
                            )
                        }
                        .graphicsLayer {
                            val fraction = currentFractionProvider()
                            alpha = (1f - fraction * 3f).coerceIn(0f, 1f)
                        },
                    verticalArrangement = Arrangement.Center
                ) {
                    val currentTitle = currentMedia?.title ?: title
                    val currentArtist = currentMedia?.artist ?: ""
                    Text(
                        text = currentTitle,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (currentArtist.isNotEmpty()) {
                        Text(
                            text = currentArtist,
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Fixed minimized controls (Play/Pause, SkipNext + Favorite/Shuffle/Previous on wide screens)
        PlayBarActionsMinimized(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .onSizeChanged { controlsWidthPx = it.width },
            currentFractionProvider = currentFractionProvider,
            status = playbackState.status,
            onPlayPause = { if (playbackState.status == com.rld.justlisten.media.PlaybackStatus.PLAYING) musicPlayer.pause() else musicPlayer.play() },
            onSkipNextPressed = onSkipNextPressed,
            isWideScreen = screenWidth >= 540f,
            isFavorite = currentMedia?.isFavorite == true,
            isShuffleEnabled = playbackState.isShuffleModeEnabled,
            onToggleFavorite = onToggleFavorite,
            onSkipPreviousPressed = onSkipPreviousPressed,
            onToggleShuffle = { musicPlayer.setShuffleModeEnabled(!playbackState.isShuffleModeEnabled) },
        )
    }
}

@Composable
fun MinibarTrackRow(
    title: String,
    artist: String,
    artworkUrl: String?,
    lowResArtworkUrl: String?,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxHeight(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(Modifier.width(8.dp))

        val context = LocalPlatformContext.current
        val painter = rememberAsyncImagePainter(
            model = remember(artworkUrl, lowResArtworkUrl, context) {
                ImageRequest.Builder(context)
                    .data(artworkUrl ?: lowResArtworkUrl ?: "")
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(true)
                    .build()
            }
        )

        Image(
            painter = painter,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(6.dp))
        )

        Spacer(Modifier.width(10.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (artist.isNotEmpty()) {
                Text(
                    text = artist,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
