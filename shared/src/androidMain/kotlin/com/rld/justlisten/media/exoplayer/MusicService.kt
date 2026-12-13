package com.rld.justlisten.media.exoplayer

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionResult
import co.touchlab.kermit.Logger
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.rld.justlisten.LocalDb
import com.rld.justlisten.datalayer.localdb.addplaylistscreen.getAddPlaylist
import com.rld.justlisten.datalayer.localdb.libraryscreen.getCustomPlaylistSongs
import com.rld.justlisten.datalayer.localdb.libraryscreen.getFavoritePlaylist
import com.rld.justlisten.datalayer.localdb.libraryscreen.getRecentPlayed
import com.rld.justlisten.datalayer.localdb.libraryscreen.getSongWithId
import com.rld.justlisten.datalayer.localdb.playback.decodePersistedQueue
import com.rld.justlisten.datalayer.localdb.playback.getPlaybackSession
import com.rld.justlisten.datalayer.localdb.playback.toPlaylistItem
import com.rld.justlisten.datalayer.offline.OfflineAwareDataSourceFactory
import com.rld.justlisten.datalayer.offline.OfflineRepository
import com.rld.justlisten.datalayer.repositories.SettingsRepository
import com.rld.justlisten.media.buildTrackMediaItem
import com.rld.justlisten.media.toMediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

private const val SERVICE_TAG = "MusicService"
private const val ROOT_ID = "root"
private const val FOLDER_FAVORITES = "favorites"
private const val FOLDER_PLAYLISTS = "playlists"
private const val FOLDER_RECENT = "recent"
private const val FOLDER_OFFLINE = "offline"
private const val PLAYLIST_PREFIX = "playlist:"
private const val DUCK_VOLUME_MULTIPLIER = 0.2f

private val UI_EQ_FREQUENCIES_HZ = intArrayOf(60, 230, 910, 4000, 14000)

@OptIn(UnstableApi::class)
class MusicService : MediaLibraryService() {

    private var exoPlayer: ExoPlayer? = null
    private var secondaryExoPlayer: ExoPlayer? = null
    private var currentPlayer: ExoPlayer? = null
    private var isCrossfading = false
    private var crossfadeTargetVolume = 1f
    private var lastPrimarySetVolume: Float? = null
    private var lastSecondarySetVolume: Float? = null

    private var equalizer: Equalizer? = null
    private var equalizerSessionId: Int = -1
    private var secondaryEqualizer: Equalizer? = null
    private var secondaryEqualizerSessionId: Int = -1
    private var dynamicsProcessing: DynamicsProcessing? = null
    private var dynamicsProcessingSessionId: Int = -1
    private var secondaryDynamicsProcessing: DynamicsProcessing? = null
    private var secondaryDynamicsProcessingSessionId: Int = -1

    private var audioAttributes: AudioAttributes? = null
    private var playerVolumeListener: Player.Listener? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false
    private var isDucked = false
    private var wasPlayingBeforeFocusLoss = false
    private var activeCrossfadeAbort: (() -> Unit)? = null

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)

    private var progressMonitorJob: Job? = null
    private var crossfadeJob: Job? = null

    private var mediaLibrarySession: MediaLibrarySession? = null

    val musicSource: MusicSource by inject()
    val settingsRepository: SettingsRepository by inject()
    private val localDb: LocalDb by inject()
    private val offlineRepository: OfflineRepository by inject()
    private val offlineAwareDataSourceFactory: OfflineAwareDataSourceFactory by inject()

    private fun setPrimaryVolume(vol: Float) {
        val p = currentPlayer ?: return
        val effective = if (isDucked) vol * DUCK_VOLUME_MULTIPLIER else vol
        lastPrimarySetVolume = effective
        p.volume = effective
    }

    private fun setSecondaryVolume(vol: Float) {
        val s = secondaryExoPlayer ?: return
        val effective = if (isDucked) vol * DUCK_VOLUME_MULTIPLIER else vol
        lastSecondarySetVolume = effective
        s.volume = effective
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                isDucked = false
                setPrimaryVolume(crossfadeTargetVolume)
                if (!isCrossfading) {
                    setSecondaryVolume(crossfadeTargetVolume)
                }
                if (wasPlayingBeforeFocusLoss) {
                    wasPlayingBeforeFocusLoss = false
                    currentPlayer?.play()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                isDucked = false
                wasPlayingBeforeFocusLoss = false
                activeCrossfadeAbort?.invoke()
                currentPlayer?.pause()
                secondaryExoPlayer?.pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasAudioFocus = false
                isDucked = false
                wasPlayingBeforeFocusLoss =
                    (currentPlayer?.playWhenReady == true) || (secondaryExoPlayer?.playWhenReady == true)
                activeCrossfadeAbort?.invoke()
                currentPlayer?.pause()
                secondaryExoPlayer?.pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                isDucked = true
                currentPlayer?.let { p ->
                    val ducked = crossfadeTargetVolume * DUCK_VOLUME_MULTIPLIER
                    lastPrimarySetVolume = ducked
                    p.volume = ducked
                }
                secondaryExoPlayer?.let { s ->
                    if (s.playWhenReady) {
                        val ducked = s.volume * DUCK_VOLUME_MULTIPLIER
                        lastSecondarySetVolume = ducked
                        s.volume = ducked
                    }
                }
            }
        }
    }

    private fun requestAudioFocus(): Int {
        if (hasAudioFocus) return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val playbackAttributes = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(playbackAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
            audioFocusRequest = request
            audioManager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
        hasAudioFocus = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        return result
    }

    private fun abandonAudioFocus() {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusChangeListener)
        }
        hasAudioFocus = false
        isDucked = false
    }

    override fun onCreate() {
        super.onCreate()

        val attrs: AudioAttributes by inject()
        audioAttributes = attrs

        val volumeListener = object : Player.Listener {
            override fun onVolumeChanged(volume: Float) {
                val isInternal =
                    (lastPrimarySetVolume != null && abs(lastPrimarySetVolume!! - volume) < 0.001f) ||
                        (lastSecondarySetVolume != null && abs(lastSecondarySetVolume!! - volume) < 0.001f)
                if (!isInternal && !isDucked) {
                    crossfadeTargetVolume = volume
                    Logger.d { "External volume change detected: $volume" }
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                val settings = settingsRepository.settingsFlow.value
                val bands = parseEqBands(settings.eqBands)
                val p = currentPlayer
                if (p != null && p.audioSessionId == audioSessionId) {
                    updateEqualizer(settings.isEqEnabled, bands, p)
                    updateDynamicsProcessing(settings.isVolumeNormalizationEnabled, p)
                }
                val s = secondaryExoPlayer
                if (s != null && s.audioSessionId == audioSessionId) {
                    updateEqualizer(settings.isEqEnabled, bands, s)
                    updateDynamicsProcessing(settings.isVolumeNormalizationEnabled, s)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) {
                    when (requestAudioFocus()) {
                        AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                            wasPlayingBeforeFocusLoss = false
                        }
                        AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                            wasPlayingBeforeFocusLoss = true
                            currentPlayer?.pause()
                            secondaryExoPlayer?.pause()
                        }
                        else -> {
                            wasPlayingBeforeFocusLoss = false
                            currentPlayer?.pause()
                            secondaryExoPlayer?.pause()
                        }
                    }
                } else {
                    val primaryPlaying = currentPlayer?.playWhenReady == true
                    val secondaryPlaying = secondaryExoPlayer?.playWhenReady == true
                    if (!primaryPlaying && !secondaryPlaying && !wasPlayingBeforeFocusLoss) {
                        abandonAudioFocus()
                    }
                }
            }
        }
        playerVolumeListener = volumeListener

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(offlineAwareDataSourceFactory))
            .build().apply {
                // Audio focus is managed manually across primary & secondary players for crossfade support
                setAudioAttributes(attrs, false)
                setHandleAudioBecomingNoisy(true)
            }
        player.addListener(volumeListener)
        exoPlayer = player
        currentPlayer = player

        val activityIntent = packageManager?.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }

        val sessionBuilder = MediaLibrarySession.Builder(this, player, librarySessionCallback)
        if (activityIntent != null) {
            sessionBuilder.setSessionActivity(activityIntent)
        }
        mediaLibrarySession = sessionBuilder.build()

        startProgressMonitor()
        observeAudioSettings()
    }

    private fun observeAudioSettings() {
        serviceScope.launch {
            settingsRepository.settingsFlow
                .map { it.isEqEnabled to it.eqBands }
                .distinctUntilChanged()
                .collect { (enabled, rawBands) ->
                    val parsed = parseEqBands(rawBands)
                    updateEqualizer(enabled, parsed, currentPlayer)
                    if (isCrossfading) {
                        updateEqualizer(enabled, parsed, secondaryExoPlayer)
                    }
                }
        }

        serviceScope.launch {
            settingsRepository.settingsFlow
                .map { it.isVolumeNormalizationEnabled }
                .distinctUntilChanged()
                .collect { enabled ->
                    updateDynamicsProcessing(enabled, currentPlayer)
                    if (isCrossfading) {
                        updateDynamicsProcessing(enabled, secondaryExoPlayer)
                    }
                }
        }
    }

    private val librarySessionCallback = object : MediaLibrarySession.Callback {

        override fun onPlayerCommandRequest(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            playerCommand: Int
        ): Int {
            if (playerCommand == Player.COMMAND_PLAY_PAUSE && currentPlayer?.playWhenReady == false) {
                val focusResult = requestAudioFocus()
                if (focusResult == AudioManager.AUDIOFOCUS_REQUEST_FAILED) {
                    return SessionResult.RESULT_INFO_SKIPPED
                }
                if (focusResult == AudioManager.AUDIOFOCUS_REQUEST_DELAYED) {
                    wasPlayingBeforeFocusLoss = true
                    return SessionResult.RESULT_INFO_SKIPPED
                }
            }
            return SessionResult.RESULT_SUCCESS
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = buildFolderItem(
                id = ROOT_ID,
                title = "Just Listen",
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
            )
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val future = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
            serviceScope.launch(Dispatchers.IO) {
                try {
                    val children = loadChildrenForParent(parentId)
                    val paged = paginate(children, page, pageSize)
                    future.set(LibraryResult.ofItemList(paged, params))
                } catch (e: Exception) {
                    Logger.e(e) { "MusicService: onGetChildren failed for parentId=$parentId" }
                    future.set(LibraryResult.ofError(LibraryResult.RESULT_ERROR_IO))
                }
            }
            return future
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val future = SettableFuture.create<LibraryResult<MediaItem>>()
            serviceScope.launch(Dispatchers.IO) {
                try {
                    val item = resolveItemById(mediaId)
                    if (item != null) {
                        future.set(LibraryResult.ofItem(item, null))
                    } else {
                        future.set(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
                    }
                } catch (e: Exception) {
                    Logger.e(e) { "MusicService: onGetItem failed for mediaId=$mediaId" }
                    future.set(LibraryResult.ofError(LibraryResult.RESULT_ERROR_IO))
                }
            }
            return future
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            val future = SettableFuture.create<LibraryResult<Void>>()
            serviceScope.launch(Dispatchers.IO) {
                try {
                    val matches = searchLocalCatalog(query)
                    session.notifySearchResultChanged(browser, query, matches.size, params)
                    future.set(LibraryResult.ofVoid(params))
                } catch (e: Exception) {
                    Logger.e(e) { "MusicService: onSearch failed for query=$query" }
                    future.set(LibraryResult.ofError(LibraryResult.RESULT_ERROR_IO))
                }
            }
            return future
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val future = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
            serviceScope.launch(Dispatchers.IO) {
                try {
                    val matches = searchLocalCatalog(query)
                    val paged = paginate(matches, page, pageSize)
                    future.set(LibraryResult.ofItemList(paged, params))
                } catch (e: Exception) {
                    Logger.e(e) { "MusicService: onGetSearchResult failed for query=$query" }
                    future.set(LibraryResult.ofError(LibraryResult.RESULT_ERROR_IO))
                }
            }
            return future
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val future = SettableFuture.create<MutableList<MediaItem>>()
            serviceScope.launch(Dispatchers.IO) {
                try {
                    val resolved = mediaItems.map { item ->
                        if (item.localConfiguration != null) {
                            item
                        } else {
                            resolveItemById(item.mediaId) ?: buildTrackMediaItem(
                                id = item.mediaId,
                                title = item.mediaMetadata.title?.toString() ?: item.mediaId,
                                artist = item.mediaMetadata.artist?.toString() ?: "",
                                artworkUrl = item.mediaMetadata.artworkUri?.toString(),
                            )
                        }
                    }.toMutableList()
                    future.set(resolved)
                } catch (e: Exception) {
                    Logger.e(e) { "MusicService: onAddMediaItems failed" }
                    future.set(mediaItems)
                }
            }
            return future
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            serviceScope.launch(Dispatchers.IO) {
                try {
                    val persisted = localDb.getPlaybackSession()
                    val persistedQueue = persisted?.let { decodePersistedQueue(it.queueJson) }.orEmpty()
                    if (persisted != null && persistedQueue.isNotEmpty()) {
                        val items = persistedQueue.map { it.toPlaylistItem().toMediaItem() }
                        val safeIndex = persisted.currentIndex.toInt().coerceIn(0, items.lastIndex)
                        val safePosition = persisted.positionMs.coerceAtLeast(0L)
                        future.set(MediaSession.MediaItemsWithStartPosition(items, safeIndex, safePosition))
                        return@launch
                    }

                    val fallbackTracks = localDb.getRecentPlayed(25L).map { it.toMediaItem() }
                        .ifEmpty {
                            offlineRepository.getCompletedOfflineTracks().map { info ->
                                info.playlistItem?.toMediaItem() ?: buildTrackMediaItem(
                                    id = info.trackId,
                                    title = info.title,
                                    artist = info.artistName,
                                    artworkUrl = info.artworkUrl,
                                    durationMs = info.durationMs,
                                )
                            }
                        }

                    if (fallbackTracks.isNotEmpty()) {
                        future.set(MediaSession.MediaItemsWithStartPosition(fallbackTracks, 0, 0L))
                    } else {
                        future.setException(UnsupportedOperationException("No tracks available for playback resumption"))
                    }
                } catch (e: Exception) {
                    Logger.e(e) { "MusicService: onPlaybackResumption failed" }
                    future.setException(e)
                }
            }
            return future
        }
    }

    private fun loadChildrenForParent(parentId: String): List<MediaItem> {
        return when {
            parentId == ROOT_ID -> listOf(
                buildFolderItem(FOLDER_FAVORITES, "Favorites", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
                buildFolderItem(FOLDER_PLAYLISTS, "Playlists", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
                buildFolderItem(FOLDER_RECENT, "Recently Played", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
                buildFolderItem(FOLDER_OFFLINE, "Downloads", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
            )
            parentId == FOLDER_FAVORITES -> {
                localDb.getFavoritePlaylist().map { it.toMediaItem() }
            }
            parentId == FOLDER_PLAYLISTS -> {
                localDb.getAddPlaylist().map { playlist ->
                    buildFolderItem(
                        id = "$PLAYLIST_PREFIX${playlist.playlistName}",
                        title = playlist.playlistName,
                        mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
                    )
                }
            }
            parentId.startsWith(PLAYLIST_PREFIX) -> {
                val playlistName = parentId.removePrefix(PLAYLIST_PREFIX)
                val row = localDb.addPlaylistQueries.getPlaylistByName(playlistName).executeAsOneOrNull()
                val songIds = row?.songsList.orEmpty()
                if (songIds.isEmpty()) {
                    emptyList()
                } else {
                    val byId = localDb.getCustomPlaylistSongs(songIds).associateBy { it.id }
                    songIds.mapNotNull { byId[it]?.toMediaItem() }
                }
            }
            parentId == FOLDER_RECENT -> {
                localDb.getRecentPlayed(50L).map { it.toMediaItem() }
            }
            parentId == FOLDER_OFFLINE -> {
                offlineRepository.getCompletedOfflineTracks().map { info ->
                    info.playlistItem?.toMediaItem() ?: buildTrackMediaItem(
                        id = info.trackId,
                        title = info.title,
                        artist = info.artistName,
                        artworkUrl = info.artworkUrl,
                        durationMs = info.durationMs,
                    )
                }
            }
            else -> emptyList()
        }
    }

    private fun resolveItemById(mediaId: String): MediaItem? {
        return when {
            mediaId == ROOT_ID -> buildFolderItem(ROOT_ID, "Just Listen", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            mediaId == FOLDER_FAVORITES -> buildFolderItem(FOLDER_FAVORITES, "Favorites", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
            mediaId == FOLDER_PLAYLISTS -> buildFolderItem(FOLDER_PLAYLISTS, "Playlists", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
            mediaId == FOLDER_RECENT -> buildFolderItem(FOLDER_RECENT, "Recently Played", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
            mediaId == FOLDER_OFFLINE -> buildFolderItem(FOLDER_OFFLINE, "Downloads", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
            mediaId.startsWith(PLAYLIST_PREFIX) -> {
                val name = mediaId.removePrefix(PLAYLIST_PREFIX)
                buildFolderItem(mediaId, name, MediaMetadata.MEDIA_TYPE_PLAYLIST)
            }
            else -> {
                musicSource.songs.firstOrNull { it.mediaId == mediaId }
                    ?: offlineRepository.getOfflineTrackInfo(mediaId)?.let { info ->
                        info.playlistItem?.toMediaItem() ?: buildTrackMediaItem(
                            id = info.trackId,
                            title = info.title,
                            artist = info.artistName,
                            artworkUrl = info.artworkUrl,
                            durationMs = info.durationMs,
                        )
                    }
                    ?: localDb.getSongWithId(mediaId)?.toMediaItem()
            }
        }
    }

    private fun searchLocalCatalog(query: String): List<MediaItem> {
        val needle = query.trim().lowercase()
        val seenIds = LinkedHashSet<String>()
        val results = mutableListOf<MediaItem>()

        fun consider(item: MediaItem) {
            if (!seenIds.add(item.mediaId)) return
            if (needle.isBlank()) {
                results.add(item)
                return
            }
            val title = item.mediaMetadata.title?.toString()?.lowercase().orEmpty()
            val artist = item.mediaMetadata.artist?.toString()?.lowercase().orEmpty()
            if (title.contains(needle) || artist.contains(needle)) {
                results.add(item)
            }
        }

        offlineRepository.getCompletedOfflineTracks().forEach { info ->
            val mediaItem = info.playlistItem?.toMediaItem() ?: buildTrackMediaItem(
                id = info.trackId,
                title = info.title,
                artist = info.artistName,
                artworkUrl = info.artworkUrl,
                durationMs = info.durationMs,
            )
            consider(mediaItem)
        }
        localDb.getFavoritePlaylist().forEach { consider(it.toMediaItem()) }
        localDb.getRecentPlayed(100L).forEach { consider(it.toMediaItem()) }
        return results
    }

    private fun buildFolderItem(id: String, title: String, mediaType: Int): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setDisplayTitle(title)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(mediaType)
            .build()
        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun paginate(items: List<MediaItem>, page: Int, pageSize: Int): ImmutableList<MediaItem> {
        if (items.isEmpty()) return ImmutableList.of()
        val safePage = page.coerceAtLeast(0)
        val safeSize = if (pageSize <= 0) items.size else pageSize
        val from = (safePage.toLong() * safeSize.toLong()).coerceAtMost(items.size.toLong()).toInt()
        val to = (from.toLong() + safeSize.toLong()).coerceAtMost(items.size.toLong()).toInt()
        return ImmutableList.copyOf(items.subList(from, to))
    }

    private fun isLowMemoryDevice(): Boolean {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        val lowRam = memoryInfo.lowMemory || activityManager.isLowRamDevice
        val runtime = Runtime.getRuntime()
        val usedMemory = runtime.totalMemory() - runtime.freeMemory()
        val actualAvailableMemory = runtime.maxMemory() - usedMemory
        val lowFreeMem = actualAvailableMemory < 15 * 1024 * 1024L
        return lowRam || lowFreeMem
    }

    private fun createSecondaryPlayer(): ExoPlayer? {
        secondaryExoPlayer?.let { return it }
        if (isLowMemoryDevice()) return null
        val attrs = audioAttributes ?: return null
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000,
                20_000,
                1_500,
                2_000,
            )
            .build()
        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(offlineAwareDataSourceFactory))
            .setLoadControl(loadControl)
            .build()
            .apply {
                setAudioAttributes(attrs, false)
                setHandleAudioBecomingNoisy(true)
                playerVolumeListener?.let(::addListener)
                secondaryExoPlayer = this
            }
    }

    private fun startProgressMonitor() {
        progressMonitorJob?.cancel()
        progressMonitorJob = serviceScope.launch {
            while (isActive) {
                val player = currentPlayer
                if (
                    player != null &&
                    player.isPlaying &&
                    !isCrossfading &&
                    player.repeatMode != Player.REPEAT_MODE_ONE
                ) {
                    val duration = player.duration
                    val position = player.currentPosition
                    if (duration > 0 && duration != C.TIME_UNSET) {
                        val remainingMs = duration - position
                        val settings = settingsRepository.settingsFlow.value
                        val crossfadeDurationMs = settings.crossfadeDurationSeconds * 1000L
                        val triggerDurationMs = if (settings.crossfadeStyle == "Radio Segue") {
                            (crossfadeDurationMs * 1.5).toLong()
                        } else {
                            crossfadeDurationMs
                        }
                        if (remainingMs <= triggerDurationMs && settings.isCrossfadeEnabled) {
                            val nextIndex = player.nextMediaItemIndex
                            if (nextIndex != C.INDEX_UNSET && nextIndex < player.mediaItemCount) {
                                startCrossfade(crossfadeDurationMs, nextIndex)
                            }
                        }
                    }
                }
                delay(200L)
            }
        }
    }

    private fun startCrossfade(durationMs: Long, nextIndex: Int) {
        val primary = currentPlayer ?: return
        if (primary.repeatMode == Player.REPEAT_MODE_ONE) return
        if (isLowMemoryDevice()) return
        val secondary = secondaryExoPlayer ?: createSecondaryPlayer() ?: return

        isCrossfading = true
        crossfadeTargetVolume = if (isDucked) {
            (primary.volume / DUCK_VOLUME_MULTIPLIER).coerceIn(0f, 1f)
        } else {
            primary.volume
        }
        lastPrimarySetVolume = primary.volume
        lastSecondarySetVolume = 0f

        val targetMediaId = primary.getMediaItemAt(nextIndex).mediaId
        val startingMediaId = primary.currentMediaItem?.mediaId

        var crossfadeListener: Player.Listener? = null

        fun abort() {
            if (!isCrossfading) return

            crossfadeListener?.let {
                primary.removeListener(it)
            }
            activeCrossfadeAbort = null

            crossfadeJob?.cancel()
            crossfadeJob = null

            setPrimaryVolume(crossfadeTargetVolume)
            setSecondaryVolume(crossfadeTargetVolume)
            secondary.pause()
            isCrossfading = false
        }
        activeCrossfadeAbort = ::abort

        val listener = object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    Logger.d { "Crossfade cancelled due to seek" }
                    abort()
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (primary.currentMediaItem?.mediaId != startingMediaId) {
                    Logger.d { "Crossfade cancelled due to media item transition" }
                    abort()
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) {
                    Logger.d { "Crossfade paused/cancelled due to playWhenReadyChanged" }
                    abort()
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                if (repeatMode == Player.REPEAT_MODE_ONE) {
                    Logger.d { "Crossfade cancelled due to REPEAT_MODE_ONE" }
                    abort()
                }
            }
        }
        crossfadeListener = listener

        primary.addListener(listener)

        // Copy playlist & playback configurations
        val mediaItems = (0 until primary.mediaItemCount).map { primary.getMediaItemAt(it) }
        secondary.setMediaItems(mediaItems)
        secondary.repeatMode = primary.repeatMode
        secondary.shuffleModeEnabled = primary.shuffleModeEnabled
        secondary.playbackParameters = primary.playbackParameters
        secondary.seekTo(nextIndex, 0L)
        setSecondaryVolume(0f)
        secondary.prepare()

        // Apply equalizer & dynamics settings to secondary player immediately from SettingsRepository
        val initialSettings = settingsRepository.settingsFlow.value
        updateEqualizer(initialSettings.isEqEnabled, parseEqBands(initialSettings.eqBands), secondary)
        updateDynamicsProcessing(initialSettings.isVolumeNormalizationEnabled, secondary)

        Logger.d {
            "startCrossfade: primary=${primary.currentMediaItem?.mediaId}, " +
                "secondary=${secondary.currentMediaItem?.mediaId}, targetMediaId=$targetMediaId, durationMs=$durationMs"
        }

        val style = initialSettings.crossfadeStyle
        val intervalMs = 100L
        val totalDurationMs = if (style == "Radio Segue") (durationMs * 1.5).toLong() else durationMs
        val totalSteps = (totalDurationMs / intervalMs).coerceAtLeast(1L)
        val baseSteps = (durationMs / intervalMs).coerceAtLeast(1L)
        val halfSteps = if (style == "Radio Segue") baseSteps / 2 else totalSteps / 2
        var secondaryStarted = false

        if (style == "Smooth Blend") {
            secondary.play()
            secondaryStarted = true
        }

        crossfadeJob = serviceScope.launch {
            Logger.d { "startCrossfade loop start: targetMediaId=$targetMediaId, style=$style" }

            for (step in 1..totalSteps) {
                val currentPrimaryId = primary.currentMediaItem?.mediaId
                if (
                    !primary.playWhenReady ||
                    primary.repeatMode == Player.REPEAT_MODE_ONE ||
                    (secondaryStarted && !secondary.playWhenReady) ||
                    currentPrimaryId != startingMediaId
                ) {
                    Logger.w { "startCrossfade ABORTED at step $step" }
                    abort()
                    return@launch
                }

                val duration = primary.duration
                if (duration > 0 && duration != C.TIME_UNSET) {
                    val remaining = duration - primary.currentPosition
                    if (remaining <= 250) {
                        Logger.d { "Breaking crossfade loop early at step $step/$totalSteps. remaining=$remaining" }
                        break
                    }
                }

                var primaryVol = crossfadeTargetVolume
                var secondaryVol = 0f

                when (style) {
                    "Radio Segue" -> {
                        primaryVol = if (step > baseSteps) {
                            val progressPrimary = (step - baseSteps).toFloat() / (totalSteps - baseSteps).coerceAtLeast(1L)
                            val anglePrimary = progressPrimary * (kotlin.math.PI.toFloat() / 2f)
                            crossfadeTargetVolume * cos(anglePrimary)
                        } else {
                            crossfadeTargetVolume
                        }

                        secondaryVol = if (step > halfSteps) {
                            if (!secondaryStarted) {
                                secondary.play()
                                secondaryStarted = true
                            }
                            if (step <= baseSteps) {
                                val progressSecondary = (step - halfSteps).toFloat() / (baseSteps - halfSteps).coerceAtLeast(1L)
                                val angleSecondary = progressSecondary * (kotlin.math.PI.toFloat() / 2f)
                                crossfadeTargetVolume * sin(angleSecondary)
                            } else {
                                crossfadeTargetVolume
                            }
                        } else {
                            0f
                        }
                    }
                    "Compressed" -> {
                        if (step > halfSteps) {
                            if (!secondaryStarted) {
                                secondary.play()
                                secondaryStarted = true
                            }
                            val progress = (step - halfSteps).toFloat() / (totalSteps - halfSteps).coerceAtLeast(1L)
                            val angle = progress * (kotlin.math.PI.toFloat() / 2f)
                            primaryVol = crossfadeTargetVolume * cos(angle)
                            secondaryVol = crossfadeTargetVolume * sin(angle)
                        } else {
                            primaryVol = crossfadeTargetVolume
                            secondaryVol = 0f
                        }
                    }
                    else -> { // "Smooth Blend"
                        val progress = step.toFloat() / totalSteps
                        val angle = progress * (kotlin.math.PI.toFloat() / 2f)
                        primaryVol = crossfadeTargetVolume * cos(angle)
                        secondaryVol = crossfadeTargetVolume * sin(angle)
                    }
                }

                val sumVol = primaryVol + secondaryVol
                if (sumVol > crossfadeTargetVolume && crossfadeTargetVolume > 0f) {
                    primaryVol = (primaryVol * crossfadeTargetVolume) / sumVol
                    secondaryVol = (secondaryVol * crossfadeTargetVolume) / sumVol
                }

                setPrimaryVolume(primaryVol)
                setSecondaryVolume(secondaryVol)

                delay(intervalMs)
            }

            primary.removeListener(listener)
            activeCrossfadeAbort = null

            primary.pause()
            setPrimaryVolume(crossfadeTargetVolume)
            setSecondaryVolume(crossfadeTargetVolume)

            // Swap player roles in session now that the transition is complete
            mediaLibrarySession?.player = secondary
            currentPlayer = secondary
            secondaryExoPlayer = primary

            val tempEq = equalizer
            val tempEqId = equalizerSessionId
            equalizer = secondaryEqualizer
            equalizerSessionId = secondaryEqualizerSessionId
            secondaryEqualizer = tempEq
            secondaryEqualizerSessionId = tempEqId

            val tempDp = dynamicsProcessing
            val tempDpId = dynamicsProcessingSessionId
            dynamicsProcessing = secondaryDynamicsProcessing
            dynamicsProcessingSessionId = secondaryDynamicsProcessingSessionId
            secondaryDynamicsProcessing = tempDp
            secondaryDynamicsProcessingSessionId = tempDpId

            Logger.d { "startCrossfade FINISHED successfully" }

            val finalSettings = settingsRepository.settingsFlow.value
            updateEqualizer(finalSettings.isEqEnabled, parseEqBands(finalSettings.eqBands), currentPlayer)
            updateDynamicsProcessing(finalSettings.isVolumeNormalizationEnabled, currentPlayer)

            isCrossfading = false
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaLibrarySession?.player
        if (player?.playWhenReady == false || player?.mediaItemCount == 0) {
            stopSelf()
        }
    }

    private fun parseEqBands(raw: String): List<Float> {
        if (raw.isBlank()) return DEFAULT_EQ_BANDS
        val parsed = raw.split(",").mapNotNull { it.trim().toFloatOrNull() }
        return if (parsed.isNotEmpty()) parsed else DEFAULT_EQ_BANDS
    }

    private fun updateEqualizer(enabled: Boolean, bands: List<Float>, player: ExoPlayer? = currentPlayer) {
        try {
            val pl = player ?: return
            val sessionId = pl.audioSessionId
            if (sessionId == C.AUDIO_SESSION_ID_UNSET) {
                if (pl == currentPlayer) {
                    equalizer?.release()
                    equalizer = null
                } else {
                    secondaryEqualizer?.release()
                    secondaryEqualizer = null
                }
                return
            }

            val isPrimary = (pl == currentPlayer)
            var eq = if (isPrimary) equalizer else secondaryEqualizer
            val storedSessionId = if (isPrimary) equalizerSessionId else secondaryEqualizerSessionId

            if (eq == null || storedSessionId != sessionId) {
                eq?.release()
                eq = Equalizer(0, sessionId)
                if (isPrimary) {
                    equalizer = eq
                    equalizerSessionId = sessionId
                } else {
                    secondaryEqualizer = eq
                    secondaryEqualizerSessionId = sessionId
                }
            }

            eq.enabled = enabled
            if (enabled && bands.isNotEmpty()) {
                val numBands = eq.numberOfBands.toInt()
                val levelRange = eq.bandLevelRange
                val minLevel = levelRange.getOrElse(0) { -1500 }.toInt()
                val maxLevel = levelRange.getOrElse(1) { 1500 }.toInt()

                for (i in 0 until numBands) {
                    val bandIndex = i.toShort()
                    // Equalizer.getCenterFreq returns milliHertz
                    val centerFreqHz = (eq.getCenterFreq(bandIndex) / 1000.0).coerceAtLeast(1.0)
                    val nearestUiIndex = findNearestUiBandIndex(centerFreqHz, bands.size)
                    val gainDb = bands[nearestUiIndex]
                    val levelMillibels = (gainDb * 100f).toInt().coerceIn(minLevel, maxLevel).toShort()
                    eq.setBandLevel(bandIndex, levelMillibels)
                }
            }
        } catch (t: Throwable) {
            Log.e(SERVICE_TAG, "Error updating native Equalizer: ${t.message}", t)
        }
    }

    private fun findNearestUiBandIndex(centerFreqHz: Double, availableUiBands: Int): Int {
        val count = minOf(UI_EQ_FREQUENCIES_HZ.size, availableUiBands)
        if (count <= 1) return 0
        val logCenter = ln(centerFreqHz)
        var bestIndex = 0
        var bestDistance = Double.MAX_VALUE
        for (idx in 0 until count) {
            val distance = abs(logCenter - ln(UI_EQ_FREQUENCIES_HZ[idx].toDouble()))
            if (distance < bestDistance) {
                bestDistance = distance
                bestIndex = idx
            }
        }
        return bestIndex
    }

    private fun updateDynamicsProcessing(enabled: Boolean, player: ExoPlayer? = currentPlayer) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        try {
            val pl = player ?: return
            val sessionId = pl.audioSessionId
            if (sessionId == C.AUDIO_SESSION_ID_UNSET) {
                if (pl == currentPlayer) {
                    dynamicsProcessing?.release()
                    dynamicsProcessing = null
                } else {
                    secondaryDynamicsProcessing?.release()
                    secondaryDynamicsProcessing = null
                }
                return
            }

            val isPrimary = (pl == currentPlayer)
            var dp = if (isPrimary) dynamicsProcessing else secondaryDynamicsProcessing
            val storedSessionId = if (isPrimary) dynamicsProcessingSessionId else secondaryDynamicsProcessingSessionId

            if (dp == null || storedSessionId != sessionId) {
                dp?.release()
                val builder = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    /* channelCount = */ 1,
                    /* preEqInUse = */ false,
                    /* preEqBandCount = */ 0,
                    /* mbcInUse = */ false,
                    /* mbcBandCount = */ 0,
                    /* postEqInUse = */ false,
                    /* postEqBandCount = */ 0,
                    /* limiterInUse = */ true,
                )
                dp = DynamicsProcessing(0, sessionId, builder.build())
                if (isPrimary) {
                    dynamicsProcessing = dp
                    dynamicsProcessingSessionId = sessionId
                } else {
                    secondaryDynamicsProcessing = dp
                    secondaryDynamicsProcessingSessionId = sessionId
                }
            }

            if (enabled) {
                val limiter = DynamicsProcessing.Limiter(
                    /* inUse = */ true,
                    /* enabled = */ true,
                    /* linkGroup = */ 0,
                    /* attackTime = */ 5.0f,
                    /* releaseTime = */ 60.0f,
                    /* ratio = */ 4.0f,
                    /* threshold = */ -6.0f,
                    /* postGain = */ 2.0f,
                )
                dp.setLimiterAllChannelsTo(limiter)
            }
            dp.enabled = enabled
        } catch (t: Throwable) {
            Log.e(SERVICE_TAG, "Error updating DynamicsProcessing: ${t.message}", t)
        }
    }

    override fun onDestroy() {
        progressMonitorJob?.cancel()
        crossfadeJob?.cancel()
        activeCrossfadeAbort = null
        mediaLibrarySession?.run {
            release()
            mediaLibrarySession = null
        }
        abandonAudioFocus()
        runCatching { equalizer?.release() }
        equalizer = null
        runCatching { secondaryEqualizer?.release() }
        secondaryEqualizer = null
        runCatching { dynamicsProcessing?.release() }
        dynamicsProcessing = null
        runCatching { secondaryDynamicsProcessing?.release() }
        secondaryDynamicsProcessing = null
        exoPlayer?.release()
        exoPlayer = null
        secondaryExoPlayer?.release()
        secondaryExoPlayer = null
        currentPlayer = null
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private val DEFAULT_EQ_BANDS = listOf(0f, 0f, 0f, 0f, 0f)
    }
}
