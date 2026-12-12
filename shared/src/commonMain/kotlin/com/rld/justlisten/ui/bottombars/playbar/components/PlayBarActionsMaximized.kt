package com.rld.justlisten.ui.bottombars.playbar.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.ui.text.TextStyle
import com.rld.justlisten.ui.components.SmartMarqueeText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rld.justlisten.media.MusicPlayer
import com.rld.justlisten.media.PlaybackStatus
import com.rld.justlisten.media.RepeatMode
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.offline.OfflineDownloadManager
import com.rld.justlisten.datalayer.offline.OfflineDownloadStatus
import com.rld.justlisten.ui.LocalMusicPlayer
import com.rld.justlisten.viewmodel.player.PlayerUiState
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import com.rld.justlisten.ui.actions.PlayerAction
import org.koin.compose.koinInject
import com.rld.justlisten.ui.bottombars.playbar.PlayerLayoutInfo
import com.rld.justlisten.ui.bottombars.playbar.PlayerUiEvent
import com.rld.justlisten.ui.components.MusicLoadingSpinner
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import justlisten.shared.generated.resources.Res
import justlisten.shared.generated.resources.ic_repost
import com.rld.justlisten.ui.seeallscreen.formatCount
import com.rld.justlisten.util.rememberShareLauncher

private fun readableOnDarkAccent(color: Color): Color {
    return if (color.luminance() < 0.35f) {
        lerp(color, Color.White, 0.72f)
    } else {
        color
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayBarActionsMaximized(
    uiState: PlayerUiState,
    layoutInfo: PlayerLayoutInfo,
    onAction: (PlayerAction) -> Unit,
    onUiEvent: (PlayerUiEvent) -> Unit,
    isCompactLandscape: Boolean = false,
) {
    val musicPlayer = LocalMusicPlayer.current
    val playbackState = uiState.playbackState ?: com.rld.justlisten.media.PlaybackState(
        status = com.rld.justlisten.media.PlaybackStatus.IDLE,
        currentPosition = 0
    )
    val artist = playbackState.currentMedia?.artist ?: ""
    val title = playbackState.currentMedia?.title ?: ""
    val shareLauncher = rememberShareLauncher()
    val offlineDownloadManager: OfflineDownloadManager = koinInject()
    val offlineTracks by offlineDownloadManager.offlineTracks.collectAsState()
    var showRemoveOfflineDialog by remember { mutableStateOf(false) }
    var showSpeedMenu by remember { mutableStateOf(false) }

    val currentMedia = playbackState.currentMedia
    val currentOfflineStatus = remember(offlineTracks, currentMedia?.id) {
        currentMedia?.id?.let { id ->
            offlineTracks.firstOrNull { it.trackId == id }?.status
        }
    }
    val isLocalTrack = currentMedia?.id?.startsWith("local://") == true

    if (showRemoveOfflineDialog && currentMedia != null) {
        AlertDialog(
            onDismissRequest = { showRemoveOfflineDialog = false },
            title = { Text("Remove Offline Download?") },
            text = {
                Text("Remove \"${currentMedia.title}\" from your encrypted offline library on this device?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        offlineDownloadManager.removeTrack(currentMedia.id)
                        showRemoveOfflineDialog = false
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveOfflineDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    val bottomPadding = layoutInfo.bottomPadding
    val isVisible by remember(layoutInfo) {
        derivedStateOf {
            layoutInfo.currentFractionProvider() > 0.5f
        }
    }

    if (isVisible) {
        val expandedAccent = readableOnDarkAccent(MaterialTheme.colorScheme.primary)
        val titleSize = if (isCompactLandscape) 18.sp else 22.sp
        val artistSize = if (isCompactLandscape) 13.sp else 15.sp
        val sectionGap = if (isCompactLandscape) 6.dp else 10.dp
        val controlsGap = if (isCompactLandscape) 4.dp else 8.dp
        val playButtonSize = if (isCompactLandscape) 48.dp else 64.dp
        val playIconSize = if (isCompactLandscape) 30.dp else 42.dp
        val skipButtonSize = if (isCompactLandscape) 40.dp else 48.dp
        val skipIconSize = if (isCompactLandscape) 26.dp else 32.dp
        Column(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val fraction = layoutInfo.currentFractionProvider()
                    alpha = ((fraction - 0.5f) * 2f).coerceIn(0f, 1f)
                }
                .padding(horizontal = if (isCompactLandscape) 0.dp else 24.dp)
                .padding(bottom = if (isCompactLandscape) 2.dp else 10.dp),
            verticalArrangement = Arrangement.Bottom
        ) {
            // Song Title and Artist
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Start
            ) {
                SmartMarqueeText(
                    text = title,
                    color = Color.White,
                    style = TextStyle(
                        fontSize = titleSize,
                        fontWeight = FontWeight.Bold
                    )
                )
                val artistId = playbackState.currentMedia?.artistId ?: ""
                val artistColor = if (artistId.isNotBlank()) expandedAccent else Color.White.copy(alpha = 0.7f)
                val artistClickAction = if (artistId.isNotBlank()) {
                    { onUiEvent(PlayerUiEvent.NavigateToArtist(artistId, artist)) }
                } else null

                SmartMarqueeText(
                    text = artist,
                    color = artistColor,
                    style = TextStyle(
                        fontSize = artistSize
                    ),
                    onClick = artistClickAction
                )
            }
            
            Spacer(Modifier.height(sectionGap))

            // Social Buttons Row
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item {
                    val isFavorite = playbackState.currentMedia?.isFavorite == true
                    val favoriteCountText = formatCount(playbackState.currentMedia?.favoriteCount ?: 0)
                    SocialButton(
                        icon = if (isFavorite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                        text = favoriteCountText,
                        tint = if (isFavorite) expandedAccent else Color.White,
                        contentDescription = if (isFavorite) {
                            "Remove from favorites, $favoriteCountText favorites"
                        } else {
                            "Add to favorites, $favoriteCountText favorites"
                        },
                        stateDescription = if (isFavorite) "Favorited" else "Not favorited",
                    ) {
                        playbackState.currentMedia?.let {
                            onAction(
                                 PlayerAction.ToggleFavorite(
                                     songId = it.id,
                                     title = it.title,
                                     user = UserModel(username = it.artist, id = it.artistId),
                                     songIcon = SongIconList(it.artworkUrl ?: "", it.artworkUrl ?: "", it.artworkUrl ?: ""),
                                     isFavorite = !it.isFavorite
                                 )
                            )
                        }
                    }
                }
                item {
                    val isReposted = playbackState.currentMedia?.isReposted == true
                    val repostCountText = formatCount(playbackState.currentMedia?.repostCount ?: 0)
                    SocialButton(
                        painter = painterResource(Res.drawable.ic_repost),
                        text = repostCountText,
                        tint = if (isReposted) expandedAccent else Color.White.copy(alpha = 0.7f),
                        contentDescription = if (isReposted) {
                            "Undo repost, $repostCountText reposts"
                        } else {
                            "Repost track, $repostCountText reposts"
                        },
                        stateDescription = if (isReposted) "Reposted" else "Not reposted",
                    ) {
                        playbackState.currentMedia?.let {
                            onAction(PlayerAction.ToggleRepost(it.id, !isReposted))
                        }
                    }
                }
                item {
                    val commentCountText = formatCount(playbackState.currentMedia?.commentCount ?: 0)
                    SocialButton(
                        icon = Icons.AutoMirrored.Outlined.Comment,
                        text = commentCountText,
                        contentDescription = "Comments, $commentCountText comments",
                    ) {
                        playbackState.currentMedia?.let {
                            onUiEvent(PlayerUiEvent.OpenComments(it.id))
                        }
                    }
                }
                item {
                    SocialButton(
                        icon = Icons.Default.Add,
                        text = "Save",
                        contentDescription = "Save track to playlist",
                    ) {
                        onAction(PlayerAction.LoadPlaylists)
                        onUiEvent(PlayerUiEvent.OpenAddPlaylist)
                    }
                }
                if (currentMedia != null && !isLocalTrack && (currentMedia.isDownloadable || currentOfflineStatus != null)) {
                    item {
                        val isInProgress = currentOfflineStatus == OfflineDownloadStatus.QUEUED ||
                            currentOfflineStatus == OfflineDownloadStatus.DOWNLOADING
                        val isDownloaded = currentOfflineStatus == OfflineDownloadStatus.COMPLETED
                        val offlineLabel = when (currentOfflineStatus) {
                            OfflineDownloadStatus.COMPLETED -> "Offline"
                            OfflineDownloadStatus.QUEUED, OfflineDownloadStatus.DOWNLOADING -> "Saving…"
                            OfflineDownloadStatus.FAILED -> "Retry"
                            null -> "Download"
                        }
                        val offlineContentDesc = when (currentOfflineStatus) {
                            OfflineDownloadStatus.COMPLETED -> "Saved for offline playback. Tap to remove."
                            OfflineDownloadStatus.QUEUED, OfflineDownloadStatus.DOWNLOADING -> "Downloading track for offline playback. Tap to cancel."
                            OfflineDownloadStatus.FAILED -> "Offline download failed. Tap to retry."
                            null -> "Download track for encrypted offline playback"
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White.copy(alpha = 0.1f))
                                .semantics(mergeDescendants = true) {
                                    role = Role.Button
                                    contentDescription = offlineContentDesc
                                    stateDescription = offlineLabel
                                }
                                .clickable {
                                    when (currentOfflineStatus) {
                                        OfflineDownloadStatus.COMPLETED -> {
                                            showRemoveOfflineDialog = true
                                        }
                                        OfflineDownloadStatus.QUEUED,
                                        OfflineDownloadStatus.DOWNLOADING -> {
                                            offlineDownloadManager.removeTrack(currentMedia.id)
                                        }
                                        OfflineDownloadStatus.FAILED, null -> {
                                            val item = PlaylistItem(
                                                _data = PlayListModel(
                                                    id = currentMedia.id,
                                                    title = currentMedia.title,
                                                    playlistTitle = currentMedia.title,
                                                    songImgList = SongIconList(
                                                        songImageURL150px = currentMedia.lowResArtworkUrl
                                                            ?: currentMedia.artworkUrl.orEmpty(),
                                                        songImageURL480px = currentMedia.artworkUrl.orEmpty(),
                                                        songImageURL1000px = currentMedia.artworkUrl.orEmpty(),
                                                    ),
                                                    user = UserModel(
                                                        username = currentMedia.artist,
                                                        id = currentMedia.artistId,
                                                    ),
                                                    isStreamable = true,
                                                    isDownloadable = currentMedia.isDownloadable,
                                                    repostCount = currentMedia.repostCount,
                                                    favoriteCount = currentMedia.favoriteCount,
                                                    commentCount = currentMedia.commentCount,
                                                    playCount = currentMedia.playCount,
                                                    duration = (currentMedia.duration / 1000L).toInt(),
                                                ),
                                                isFavorite = currentMedia.isFavorite,
                                                isReposted = currentMedia.isReposted,
                                            )
                                            offlineDownloadManager.downloadTrack(item)
                                        }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isInProgress) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = expandedAccent,
                                )
                            } else {
                                Icon(
                                    imageVector = if (isDownloaded) Icons.Default.DownloadDone else Icons.Default.Download,
                                    contentDescription = null,
                                    tint = if (isDownloaded) expandedAccent else Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = offlineLabel,
                                color = if (isDownloaded) expandedAccent else Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
                item {
                    SocialButton(
                        icon = Icons.Outlined.Share,
                        text = "Share",
                        contentDescription = "Share track",
                    ) {
                        playbackState.currentMedia?.let { track ->
                            val trackUrl = "https://justlisten.cloud/track/${track.id}"
                            shareLauncher.share(
                                text = "Listen to \"${track.title}\" by ${track.artist} on Just Listen\n$trackUrl",
                                title = "Share ${track.title}",
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(sectionGap))

            // Slider and Time Labels
            PlaybackSeekBar(
                musicPlayer = musicPlayer
            )

            Spacer(Modifier.height(controlsGap))

            // Audiobook & Quick-Seek Controls (-15s, Playback Speed, +15s)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            contentDescription = "Rewind 15 seconds"
                        }
                        .clickable { onAction(PlayerAction.SkipBy(-15_000L)) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.FastRewind,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "-15s",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Spacer(Modifier.width(14.dp))

                Box {
                    val speedLabel = formatPlaybackSpeed(uiState.playbackSpeed)
                    val isCustomSpeed = uiState.playbackSpeed != 1.0f
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                if (isCustomSpeed) expandedAccent.copy(alpha = 0.22f)
                                else Color.White.copy(alpha = 0.1f)
                            )
                            .semantics(mergeDescendants = true) {
                                role = Role.Button
                                contentDescription = "Playback speed $speedLabel"
                                stateDescription = speedLabel
                            }
                            .clickable { showSpeedMenu = true }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = speedLabel,
                            color = if (isCustomSpeed) expandedAccent else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    DropdownMenu(
                        expanded = showSpeedMenu,
                        onDismissRequest = { showSpeedMenu = false },
                    ) {
                        PLAYBACK_SPEED_OPTIONS.forEach { option ->
                            val isSelected = kotlin.math.abs(uiState.playbackSpeed - option) < 0.01f
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = formatPlaybackSpeed(option),
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    )
                                },
                                onClick = {
                                    showSpeedMenu = false
                                    onAction(PlayerAction.SetPlaybackSpeed(option))
                                },
                            )
                        }
                    }
                }

                Spacer(Modifier.width(14.dp))

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            contentDescription = "Forward 15 seconds"
                        }
                        .clickable { onAction(PlayerAction.SkipBy(15_000L)) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "+15s",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Default.FastForward,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(Modifier.height(controlsGap))

            // Playback Controls
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { musicPlayer.setShuffleModeEnabled(!playbackState.isShuffleModeEnabled) },
                    modifier = Modifier.semantics {
                        role = Role.Button
                        contentDescription = "Shuffle"
                        stateDescription = if (playbackState.isShuffleModeEnabled) "On" else "Off"
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Shuffle,
                        contentDescription = null,
                        tint = if (playbackState.isShuffleModeEnabled) expandedAccent else Color.White
                    )
                }
                
                IconButton(
                    onClick = { musicPlayer.skipToPrevious() },
                    modifier = Modifier
                        .size(skipButtonSize)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Previous track"
                        }
                ) {
                    Icon(imageVector = Icons.Default.SkipPrevious, contentDescription = null, tint = Color.White, modifier = Modifier.size(skipIconSize))
                }

                val playPauseLabel = when (playbackState.status) {
                    PlaybackStatus.BUFFERING -> "Loading track"
                    PlaybackStatus.PLAYING -> "Pause"
                    else -> "Play"
                }
                val playPauseState = when (playbackState.status) {
                    PlaybackStatus.BUFFERING -> "Loading"
                    PlaybackStatus.PLAYING -> "Playing"
                    else -> "Paused"
                }
                Box(
                    modifier = Modifier
                        .size(playButtonSize)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.1f))
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            contentDescription = playPauseLabel
                            stateDescription = playPauseState
                        }
                        .clickable { if (playbackState.status == PlaybackStatus.PLAYING) musicPlayer.pause() else musicPlayer.play() },
                    contentAlignment = Alignment.Center
                ) {
                    if (playbackState.status == PlaybackStatus.BUFFERING) {
                        MusicLoadingSpinner(size = playIconSize * 0.65f, color = Color.White)
                    } else {
                        Icon(
                            imageVector = if (playbackState.status == PlaybackStatus.PLAYING) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(playIconSize)
                        )
                    }
                }

                IconButton(
                    onClick = { onAction(PlayerAction.SkipNext) },
                    modifier = Modifier
                        .size(skipButtonSize)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Next track"
                        }
                ) {
                    Icon(imageVector = Icons.Default.SkipNext, contentDescription = null, tint = Color.White, modifier = Modifier.size(skipIconSize))
                }
                
                val repeatStateText = when (playbackState.repeatMode) {
                    RepeatMode.NONE -> "Off"
                    RepeatMode.ONE -> "Repeat one"
                    RepeatMode.ALL -> "Repeat all"
                }
                IconButton(
                    onClick = { 
                        val nextMode = when(playbackState.repeatMode) {
                            RepeatMode.NONE -> RepeatMode.ONE
                            RepeatMode.ONE -> RepeatMode.ALL
                            RepeatMode.ALL -> RepeatMode.NONE
                        }
                        musicPlayer.setRepeatMode(nextMode)
                    },
                    modifier = Modifier.semantics {
                        role = Role.Button
                        contentDescription = "Repeat"
                        stateDescription = repeatStateText
                    }
                ) {
                    val icon = when (playbackState.repeatMode) {
                        RepeatMode.NONE -> Icons.Default.Repeat
                        RepeatMode.ONE -> Icons.Default.RepeatOne
                        RepeatMode.ALL -> Icons.Default.Repeat
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (playbackState.repeatMode != RepeatMode.NONE) expandedAccent else Color.White
                    )
                }
            }
        }
    }
}

@Composable
fun SocialButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String? = null,
    tint: Color = Color.White,
    contentDescription: String? = null,
    stateDescription: String? = null,
    onClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.1f))
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription?.let { this.contentDescription = it }
                stateDescription?.let { this.stateDescription = it }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        if (text != null) {
            Spacer(Modifier.width(8.dp))
            Text(text = text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun SocialButton(
    painter: androidx.compose.ui.graphics.painter.Painter,
    text: String? = null,
    tint: Color = Color.White,
    contentDescription: String? = null,
    stateDescription: String? = null,
    onClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.1f))
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription?.let { this.contentDescription = it }
                stateDescription?.let { this.stateDescription = it }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(painter = painter, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        if (text != null) {
            Spacer(Modifier.width(8.dp))
            Text(text = text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

private val PLAYBACK_SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

private fun formatPlaybackSpeed(speed: Float): String {
    val rounded = (speed * 100f).toInt() / 100f
    return when {
        rounded == 1.0f -> "1x"
        rounded == 2.0f -> "2x"
        (rounded * 10f) % 1f == 0f -> "${rounded}x"
        else -> "${rounded}x"
    }
}

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return if (minutes >= 60) {
        val hours = minutes / 60
        val remainingMinutes = minutes % 60
        "${hours}:${remainingMinutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "${minutes}:${seconds.toString().padStart(2, '0')}"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaybackSeekBar(
    musicPlayer: MusicPlayer
) {
    val playbackState by musicPlayer.playbackState.collectAsState()
    val playbackPosition by musicPlayer.playbackPosition.collectAsState()
    val duration = playbackState.currentMedia?.duration ?: 0L
    val coroutineScope = rememberCoroutineScope()
    var dragPosition by remember { mutableStateOf<Float?>(null) }
    var seekJob by remember { mutableStateOf<Job?>(null) }

    val sliderPosition = if (duration > 0L) {
        (playbackPosition.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val animatedSliderPosition = remember { Animatable(sliderPosition) }

    LaunchedEffect(playbackState.currentMedia?.id) {
        seekJob?.cancel()
        dragPosition = null
        animatedSliderPosition.snapTo(sliderPosition)
    }

    LaunchedEffect(dragPosition, sliderPosition) {
        val dragging = dragPosition
        if (dragging != null) {
            animatedSliderPosition.snapTo(dragging.coerceIn(0f, 1f))
        } else {
            val delta = kotlin.math.abs(animatedSliderPosition.value - sliderPosition)
            if (delta < 0.002f) {
                animatedSliderPosition.snapTo(sliderPosition)
            } else {
                animatedSliderPosition.animateTo(
                    targetValue = sliderPosition,
                    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                )
            }
        }
    }

    val displayPosition = animatedSliderPosition.value.coerceIn(0f, 1f)
    val displayPositionMs = if (dragPosition != null) {
        (dragPosition!! * duration).toLong()
    } else {
        playbackPosition
    }
    val progressTint = readableOnDarkAccent(MaterialTheme.colorScheme.primary)
    val progressGradient = remember(progressTint) {
        Brush.horizontalGradient(
            colors = listOf(
                progressTint.copy(alpha = 0.62f),
                progressTint,
            )
        )
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            Slider(
                modifier = Modifier.fillMaxWidth().height(40.dp),
                value = displayPosition,
                enabled = duration > 0L,
                onValueChange = {
                    seekJob?.cancel()
                    dragPosition = it
                },
                onValueChangeFinished = {
                    dragPosition?.let { pos ->
                        val newPos = (pos * duration).toLong()
                        musicPlayer.seekTo(newPos)
                        seekJob = coroutineScope.launch {
                            delay(500)
                            dragPosition = null
                        }
                    }
                },
                thumb = {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .background(progressTint.copy(alpha = 0.24f), CircleShape)
                            .padding(3.dp)
                            .background(Color.White, CircleShape)
                            .padding(4.dp)
                            .background(progressTint, CircleShape)
                    )
                },
                track = {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                    ) {
                        if (displayPosition > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(displayPosition)
                                    .fillMaxHeight()
                                    .background(progressGradient)
                            )
                        }
                    }
                },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatTime(displayPositionMs),
                color = progressTint,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = formatTime(duration),
                color = Color.White.copy(alpha = 0.58f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
