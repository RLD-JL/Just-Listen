package com.rld.justlisten.ui.settingsscreen

import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rld.justlisten.ui.settingsscreen.components.BottomSheetSettings
import com.rld.justlisten.datalayer.offline.OfflineDownloadManager
import com.rld.justlisten.datalayer.offline.OfflineDownloadStatus
import com.rld.justlisten.viewmodel.screens.settings.SettingsState
import com.rld.justlisten.viewmodel.settings.SettingsViewModel
import com.rld.justlisten.datalayer.repositories.SessionState
import com.rld.justlisten.datalayer.repositories.SyncState
import com.rld.justlisten.ui.utils.SleepTimerService
import com.rld.justlisten.ui.utils.showToast
import com.rld.justlisten.ui.utils.isIos
import com.rld.justlisten.ui.utils.supportsLiquidGlassNavigation
import com.rld.justlisten.ui.utils.appVersion
import org.koin.compose.koinInject
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.rld.justlisten.datalayer.models.PlayListModel
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalUriHandler
import com.rld.justlisten.BuildConfig
import com.rld.justlisten.navigation.LocalNativeBottomOverlayPadding
import com.rld.justlisten.ui.utils.PlatformBackHandler
import justlisten.shared.generated.resources.Res
import justlisten.shared.generated.resources.action_cancel
import justlisten.shared.generated.resources.action_clear_all
import justlisten.shared.generated.resources.action_retry
import justlisten.shared.generated.resources.settings_about
import justlisten.shared.generated.resources.settings_active_palette
import justlisten.shared.generated.resources.settings_app_version
import justlisten.shared.generated.resources.settings_appearance
import justlisten.shared.generated.resources.settings_audio_controls
import justlisten.shared.generated.resources.settings_audius_account
import justlisten.shared.generated.resources.settings_autoplay
import justlisten.shared.generated.resources.settings_blocked_users
import justlisten.shared.generated.resources.settings_blocked_users_count
import justlisten.shared.generated.resources.settings_clear_offline
import justlisten.shared.generated.resources.settings_clear_offline_title
import justlisten.shared.generated.resources.settings_clear_offline_toast
import justlisten.shared.generated.resources.settings_connect_audius
import justlisten.shared.generated.resources.settings_connect_audius_subtitle
import justlisten.shared.generated.resources.settings_crossfade
import justlisten.shared.generated.resources.settings_dark_theme
import justlisten.shared.generated.resources.settings_encrypted_offline_storage
import justlisten.shared.generated.resources.settings_equalizer
import justlisten.shared.generated.resources.settings_liquid_glass
import justlisten.shared.generated.resources.settings_liquid_glass_subtitle
import justlisten.shared.generated.resources.settings_log_out
import justlisten.shared.generated.resources.settings_offline_data_saver
import justlisten.shared.generated.resources.settings_playback
import justlisten.shared.generated.resources.settings_privacy_moderation
import justlisten.shared.generated.resources.settings_sleep_timer
import justlisten.shared.generated.resources.settings_sleep_timer_subtitle
import justlisten.shared.generated.resources.settings_sleep_utilities
import justlisten.shared.generated.resources.settings_support_navigation
import justlisten.shared.generated.resources.settings_support_tab
import justlisten.shared.generated.resources.settings_sync_failed
import justlisten.shared.generated.resources.settings_sync_synced
import justlisten.shared.generated.resources.settings_sync_syncing
import justlisten.shared.generated.resources.settings_theme_customizer
import justlisten.shared.generated.resources.settings_theme_customizer_subtitle
import justlisten.shared.generated.resources.settings_title
import justlisten.shared.generated.resources.settings_volume_normalization
import justlisten.shared.generated.resources.settings_wifi_only_download
import justlisten.shared.generated.resources.settings_wifi_only_download_subtitle
import justlisten.shared.generated.resources.settings_wifi_only_preload
import justlisten.shared.generated.resources.settings_wifi_only_preload_subtitle
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: SettingsState,
    updateSettings: (SettingsState) -> Unit,
    previewEqualizerSettings: (Boolean, String, List<Float>) -> Unit = { _, _, _ -> },
    saveEqualizerSettings: (Boolean, String, List<Float>) -> Unit = { _, _, _ -> },
    cancelEqualizerPreview: () -> Unit = {},
    onNavigateToCustomTheme: () -> Unit,
    onLogin: (String) -> Unit = {},
    onLogout: () -> Unit = {},
    onRetrySessionRestoration: () -> Unit = {},
    onRetrySync: () -> Unit = {},
    onClearSync: () -> Unit = {},
    onNavigateToMyProfile: (String, String) -> Unit = { _, _ -> }
) {
    val scaffoldState = rememberBottomSheetScaffoldState()
    val coroutineScope = rememberCoroutineScope()
    val sleepTimerService: SleepTimerService = koinInject()
    val settingsViewModel: SettingsViewModel = koinInject()
    val offlineDownloadManager: OfflineDownloadManager = koinInject()
    val bottomContentPadding = LocalNativeBottomOverlayPadding.current

    val offlineTracks by offlineDownloadManager.offlineTracks.collectAsState()
    val totalOfflineBytes by offlineDownloadManager.totalStorageBytes.collectAsState()
    var showClearOfflineDialog by remember { mutableStateOf(false) }

    val completedOfflineCount = remember(offlineTracks) {
        offlineTracks.count { it.status == OfflineDownloadStatus.COMPLETED }
    }
    val formattedOfflineMb = remember(totalOfflineBytes) {
        val mb = totalOfflineBytes / (1024.0 * 1024.0)
        val rounded = (mb * 10.0).toInt() / 10.0
        "$rounded MB"
    }

    var activeSheetMode by remember { mutableStateOf(com.rld.justlisten.ui.settingsscreen.components.SheetMode.SleepTimer) }

    // Ticking countdown logic
    var remainingTimeMs by remember { mutableStateOf(0L) }
    var isEndOfTrackTimerActive by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            remainingTimeMs = sleepTimerService.getRemainingTimeMs()
            isEndOfTrackTimerActive = sleepTimerService.isEndOfTrackActive()
            kotlinx.coroutines.delay(1000L)
        }
    }

    val countdownText = remember(remainingTimeMs) {
        com.rld.justlisten.util.formatCountdown(remainingTimeMs)
    }

    if (showClearOfflineDialog) {
        val offlineClearedToast = stringResource(Res.string.settings_clear_offline_toast)
        AlertDialog(
            onDismissRequest = { showClearOfflineDialog = false },
            title = {
                Text(
                    text = stringResource(Res.string.settings_clear_offline_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Remove all $completedOfflineCount encrypted offline tracks ($formattedOfflineMb) from this device? You can re-download them anytime."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        offlineDownloadManager.clearAllDownloads()
                        showClearOfflineDialog = false
                        showToast(offlineClearedToast)
                    }
                ) {
                    Text(
                        text = stringResource(Res.string.action_clear_all),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearOfflineDialog = false }) {
                    Text(stringResource(Res.string.action_cancel))
                }
            }
        )
    }

    PlatformBackHandler(
        enabled = scaffoldState.bottomSheetState.currentValue == SheetValue.Expanded
    ) {
        coroutineScope.launch {
            scaffoldState.bottomSheetState.partialExpand()
        }
    }

    val isSheetVisible = scaffoldState.bottomSheetState.currentValue == SheetValue.Expanded ||
        scaffoldState.bottomSheetState.targetValue == SheetValue.Expanded

    BottomSheetScaffold(
        sheetContent = {
            if (isSheetVisible) {
                BottomSheetSettings(
                    sheetMode = activeSheetMode,
                    settings = settings,
                    updateSettings = updateSettings,
                    previewEqualizerSettings = previewEqualizerSettings,
                    saveEqualizerSettings = saveEqualizerSettings,
                    cancelEqualizerPreview = cancelEqualizerPreview,
                    scaffoldState = scaffoldState,
                    coroutineScope = coroutineScope
                )
            }
        },
        sheetPeekHeight = 0.dp,
        sheetDragHandle = if (isSheetVisible) {
            { BottomSheetDefaults.DragHandle() }
        } else null,
        sheetSwipeEnabled = isSheetVisible,
        sheetContainerColor = if (isSheetVisible) {
            BottomSheetDefaults.ContainerColor
        } else Color.Transparent,
        sheetShadowElevation = if (isSheetVisible) BottomSheetDefaults.Elevation else 0.dp,
        sheetTonalElevation = 0.dp,
        scaffoldState = scaffoldState,
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        val scrollState = rememberScrollState()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(
            Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Premium compact Header with harmonious theme gradient
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 100.dp)
                    .clip(RoundedCornerShape(24.dp)),
                shape = RoundedCornerShape(24.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 100.dp)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.8f)
                                )
                            )
                        )
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = stringResource(Res.string.settings_title),
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Text(
                            text = stringResource(Res.string.settings_active_palette, settings.palletColor),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f)
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }

            // Audius Account Section
            SettingsSectionHeader(title = stringResource(Res.string.settings_audius_account))
            
            SettingsCard {
                when (val session = settings.sessionState) {
                    is SessionState.Restoring -> {
                        if (settings.isSessionRecoveryExhausted) {
                            SettingsClickableRow(
                                icon = Icons.Rounded.Refresh,
                                title = "Couldn’t finish connecting",
                                subtitle = "Check your connection and tap to retry",
                                onClick = onRetrySessionRestoration,
                            )
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Column {
                                    Text(
                                        text = "Restoring Audius account",
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Your saved session will reconnect automatically",
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                    )
                                }
                            }
                        }
                    }
                    is SessionState.Guest -> {
                        SettingsClickableRow(
                            icon = Icons.Rounded.Person,
                            title = stringResource(Res.string.settings_connect_audius),
                            subtitle = stringResource(Res.string.settings_connect_audius_subtitle),
                            onClick = {
                                onLogin("justlisten://oauth/callback")
                            }
                        )
                    }
                    is SessionState.Authenticated -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val userId = session.userProfile.userId
                                    if (!userId.isNullOrBlank()) {
                                        onNavigateToMyProfile(userId, session.userProfile.name)
                                    }
                                }
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val avatarUrl = session.userProfile.profilePicture?.image150
                            val painter = coil3.compose.rememberAsyncImagePainter(avatarUrl)
                            
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (avatarUrl != null) {
                                    androidx.compose.foundation.Image(
                                        painter = painter,
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = androidx.compose.ui.layout.ContentScale.Crop
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Person,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = session.userProfile.name,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "@${session.userProfile.handle}",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                )
                            }
                            TextButton(onClick = onLogout) {
                                Text(stringResource(Res.string.settings_log_out), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }

                // Sync Status Bar Row (Only visible when logged in)
                if (settings.sessionState is SessionState.Authenticated) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 16.dp))
                    
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val (syncIcon, syncTitle, syncColor) = when (val sync = settings.syncState) {
                            is SyncState.Synced -> Triple(
                                Icons.Rounded.CloudDone,
                                stringResource(Res.string.settings_sync_synced),
                                MaterialTheme.colorScheme.primary
                            )
                            is SyncState.Syncing -> Triple(
                                Icons.Rounded.Sync,
                                stringResource(Res.string.settings_sync_syncing, sync.pendingCount),
                                MaterialTheme.colorScheme.secondary
                            )
                            is SyncState.SyncFailed -> Triple(
                                Icons.Rounded.CloudQueue,
                                stringResource(Res.string.settings_sync_failed),
                                MaterialTheme.colorScheme.error
                            )
                        }

                        Icon(
                            imageVector = syncIcon,
                            contentDescription = null,
                            tint = syncColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            text = syncTitle,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        if (settings.syncState is SyncState.SyncFailed) {
                            Spacer(modifier = Modifier.weight(1f))
                            TextButton(
                                onClick = onRetrySync,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Text(
                                    text = stringResource(Res.string.action_retry),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
                
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Note: To keep playlists and history synced correctly, please use a unique Audius account per device. Sharing a device with different accounts can cause local data to be merged.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        lineHeight = 16.sp
                    )
                }
            }

            // Appearance & Themes Section
            SettingsSectionHeader(title = stringResource(Res.string.settings_appearance))
            
            SettingsCard {
                SettingsClickableRow(
                    icon = Icons.Rounded.Palette,
                    title = stringResource(Res.string.settings_theme_customizer),
                    subtitle = stringResource(Res.string.settings_theme_customizer_subtitle),
                    onClick = onNavigateToCustomTheme
                )
                
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 16.dp))
                
                SettingsSwitchRow(
                    icon = Icons.Rounded.DarkMode,
                    title = stringResource(Res.string.settings_dark_theme),
                    checked = settings.isDarkThemeOn,
                    onCheckedChange = {
                        updateSettings(
                            settings.copy(isDarkThemeOn = it)
                        )
                    }
                )

                if (isIos && supportsLiquidGlassNavigation) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        thickness = 0.5.dp,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )

                    SettingsSwitchRow(
                        icon = Icons.Rounded.AutoAwesome,
                        title = stringResource(Res.string.settings_liquid_glass),
                        subtitle = stringResource(Res.string.settings_liquid_glass_subtitle),
                        checked = settings.useLiquidGlassNavigation,
                        onCheckedChange = {
                            updateSettings(settings.copy(useLiquidGlassNavigation = it))
                        }
                    )
                }
            }

            // support options section
            if (!BuildConfig.IS_PLAYSTORE_BUILD && !isIos) {
                SettingsSectionHeader(title = stringResource(Res.string.settings_support_navigation))
                
                SettingsCard {
                    SettingsSwitchRow(
                        icon = Icons.Rounded.Favorite,
                        title = stringResource(Res.string.settings_support_tab),
                        checked = settings.hasSupportNavigationOn,
                        onCheckedChange = {
                            updateSettings(
                                settings.copy(hasSupportNavigationOn = it)
                            )
                        }
                    )
                }
            }

            // Playback Options Section
            SettingsSectionHeader(title = stringResource(Res.string.settings_playback))
            
            SettingsCard {
                SettingsSwitchRow(
                    icon = Icons.Rounded.PlayArrow,
                    title = stringResource(Res.string.settings_autoplay),
                    checked = settings.isOngoingStreamEnabled,
                    onCheckedChange = {
                        updateSettings(
                            settings.copy(isOngoingStreamEnabled = it)
                        )
                    }
                )
                
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 16.dp))
                
                SettingsClickableRow(
                    icon = Icons.AutoMirrored.Rounded.CompareArrows,
                    title = stringResource(Res.string.settings_crossfade),
                    subtitle = if (settings.isCrossfadeEnabled) "Style: ${settings.crossfadeStyle} (${settings.crossfadeDurationSeconds.toInt()}s)" else "Configure overlapping transitions (Disabled)",
                    onClick = {
                        activeSheetMode = com.rld.justlisten.ui.settingsscreen.components.SheetMode.Crossfade
                        coroutineScope.launch {
                            scaffoldState.bottomSheetState.expand()
                        }
                    }
                )
                
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 16.dp))
                
                SettingsSwitchRow(
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    title = stringResource(Res.string.settings_volume_normalization),
                    checked = settings.isVolumeNormalizationEnabled,
                    onCheckedChange = {
                        updateSettings(
                            settings.copy(isVolumeNormalizationEnabled = it)
                        )
                    }
                )
            }

            // Offline & Data Saver Section
            SettingsSectionHeader(title = stringResource(Res.string.settings_offline_data_saver))

            SettingsCard {
                SettingsSwitchRow(
                    icon = Icons.Rounded.Wifi,
                    title = stringResource(Res.string.settings_wifi_only_preload),
                    subtitle = stringResource(Res.string.settings_wifi_only_preload_subtitle),
                    checked = settings.wifiOnlyPreload,
                    onCheckedChange = { enabled ->
                        settingsViewModel.onWifiOnlyPreloadToggled(enabled)
                    }
                )

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                    thickness = 0.5.dp,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )

                SettingsSwitchRow(
                    icon = Icons.Rounded.DownloadForOffline,
                    title = stringResource(Res.string.settings_wifi_only_download),
                    subtitle = stringResource(Res.string.settings_wifi_only_download_subtitle),
                    checked = settings.wifiOnlyDownload,
                    onCheckedChange = { enabled ->
                        settingsViewModel.onWifiOnlyDownloadToggled(enabled)
                    }
                )

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                    thickness = 0.5.dp,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Storage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(Res.string.settings_encrypted_offline_storage),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$formattedOfflineMb • $completedOfflineCount encrypted tracks",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                    TextButton(
                        onClick = { showClearOfflineDialog = true },
                        enabled = offlineTracks.isNotEmpty() || totalOfflineBytes > 0L
                    ) {
                        Text(
                            text = stringResource(Res.string.settings_clear_offline),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (offlineTracks.isNotEmpty() || totalOfflineBytes > 0L) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                            }
                        )
                    }
                }
            }

            // Audio Equalizer section
            SettingsSectionHeader(title = stringResource(Res.string.settings_audio_controls))
            
            SettingsCard {
                SettingsClickableRow(
                    icon = Icons.Rounded.Equalizer,
                    title = stringResource(Res.string.settings_equalizer),
                    subtitle = if (settings.isEqEnabled) "Preset: ${settings.eqPreset} (Enabled)" else "Configure custom frequencies (Disabled)",
                    onClick = {
                        activeSheetMode = com.rld.justlisten.ui.settingsscreen.components.SheetMode.Equalizer
                        coroutineScope.launch {
                            scaffoldState.bottomSheetState.expand()
                        }
                    }
                )
            }

            // Privacy & Moderation Section
            SettingsSectionHeader(title = stringResource(Res.string.settings_privacy_moderation))
            
            SettingsCard {
                SettingsClickableRow(
                    icon = Icons.Rounded.Block,
                    title = stringResource(Res.string.settings_blocked_users),
                    subtitle = stringResource(Res.string.settings_blocked_users_count, settings.blockedUsers.size),
                    onClick = {
                        activeSheetMode = com.rld.justlisten.ui.settingsscreen.components.SheetMode.BlockedUsers
                        coroutineScope.launch {
                            scaffoldState.bottomSheetState.expand()
                        }
                    }
                )
            }

            // sleep utilities section
            SettingsSectionHeader(title = stringResource(Res.string.settings_sleep_utilities))
            
            SettingsCard {
                SettingsClickableRow(
                    icon = Icons.Rounded.Snooze,
                    title = stringResource(Res.string.settings_sleep_timer),
                    subtitle = stringResource(Res.string.settings_sleep_timer_subtitle),
                    onClick = {
                        activeSheetMode = com.rld.justlisten.ui.settingsscreen.components.SheetMode.SleepTimer
                        coroutineScope.launch {
                            scaffoldState.bottomSheetState.expand()
                        }
                    }
                )
            }

            // Animated Active Sleep Timer Card
            AnimatedVisibility(
                visible = remainingTimeMs > 0 || isEndOfTrackTimerActive,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.18f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AccessTime,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = if (isEndOfTrackTimerActive && remainingTimeMs <= 0) {
                                    "Sleeper active: pauses at end of track"
                                } else {
                                    "Sleeper active: pauses in $countdownText"
                                },
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 15.sp
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (remainingTimeMs > 0) {
                                Button(
                                    onClick = {
                                        sleepTimerService.extendTimer(15)
                                        showToast("Timer extended by 15 minutes")
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 40.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary
                                    ),
                                    shape = CircleShape
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(imageVector = Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text("15 Mins", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    sleepTimerService.cancelTimer()
                                    isEndOfTrackTimerActive = false
                                    showToast("Sleeper has been canceled")
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 40.dp),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.primary
                                )
                            ) {
                                Text(stringResource(Res.string.action_cancel), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            // Version Footer info
            Spacer(modifier = Modifier.height(16.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val aboutDescription = stringResource(Res.string.settings_about)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = aboutDescription,
                        modifier = Modifier.size(16.dp).alpha(0.5f),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(Res.string.settings_app_version, appVersion),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f)
                    )
                }
                
                val uriHandler = LocalUriHandler.current
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "GitHub",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable {
                            uriHandler.openUri("https://github.com/RLD-JL/Just-Listen")
                        }
                    )
                    Text(
                        text = "  •  ",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.3f),
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                    Text(
                        text = "Discord Channel",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable {
                            uriHandler.openUri("https://discord.gg/Wjnhpc7ak6")
                        }
                    )
                }
            }
            Spacer(modifier = Modifier.height(bottomContentPadding))
        }
        }

    }
}

@Composable
fun SettingsSectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.5.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp, bottom = 4.dp)
    )
}

@Composable
fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        ),
        content = content
    )
}

@Composable
fun SettingsClickableRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
        )
    }
}

@Composable
fun SettingsSwitchRow(
    icon: ImageVector? = null,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.primary,
                checkedTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            )
        )
    }
}
