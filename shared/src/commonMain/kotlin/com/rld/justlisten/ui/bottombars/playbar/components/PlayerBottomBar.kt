package com.rld.justlisten.ui.bottombars.playbar.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.rld.justlisten.ui.extensions.noRippleClickable
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.ui.utils.DevicePosture
import com.rld.justlisten.ui.utils.lerp
import com.rld.justlisten.ui.utils.rememberDevicePosture
import com.rld.justlisten.viewmodel.player.PlayerUiState
import com.rld.justlisten.ui.actions.PlayerAction
import com.rld.justlisten.ui.bottombars.playbar.PlayerLayoutInfo
import com.rld.justlisten.ui.bottombars.playbar.PlayerUiEvent
import com.rld.justlisten.ui.LocalMusicPlayer
import com.rld.justlisten.media.MusicPlayer

@Composable
fun PlayerBottomBar(
    uiState: PlayerUiState,
    layoutInfo: PlayerLayoutInfo,
    onAction: (PlayerAction) -> Unit,
    onUiEvent: (PlayerUiEvent) -> Unit
) {
    val musicPlayer = LocalMusicPlayer.current
    val playbackState = uiState.playbackState ?: com.rld.justlisten.media.PlaybackState(
        status = com.rld.justlisten.media.PlaybackStatus.IDLE,
        currentPosition = 0
    )

    if (uiState.showConnectPrompt) {
        com.rld.justlisten.ui.artistprofile.components.ConnectPromptDialog(
            onDismissRequest = { onAction(PlayerAction.DismissConnectPrompt) },
            onConnectClick = { onAction(PlayerAction.ConnectAudiusPressed) }
        )
    }

    val currentMedia = playbackState.currentMedia
    val songIcon = currentMedia?.lowResArtworkUrl ?: currentMedia?.artworkUrl ?: ""
    val artworkUrl = currentMedia?.artworkUrl ?: ""
    val title = currentMedia?.title ?: ""

    val currentFractionProvider = layoutInfo.currentFractionProvider
    val bottomPadding = layoutInfo.bottomPadding
    val devicePosture = rememberDevicePosture()
    val safeDrawingPadding = WindowInsets.safeDrawing.asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val topSafeArea = safeDrawingPadding.calculateTopPadding()
    val bottomSafeArea = safeDrawingPadding.calculateBottomPadding()
    val leftSafeArea = safeDrawingPadding.calculateLeftPadding(layoutDirection)
    val rightSafeArea = safeDrawingPadding.calculateRightPadding(layoutDirection)
    var measuredControlsHeightDp by remember { mutableFloatStateOf(300f) }

    val minibarBackground = androidx.compose.material3.MaterialTheme.colorScheme.background
    val primaryThemeColor = androidx.compose.material3.MaterialTheme.colorScheme.primary
    val defaultExpandedBackdrop = Color(0xFF141418)

    // Dominant color extracted from artwork (always dark-safe for expanded white controls)
    var targetColor by remember { mutableStateOf(defaultExpandedBackdrop) }
    val animatedColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = 800, easing = LinearEasing),
        label = "dominantColor"
    )

    // Derived states to prevent recomposing PlayerBottomBar on every pixel
    val isMaximizedControlsVisible by remember(layoutInfo) {
        derivedStateOf { currentFractionProvider() > 0.4f }
    }
    val isBottomTabsVisible by remember(layoutInfo) {
        derivedStateOf { currentFractionProvider() > 0.85f }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                val fraction = currentFractionProvider()
                val eased = FastOutSlowInEasing.transform(fraction)
                val blendedBackground = Color(
                    red   = lerp(minibarBackground.red,   animatedColor.red   * 0.7f, eased).coerceIn(0f, 1f),
                    green = lerp(minibarBackground.green, animatedColor.green * 0.7f, eased).coerceIn(0f, 1f),
                    blue  = lerp(minibarBackground.blue,  animatedColor.blue  * 0.7f, eased).coerceIn(0f, 1f),
                    alpha = 1f
                )

                val cornerRadiusPx = (16f * (1f - eased)).dp.toPx()
                val horizontalInsetPx = (16f * (1f - eased)).dp.toPx()

                drawRoundRect(
                    color = blendedBackground,
                    topLeft = Offset(x = horizontalInsetPx, y = 0f),
                    size = Size(
                        width = size.width - (horizontalInsetPx * 2),
                        height = size.height
                    ),
                    cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                )
            }
            .noRippleClickable { onUiEvent(PlayerUiEvent.CloseSheet) }
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .layout { measurable, constraints ->
                    val fraction = currentFractionProvider()
                    val eased = FastOutSlowInEasing.transform(fraction)
                    val horizontalPaddingPx = (16f * (1f - eased)).dp.toPx().toInt()

                    val minWidth = (constraints.minWidth - horizontalPaddingPx * 2).coerceAtLeast(0)
                    val maxWidth = (constraints.maxWidth - horizontalPaddingPx * 2).coerceAtLeast(0)

                    val placeable = measurable.measure(
                        androidx.compose.ui.unit.Constraints(
                            minWidth = minWidth,
                            maxWidth = maxWidth,
                            minHeight = constraints.minHeight,
                            maxHeight = constraints.maxHeight
                        )
                    )

                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place(horizontalPaddingPx, 0)
                    }
                }
                .graphicsLayer {
                    val fraction = currentFractionProvider()
                    val eased = FastOutSlowInEasing.transform(fraction)
                    val cornerRadiusPx = (16f * (1f - eased)).dp.toPx()
                    shape = RoundedCornerShape(cornerRadiusPx)
                    clip = true
                }
        ) playerBox@ {
            val playerConstraints = this@playerBox
            val screenWidthDp = playerConstraints.maxWidth.value
            val screenHeightDp = playerConstraints.maxHeight.value
            val isLandscape = screenWidthDp > screenHeightDp
            val isCompactLandscape = isLandscape && screenHeightDp < 520f
            val isBookMode = devicePosture is DevicePosture.BookMode
            val isTabletop = devicePosture is DevicePosture.Tabletop

            // Flagship Apple Music / YouTube Music dual-pane mode:
            // On unfolded foldables / tablets / Book mode with room for a side pane (>= 700dp wide & >= 540dp tall),
            // show Artwork + Controls in the LEFT pane and keep UP NEXT / LYRICS / RELATED live in the RIGHT pane!
            val showPersistentSidePane = isBookMode || (screenWidthDp >= 700f && screenHeightDp >= 540f && !isTabletop)
            // Compact phone landscape (wide but short, < 540dp tall): 2-column Artwork-Left / Controls-Right + bottom drawer
            val useCompactSideBySide = !showPersistentSidePane && isLandscape && !isTabletop

            val topSafeDp = topSafeArea.value
            val bottomSafeDp = bottomSafeArea.value
            val leftSafeDp = leftSafeArea.value
            val rightSafeDp = rightSafeArea.value

            val expandedArtSizeDp: Float
            val expandedArtX: Float
            val expandedArtY: Float
            var leftPaneEndDp = screenWidthDp
            var rightPaneStartDp = 0f

            if (showPersistentSidePane) {
                val topBound = topSafeDp + 52f
                if (isBookMode) {
                    val book = devicePosture as DevicePosture.BookMode
                    leftPaneEndDp = book.hingeLeftDp
                    rightPaneStartDp = book.hingeRightDp + 16f
                } else {
                    val usableW = screenWidthDp - leftSafeDp - rightSafeDp
                    leftPaneEndDp = leftSafeDp + (usableW * 0.50f)
                    rightPaneStartDp = leftPaneEndDp + 12f
                }
                val leftPaneWidth = (leftPaneEndDp - leftSafeDp - 32f).coerceAtLeast(180f)
                val controlsReserved = measuredControlsHeightDp + bottomSafeDp + 24f
                val availArtH = (screenHeightDp - topBound - controlsReserved).coerceAtLeast(110f)
                expandedArtSizeDp = minOf(leftPaneWidth * 0.82f, availArtH).coerceIn(110f, 300f)
                expandedArtX = leftSafeDp + ((leftPaneEndDp - leftSafeDp - expandedArtSizeDp) / 2f).coerceAtLeast(16f)
                expandedArtY = topBound + ((availArtH - expandedArtSizeDp) / 2f).coerceAtLeast(0f)
            } else if (useCompactSideBySide) {
                val topBound = topSafeDp + if (isCompactLandscape) 44f else 56f
                val bottomBound = screenHeightDp - bottomSafeDp - 54f
                val availH = (bottomBound - topBound - 16f).coerceAtLeast(100f)
                val usableW = (screenWidthDp - leftSafeDp - rightSafeDp).coerceAtLeast(300f)
                val maxArtSize = if (isCompactLandscape) 220f else 300f
                expandedArtSizeDp = minOf(availH, usableW * 0.31f).coerceIn(100f, maxArtSize)
                expandedArtX = leftSafeDp + 24f
                expandedArtY = topBound + ((availH - expandedArtSizeDp) / 2f).coerceAtLeast(0f)
                rightPaneStartDp = expandedArtX + expandedArtSizeDp + 24f
            } else if (isTabletop) {
                val tabletop = devicePosture as DevicePosture.Tabletop
                val topBound = topSafeDp + 48f
                val availTopPaneH = (tabletop.hingeTopDp - topBound - 16f).coerceAtLeast(100f)
                expandedArtSizeDp = minOf(screenWidthDp * 0.65f, availTopPaneH).coerceIn(100f, 340f)
                expandedArtX = (screenWidthDp - expandedArtSizeDp) / 2f
                expandedArtY = topBound + ((availTopPaneH - expandedArtSizeDp) / 2f).coerceAtLeast(0f)
            } else {
                val topBound = topSafeDp + 54f
                val controlsReserved = measuredControlsHeightDp + 56f + bottomSafeDp + 16f
                val availH = (screenHeightDp - topBound - controlsReserved).coerceAtLeast(100f)
                val maxPortraitArt = if (screenWidthDp >= 600f) 380f else screenWidthDp * 0.80f
                expandedArtSizeDp = minOf(maxPortraitArt, availH).coerceAtLeast(100f)
                expandedArtX = (screenWidthDp - expandedArtSizeDp) / 2f
                expandedArtY = topBound + ((availH - expandedArtSizeDp) / 2f).coerceAtLeast(0f)
            }

            // ── 1. Progress bar (minibar only) ──────────────────────────────────
            MiniProgressBar(
                musicPlayer = musicPlayer,
                currentFractionProvider = currentFractionProvider,
                animatedColor = animatedColor
            )

            // ── 2. Album art + minimized controls ───────────────────────────────
            PlayBarSwipeActions(
                songIcon = songIcon,
                highResIcon = artworkUrl,
                currentFractionProvider = currentFractionProvider,
                constraints = playerConstraints,
                title = title,
                onSkipNextPressed = { onAction(PlayerAction.SkipNext) },
                onSkipPreviousPressed = { onAction(PlayerAction.SkipPrevious) },
                painterLoaded = { onUiEvent(PlayerUiEvent.PainterLoaded(it)) },
                newDominantColor = { color ->
                    val extracted = Color(color)
                    val blended = androidx.compose.ui.graphics.lerp(extracted, primaryThemeColor, 0.3f)
                    targetColor = if (blended.luminance() > 0.35f) {
                        androidx.compose.ui.graphics.lerp(blended, Color(0xFF121216), 0.55f)
                    } else {
                        blended
                    }
                    onUiEvent(PlayerUiEvent.DominantColorExtracted(color))
                },
                playBarMinimizedClicked = { onUiEvent(PlayerUiEvent.Expand) },
                playbackState = playbackState,
                expandedArtworkSizeOverride = expandedArtSizeDp,
                expandedArtworkXOverride = expandedArtX,
                expandedArtworkYOverride = expandedArtY,
                onToggleFavorite = {
                    currentMedia?.let {
                        onAction(
                            PlayerAction.ToggleFavorite(
                                songId = it.id,
                                title = it.title,
                                user = com.rld.justlisten.datalayer.models.UserModel(username = it.artist, id = it.artistId),
                                songIcon = SongIconList(it.artworkUrl ?: "", it.artworkUrl ?: "", it.artworkUrl ?: ""),
                                isFavorite = !it.isFavorite,
                            )
                        )
                    }
                },
            )

            // ── 3. Top section: collapse arrow (expanded only, accessible on Android & iOS) ──
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
            ) {
                PlayBarTopSection(
                    currentFractionProvider = currentFractionProvider,
                    onCollapsedClicked = { onUiEvent(PlayerUiEvent.Collapse) },
                    isCompactLandscape = isCompactLandscape
                )
            }

            // ── 4. Playback controls + persistent right-pane queue/lyrics on unfolded screens ──
            if (showPersistentSidePane) {
                // Left pane bottom: Title, Social/Offline pills, Seekbar, Audiobook & Playback controls
                AnimatedVisibility(
                    visible = isMaximizedControlsVisible,
                    enter = fadeIn(tween(220)),
                    exit = fadeOut(tween(160)),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(
                            start = leftSafeDp.dp,
                            end = (screenWidthDp - leftPaneEndDp).coerceAtLeast(0f).dp,
                            bottom = (bottomSafeDp + 12f).dp,
                        )
                        .fillMaxWidth()
                        .onSizeChanged { size ->
                            if (size.height > 0) {
                                measuredControlsHeightDp = with(density) { size.height.toDp().value }
                            }
                        }
                ) {
                    PlayBarActionsMaximized(
                        uiState = uiState,
                        layoutInfo = layoutInfo,
                        onAction = onAction,
                        onUiEvent = onUiEvent,
                        isCompactLandscape = screenHeightDp < 640f,
                    )
                }

                // Right pane: Live UP NEXT / LYRICS / RELATED panel (Apple Music / YouTube Music style)
                AnimatedVisibility(
                    visible = isBottomTabsVisible,
                    enter = fadeIn(tween(240)),
                    exit = fadeOut(tween(160)),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = rightPaneStartDp.dp,
                            end = (rightSafeDp + 16f).dp,
                            top = (topSafeDp + 16f).dp,
                            bottom = (bottomSafeDp + 16f).dp,
                        )
                ) {
                    PlayerTabsSidePane(
                        uiState = uiState,
                        bottomPadding = 16.dp,
                        onAction = onAction,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else if (useCompactSideBySide) {
                AnimatedVisibility(
                    visible = isMaximizedControlsVisible,
                    enter = fadeIn(tween(220)),
                    exit = fadeOut(tween(160)),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = rightPaneStartDp.dp,
                            end = (rightSafeDp + 20f).dp,
                            top = (topSafeDp + 8f).dp,
                            bottom = (56f + bottomSafeDp).dp,
                        )
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
                            PlayBarActionsMaximized(
                                uiState = uiState,
                                layoutInfo = layoutInfo,
                                onAction = onAction,
                                onUiEvent = onUiEvent,
                                isCompactLandscape = true,
                            )
                        }
                    }
                }
            } else {
                val tabletopTopPadding = if (isTabletop) {
                    ((devicePosture as DevicePosture.Tabletop).hingeBottomDp + 8f).dp
                } else {
                    0.dp
                }
                AnimatedVisibility(
                    visible = isMaximizedControlsVisible,
                    enter = fadeIn(tween(220)) + slideInVertically(
                        tween(280), initialOffsetY = { it / 3 }
                    ),
                    exit = fadeOut(tween(160)) + slideOutVertically(
                        tween(200), targetOffsetY = { it / 3 }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(top = tabletopTopPadding, bottom = 56.dp + bottomSafeArea)
                        .onSizeChanged { size ->
                            if (size.height > 0) {
                                measuredControlsHeightDp = with(density) { size.height.toDp().value }
                            }
                        }
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Box(modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                            PlayBarActionsMaximized(
                                uiState = uiState,
                                layoutInfo = layoutInfo,
                                onAction = onAction,
                                onUiEvent = onUiEvent,
                                isCompactLandscape = isTabletop && (screenHeightDp - (devicePosture as DevicePosture.Tabletop).hingeBottomDp) < 380f,
                            )
                        }
                    }
                }
            }

            // ── 5. Bottom tabs (UP NEXT / LYRICS / RELATED) — phone & compact landscape only ──
            if (!showPersistentSidePane) {
                AnimatedVisibility(
                    visible = isBottomTabsVisible,
                    enter = fadeIn(tween(180)) + slideInVertically(
                        tween(220), initialOffsetY = { it / 2 }
                    ),
                    exit = fadeOut(tween(130)) + slideOutVertically(
                        tween(160), targetOffsetY = { it / 2 }
                    )
                ) {
                    PlayerBottomTabs(
                        maxHeight = playerConstraints.maxHeight,
                        bottomPadding = bottomPadding,
                        uiState = uiState,
                        onAction = onAction
                    )
                }
            }
        }
    }
}

@Composable
fun BoxScope.MiniProgressBar(
    musicPlayer: MusicPlayer,
    currentFractionProvider: () -> Float,
    animatedColor: Color
) {
    val playbackState by musicPlayer.playbackState.collectAsState()
    val playbackPosition by musicPlayer.playbackPosition.collectAsState()
    val duration = playbackState.currentMedia?.duration ?: 0L
    val progress = if (duration > 0L) {
        playbackPosition.toFloat() / duration.toFloat()
    } else 0f

    if (!progress.isNaN()) {
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(1.5.dp)
                .align(Alignment.TopCenter)
                .offset(y = 63.5.dp)
                .graphicsLayer {
                    val fraction = currentFractionProvider()
                    alpha = if (fraction >= 0.99f) 0f else (1f - fraction * 4f).coerceIn(0f, 1f)
                },
            color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
            trackColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
            strokeCap = androidx.compose.ui.graphics.StrokeCap.Butt,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}
