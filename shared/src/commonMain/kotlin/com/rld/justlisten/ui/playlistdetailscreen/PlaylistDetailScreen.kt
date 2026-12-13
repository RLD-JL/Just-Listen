package com.rld.justlisten.ui.playlistdetailscreen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.rld.justlisten.datalayer.offline.OfflineDownloadManager
import com.rld.justlisten.datalayer.offline.OfflineDownloadStatus
import com.rld.justlisten.media.MusicPlayer
import com.rld.justlisten.navigation.LocalNativeBottomOverlayPadding
import com.rld.justlisten.ui.actions.PlaylistDetailAction
import com.rld.justlisten.ui.addplaylistscreen.components.ConfirmDeletePlaylistDialog
import com.rld.justlisten.ui.addplaylistscreen.components.EditPlaylistDialog
import com.rld.justlisten.ui.loadingscreen.LoadingScreen
import com.rld.justlisten.ui.playlistdetailscreen.components.AnimatedToolBar
import com.rld.justlisten.ui.playlistdetailscreen.components.BoxTopSection
import com.rld.justlisten.ui.playlistdetailscreen.components.ShuffleButton
import com.rld.justlisten.ui.playlistdetailscreen.components.SongListItem
import com.rld.justlisten.ui.utils.playMusic
import com.rld.justlisten.ui.utils.showToast
import com.rld.justlisten.viewmodel.screens.playlistdetail.PlaylistDetailState
import org.koin.compose.koinInject

@Composable
fun PlaylistDetailScreen(
    playlistDetailState: PlaylistDetailState,
    musicPlayer: MusicPlayer,
    onAction: (PlaylistDetailAction) -> Unit
) {
    if (playlistDetailState.showConnectPrompt) {
        com.rld.justlisten.ui.artistprofile.components.ConnectPromptDialog(
            onDismissRequest = { onAction(PlaylistDetailAction.DismissConnectPrompt) },
            onConnectClick = { onAction(PlaylistDetailAction.ConnectAudiusPressed) }
        )
    }

    if (playlistDetailState.isLoading) {
        LoadingScreen()
    } else {
        val context = LocalPlatformContext.current
        val offlineDownloadManager: OfflineDownloadManager = koinInject()
        val offlineTracks by offlineDownloadManager.offlineTracks.collectAsState()
        val nativeBottomOverlayPadding = LocalNativeBottomOverlayPadding.current

        val toolbarOffsetHeightPx = remember { mutableStateOf(0f) }
        val showDeleteConfirm = remember { mutableStateOf(false) }
        val showEditDetails = remember { mutableStateOf(false) }
        var showRemoveOfflinePlaylistDialog by remember { mutableStateOf(false) }
        val isUserPlaylist = playlistDetailState.playlistEnum == "CREATED_BY_USER"
        var isEditingTracks by remember(playlistDetailState.playlistName) { mutableStateOf(false) }
        LaunchedEffect(playlistDetailState.songPlaylist.isEmpty()) {
            if (playlistDetailState.songPlaylist.isEmpty()) {
                isEditingTracks = false
            }
        }

        val playbackState by musicPlayer.playbackState.collectAsState()
        val currentPlayingSongId = playbackState.currentMedia?.id

        val statusByTrackId = remember(offlineTracks) {
            offlineTracks.associate { it.trackId to it.status }
        }
        val nonLocalTrackCount = remember(playlistDetailState.songPlaylist) {
            playlistDetailState.songPlaylist.count { !it.id.startsWith("local://") }
        }
        val downloadableTracks = remember(playlistDetailState.songPlaylist) {
            playlistDetailState.songPlaylist.filter { !it.id.startsWith("local://") && it.isDownloadable }
        }
        val playlistKey = remember(playlistDetailState.playlistId, playlistDetailState.playlistName) {
            playlistDetailState.playlistId.ifBlank { playlistDetailState.playlistName }
        }
        val completedCount = remember(downloadableTracks, statusByTrackId) {
            downloadableTracks.count { statusByTrackId[it.id] == OfflineDownloadStatus.COMPLETED }
        }
        val inProgressCount = remember(downloadableTracks, statusByTrackId) {
            downloadableTracks.count {
                val status = statusByTrackId[it.id]
                status == OfflineDownloadStatus.QUEUED || status == OfflineDownloadStatus.DOWNLOADING
            }
        }
        val allDownloaded = downloadableTracks.isNotEmpty() && completedCount == downloadableTracks.size

        val imageUrl = if (playlistDetailState.playlistIcon.isNotBlank()) {
            playlistDetailState.playlistIcon
        } else {
            playlistDetailState.songPlaylist.firstOrNull()?.songIconList?.songImageURL480px.orEmpty()
        }

        val painter = rememberAsyncImagePainter(
            model = remember(imageUrl, context) {
                ImageRequest.Builder(context = context)
                    .data(imageUrl)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(false)
                    .build()
            }
        )

        ConfirmDeletePlaylistDialog(
            playlistName = playlistDetailState.playlistName,
            openDialog = showDeleteConfirm,
            onConfirmDelete = { onAction(PlaylistDetailAction.DeletePlaylistClicked(playlistDetailState.playlistName)) }
        )

        EditPlaylistDialog(
            openDialog = showEditDetails,
            initialTitle = playlistDetailState.playlistName,
            onEditPlaylistClicked = { newName ->
                onAction(PlaylistDetailAction.EditPlaylistTitleClicked(playlistDetailState.playlistName, newName))
            }
        )

        if (showRemoveOfflinePlaylistDialog) {
            AlertDialog(
                onDismissRequest = { showRemoveOfflinePlaylistDialog = false },
                title = { Text("Remove Offline Playlist?") },
                text = {
                    Text("Remove all ${downloadableTracks.size} encrypted offline tracks from \"${playlistDetailState.playlistName}\"?")
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            downloadableTracks.forEach { offlineDownloadManager.removeTrack(it.id) }
                            showRemoveOfflinePlaylistDialog = false
                            showToast("Removed playlist from offline storage")
                        }
                    ) {
                        Text("Remove", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showRemoveOfflinePlaylistDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        val nestedScrollConnection = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    val delta = available.y
                    val newOffset = toolbarOffsetHeightPx.value + delta
                    if (newOffset < 0 && playlistDetailState.songPlaylist.size >= 5) {
                        toolbarOffsetHeightPx.value = newOffset
                    }
                    return Offset.Zero
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(nestedScrollConnection)
        ) {
            val useTwoPaneLayout = maxWidth >= 600.dp

            val editTracksControls: @Composable () -> Unit = {
                if (isUserPlaylist && playlistDetailState.songPlaylist.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (useTwoPaneLayout) 0.dp else 24.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (isEditingTracks) {
                            Button(
                                onClick = { isEditingTracks = false },
                                shape = RoundedCornerShape(24.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Done Editing Tracks",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Drag handle or tap arrows to reorder · Tap − to remove",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        } else {
                            OutlinedButton(
                                onClick = { isEditingTracks = true },
                                shape = RoundedCornerShape(24.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Edit & Reorder Tracks",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            val playlistOfflineAction: @Composable () -> Unit = {
                if (downloadableTracks.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (useTwoPaneLayout) 0.dp else 24.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                when {
                                    allDownloaded -> showRemoveOfflinePlaylistDialog = true
                                    inProgressCount > 0 -> {
                                        showToast("Downloading $completedCount/${downloadableTracks.size} tracks…")
                                    }
                                    else -> {
                                        offlineDownloadManager.downloadPlaylist(downloadableTracks, playlistKey)
                                        showToast("Downloading ${downloadableTracks.size} tracks for offline listening")
                                    }
                                }
                            },
                            shape = RoundedCornerShape(24.dp),
                            border = BorderStroke(
                                1.dp,
                                if (allDownloaded) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            when {
                                inProgressCount > 0 -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Downloading Offline ($completedCount/${downloadableTracks.size})",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                allDownloaded -> {
                                    Icon(
                                        imageVector = Icons.Default.DownloadDone,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Saved Offline ($completedCount/${downloadableTracks.size})",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                else -> {
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = when {
                                            completedCount > 0 ->
                                                "Download Remaining (${downloadableTracks.size - completedCount})"
                                            downloadableTracks.size < nonLocalTrackCount ->
                                                "Download Available (${downloadableTracks.size})"
                                            else -> "Download Playlist for Offline"
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (useTwoPaneLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 64.dp, start = 16.dp, end = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    // Left pinned pane: playlist artwork, metadata, shuffle & offline download
                    Column(
                        modifier = Modifier
                            .width(260.dp)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 8.dp, bottom = maxOf(24.dp, nativeBottomOverlayPadding)),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Image(
                            painter = painter,
                            contentDescription = playlistDetailState.playlistName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(220.dp)
                                .clip(RoundedCornerShape(20.dp))
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = playlistDetailState.playlistName,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (playlistDetailState.playListCreatedBy.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "by ${playlistDetailState.playListCreatedBy}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${playlistDetailState.songPlaylist.size} tracks",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f),
                        )
                        Spacer(Modifier.height(16.dp))
                        ShuffleButton(
                            onShuffleClicked = {
                                musicPlayer.setShuffleModeEnabled(true)
                                val randomSong = playlistDetailState.songPlaylist.randomOrNull()
                                if (randomSong != null) {
                                    playMusic(musicPlayer, playlistDetailState.songPlaylist, randomSong.id)
                                }
                            }
                        )
                        Spacer(Modifier.height(8.dp))
                        editTracksControls()
                        playlistOfflineAction()
                    }

                    // Right independently scrollable track list
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = maxOf(24.dp, nativeBottomOverlayPadding))
                    ) {
                        itemsIndexed(
                            playlistDetailState.songPlaylist,
                            key = { index, item ->
                                if (isUserPlaylist && isEditingTracks) {
                                    "${item.id}-occ-${playlistDetailState.songPlaylist.take(index).count { it.id == item.id }}"
                                } else {
                                    "${item.id}-$index"
                                }
                            }
                        ) { index, playlistItem ->
                            if (isUserPlaylist && isEditingTracks) {
                                EditablePlaylistTrackRow(
                                    playlistItem = playlistItem,
                                    index = index,
                                    totalCount = playlistDetailState.songPlaylist.size,
                                    onMove = { from, to ->
                                        onAction(PlaylistDetailAction.ReorderPlaylistSongs(from, to))
                                    },
                                    onRemove = {
                                        onAction(PlaylistDetailAction.DeleteSongFromPlaylist(playlistItem.id))
                                        showToast("Removed from playlist")
                                    }
                                )
                                return@itemsIndexed
                            }
                            val isPlaying = playlistItem.id == currentPlayingSongId
                            val trackOfflineStatus = statusByTrackId[playlistItem.id]
                            val isLocalTrack = playlistItem.id.startsWith("local://")

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    SongListItem(
                                        playlistItem = playlistItem,
                                        onSongClicked = { onAction(PlaylistDetailAction.SongPressed(it)) },
                                        onFavoritePressed = { id, title, user, icon, isFav ->
                                            onAction(PlaylistDetailAction.FavoritePressed(id, title, user, icon, isFav))
                                        },
                                        onRepostPressed = { id, isRep ->
                                            onAction(PlaylistDetailAction.RepostPressed(id, isRep))
                                        },
                                        onArtistClicked = { id, name ->
                                            onAction(PlaylistDetailAction.ArtistClicked(id, name))
                                        },
                                        canDelete = isUserPlaylist,
                                        onDelete = { onAction(PlaylistDetailAction.DeleteSongFromPlaylist(playlistItem.id)) },
                                        isPlaying = isPlaying,
                                        showShareButton = false,
                                        showLocalPlayHistory = playlistDetailState.playlistEnum == "MOST_PLAYED"
                                    )
                                }
                                if (!isLocalTrack && (playlistItem.isDownloadable || trackOfflineStatus != null)) {
                                    val trackDesc = when (trackOfflineStatus) {
                                        OfflineDownloadStatus.COMPLETED -> "Remove ${playlistItem.title} from offline downloads"
                                        OfflineDownloadStatus.QUEUED,
                                        OfflineDownloadStatus.DOWNLOADING -> "Cancel offline download for ${playlistItem.title}"
                                        OfflineDownloadStatus.FAILED -> "Retry offline download for ${playlistItem.title}"
                                        null -> "Download ${playlistItem.title} for offline listening"
                                    }
                                    IconButton(
                                        onClick = {
                                            when (trackOfflineStatus) {
                                                OfflineDownloadStatus.COMPLETED -> {
                                                    offlineDownloadManager.removeTrack(playlistItem.id)
                                                    showToast("Removed from offline downloads")
                                                }
                                                OfflineDownloadStatus.QUEUED,
                                                OfflineDownloadStatus.DOWNLOADING -> {
                                                    offlineDownloadManager.removeTrack(playlistItem.id)
                                                    showToast("Download canceled")
                                                }
                                                OfflineDownloadStatus.FAILED, null -> {
                                                    offlineDownloadManager.downloadTrack(playlistItem, playlistKey)
                                                    showToast("Downloading for offline listening")
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .size(40.dp)
                                            .padding(end = 4.dp)
                                            .semantics { contentDescription = trackDesc }
                                    ) {
                                        when (trackOfflineStatus) {
                                            OfflineDownloadStatus.COMPLETED -> {
                                                Icon(
                                                    imageVector = Icons.Default.DownloadDone,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                            OfflineDownloadStatus.QUEUED,
                                            OfflineDownloadStatus.DOWNLOADING -> {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(18.dp),
                                                    strokeWidth = 2.dp,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            OfflineDownloadStatus.FAILED, null -> {
                                                Icon(
                                                    imageVector = Icons.Default.Download,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 25.dp),
                contentPadding = PaddingValues(bottom = maxOf(24.dp, nativeBottomOverlayPadding))
            ) {
                item {
                    BoxTopSection(
                        scrollState = toolbarOffsetHeightPx,
                        playlistDetailState = playlistDetailState,
                        playlistPainter = painter
                    )
                }

                item {
                    ShuffleButton(
                        onShuffleClicked = {
                            musicPlayer.setShuffleModeEnabled(true)
                            val randomSong = playlistDetailState.songPlaylist.randomOrNull()
                            if (randomSong != null) {
                                playMusic(musicPlayer, playlistDetailState.songPlaylist, randomSong.id)
                            }
                        }
                    )

                    editTracksControls()
                    playlistOfflineAction()
                }

                itemsIndexed(
                    playlistDetailState.songPlaylist,
                    key = { index, item ->
                        if (isUserPlaylist && isEditingTracks) {
                            "${item.id}-occ-${playlistDetailState.songPlaylist.take(index).count { it.id == item.id }}"
                        } else {
                            "${item.id}-$index"
                        }
                    }
                ) { index, playlistItem ->
                    if (isUserPlaylist && isEditingTracks) {
                        EditablePlaylistTrackRow(
                            playlistItem = playlistItem,
                            index = index,
                            totalCount = playlistDetailState.songPlaylist.size,
                            onMove = { from, to ->
                                onAction(PlaylistDetailAction.ReorderPlaylistSongs(from, to))
                            },
                            onRemove = {
                                onAction(PlaylistDetailAction.DeleteSongFromPlaylist(playlistItem.id))
                                showToast("Removed from playlist")
                            }
                        )
                        return@itemsIndexed
                    }
                    val isPlaying = playlistItem.id == currentPlayingSongId
                    val trackOfflineStatus = statusByTrackId[playlistItem.id]
                    val isLocalTrack = playlistItem.id.startsWith("local://")

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            SongListItem(
                                playlistItem = playlistItem,
                                onSongClicked = { onAction(PlaylistDetailAction.SongPressed(it)) },
                                onFavoritePressed = { id, title, user, icon, isFav ->
                                    onAction(PlaylistDetailAction.FavoritePressed(id, title, user, icon, isFav))
                                },
                                onRepostPressed = { id, isRep ->
                                    onAction(PlaylistDetailAction.RepostPressed(id, isRep))
                                },
                                onArtistClicked = { id, name ->
                                    onAction(PlaylistDetailAction.ArtistClicked(id, name))
                                },
                                canDelete = isUserPlaylist,
                                onDelete = { onAction(PlaylistDetailAction.DeleteSongFromPlaylist(playlistItem.id)) },
                                isPlaying = isPlaying,
                                showShareButton = false,
                                showLocalPlayHistory = playlistDetailState.playlistEnum == "MOST_PLAYED"
                            )
                        }

                        if (!isLocalTrack && (playlistItem.isDownloadable || trackOfflineStatus != null)) {
                            val trackDesc = when (trackOfflineStatus) {
                                OfflineDownloadStatus.COMPLETED -> "Remove ${playlistItem.title} from offline downloads"
                                OfflineDownloadStatus.QUEUED,
                                OfflineDownloadStatus.DOWNLOADING -> "Cancel offline download for ${playlistItem.title}"
                                OfflineDownloadStatus.FAILED -> "Retry offline download for ${playlistItem.title}"
                                null -> "Download ${playlistItem.title} for offline listening"
                            }
                            IconButton(
                                onClick = {
                                    when (trackOfflineStatus) {
                                        OfflineDownloadStatus.COMPLETED -> {
                                            offlineDownloadManager.removeTrack(playlistItem.id)
                                            showToast("Removed from offline downloads")
                                        }
                                        OfflineDownloadStatus.QUEUED,
                                        OfflineDownloadStatus.DOWNLOADING -> {
                                            offlineDownloadManager.removeTrack(playlistItem.id)
                                            showToast("Download canceled")
                                        }
                                        OfflineDownloadStatus.FAILED, null -> {
                                            offlineDownloadManager.downloadTrack(playlistItem, playlistKey)
                                            showToast("Downloading for offline listening")
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .padding(end = 4.dp)
                                    .semantics { contentDescription = trackDesc }
                            ) {
                                when (trackOfflineStatus) {
                                    OfflineDownloadStatus.COMPLETED -> {
                                        Icon(
                                            imageVector = Icons.Default.DownloadDone,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    OfflineDownloadStatus.QUEUED,
                                    OfflineDownloadStatus.DOWNLOADING -> {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    OfflineDownloadStatus.FAILED, null -> {
                                        Icon(
                                            imageVector = Icons.Default.Download,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }

            AnimatedToolBar(
                playlistDetailState = playlistDetailState,
                scrollState = toolbarOffsetHeightPx,
                onBackButtonPressed = { onAction(PlaylistDetailAction.BackPressed(it)) },
                onDeletePlaylistClicked = { showDeleteConfirm.value = true },
                onEditPlaylistClicked = { showEditDetails.value = true },
                canEditTracks = isUserPlaylist && playlistDetailState.songPlaylist.isNotEmpty(),
                isEditingTracks = isEditingTracks,
                onToggleEditTracks = { isEditingTracks = !isEditingTracks }
            )
        }
    }
}

@Composable
private fun EditablePlaylistTrackRow(
    playlistItem: com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem,
    index: Int,
    totalCount: Int,
    onMove: (fromIndex: Int, toIndex: Int) -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalPlatformContext.current
    val density = LocalDensity.current
    val rowStepPx = with(density) { 68.dp.toPx() }
    val currentIndex by rememberUpdatedState(index)
    val currentTotal by rememberUpdatedState(totalCount)
    val currentOnMove by rememberUpdatedState(onMove)

    var isDragging by remember(playlistItem.id) { mutableStateOf(false) }
    var dragOffsetY by remember(playlistItem.id) { mutableFloatStateOf(0f) }

    val artworkUrl = playlistItem.songIconList.songImageURL150px.ifBlank {
        playlistItem.songIconList.songImageURL480px
    }
    val painter = rememberAsyncImagePainter(
        model = remember(artworkUrl, context) {
            ImageRequest.Builder(context = context)
                .data(artworkUrl)
                .size(120, 120)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .crossfade(false)
                .build()
        }
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 1f else 0f)
            .graphicsLayer {
                translationY = dragOffsetY
                scaleX = if (isDragging) 1.02f else 1f
                scaleY = if (isDragging) 1.02f else 1f
                shadowElevation = if (isDragging) 10f else 0f
            }
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (isDragging) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            )
            .border(
                width = if (isDragging) 1.25.dp else 0.75.dp,
                color = if (isDragging) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onRemove,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Default.RemoveCircle,
                contentDescription = "Remove ${playlistItem.title}",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(Modifier.width(4.dp))

        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (artworkUrl.isBlank()) Color(0xFF00BCD4).copy(alpha = 0.16f)
                    else MaterialTheme.colorScheme.surfaceVariant
                ),
            contentAlignment = Alignment.Center
        ) {
            if (artworkUrl.isNotBlank()) {
                Image(
                    painter = painter,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = Color(0xFF00BCD4),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Spacer(Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlistItem.title.ifBlank { playlistItem.playlistTitle },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = playlistItem.user.ifBlank { "Local Audio" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(
            onClick = { if (index > 0) onMove(index, index - 1) },
            enabled = index > 0,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowUp,
                contentDescription = "Move up",
                tint = if (index > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f),
                modifier = Modifier.size(20.dp)
            )
        }

        IconButton(
            onClick = { if (index < totalCount - 1) onMove(index, index + 1) },
            enabled = index < totalCount - 1,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = "Move down",
                tint = if (index < totalCount - 1) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f),
                modifier = Modifier.size(20.dp)
            )
        }

        Box(
            modifier = Modifier
                .size(36.dp)
                .pointerInput(playlistItem.id) {
                    detectDragGestures(
                        onDragStart = {
                            isDragging = true
                            dragOffsetY = 0f
                        },
                        onDragEnd = {
                            isDragging = false
                            dragOffsetY = 0f
                        },
                        onDragCancel = {
                            isDragging = false
                            dragOffsetY = 0f
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragOffsetY += dragAmount.y
                            while (dragOffsetY >= rowStepPx && currentIndex < currentTotal - 1) {
                                val from = currentIndex
                                currentOnMove(from, from + 1)
                                dragOffsetY -= rowStepPx
                            }
                            while (dragOffsetY <= -rowStepPx && currentIndex > 0) {
                                val from = currentIndex
                                currentOnMove(from, from - 1)
                                dragOffsetY += rowStepPx
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.DragHandle,
                contentDescription = "Drag to reorder",
                tint = if (isDragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
