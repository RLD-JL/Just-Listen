package com.rld.justlisten.ui.libraryscreen

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.rld.justlisten.datalayer.localmedia.LocalMediaScanner
import com.rld.justlisten.datalayer.offline.OfflineDownloadManager
import com.rld.justlisten.datalayer.offline.OfflineDownloadStatus
import com.rld.justlisten.datalayer.offline.OfflineTrackInfo
import com.rld.justlisten.datalayer.repositories.SmartPlaylist
import com.rld.justlisten.datalayer.repositories.SmartPlaylistRepository
import com.rld.justlisten.datalayer.repositories.SmartPlaylistRuleType
import com.rld.justlisten.media.MusicPlayer
import com.rld.justlisten.ui.libraryscreen.components.MyPlaylistRowItem
import com.rld.justlisten.ui.playlistscreen.components.Header
import com.rld.justlisten.ui.utils.playMusic
import com.rld.justlisten.ui.utils.playMusicFromId
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.viewmodel.screens.library.LibraryState
import com.rld.justlisten.viewmodel.screens.search.TrackItem

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import com.rld.justlisten.database.addplaylistscreen.AddPlaylist
import com.rld.justlisten.ui.utils.rememberLocalAudioImporter
import com.rld.justlisten.ui.utils.rememberLocalAudioPermissionRequester
import com.rld.justlisten.ui.utils.showToast
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.clip

import com.rld.justlisten.ui.actions.LibraryScreenAction
import com.rld.justlisten.ui.addplaylistscreen.components.AddPlaylistDialog
import com.rld.justlisten.ui.libraryscreen.components.RowListOfRecentActivity
import com.rld.justlisten.navigation.LocalNativeBottomOverlayPadding
import justlisten.shared.generated.resources.Res
import justlisten.shared.generated.resources.action_cancel
import justlisten.shared.generated.resources.action_create
import justlisten.shared.generated.resources.action_new
import justlisten.shared.generated.resources.action_play
import justlisten.shared.generated.resources.action_play_all
import justlisten.shared.generated.resources.action_scan
import justlisten.shared.generated.resources.library_artist_portal
import justlisten.shared.generated.resources.library_create_playlist
import justlisten.shared.generated.resources.library_custom_count
import justlisten.shared.generated.resources.library_device_tracks_count
import justlisten.shared.generated.resources.library_favorites
import justlisten.shared.generated.resources.library_last_played
import justlisten.shared.generated.resources.library_local_music
import justlisten.shared.generated.resources.library_most_played
import justlisten.shared.generated.resources.library_music_insights
import justlisten.shared.generated.resources.library_my_audius_playlists
import justlisten.shared.generated.resources.library_my_collection
import justlisten.shared.generated.resources.library_my_local_playlists
import justlisten.shared.generated.resources.library_new_collection
import justlisten.shared.generated.resources.library_new_smart_playlist
import justlisten.shared.generated.resources.library_offline_downloading_count
import justlisten.shared.generated.resources.library_offline_downloads
import justlisten.shared.generated.resources.library_offline_encrypted_count
import justlisten.shared.generated.resources.library_playlists
import justlisten.shared.generated.resources.library_scan_device
import justlisten.shared.generated.resources.library_scanning
import justlisten.shared.generated.resources.library_smart_playlists
import justlisten.shared.generated.resources.library_time_capsule
import justlisten.shared.generated.resources.library_tracks_count
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    musicPlayer: MusicPlayer,
    libraryState: LibraryState,
    onAction: (LibraryScreenAction) -> Unit
) {
    val bottomContentPadding = LocalNativeBottomOverlayPadding.current
    val coroutineScope = rememberCoroutineScope()
    val offlineDownloadManager: OfflineDownloadManager = koinInject()
    val localMediaScanner: LocalMediaScanner = koinInject()
    val smartPlaylistRepository: SmartPlaylistRepository = koinInject()

    val offlineTracks by offlineDownloadManager.offlineTracks.collectAsState()
    val totalOfflineBytes by offlineDownloadManager.totalStorageBytes.collectAsState()
    val localTracks by localMediaScanner.localTracks.collectAsState()
    val isScanningLocal by localMediaScanner.isScanning.collectAsState()
    val hasLocalPermission by localMediaScanner.hasPermission.collectAsState()
    val smartPlaylists by smartPlaylistRepository.observeSmartPlaylists().collectAsState(initial = emptyList())

    var showOfflineSheet by remember { mutableStateOf(false) }
    var showLocalMusicSheet by remember { mutableStateOf(false) }
    var showCreateSmartPlaylistDialog by remember { mutableStateOf(false) }

    val requestLocalAudioPermission = rememberLocalAudioPermissionRequester { granted ->
        if (granted) {
            coroutineScope.launch {
                val found = localMediaScanner.scanLocalAudio()
                showToast("Found ${found.size} local audio tracks")
            }
        } else {
            showToast("Audio permission denied — enable it in Settings to scan local files")
        }
    }

    val importLocalAudio = rememberLocalAudioImporter { linkedCount ->
        coroutineScope.launch {
            val found = localMediaScanner.scanLocalAudio()
            if (linkedCount > 0) {
                showToast("Linked ${found.size} local audio track${if (found.size == 1) "" else "s"}")
            } else {
                showToast("Found ${found.size} local audio tracks")
            }
        }
    }

    LaunchedEffect(Unit) {
        smartPlaylistRepository.getAllSmartPlaylists()
    }

    val completedOfflineTracks = remember(offlineTracks) {
        offlineTracks.filter { it.status == OfflineDownloadStatus.COMPLETED }
    }
    val activeDownloadCount = remember(offlineTracks) {
        offlineTracks.count {
            it.status == OfflineDownloadStatus.QUEUED || it.status == OfflineDownloadStatus.DOWNLOADING
        }
    }
    Box(modifier = Modifier
        .fillMaxSize()
        .padding(5.dp)) {
        val localPlaylists = remember(libraryState.playlistsCreated) {
            libraryState.playlistsCreated.filter { !it.isRemote }
        }
        val remotePlaylists = remember(libraryState.playlistsCreated) {
            libraryState.playlistsCreated.filter { it.isRemote }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = maxOf(15.dp, bottomContentPadding))
        ) {
            item(key = "last_played") {
                Header(text = stringResource(Res.string.library_last_played))
                RowListOfRecentActivity(
                    libraryState,
                    onSongClicked = { item ->
                        // A Last Played item is an individual play request. Keeping
                        // the queue to one song lets autoplay continue with similar
                        // music instead of walking backward through listening history.
                        playMusicFromId(musicPlayer, listOf(item), item.id)
                    },
                    lasItemReached = { onAction(LibraryScreenAction.LastItemReached(it)) },
                    lastIndexReached = libraryState.lastIndexReached,
                    onArtistClicked = { id, name -> onAction(LibraryScreenAction.ArtistClicked(id, name)) }
                )
                HorizontalDivider(thickness = 1.dp, modifier = Modifier.padding(vertical = 12.dp))
            }

            item(key = "my_collection") {
                Header(text = stringResource(Res.string.library_my_collection))
            
            // Grid layout of four premium cards
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // CARD 1: Favorite Playlist
                    val favoriteSongIcon = if (libraryState.favoritePlaylistItems.isNotEmpty()) {
                        libraryState.favoritePlaylistItems[0].songIconList.songImageURL480px
                    } else ""
                    
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .heightIn(min = 95.dp)
                            .clickable {
                                onAction(LibraryScreenAction.FavoritePlaylistPressed("Favorite", favoriteSongIcon, "Favorite", "You"))
                            },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f)
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(Color(0xFFE91E63).copy(alpha = 0.4f), Color(0xFFE91E63).copy(alpha = 0.05f))
                            )
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 95.dp)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(Color(0xFFE91E63).copy(alpha = 0.15f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Favorite,
                                    contentDescription = null,
                                    tint = Color(0xFFE91E63),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = stringResource(Res.string.library_favorites),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stringResource(Res.string.library_tracks_count, libraryState.favoritePlaylistItems.size),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }

                    // CARD 2: Most Played
                    val mostPlayedSongIcon = if (libraryState.mostPlayedSongs.isNotEmpty()) {
                        libraryState.mostPlayedSongs[0].songIconList.songImageURL480px
                    } else ""
                    
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .heightIn(min = 95.dp)
                            .clickable {
                                onAction(LibraryScreenAction.MostPlayedPlaylistPressed("Most Played", mostPlayedSongIcon, "Most Played", "You"))
                            },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f)
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(Color(0xFFFF9800).copy(alpha = 0.4f), Color(0xFFFF9800).copy(alpha = 0.05f))
                            )
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 95.dp)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(Color(0xFFFF9800).copy(alpha = 0.15f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                                    contentDescription = null,
                                    tint = Color(0xFFFF9800),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = stringResource(Res.string.library_most_played),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stringResource(Res.string.library_tracks_count, libraryState.mostPlayedSongs.size),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // CARD 3: All Playlists View
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .heightIn(min = 95.dp)
                            .clickable {
                                onAction(LibraryScreenAction.PlayListViewClicked)
                            },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f)
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(Color(0xFF9C27B0).copy(alpha = 0.4f), Color(0xFF9C27B0).copy(alpha = 0.05f))
                            )
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 95.dp)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(Color(0xFF9C27B0).copy(alpha = 0.15f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LibraryMusic,
                                    contentDescription = null,
                                    tint = Color(0xFF9C27B0),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = stringResource(Res.string.library_playlists),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stringResource(Res.string.library_custom_count, libraryState.playlistsCreated.size),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }

                    // CARD 4: Create Playlist (Custom Dash-Border Glowing Card)
                    val openCreatePlaylistDialog = remember { mutableStateOf(false) }
                    
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .heightIn(min = 95.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.1f))
                            .drawBehind {
                                val stroke = Stroke(
                                    width = 1.5.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
                                )
                                drawRoundRect(
                                    brush = Brush.linearGradient(
                                        colors = listOf(Color(0xFF9C27B0), Color(0xFF00BCD4))
                                    ),
                                    style = stroke,
                                    cornerRadius = CornerRadius(16.dp.toPx())
                                )
                            }
                            .clickable {
                                openCreatePlaylistDialog.value = true
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 95.dp)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(
                                        brush = Brush.linearGradient(
                                            colors = listOf(Color(0xFF9C27B0).copy(alpha = 0.15f), Color(0xFF00BCD4).copy(alpha = 0.15f))
                                        ),
                                        shape = CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    tint = Color(0xFF00BCD4),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = stringResource(Res.string.library_create_playlist),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stringResource(Res.string.library_new_collection),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }

                    // Dialog to instantly create a playlist
                    val isUserLoggedIn = libraryState.sessionState is com.rld.justlisten.datalayer.repositories.SessionState.Authenticated
                    AddPlaylistDialog(
                        openDialog = openCreatePlaylistDialog,
                        isUserLoggedIn = isUserLoggedIn,
                        onAddPlaylistClickedFull = { title, desc, isRemote, isPrivate ->
                            onAction(LibraryScreenAction.PlaylistCreatedClicked(title, desc, emptyList(), isRemote, isPrivate))
                        }
                    )
                }

                // ROW 3: Offline Downloads & Local Music Cards
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // CARD 5: Offline Downloads (Encrypted)
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .heightIn(min = 95.dp)
                            .clickable { showOfflineSheet = true },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f)
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(Color(0xFF00C853).copy(alpha = 0.45f), Color(0xFF00C853).copy(alpha = 0.05f))
                            )
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 95.dp)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(Color(0xFF00C853).copy(alpha = 0.15f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (activeDownloadCount > 0) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = Color(0xFF00C853)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.DownloadDone,
                                        contentDescription = null,
                                        tint = Color(0xFF00C853),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = stringResource(Res.string.library_offline_downloads),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                val offlineSubtitle = if (activeDownloadCount > 0) {
                                    stringResource(
                                        Res.string.library_offline_downloading_count,
                                        completedOfflineTracks.size,
                                        activeDownloadCount
                                    )
                                } else {
                                    stringResource(
                                        Res.string.library_offline_encrypted_count,
                                        completedOfflineTracks.size
                                    )
                                }
                                Text(
                                    text = offlineSubtitle,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // CARD 6: Local Music
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .heightIn(min = 95.dp)
                            .clickable {
                                showLocalMusicSheet = true
                                if (hasLocalPermission && localTracks.isEmpty() && !isScanningLocal) {
                                    coroutineScope.launch {
                                        localMediaScanner.scanLocalAudio()
                                    }
                                }
                            },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f)
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(Color(0xFF00BCD4).copy(alpha = 0.45f), Color(0xFF00BCD4).copy(alpha = 0.05f))
                            )
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 95.dp)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(Color(0xFF00BCD4).copy(alpha = 0.15f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isScanningLocal) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = Color(0xFF00BCD4)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = Color(0xFF00BCD4),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = stringResource(Res.string.library_local_music),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = when {
                                        isScanningLocal -> stringResource(Res.string.library_scanning)
                                        localTracks.isNotEmpty() -> stringResource(Res.string.library_device_tracks_count, localTracks.size)
                                        else -> stringResource(Res.string.library_scan_device)
                                    },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
            }

            // Smart Playlists Horizontal Carousel
            item(key = "smart_playlists") {
            Spacer(modifier = Modifier.height(15.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Header(text = stringResource(Res.string.library_smart_playlists))
                TextButton(onClick = { showCreateSmartPlaylistDialog = true }) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(Res.string.action_new), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
            ) {
                items(smartPlaylists, key = { it.id }) { smartPlaylist ->
                    SmartPlaylistCard(
                        smartPlaylist = smartPlaylist,
                        onPlay = {
                            coroutineScope.launch {
                                val tracks = smartPlaylistRepository.evaluateSmartPlaylist(smartPlaylist)
                                if (tracks.isEmpty()) {
                                    showToast("No matching tracks for \"${smartPlaylist.name}\" yet")
                                } else {
                                    playMusic(
                                        musicPlayer = musicPlayer,
                                        playlist = tracks,
                                        playlistId = "smart_${smartPlaylist.id}",
                                    )
                                    showToast("Playing ${smartPlaylist.name} (${tracks.size} tracks)")
                                }
                            }
                        },
                        onDelete = if (!smartPlaylist.isDefault) {
                            {
                                coroutineScope.launch {
                                    smartPlaylistRepository.deleteSmartPlaylist(smartPlaylist.id)
                                    showToast("Deleted \"${smartPlaylist.name}\"")
                                }
                            }
                        } else null
                    )
                }
                item(key = "create_smart_playlist") {
                    Box(
                        modifier = Modifier
                            .width(152.dp)
                            .height(116.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                            .drawBehind {
                                val stroke = Stroke(
                                    width = 1.5.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                                )
                                drawRoundRect(
                                    brush = Brush.linearGradient(
                                        colors = listOf(Color(0xFF7C4DFF), Color(0xFF00BCD4))
                                    ),
                                    style = stroke,
                                    cornerRadius = CornerRadius(16.dp.toPx())
                                )
                            }
                            .clickable { showCreateSmartPlaylistDialog = true }
                            .padding(12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val newSmartPlaylistLabel = stringResource(Res.string.library_new_smart_playlist)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = newSmartPlaylistLabel,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp)
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = newSmartPlaylistLabel,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                lineHeight = 16.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            }

            // Display "My Local Playlists" row if they have local custom playlists
            if (localPlaylists.isNotEmpty()) {
                item(key = "local_playlists") {
                    Spacer(modifier = Modifier.height(15.dp))
                    Header(text = stringResource(Res.string.library_my_local_playlists))
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    ) {
                        items(localPlaylists, key = { it.playlistName }) { playlist ->
                             MyPlaylistRowItem(
                                 playlist, 
                                 onPlaylistClicked = { title, desc, songs ->
                                      onAction(LibraryScreenAction.PlaylistCreatedClicked(title, desc, songs, isRemote = false))
                                  }
                              )
                        }
                    }
                }
            }

            // Display "My Audius Playlists" row if they have remote custom playlists
            if (remotePlaylists.isNotEmpty()) {
                item(key = "remote_playlists") {
                    Spacer(modifier = Modifier.height(15.dp))
                    Header(text = stringResource(Res.string.library_my_audius_playlists))
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    ) {
                        items(remotePlaylists, key = { it.playlistName }) { playlist ->
                             MyPlaylistRowItem(
                                 playlist, 
                                 onPlaylistClicked = { title, desc, songs ->
                                      onAction(LibraryScreenAction.PlaylistCreatedClicked(title, desc, songs, isRemote = true, isPrivate = playlist.isPrivate))
                                  }
                              )
                        }
                    }
                }
            }

            item(key = "premium_cards") {
                Spacer(modifier = Modifier.height(15.dp))
                PremiumLibraryCards(
                    libraryState = libraryState,
                    onTimeCapsuleClicked = { onAction(LibraryScreenAction.TimeCapsulePressed) },
                    onMusicInsightsClicked = { onAction(LibraryScreenAction.MusicInsightsPressed) },
                    onArtistDashboardClicked = { onAction(LibraryScreenAction.ArtistDashboardPressed) }
                )
            }
        }

        if (showOfflineSheet) {
            OfflineDownloadsBottomSheet(
                tracks = offlineTracks,
                totalStorageBytes = totalOfflineBytes,
                onDismiss = { showOfflineSheet = false },
                onPlayAll = { items ->
                    if (items.isNotEmpty()) {
                        playMusic(musicPlayer, items, playlistId = "offline_downloads")
                        showOfflineSheet = false
                    }
                },
                onPlayTrack = { items, trackId ->
                    playMusicFromId(musicPlayer, items, trackId, playlistId = "offline_downloads")
                    showOfflineSheet = false
                },
                onRemoveTrack = { trackId ->
                    offlineDownloadManager.removeTrack(trackId)
                    showToast("Removed from offline storage")
                }
            )
        }

        if (showLocalMusicSheet) {
            LocalMusicBottomSheet(
                localTracks = localTracks,
                existingPlaylists = libraryState.playlistsCreated,
                isScanning = isScanningLocal,
                hasPermission = hasLocalPermission,
                onDismiss = { showLocalMusicSheet = false },
                onImportAudio = importLocalAudio,
                onScan = {
                    if (hasLocalPermission) {
                        coroutineScope.launch {
                            val found = localMediaScanner.scanLocalAudio()
                            showToast("Found ${found.size} local audio tracks")
                        }
                    } else {
                        requestLocalAudioPermission()
                    }
                },
                onPlayAll = {
                    if (localTracks.isNotEmpty()) {
                        playMusic(musicPlayer, localTracks, playlistId = "local_music")
                        showLocalMusicSheet = false
                    }
                },
                onPlayTrack = { trackId ->
                    playMusicFromId(musicPlayer, localTracks, trackId, playlistId = "local_music")
                    showLocalMusicSheet = false
                },
                onAddTracksToPlaylist = { playlistName, tracks, createNew ->
                    onAction(
                        LibraryScreenAction.AddLocalTracksToPlaylist(
                            playlistName = playlistName,
                            tracks = tracks,
                            createNewPlaylist = createNew
                        )
                    )
                    val label = if (tracks.size == 1) "1 track" else "${tracks.size} tracks"
                    showToast("Added $label to \"$playlistName\"")
                }
            )
        }

        if (showCreateSmartPlaylistDialog) {
            CreateSmartPlaylistDialog(
                onDismiss = { showCreateSmartPlaylistDialog = false },
                onCreate = { rule ->
                    coroutineScope.launch {
                        smartPlaylistRepository.saveSmartPlaylist(rule)
                        showCreateSmartPlaylistDialog = false
                        showToast("Created \"${rule.name}\"")
                    }
                }
            )
        }
    }
}

@Composable
private fun SmartPlaylistCard(
    smartPlaylist: SmartPlaylist,
    onPlay: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val accentColors = remember(smartPlaylist.ruleType) {
        when (smartPlaylist.ruleType) {
            SmartPlaylistRuleType.MOST_PLAYED -> listOf(Color(0xFF5630D6), Color(0xFF2959C8))
            SmartPlaylistRuleType.FAVORITES -> listOf(Color(0xFFC2185B), Color(0xFFD84315))
            SmartPlaylistRuleType.RECENT -> listOf(Color(0xFF00796B), Color(0xFF0277BD))
        }
    }

    Card(
        modifier = Modifier
            .width(172.dp)
            .height(116.dp)
            .clickable(onClick = onPlay),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.linearGradient(colors = accentColors))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.08f),
                            Color.Black.copy(alpha = 0.30f),
                        )
                    )
                )
                .padding(12.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .background(Color.White.copy(alpha = 0.22f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (onDelete != null) {
                            IconButton(
                                onClick = onDelete,
                                modifier = Modifier.size(26.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete ${smartPlaylist.name}",
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .background(Color.White.copy(alpha = 0.25f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Play ${smartPlaylist.name}",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                Column {
                    Text(
                        text = smartPlaylist.name,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = smartPlaylist.ruleSummary(),
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OfflineDownloadsBottomSheet(
    tracks: List<OfflineTrackInfo>,
    totalStorageBytes: Long,
    onDismiss: () -> Unit,
    onPlayAll: (List<PlaylistItem>) -> Unit,
    onPlayTrack: (List<PlaylistItem>, String) -> Unit,
    onRemoveTrack: (String) -> Unit,
) {
    val context = LocalPlatformContext.current
    val completedItems = remember(tracks) {
        tracks
            .filter { it.status == OfflineDownloadStatus.COMPLETED }
            .map { info ->
                info.playlistItem ?: PlaylistItem(
                    _data = PlayListModel(
                        id = info.trackId,
                        title = info.title,
                        playlistTitle = info.title,
                        songImgList = SongIconList(
                            songImageURL150px = info.artworkUrl.orEmpty(),
                            songImageURL480px = info.artworkUrl.orEmpty(),
                            songImageURL1000px = info.artworkUrl.orEmpty(),
                        ),
                        user = UserModel(username = info.artistName),
                        isStreamable = true,
                        duration = (info.durationMs / 1000L).toInt(),
                    )
                )
            }
    }
    val formattedMb = remember(totalStorageBytes) {
        val mb = totalStorageBytes / (1024.0 * 1024.0)
        val rounded = (mb * 10.0).toInt() / 10.0
        "$rounded MB"
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.library_offline_downloads),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${completedItems.size} encrypted tracks • $formattedMb in-app storage",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (completedItems.isNotEmpty()) {
                    Button(
                        onClick = { onPlayAll(completedItems) },
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(Res.string.action_play_all), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (tracks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No offline tracks yet. Tap Download on artist-enabled downloadable tracks to listen without internet.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(tracks, key = { it.trackId }) { info ->
                        val isCompleted = info.status == OfflineDownloadStatus.COMPLETED
                        val painter = rememberAsyncImagePainter(
                            model = remember(info.artworkUrl, context) {
                                ImageRequest.Builder(context)
                                    .data(info.artworkUrl)
                                    .size(140, 140)
                                    .build()
                            }
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                                .clickable(enabled = isCompleted) {
                                    onPlayTrack(completedItems, info.trackId)
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                if (!info.artworkUrl.isNullOrBlank()) {
                                    Image(
                                        painter = painter,
                                        contentDescription = info.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.MusicNote,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = info.title,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val statusText = when (info.status) {
                                    OfflineDownloadStatus.COMPLETED -> {
                                        val sizeMb = ((info.fileSizeBytes / (1024.0 * 1024.0)) * 10.0).toInt() / 10.0
                                        "${info.artistName} • ${sizeMb} MB"
                                    }
                                    OfflineDownloadStatus.DOWNLOADING -> "${info.artistName} • Downloading…"
                                    OfflineDownloadStatus.QUEUED -> "${info.artistName} • Queued"
                                    OfflineDownloadStatus.FAILED -> "${info.artistName} • Failed"
                                }
                                Text(
                                    text = statusText,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { onRemoveTrack(info.trackId) }) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Remove ${info.title} from offline",
                                    tint = MaterialTheme.colorScheme.error,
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun LocalMusicBottomSheet(
    localTracks: List<PlaylistItem>,
    existingPlaylists: List<AddPlaylist>,
    isScanning: Boolean,
    hasPermission: Boolean,
    onDismiss: () -> Unit,
    onImportAudio: (() -> Unit)? = null,
    onScan: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayTrack: (String) -> Unit,
    onAddTracksToPlaylist: (playlistName: String, tracks: List<PlaylistItem>, createNew: Boolean) -> Unit,
) {
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }

    // Keep selectedIds pruned if localTracks changes
    LaunchedEffect(localTracks) {
        val validIds = localTracks.mapTo(HashSet()) { it.id }
        selectedIds = selectedIds.filterTo(LinkedHashSet()) { it in validIds }
        if (localTracks.isEmpty()) isSelectionMode = false
    }

    val selectedTracks = remember(localTracks, selectedIds) {
        localTracks.filter { it.id in selectedIds }
    }

    if (showAddToPlaylistDialog && selectedTracks.isNotEmpty()) {
        AddLocalTracksToPlaylistDialog(
            trackCount = selectedTracks.size,
            existingPlaylists = existingPlaylists,
            onDismiss = { showAddToPlaylistDialog = false },
            onSelectPlaylist = { name, createNew ->
                onAddTracksToPlaylist(name, selectedTracks, createNew)
                showAddToPlaylistDialog = false
                selectedIds = emptySet()
                isSelectionMode = false
            }
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            if (isSelectionMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${selectedIds.size} selected",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Tap tracks to add to a playlist",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val allSelected = localTracks.isNotEmpty() && selectedIds.size == localTracks.size
                        TextButton(
                            onClick = {
                                selectedIds = if (allSelected) {
                                    emptySet()
                                } else {
                                    localTracks.mapTo(LinkedHashSet()) { it.id }
                                }
                            }
                        ) {
                            Text(if (allSelected) "Clear" else "Select All", fontSize = 13.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                isSelectionMode = false
                                selectedIds = emptySet()
                            },
                            shape = RoundedCornerShape(20.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Done", fontSize = 13.sp)
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(Res.string.library_local_music),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${localTracks.size} audio files on this device",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (onImportAudio != null) {
                            OutlinedButton(
                                onClick = onImportAudio,
                                enabled = !isScanning,
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text("Add", fontSize = 12.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = onScan,
                            enabled = !isScanning,
                            shape = RoundedCornerShape(20.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            if (isScanning) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                            Spacer(Modifier.width(3.dp))
                            Text(stringResource(Res.string.action_scan), fontSize = 12.sp)
                        }
                        if (localTracks.isNotEmpty()) {
                            Button(
                                onClick = onPlayAll,
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(stringResource(Res.string.action_play), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                if (localTracks.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Long-press or tap Select to add to playlists",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = { isSelectionMode = true },
                            shape = RoundedCornerShape(18.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Checklist,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Select", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            when {
                isScanning && localTracks.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "Scanning device audio library…",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                localTracks.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = when {
                                    !hasPermission -> "Allow audio library access to scan and play music stored on this device."
                                    onImportAudio != null -> "Add audio files or folders from the Files app (linked in place without copying), or place them in On My iPhone → Just Listen → LocalMusic."
                                    else -> "No local audio files found on this device. Tap Scan to refresh."
                                },
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                            if (!hasPermission) {
                                Button(
                                    onClick = onScan,
                                    shape = RoundedCornerShape(20.dp)
                                ) {
                                    Text("Allow & Scan", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            } else if (onImportAudio != null) {
                                Button(
                                    onClick = onImportAudio,
                                    shape = RoundedCornerShape(20.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Add Audio or Folder", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = if (isSelectionMode && selectedIds.isNotEmpty()) 360.dp else 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(localTracks, key = { it.id }) { track ->
                            val isSelected = track.id in selectedIds
                            val rowBg = if (isSelectionMode && isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                            }
                            val rowBorder = if (isSelectionMode && isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                            } else {
                                Color.Transparent
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(rowBg)
                                    .border(1.dp, rowBorder, RoundedCornerShape(12.dp))
                                    .combinedClickable(
                                        onClick = {
                                            if (isSelectionMode) {
                                                selectedIds = if (isSelected) {
                                                    selectedIds - track.id
                                                } else {
                                                    selectedIds + track.id
                                                }
                                            } else {
                                                onPlayTrack(track.id)
                                            }
                                        },
                                        onLongClick = {
                                            if (!isSelectionMode) {
                                                isSelectionMode = true
                                                selectedIds = setOf(track.id)
                                            }
                                        }
                                    )
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isSelectionMode) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent
                                            )
                                            .border(
                                                width = 1.5.dp,
                                                color = if (isSelected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                                },
                                                shape = CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = "Selected",
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(10.dp))
                                }

                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF00BCD4).copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MusicNote,
                                        contentDescription = null,
                                        tint = Color(0xFF00BCD4),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = track.title.ifBlank { track.playlistTitle },
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = track.user.ifBlank { "Local Audio" },
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!isSelectionMode) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = "Play ${track.title}",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }

                    if (isSelectionMode && selectedIds.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { showAddToPlaylistDialog = true },
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Add ${selectedIds.size} ${if (selectedIds.size == 1) "Track" else "Tracks"} to Playlist",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddLocalTracksToPlaylistDialog(
    trackCount: Int,
    existingPlaylists: List<AddPlaylist>,
    onDismiss: () -> Unit,
    onSelectPlaylist: (playlistName: String, createNew: Boolean) -> Unit
) {
    var newPlaylistName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Text(
                text = "Add $trackCount ${if (trackCount == 1) "track" else "tracks"} to playlist",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Create a new playlist",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newPlaylistName,
                        onValueChange = { newPlaylistName = it },
                        placeholder = { Text("Playlist name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val trimmed = newPlaylistName.trim()
                            if (trimmed.isNotBlank()) {
                                onSelectPlaylist(trimmed, true)
                            }
                        },
                        enabled = newPlaylistName.trim().isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text("Create", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }

                if (existingPlaylists.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        text = "Or add to existing playlist",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(existingPlaylists, key = { it.playlistName }) { playlist ->
                            val count = playlist.songsList?.size ?: 0
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                    .clickable { onSelectPlaylist(playlist.playlistName, false) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LibraryMusic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = playlist.playlistName,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "$count ${if (count == 1) "track" else "tracks"}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "Add to ${playlist.playlistName}",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.action_cancel))
            }
        }
    )
}

@Composable
private fun CreateSmartPlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (SmartPlaylist) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(SmartPlaylistRuleType.MOST_PLAYED) }
    var minPlayCount by remember { mutableStateOf(3) }
    var maxTracks by remember { mutableStateOf(30) }
    var recentDays by remember { mutableStateOf(30) }
    var favoritesOnly by remember { mutableStateOf(false) }

    val minPlayOptions = listOf(0, 2, 3, 5, 10)
    val maxTrackOptions = listOf(15, 30, 50, 100)
    val recentDayOptions = listOf(7, 14, 30, 90)

    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        labelColor = MaterialTheme.colorScheme.onSurface,
        selectedContainerColor = MaterialTheme.colorScheme.primary,
        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
    )
    val chipBorder = FilterChipDefaults.filterChipBorder(
        enabled = true,
        selected = false,
        borderColor = MaterialTheme.colorScheme.outline,
        selectedBorderColor = MaterialTheme.colorScheme.primary,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Text(
                text = stringResource(Res.string.library_new_smart_playlist),
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist Name") },
                    placeholder = { Text("e.g. Late Night Repeats") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "Rule Type",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmartPlaylistRuleType.entries.forEach { type ->
                        FilterChip(
                            selected = selectedType == type,
                            onClick = {
                                selectedType = type
                                if (type == SmartPlaylistRuleType.FAVORITES) {
                                    favoritesOnly = true
                                }
                            },
                            label = {
                                Text(
                                    text = type.label,
                                    fontSize = 12.sp,
                                    fontWeight = if (selectedType == type) FontWeight.Bold else FontWeight.Medium,
                                )
                            },
                            colors = chipColors,
                            border = if (selectedType == type) null else chipBorder,
                        )
                    }
                }

                if (selectedType == SmartPlaylistRuleType.RECENT) {
                    Text(
                        text = "Time Window",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        recentDayOptions.forEach { days ->
                            FilterChip(
                                selected = recentDays == days,
                                onClick = { recentDays = days },
                                label = {
                                    Text(
                                        text = "${days}d",
                                        fontSize = 12.sp,
                                        fontWeight = if (recentDays == days) FontWeight.Bold else FontWeight.Medium,
                                    )
                                },
                                colors = chipColors,
                                border = if (recentDays == days) null else chipBorder,
                            )
                        }
                    }
                }

                Text(
                    text = "Minimum Play Count",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    minPlayOptions.forEach { count ->
                        FilterChip(
                            selected = minPlayCount == count,
                            onClick = { minPlayCount = count },
                            label = {
                                Text(
                                    text = if (count == 0) "Any" else "$count+",
                                    fontSize = 12.sp,
                                    fontWeight = if (minPlayCount == count) FontWeight.Bold else FontWeight.Medium,
                                )
                            },
                            colors = chipColors,
                            border = if (minPlayCount == count) null else chipBorder,
                        )
                    }
                }

                Text(
                    text = "Max Tracks",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    maxTrackOptions.forEach { limit ->
                        FilterChip(
                            selected = maxTracks == limit,
                            onClick = { maxTracks = limit },
                            label = {
                                Text(
                                    text = "$limit",
                                    fontSize = 12.sp,
                                    fontWeight = if (maxTracks == limit) FontWeight.Bold else FontWeight.Medium,
                                )
                            },
                            colors = chipColors,
                            border = if (maxTracks == limit) null else chipBorder,
                        )
                    }
                }

                if (selectedType != SmartPlaylistRuleType.FAVORITES) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { favoritesOnly = !favoritesOnly },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Favorites only",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(
                            checked = favoritesOnly,
                            onCheckedChange = { favoritesOnly = it }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isNotEmpty()) {
                        val nowMs = kotlin.time.Clock.System.now().toEpochMilliseconds()
                        onCreate(
                            SmartPlaylist(
                                id = "smart_$nowMs",
                                name = trimmed,
                                ruleType = selectedType,
                                minPlayCount = minPlayCount,
                                favoritesOnly = selectedType == SmartPlaylistRuleType.FAVORITES || favoritesOnly,
                                recentDays = if (selectedType == SmartPlaylistRuleType.RECENT) recentDays else 0,
                                maxTracks = maxTracks,
                                createdAt = nowMs / 1000L,
                            )
                        )
                    }
                },
                enabled = name.isNotBlank()
            ) {
                Text(stringResource(Res.string.action_create), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.action_cancel))
            }
        },
        shape = RoundedCornerShape(20.dp)
    )
}


@Composable
fun PremiumLibraryCards(
    libraryState: LibraryState,
    onTimeCapsuleClicked: () -> Unit,
    onMusicInsightsClicked: () -> Unit,
    onArtistDashboardClicked: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .horizontalScroll(rememberScrollState())
            .padding(top = 15.dp, bottom = 25.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val isNewUser = libraryState.totalPlays == 0 && libraryState.timeCapsuleSongs.isEmpty()
        
        // --- CARD 1: MUSIC INSIGHTS ---
        Card(
            modifier = Modifier
                .width(156.dp)
                .fillMaxHeight()
                .heightIn(min = 180.dp)
                .clickable { onMusicInsightsClicked() },
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .heightIn(min = 180.dp)
                    .background(
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFF6B11CB), Color(0xFF2575FC))
                        )
                    )
                    .padding(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 152.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .background(Color.White.copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    
                    Column {
                        Text(
                            text = stringResource(Res.string.library_music_insights),
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        if (isNewUser) {
                            Text(
                                text = "Unlock insights as you play your first songs!",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 11.sp,
                                lineHeight = 14.sp
                            )
                        } else {
                            Text(
                                text = "Total Plays: ${libraryState.totalPlays}\nTop Artist: ${if (libraryState.topArtistName.length > 12) libraryState.topArtistName.take(12) + "..." else libraryState.topArtistName}",
                                color = Color.White.copy(alpha = 0.9f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }

        // --- CARD 2: TIME CAPSULE ---
        Card(
            modifier = Modifier
                .width(156.dp)
                .fillMaxHeight()
                .heightIn(min = 180.dp)
                .clickable {
                    if (isNewUser) {
                        showToast("Favorite songs by clicking the ❤️ icon to build your capsule!")
                    } else {
                        onTimeCapsuleClicked()
                    }
                },
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .heightIn(min = 180.dp)
                    .background(
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFFFF416C), Color(0xFFFF4B2B))
                        )
                    )
                    .padding(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 152.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .background(Color.White.copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    
                    Column {
                        Text(
                            text = stringResource(Res.string.library_time_capsule),
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        if (isNewUser) {
                            Text(
                                text = "Tap the ❤️ icon on tracks to build your future throwback mix!",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 11.sp,
                                lineHeight = 14.sp
                            )
                        } else {
                            Text(
                                text = "${libraryState.timeCapsuleSongs.size} personal throwback tracks waiting...",
                                color = Color.White.copy(alpha = 0.9f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }

        // --- CARD 3: ARTIST PORTAL ---
        Card(
            modifier = Modifier
                .width(156.dp)
                .fillMaxHeight()
                .heightIn(min = 180.dp)
                .clickable { onArtistDashboardClicked() },
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .heightIn(min = 180.dp)
                    .background(
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFF00B4DB), Color(0xFF0083B0))
                        )
                    )
                    .padding(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 152.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .background(Color.White.copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.BarChart,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    
                    Column {
                        Text(
                            text = stringResource(Res.string.library_artist_portal),
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "View monthly plays, track downloads, and digital sales counts.",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                            lineHeight = 14.sp
                        )
                    }
                }
            }
        }
    }
}
