@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
)

package com.rld.justlisten.media

import co.touchlab.kermit.Logger
import com.rld.justlisten.datalayer.localmedia.IosLocalMediaScanner
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.datalayer.offline.IosOfflineDownloadManager
import com.rld.justlisten.datalayer.repositories.FavoritesRepository
import com.rld.justlisten.datalayer.repositories.SettingsRepository
import com.rld.justlisten.datalayer.webservices.AudiusHostProvider
import com.rld.justlisten.ui.utils.SleepTimerService
import com.rld.justlisten.viewmodel.interfaces.Item
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.update
import platform.AVFoundation.*
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMake
import platform.Foundation.*
import platform.MediaToolbox.*
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume

class IOSMusicPlayer(
    private val favoritesRepository: FavoritesRepository,
    private val settingsRepository: SettingsRepository,
    private val offlineDownloadManager: IosOfflineDownloadManager? = null,
    private val sleepTimerService: SleepTimerService? = null,
    private val hostProvider: AudiusHostProvider = AudiusHostProvider.shared,
) : MusicPlayer {

    private var player1 = AVQueuePlayer()
    private var player2 = AVQueuePlayer()
    private var currentPlayer = player1
    private var secondaryPlayer = player2

    private var activePlayerItem: AVPlayerItem? = null
    private var preloadedPlayerItem: AVPlayerItem? = null
    private var preloadedSongId: String? = null
    private var preloadedForSecondary: Boolean = false
    private var preloadedAtSec: Double = 0.0
    private var preloadedIsRemote: Boolean = false

    private var preloadJob: Job? = null
    private var playJob: Job? = null
    private var playRequestGeneration: Long = 0L
    private var isSeeking: Boolean = false
    private var seekGeneration: Long = 0L
    private var stallRecoveryJob: Job? = null
    private var transitionBackgroundTaskId: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid
    private var transitionBackgroundTaskGeneration = 0L
    private var stallBackgroundTaskId: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid

    private var playlistItems = mutableListOf<MediaMetadata>()
    private var currentIndex = -1
    private var lastNowPlayingUpdateMs = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var shuffledIndices = listOf<Int>()
    private var isShuffleEnabled = false
    private var repeatMode = RepeatMode.NONE
    private var favoriteIdsSet = emptySet<String>()

    // Each physical AVQueuePlayer has its own native EQ. During a crossfade both
    // units render concurrently, so they must not share render state.
    private var eqProcessor1 = NativeAudioUnitEqProcessor()
    private var eqProcessor2 = NativeAudioUnitEqProcessor()
    private var eqProcessorRef1 = StableRef.create(eqProcessor1)
    private var eqProcessorRef2 = StableRef.create(eqProcessor2)

    private var timeObserverToken1: Any? = null
    private var timeObserverToken2: Any? = null
    private var playToEndObserver: Any? = null
    private var playbackStalledObserver: Any? = null

    private val mediaServicesRecovery = MediaServicesRecoveryState()
    private var userVolume: Float = 1.0f

    // Retained strongly because AVAssetResourceLoader holds a weak reference to its delegate.
    private val encryptedResourceLoader: IosEncryptedResourceLoader? =
        offlineDownloadManager?.let { IosEncryptedResourceLoader(it) }

    private val crossfadeController = IosCrossfadeController(scope)

    private val cacheManager = IosAudioCacheManager(
        scope = scope,
        hostProvider = hostProvider,
        protectedSongIdsProvider = {
            buildSet {
                _playbackState.value.currentMedia?.id?.let(::add)
                preloadedSongId?.let(::add)
            }
        },
    )

    private val audioSessionManager = IosAudioSessionManager(
        onPauseRequested = { pause() },
        onResumeRequested = { play() },
        onMediaServicesLost = { handleMediaServicesLost() },
        onMediaServicesReset = { handleMediaServicesReset() },
    )

    private val nowPlayingController = IosNowPlayingController(
        onPlay = { play() },
        onPause = { pause() },
        onTogglePlayPause = {
            if (_playbackState.value.status == PlaybackStatus.PLAYING) pause() else play()
        },
        onNextTrack = { skipToNext() },
        onPreviousTrack = { skipToPrevious() },
        onSeekTo = { positionMs -> seekTo(positionMs) },
        onSkipBy = { deltaMs -> skipBy(deltaMs) },
        onChangePlaybackRate = { rate -> setPlaybackSpeed(rate) },
        onChangeShuffleMode = { enabled -> setShuffleModeEnabled(enabled) },
        onChangeRepeatMode = { mode -> setRepeatMode(mode) },
        onToggleLike = { toggleCurrentTrackFavorite() },
    )

    override var currentlyPlayingPlaylistId: String? = null

    private val _playbackState = MutableStateFlow(
        PlaybackState(PlaybackStatus.IDLE, 0L, null, false, RepeatMode.NONE),
    )
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _playbackPosition = MutableStateFlow(0L)
    override val playbackPosition: StateFlow<Long> = _playbackPosition.asStateFlow()

    private val _currentPlaylist = MutableStateFlow<List<MediaMetadata>>(emptyList())
    override val currentPlaylist: StateFlow<List<MediaMetadata>> = _currentPlaylist.asStateFlow()

    override val isConnected: StateFlow<Boolean> = audioSessionManager.isConnected
    override val networkError: StateFlow<Boolean> = audioSessionManager.networkError

    private val _playbackSpeed = MutableStateFlow(
        settingsRepository.settingsFlow.value.playbackSpeed.toFloat().coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED),
    )
    override val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    // Public property to allow volume fading from Sleep Timer
    var volume: Float
        get() = userVolume
        set(value) {
            userVolume = value
            if (!crossfadeController.isCrossfading) {
                currentPlayer.volume = value
            }
        }

    init {
        applyAudioSettings(
            isEqEnabled = settingsRepository.settingsFlow.value.isEqEnabled,
            eqBandsCsv = settingsRepository.settingsFlow.value.eqBands,
            isNormalizationEnabled = settingsRepository.settingsFlow.value.isVolumeNormalizationEnabled,
        )
        applyDefaultPlaybackRate(player1, _playbackSpeed.value)
        applyDefaultPlaybackRate(player2, _playbackSpeed.value)

        // Observe EQ & normalization settings directly from SettingsRepository (decoupled from ViewModel).
        scope.launch {
            settingsRepository.settingsFlow
                .distinctUntilChangedBy { Triple(it.isEqEnabled, it.eqBands, it.isVolumeNormalizationEnabled) }
                .collect { settings ->
                    applyAudioSettings(
                        isEqEnabled = settings.isEqEnabled,
                        eqBandsCsv = settings.eqBands,
                        isNormalizationEnabled = settings.isVolumeNormalizationEnabled,
                    )
                }
        }

        // Observe playback speed changes persisted via SettingsRepository.
        scope.launch {
            settingsRepository.settingsFlow
                .distinctUntilChangedBy { it.playbackSpeed }
                .collect { settings ->
                    val clamped = settings.playbackSpeed.toFloat().coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
                    if (_playbackSpeed.value != clamped) {
                        applyPlaybackSpeedInternal(clamped, persist = false)
                    }
                }
        }

        // Refresh preload target when crossfade enabled state flips.
        scope.launch {
            settingsRepository.settingsFlow
                .distinctUntilChangedBy { it.isCrossfadeEnabled }
                .collect {
                    if (activePlayerItem != null && !crossfadeController.isCrossfading) {
                        preloadNextTrack()
                    }
                }
        }

        // Collect favorite tracks list changes to update metadata dynamically.
        scope.launch {
            favoritesRepository.getFavoritePlaylistFlow().collect { favoriteList ->
                val ids = favoriteList.map { it.id }.toSet()
                favoriteIdsSet = ids

                val currentMedia = _playbackState.value.currentMedia
                if (currentMedia != null) {
                    val isFav = ids.contains(currentMedia.id)
                    if (isFav != currentMedia.isFavorite) {
                        _playbackState.update { state ->
                            state.copy(currentMedia = state.currentMedia?.copy(isFavorite = isFav))
                        }
                        nowPlayingController.updateCommandStates(isShuffleEnabled, repeatMode, isFav)
                    }
                }

                playlistItems = playlistItems.map { item ->
                    item.copy(isFavorite = ids.contains(item.id))
                }.toMutableList()
                _currentPlaylist.value = playlistItems
            }
        }

        audioSessionManager.start()
        installPeriodicTimeObservers()
        registerPlayerItemObservers()
        nowPlayingController.setupRemoteCommands()
    }

    // --- Playback Controls ---

    override fun play() {
        when (val recoveryDecision = mediaServicesRecovery.beginResume()) {
            MediaServicesResumeDecision.AwaitingReset -> return
            MediaServicesResumeDecision.AlreadyResuming -> return
            MediaServicesResumeDecision.NoRecovery -> Unit
            is MediaServicesResumeDecision.Start -> {
                resumeAfterMediaServicesReset(recoveryDecision)
                return
            }
        }

        if (!audioSessionManager.configureAudioSession(activate = true)) {
            updateState(PlaybackStatus.ERROR)
            return
        }
        val metadata = _playbackState.value.currentMedia
        if (currentPlayer.currentItem == null) {
            if (metadata == null) {
                updateState(PlaybackStatus.ERROR)
            } else {
                Logger.w { "Play requested with an empty AVPlayer queue; rebuilding ${metadata.id}" }
                playTrack(metadata, protectBackgroundTransition = true)
            }
            return
        }

        startPlayerWithConfiguredSpeed(currentPlayer)
        val status = if (currentPlayer.timeControlStatus == AVPlayerTimeControlStatusPlaying) {
            PlaybackStatus.PLAYING
        } else {
            PlaybackStatus.BUFFERING
        }
        updateState(status)
        updateNowPlaying(metadata, _playbackPosition.value)
    }

    override fun pause() {
        if (mediaServicesRecovery.cancelResume()) {
            playJob?.cancel()
        }
        if (crossfadeController.isCrossfading) {
            crossfadeController.cancel(currentPlayer, secondaryPlayer, userVolume, pauseActivePlayer = true)
        } else {
            currentPlayer.pause()
        }
        updateState(PlaybackStatus.PAUSED)
        updateNowPlaying(_playbackState.value.currentMedia, _playbackPosition.value)
    }

    override fun stop() {
        playRequestGeneration += 1L
        seekGeneration += 1L
        isSeeking = false
        playJob?.cancel()
        mediaServicesRecovery.clear()
        crossfadeController.cancel(currentPlayer, secondaryPlayer, userVolume)
        currentPlayer.pause()
        currentPlayer.removeAllItems()
        secondaryPlayer.pause()
        secondaryPlayer.removeAllItems()
        activePlayerItem = null
        invalidatePreload()
        audioSessionManager.deactivateAudioSession()
        updateState(PlaybackStatus.STOPPED)
        updateNowPlaying(null, 0L)
    }

    override fun skipToNext() {
        crossfadeController.cancel(currentPlayer, secondaryPlayer, userVolume)
        val nextIndex = getNextTrackIndex()
        if (nextIndex != -1) {
            currentIndex = nextIndex
            playTrack(playlistItems[nextIndex])
        } else {
            stop()
        }
    }

    override fun skipToPrevious() {
        crossfadeController.cancel(currentPlayer, secondaryPlayer, userVolume)
        val prevIndex = PlaybackQueueNavigator.getPreviousIndex(
            currentIndex = currentIndex,
            playlistSize = playlistItems.size,
            shuffledIndices = shuffledIndices,
            isShuffleEnabled = isShuffleEnabled,
            repeatMode = repeatMode,
        )
        if (prevIndex != -1) {
            currentIndex = prevIndex
            playTrack(playlistItems[currentIndex])
        }
    }

    override fun seekTo(position: Long) {
        crossfadeController.cancel(currentPlayer, secondaryPlayer, userVolume)
        val clampedPos = position.coerceAtLeast(0L)
        val time = CMTimeMake(clampedPos, 1000)
        seekGeneration += 1L
        val generation = seekGeneration
        isSeeking = true
        _playbackPosition.value = clampedPos
        updateNowPlaying(_playbackState.value.currentMedia, clampedPos)

        // Hold periodic progress overwrites until AVFoundation settles the async seek,
        // preventing the slider from bouncing backward to the pre-seek timestamp.
        val tolerance = CMTimeMake(100, 1000)
        currentPlayer.seekToTime(
            time = time,
            toleranceBefore = tolerance,
            toleranceAfter = tolerance,
            completionHandler = { _ ->
                dispatch_async(dispatch_get_main_queue()) {
                    if (generation == seekGeneration) {
                        isSeeking = false
                    }
                }
            },
        )
    }

    override fun setPlaybackSpeed(speed: Float) {
        applyPlaybackSpeedInternal(speed, persist = true)
    }

    override fun skipBy(deltaMs: Long) {
        val durationMs = _playbackState.value.currentMedia?.duration ?: 0L
        val target = _playbackPosition.value + deltaMs
        val clamped = if (durationMs > 0L) {
            target.coerceIn(0L, durationMs)
        } else {
            target.coerceAtLeast(0L)
        }
        seekTo(clamped)
    }

    override fun setShuffleModeEnabled(enabled: Boolean) {
        isShuffleEnabled = enabled
        if (enabled) {
            shuffledIndices = playlistItems.indices.shuffled()
        }
        _playbackState.update { it.copy(isShuffleModeEnabled = enabled) }
        nowPlayingController.updateCommandStates(
            isShuffleEnabled = enabled,
            repeatMode = repeatMode,
            isFavorite = _playbackState.value.currentMedia?.isFavorite == true,
        )
        preloadNextTrack()
    }

    override fun setRepeatMode(repeatMode: RepeatMode) {
        this.repeatMode = repeatMode
        _playbackState.update { it.copy(repeatMode = repeatMode) }
        if (repeatMode == RepeatMode.ONE) {
            val items = currentPlayer.items()
            if (items.size > 1) {
                for (i in 1 until items.size) {
                    val item = items[i] as? AVPlayerItem
                    if (item != null) currentPlayer.removeItem(item)
                }
            }
        }
        nowPlayingController.updateCommandStates(
            isShuffleEnabled = isShuffleEnabled,
            repeatMode = repeatMode,
            isFavorite = _playbackState.value.currentMedia?.isFavorite == true,
        )
        preloadNextTrack()
    }

    // --- Queue Management ---

    override fun playMedia(mediaId: String) {
        val index = playlistItems.indexOfFirst { it.id == mediaId }
        if (index != -1) {
            currentIndex = index
            playTrack(playlistItems[index])
        }
    }

    override fun playMedia(mediaId: String, playlist: List<Item>) {
        if (playlistItems.size != playlist.size || playlistItems.zip(playlist).any { it.first.id != it.second.id }) {
            val mappedList = playlist.map(::toMediaMetadata).toMutableList()
            playlistItems = mappedList
            _currentPlaylist.value = mappedList
            if (isShuffleEnabled) {
                shuffledIndices = playlistItems.indices.shuffled()
            }
        }
        val index = playlistItems.indexOfFirst { it.id == mediaId }
        if (index != -1) {
            currentIndex = index
            playTrack(playlistItems[index])
        }
    }

    override fun loadMedia(mediaId: String, playlist: List<Item>) {
        mediaServicesRecovery.clear()
        updatePlaylist(playlist)
        val index = playlistItems.indexOfFirst { it.id == mediaId }
        if (index == -1) return

        currentIndex = index
        loadTrackPaused(playlistItems[index])
    }

    override fun updatePlaylist(list: List<Item>) {
        playlistItems = list.map(::toMediaMetadata).toMutableList()
        _currentPlaylist.value = playlistItems
        if (isShuffleEnabled) {
            shuffledIndices = playlistItems.indices.shuffled()
        }
        preloadNextTrack()
    }

    override fun addTracksToQueue(tracks: List<Item>) {
        if (tracks.isEmpty()) return
        val oldSize = playlistItems.size
        val newMetadata = tracks.map(::toMediaMetadata)
        playlistItems.addAll(newMetadata)
        _currentPlaylist.value = playlistItems.toList()

        if (isShuffleEnabled) {
            // Preserve the existing remaining shuffle order and append the new indices shuffled.
            shuffledIndices = adjustShuffleIndicesOnAdd(
                existingShuffled = shuffledIndices,
                oldSize = oldSize,
                newSize = playlistItems.size,
            )
        }
        preloadNextTrack()
    }

    override fun removeTrack(index: Int) {
        if (index !in playlistItems.indices) return

        val removedCurrent = (index == currentIndex)
        val wasPlaying = _playbackState.value.status == PlaybackStatus.PLAYING ||
            _playbackState.value.status == PlaybackStatus.BUFFERING

        playlistItems.removeAt(index)
        if (isShuffleEnabled) {
            shuffledIndices = adjustShuffleIndicesOnRemove(shuffledIndices, index)
        }

        if (playlistItems.isEmpty()) {
            currentIndex = -1
            _currentPlaylist.value = emptyList()
            stop()
            return
        }

        if (index < currentIndex) {
            currentIndex -= 1
            _currentPlaylist.value = playlistItems.toList()
            preloadNextTrack()
        } else if (removedCurrent) {
            currentIndex = index.coerceAtMost(playlistItems.lastIndex)
            _currentPlaylist.value = playlistItems.toList()
            val replacement = playlistItems[currentIndex]
            if (wasPlaying) {
                playTrack(replacement)
            } else {
                loadTrackPaused(replacement)
            }
        } else {
            _currentPlaylist.value = playlistItems.toList()
            preloadNextTrack()
        }
    }

    override fun moveTrack(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in playlistItems.indices || toIndex !in playlistItems.indices) return
        if (fromIndex == toIndex) return

        val item = playlistItems.removeAt(fromIndex)
        playlistItems.add(toIndex, item)

        currentIndex = when {
            currentIndex == fromIndex -> toIndex
            currentIndex in (fromIndex + 1)..toIndex -> currentIndex - 1
            currentIndex in toIndex until fromIndex -> currentIndex + 1
            else -> currentIndex
        }

        if (isShuffleEnabled) {
            shuffledIndices = adjustShuffleIndicesOnMove(shuffledIndices, fromIndex, toIndex)
        }

        _currentPlaylist.value = playlistItems.toList()
        preloadNextTrack()
    }

    override fun refreshMetadata() {
        _playbackState.update { state ->
            val currentMedia = state.currentMedia
            if (currentMedia != null) {
                val isFav = favoriteIdsSet.contains(currentMedia.id)
                state.copy(currentMedia = currentMedia.copy(isFavorite = isFav))
            } else {
                state
            }
        }
    }

    override fun updateCurrentTrackRepostState(
        songId: String,
        isReposted: Boolean,
        repostCount: Int,
    ) {
        _playbackState.update { state ->
            val currentMedia = state.currentMedia
            if (currentMedia?.id == songId) {
                state.copy(
                    currentMedia = currentMedia.copy(
                        isReposted = isReposted,
                        repostCount = repostCount,
                    ),
                )
            } else {
                state
            }
        }
    }

    override fun updateTrackMetadata(
        songId: String,
        isReposted: Boolean,
        repostCount: Int,
        favoriteCount: Int,
        commentCount: Int,
        playCount: Int,
        artistId: String,
    ) {
        val index = playlistItems.indexOfFirst { it.id == songId }
        if (index != -1) {
            val song = playlistItems[index]
            playlistItems[index] = song.copy(
                isReposted = isReposted,
                repostCount = repostCount,
                favoriteCount = favoriteCount,
                commentCount = commentCount,
                playCount = playCount,
                artistId = artistId,
            )
            _currentPlaylist.value = playlistItems.toList()

            val currentMedia = _playbackState.value.currentMedia
            if (currentMedia != null && currentMedia.id == songId) {
                _playbackState.update { state ->
                    state.copy(
                        currentMedia = currentMedia.copy(
                            isReposted = isReposted,
                            repostCount = repostCount,
                            favoriteCount = favoriteCount,
                            commentCount = commentCount,
                            playCount = playCount,
                            artistId = artistId,
                        ),
                    )
                }
                updateNowPlaying(_playbackState.value.currentMedia, _playbackPosition.value)
            }
        }
    }

    override fun release() {
        crossfadeController.cancel(currentPlayer, secondaryPlayer, userVolume)
        stallRecoveryJob?.cancel()
        stallRecoveryJob = null
        endTransitionBackgroundTask()
        endStallBackgroundTask()
        scope.cancel()
        preloadJob?.cancel()

        cacheManager.release()
        audioSessionManager.release()
        nowPlayingController.release()
        mediaServicesRecovery.clear()

        val notificationCenter = NSNotificationCenter.defaultCenter
        playToEndObserver?.let { notificationCenter.removeObserver(it) }
        playbackStalledObserver?.let { notificationCenter.removeObserver(it) }
        playToEndObserver = null
        playbackStalledObserver = null

        disposeAudioPipeline()
        activePlayerItem = null
    }

    // --- Playback Speed Helpers ---

    private fun applyPlaybackSpeedInternal(speed: Float, persist: Boolean) {
        val clamped = speed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
        _playbackSpeed.value = clamped
        if (persist) {
            settingsRepository.updatePlaybackSpeed(clamped)
        }
        applyDefaultPlaybackRate(player1, clamped)
        applyDefaultPlaybackRate(player2, clamped)
        if (_playbackState.value.status == PlaybackStatus.PLAYING || currentPlayer.rate != 0f) {
            currentPlayer.rate = clamped
        }
        updateNowPlaying(_playbackState.value.currentMedia, _playbackPosition.value)
    }

    private fun applyDefaultPlaybackRate(player: AVQueuePlayer, rate: Float) {
        // AVPlayer.defaultRate is available on iOS 16+; guard with respondsToSelector for iOS 15 safety.
        if (player.respondsToSelector(NSSelectorFromString("setDefaultRate:"))) {
            player.defaultRate = rate
        }
    }

    private fun startPlayerWithConfiguredSpeed(player: AVQueuePlayer) {
        val speed = _playbackSpeed.value
        applyDefaultPlaybackRate(player, speed)
        player.play()
        if (speed != 1.0f) {
            player.rate = speed
        }
    }

    // --- Audio Pipeline & PlayerItem Construction ---

    private fun applyAudioSettings(
        isEqEnabled: Boolean,
        eqBandsCsv: String,
        isNormalizationEnabled: Boolean,
    ) {
        val gains = parseEqBands(eqBandsCsv)
        for (processor in arrayOf(eqProcessor1, eqProcessor2)) {
            processor.update(
                enabled = isEqEnabled,
                gains = gains,
                normalizeVolume = isNormalizationEnabled,
            )
        }
    }

    private fun parseEqBands(eqBandsCsv: String): List<Float> {
        if (eqBandsCsv.isBlank()) return DEFAULT_EQ_BANDS
        return try {
            eqBandsCsv.split(",").map { it.trim().toFloat() }
        } catch (_: Exception) {
            DEFAULT_EQ_BANDS
        }
    }

    private fun installPeriodicTimeObservers() {
        val interval = CMTimeMake(250, 1000)
        timeObserverToken1 = player1.addPeriodicTimeObserverForInterval(
            interval = interval,
            queue = dispatch_get_main_queue(),
            usingBlock = { _ ->
                if (currentPlayer == player1) updateProgress()
            },
        )
        timeObserverToken2 = player2.addPeriodicTimeObserverForInterval(
            interval = interval,
            queue = dispatch_get_main_queue(),
            usingBlock = { _ ->
                if (currentPlayer == player2) updateProgress()
            },
        )
    }

    private fun removePeriodicTimeObservers() {
        timeObserverToken1?.let { player1.removeTimeObserver(it) }
        timeObserverToken1 = null
        timeObserverToken2?.let { player2.removeTimeObserver(it) }
        timeObserverToken2 = null
    }

    private fun disposeAudioPipeline() {
        removePeriodicTimeObservers()
        player1.pause()
        player1.removeAllItems()
        player2.pause()
        player2.removeAllItems()
        activePlayerItem = null
        preloadedPlayerItem = null
        preloadedSongId = null
        preloadedForSecondary = false
        eqProcessor1.unprepare()
        eqProcessor2.unprepare()
        eqProcessorRef1.dispose()
        eqProcessorRef2.dispose()
    }

    private fun createAudioPipeline() {
        player1 = AVQueuePlayer()
        player2 = AVQueuePlayer()
        currentPlayer = player1
        secondaryPlayer = player2
        player1.volume = userVolume
        player2.volume = userVolume
        applyDefaultPlaybackRate(player1, _playbackSpeed.value)
        applyDefaultPlaybackRate(player2, _playbackSpeed.value)

        eqProcessor1 = NativeAudioUnitEqProcessor()
        eqProcessor2 = NativeAudioUnitEqProcessor()
        eqProcessorRef1 = StableRef.create(eqProcessor1)
        eqProcessorRef2 = StableRef.create(eqProcessor2)

        val settings = settingsRepository.settingsFlow.value
        applyAudioSettings(
            isEqEnabled = settings.isEqEnabled,
            eqBandsCsv = settings.eqBands,
            isNormalizationEnabled = settings.isVolumeNormalizationEnabled,
        )
        installPeriodicTimeObservers()
    }

    private suspend fun createPlayerItem(
        songId: String,
        forSecondaryPlayer: Boolean = false,
    ): AVPlayerItem? = withContext(Dispatchers.Default) {
        val asset: AVAsset = resolveAssetForSong(songId) ?: return@withContext null
        val playerItem = AVPlayerItem.playerItemWithAsset(asset)
        playerItem.audioTimePitchAlgorithm = AVAudioTimePitchAlgorithmTimeDomain

        val targetPlayer = if (forSecondaryPlayer) secondaryPlayer else currentPlayer
        val processorRef = if (targetPlayer == player1) eqProcessorRef1 else eqProcessorRef2
        val audioTracks = loadAudioTracks(playerItem.asset)
        if (audioTracks.isNotEmpty()) {
            configureAudioProcessingTap(playerItem, audioTracks, processorRef)
        } else {
            Logger.w { "IOSMusicPlayer: Skipping audio processing tap; no loaded audio tracks for $songId" }
        }
        playerItem
    }

    private suspend fun resolveAssetForSong(songId: String): AVAsset? {
        // 1. Encrypted app-private offline track (zero plaintext temp files on disk)
        if (encryptedResourceLoader != null && offlineDownloadManager?.isTrackDownloaded(songId) == true) {
            encryptedResourceLoader.createOfflineAsset(songId)?.let { return it }
        }

        // 2. Local audio file (`local://...` from security-scoped bookmark or app Documents)
        if (songId.startsWith(IosLocalMediaScanner.LOCAL_URI_PREFIX)) {
            IosLocalMediaScanner.ensureBookmarkAccess()
            val filePath = resolveLocalFilePath(songId) ?: return null
            if (!NSFileManager.defaultManager.fileExistsAtPath(filePath)) {
                Logger.w { "IOSMusicPlayer: Local audio file missing at $filePath" }
                return null
            }
            return AVURLAsset.URLAssetWithURL(NSURL.fileURLWithPath(filePath), options = null)
        }

        // 3. Audius stream (cached local file or progressive range stream with host failover)
        val source = cacheManager.resolvePlayableSource(songId) ?: return null
        return when (source) {
            is IosPlayableSource.LocalFile -> AVURLAsset.URLAssetWithURL(source.url, options = null)
            is IosPlayableSource.RemoteProgressive -> AVURLAsset.URLAssetWithURL(source.url, options = null)
        }
    }

    private fun resolveLocalFilePath(localUri: String): String? {
        val rawPath = localUri.removePrefix(IosLocalMediaScanner.LOCAL_URI_PREFIX)
        if (rawPath.isBlank()) return null
        if (rawPath.startsWith("/")) return rawPath
        val docsDir = NSFileManager.defaultManager
            .URLsForDirectory(NSDocumentDirectory, NSUserDomainMask)
            .firstOrNull() as? NSURL ?: return null
        return docsDir
            .URLByAppendingPathComponent(IosLocalMediaScanner.LOCAL_MUSIC_DIR_NAME, isDirectory = true)
            ?.URLByAppendingPathComponent(rawPath)
            ?.path
    }

    private suspend fun loadAudioTracks(asset: AVAsset): List<AVAssetTrack> =
        suspendCancellableCoroutine { continuation ->
            asset.loadTracksWithMediaType(AVMediaTypeAudio) { tracks, error ->
                if (error != null) {
                    Logger.e { "IOSMusicPlayer: Failed loading audio tracks: ${error.localizedDescription}" }
                }
                if (continuation.isActive) {
                    continuation.resume(tracks?.mapNotNull { it as? AVAssetTrack } ?: emptyList())
                }
            }
        }

    private fun configureAudioProcessingTap(
        playerItem: AVPlayerItem,
        audioTracks: List<AVAssetTrack>,
        processorRef: StableRef<NativeAudioUnitEqProcessor>,
    ) {
        memScoped {
            val callbacks = alloc<MTAudioProcessingTapCallbacks>()
            callbacks.version = kMTAudioProcessingTapCallbacksVersion_0
            callbacks.clientInfo = processorRef.asCPointer()

            callbacks.init = staticCFunction { _, clientInfo, tapStorageOut ->
                tapStorageOut?.pointed?.value = clientInfo
            }
            callbacks.finalize = staticCFunction { _ ->
                // Owned by player
            }
            callbacks.prepare = staticCFunction { tap, maxFrames, processingFormat ->
                val stablePointer = MTAudioProcessingTapGetStorage(tap)
                if (stablePointer != null && processingFormat != null) {
                    stablePointer.asStableRef<NativeAudioUnitEqProcessor>().get().prepare(
                        stableRefPointer = stablePointer,
                        maximumFrames = maxFrames,
                        processingFormat = processingFormat,
                    )
                }
            }
            callbacks.unprepare = staticCFunction { tap ->
                MTAudioProcessingTapGetStorage(tap)
                    ?.asStableRef<NativeAudioUnitEqProcessor>()
                    ?.get()
                    ?.unprepare()
            }
            callbacks.process = staticCFunction { tap, numberFrames, _, bufferListInOut, numberFramesOut, flagsOut ->
                val processor = MTAudioProcessingTapGetStorage(tap)
                    ?.asStableRef<NativeAudioUnitEqProcessor>()
                    ?.get()
                    ?: return@staticCFunction
                val status = MTAudioProcessingTapGetSourceAudio(
                    tap,
                    numberFrames,
                    bufferListInOut,
                    flagsOut,
                    null,
                    numberFramesOut,
                )
                if (status != 0 || bufferListInOut == null) {
                    return@staticCFunction
                }
                val framesToProcess = numberFramesOut?.pointed?.value ?: numberFrames
                processor.process(bufferListInOut, framesToProcess)
            }

            val tapVar = alloc<MTAudioProcessingTapRefVar>()
            val status = MTAudioProcessingTapCreate(
                null,
                callbacks.ptr,
                kMTAudioProcessingTapCreationFlag_PreEffects,
                tapVar.ptr,
            )
            if (status == 0) {
                val tap = tapVar.value
                val audioMix = AVMutableAudioMix.audioMix()
                val inputParametersList = audioTracks.map { track ->
                    AVMutableAudioMixInputParameters.audioMixInputParametersWithTrack(track).apply {
                        setAudioTapProcessor(tap)
                    }
                }
                audioMix.setInputParameters(inputParametersList)
                playerItem.audioMix = audioMix
            }
        }
    }

    // --- Track Loading & Preloading ---

    private fun loadTrackPaused(metadata: MediaMetadata) {
        playRequestGeneration += 1L
        seekGeneration += 1L
        isSeeking = false
        val requestGeneration = playRequestGeneration
        crossfadeController.cancel(currentPlayer, secondaryPlayer, userVolume)
        playJob?.cancel()
        currentPlayer.pause()
        currentPlayer.removeAllItems()
        secondaryPlayer.pause()
        secondaryPlayer.removeAllItems()
        activePlayerItem = null
        invalidatePreload()

        _playbackPosition.value = 0L
        _playbackState.update { state ->
            state.copy(
                status = PlaybackStatus.BUFFERING,
                currentPosition = 0L,
                currentMedia = metadata,
            )
        }
        lastNowPlayingUpdateMs = 0L
        updateNowPlaying(metadata, 0L)

        playJob = scope.launch(Dispatchers.Main) {
            val playerItem = createPlayerItem(metadata.id)
            if (requestGeneration != playRequestGeneration || !isActive) return@launch
            if (playerItem != null) {
                activePlayerItem = playerItem
                currentPlayer.removeAllItems()
                currentPlayer.insertItem(playerItem, afterItem = null)
                currentPlayer.pause()
                _playbackState.update { state ->
                    state.copy(
                        status = PlaybackStatus.PAUSED,
                        currentPosition = 0L,
                        currentMedia = metadata,
                    )
                }
                updateNowPlaying(metadata, 0L)
                preloadNextTrack()
            } else {
                updateState(PlaybackStatus.ERROR, metadata)
            }
        }
    }

    private fun hasAcceptedPreloadedTransition(expectedSongId: String, expectedItem: AVPlayerItem?): Boolean {
        val currentItemMatches = expectedItem != null && currentPlayer.currentItem == expectedItem
        return canAcceptPreloadedTransition(
            expectedSongId = expectedSongId,
            preloadedSongId = preloadedSongId,
            hasPreloadedItem = expectedItem != null,
            currentItemMatchesPreload = currentItemMatches,
            preloadedItemFailed = expectedItem?.status == AVPlayerItemStatusFailed,
        )
    }

    private fun playTrack(metadata: MediaMetadata, protectBackgroundTransition: Boolean = false) {
        playRequestGeneration += 1L
        seekGeneration += 1L
        isSeeking = false
        val requestGeneration = playRequestGeneration
        mediaServicesRecovery.clear()
        crossfadeController.cancel(currentPlayer, secondaryPlayer, userVolume)
        playJob?.cancel()
        if (!audioSessionManager.configureAudioSession(activate = true)) {
            currentPlayer.pause()
            currentPlayer.removeAllItems()
            secondaryPlayer.pause()
            secondaryPlayer.removeAllItems()
            activePlayerItem = null
            _playbackPosition.value = 0L
            updateState(PlaybackStatus.ERROR, metadata)
            return
        }

        val queuedPreload = preloadedPlayerItem
        val preloadIsFresh = !preloadedIsRemote ||
            (NSDate().timeIntervalSince1970 - preloadedAtSec) < PRELOAD_REMOTE_MAX_AGE_SEC
        if (!preloadedForSecondary &&
            preloadIsFresh &&
            currentPlayer.items().size > 1 &&
            preloadedSongId == metadata.id &&
            queuedPreload != null
        ) {
            currentPlayer.advanceToNextItem()
            if (hasAcceptedPreloadedTransition(metadata.id, queuedPreload)) {
                val idx = playlistItems.indexOfFirst { it.id == metadata.id }
                if (idx != -1) currentIndex = idx
                activePlayerItem = queuedPreload
                _playbackPosition.value = 0L
                startPlayerWithConfiguredSpeed(currentPlayer)
                updateState(PlaybackStatus.BUFFERING, metadata)
                lastNowPlayingUpdateMs = 0L
                updateNowPlaying(metadata, 0L)

                preloadedPlayerItem = null
                preloadedSongId = null
                preloadedForSecondary = false
                preloadedAtSec = 0.0
                preloadedIsRemote = false
                preloadNextTrack()
                return
            }
            Logger.w { "IOSMusicPlayer: Queued preload for ${metadata.id} did not become currentItem; rebuilding" }
        }

        // Immediately stop and clear the outgoing track BEFORE suspending so the old song
        // cannot keep playing or cause updateProgress() to falsely mark the new track PLAYING.
        invalidatePreload()
        currentPlayer.pause()
        currentPlayer.removeAllItems()
        secondaryPlayer.pause()
        secondaryPlayer.removeAllItems()
        activePlayerItem = null
        _playbackPosition.value = 0L

        updateState(PlaybackStatus.BUFFERING, metadata)
        lastNowPlayingUpdateMs = 0L
        updateNowPlaying(metadata, 0L)

        val backgroundTaskGeneration = if (protectBackgroundTransition) {
            beginTransitionBackgroundTask()
        } else {
            null
        }

        playJob = scope.launch(Dispatchers.Main) {
            try {
                val playerItem = createPlayerItem(metadata.id)
                if (requestGeneration != playRequestGeneration || !isActive) return@launch
                if (playerItem != null) {
                    activePlayerItem = playerItem
                    currentPlayer.removeAllItems()
                    currentPlayer.insertItem(playerItem, afterItem = null)
                    startPlayerWithConfiguredSpeed(currentPlayer)

                    preloadedPlayerItem = null
                    preloadedSongId = null
                    preloadedForSecondary = false
                    preloadedAtSec = 0.0
                    preloadedIsRemote = false
                    preloadNextTrack()
                } else {
                    updateState(PlaybackStatus.ERROR, metadata)
                }
            } finally {
                if (backgroundTaskGeneration != null) {
                    endTransitionBackgroundTask(backgroundTaskGeneration)
                }
            }
        }
    }

    private fun invalidatePreload() {
        preloadJob?.cancel()
        preloadedPlayerItem?.let {
            player1.removeItem(it)
            player2.removeItem(it)
        }
        preloadedPlayerItem = null
        preloadedSongId = null
        preloadedForSecondary = false
        preloadedAtSec = 0.0
        preloadedIsRemote = false
    }

    private fun preloadNextTrack() {
        invalidatePreload()

        if (repeatMode == RepeatMode.ONE) return
        val nextIndex = getNextTrackIndex()
        if (nextIndex == -1 || nextIndex >= playlistItems.size) return

        val nextMetadata = playlistItems[nextIndex]

        // Respect Wi-Fi-only preload for uncached remote streams
        val isAvailableLocally = (offlineDownloadManager?.isTrackDownloaded(nextMetadata.id) == true) ||
            nextMetadata.id.startsWith(IosLocalMediaScanner.LOCAL_URI_PREFIX) ||
            cacheManager.isSongCached(nextMetadata.id)
        if (!isAvailableLocally && settingsRepository.wifiOnlyPreload && !audioSessionManager.isOnWifi.value) {
            return
        }

        val prepareForCrossfade = settingsRepository.isCrossfadeEnabled
        val expectedGeneration = playRequestGeneration

        preloadJob = scope.launch(Dispatchers.Main) {
            if (repeatMode == RepeatMode.ONE || expectedGeneration != playRequestGeneration) return@launch

            val nextItem = createPlayerItem(nextMetadata.id, forSecondaryPlayer = prepareForCrossfade)
            if (nextItem != null && isActive && expectedGeneration == playRequestGeneration) {
                preloadedPlayerItem = nextItem
                preloadedSongId = nextMetadata.id
                preloadedForSecondary = prepareForCrossfade
                preloadedAtSec = NSDate().timeIntervalSince1970
                preloadedIsRemote = !isAvailableLocally

                if (!prepareForCrossfade) {
                    val currentActiveItem = currentPlayer.currentItem
                    if (isSamePlayerItem(currentActiveItem, activePlayerItem) &&
                        currentPlayer.items().size == 1
                    ) {
                        currentPlayer.insertItem(nextItem, afterItem = currentActiveItem)
                    }
                }
            }
        }
    }

    private fun consumePreloadedSecondaryItem(expectedSongId: String): AVPlayerItem? {
        if (!preloadedForSecondary || preloadedSongId != expectedSongId) return null
        val item = preloadedPlayerItem ?: return null
        val isStaleRemote = preloadedIsRemote &&
            (NSDate().timeIntervalSince1970 - preloadedAtSec) >= PRELOAD_REMOTE_MAX_AGE_SEC
        if (item.status == AVPlayerItemStatusFailed || isStaleRemote) {
            invalidatePreload()
            return null
        }
        preloadedPlayerItem = null
        preloadedSongId = null
        preloadedForSecondary = false
        preloadedAtSec = 0.0
        preloadedIsRemote = false
        return item
    }

    private fun getNextTrackIndex(): Int {
        return PlaybackQueueNavigator.getNextIndex(
            currentIndex = currentIndex,
            playlistSize = playlistItems.size,
            shuffledIndices = shuffledIndices,
            isShuffleEnabled = isShuffleEnabled,
            repeatMode = repeatMode,
        )
    }

    // --- Progress & Crossfade ---

    private fun updateProgress() {
        val player = currentPlayer
        val currentItem = player.currentItem ?: return
        // Never attribute an outgoing or mismatched AVPlayerItem's state/progress
        // to a newly requested track while it is still loading.
        // Use Objective-C equality (==), NOT Kotlin reference identity (===),
        // because AVPlayer.currentItem returns a fresh Kotlin/Native bridge wrapper.
        if (!isSamePlayerItem(currentItem, activePlayerItem)) return

        val durationSec = CMTimeGetSeconds(currentItem.duration)
        val durationMs = if (!durationSec.isNaN() && durationSec > 0.0) {
            (durationSec * 1000.0).toLong()
        } else {
            0L
        }

        val currentSec = CMTimeGetSeconds(player.currentTime())
        val reportedMs = if (!currentSec.isNaN() && currentSec > 0.0) {
            (currentSec * 1000.0).toLong()
        } else {
            0L
        }
        val currentMs = if (isSeeking) _playbackPosition.value else reportedMs

        val currentStatus = when (player.timeControlStatus) {
            AVPlayerTimeControlStatusPlaying -> PlaybackStatus.PLAYING
            AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate -> PlaybackStatus.BUFFERING
            AVPlayerTimeControlStatusPaused -> PlaybackStatus.PAUSED
            else -> PlaybackStatus.IDLE
        }

        val currentMedia = _playbackState.value.currentMedia
        val oldDuration = currentMedia?.duration ?: 0L
        val oldStatus = _playbackState.value.status

        val updatedMedia = if (currentMedia != null && durationMs > 0L && currentMedia.duration != durationMs) {
            currentMedia.copy(duration = durationMs)
        } else {
            currentMedia
        }

        if (!isSeeking) {
            _playbackPosition.value = currentMs
        }
        if (currentStatus != oldStatus || (durationMs > 0L && durationMs != oldDuration)) {
            _playbackState.update { state ->
                state.copy(
                    status = currentStatus,
                    currentPosition = currentMs,
                    currentMedia = updatedMedia,
                )
            }
        }

        val driftThresholdMs = 10_000L
        val shouldUpdateNowPlaying = updatedMedia != null && (
            (durationMs > 0L && durationMs != oldDuration) ||
                currentStatus != oldStatus ||
                kotlin.math.abs(currentMs - lastNowPlayingUpdateMs) > driftThresholdMs ||
                lastNowPlayingUpdateMs == 0L
            )
        if (shouldUpdateNowPlaying) {
            updateNowPlaying(updatedMedia, currentMs)
            lastNowPlayingUpdateMs = currentMs
        }

        // Crossfade trigger (guarded against RepeatMode.ONE and End-of-Track sleep timer)
        val crossfadeDurationSec = settingsRepository.crossfadeDurationSeconds
        val crossfadeStyle = settingsRepository.crossfadeStyle
        if (crossfadeController.shouldTriggerCrossfade(
                isCrossfadeEnabled = settingsRepository.isCrossfadeEnabled,
                repeatMode = repeatMode,
                isEndOfTrackSleepTimerActive = sleepTimerService?.isEndOfTrackActive() == true,
                status = currentStatus,
                durationSec = durationSec,
                currentSec = currentSec,
                crossfadeDurationSeconds = crossfadeDurationSec,
                crossfadeStyle = crossfadeStyle,
            )
        ) {
            val nextIndex = getNextTrackIndex()
            if (nextIndex in playlistItems.indices) {
                val nextMetadata = playlistItems[nextIndex]
                crossfadeController.startCrossfade(
                    primary = currentPlayer,
                    secondary = secondaryPlayer,
                    nextIndex = nextIndex,
                    nextMetadata = nextMetadata,
                    durationSeconds = crossfadeDurationSec,
                    style = crossfadeStyle,
                    getUserVolume = { userVolume },
                    getCurrentMediaId = { _playbackState.value.currentMedia?.id },
                    consumePreloadedSecondaryItem = ::consumePreloadedSecondaryItem,
                    createSecondaryItem = { id -> createPlayerItem(id, forSecondaryPlayer = true) },
                    startSecondaryPlayback = { secondary -> startPlayerWithConfiguredSpeed(secondary) },
                    onCrossfadeCompleted = { completedIndex, completedMetadata, newActiveItem, newCurrent, newSecondary ->
                        currentPlayer = newCurrent
                        secondaryPlayer = newSecondary
                        activePlayerItem = newActiveItem
                        currentIndex = completedIndex
                        updateState(PlaybackStatus.PLAYING, completedMetadata)
                        lastNowPlayingUpdateMs = 0L

                        val newCurrentSec = CMTimeGetSeconds(currentPlayer.currentTime())
                        val newCurrentMs = if (!newCurrentSec.isNaN() && newCurrentSec > 0.0) {
                            (newCurrentSec * 1000.0).toLong()
                        } else {
                            0L
                        }
                        _playbackPosition.value = newCurrentMs
                        updateNowPlaying(completedMetadata, newCurrentMs)
                        invalidatePreload()
                        preloadNextTrack()
                    },
                )
            }
        }
    }

    // --- Player Item Observers & End-of-Track Sleep Timer ---

    private fun registerPlayerItemObservers() {
        val notificationCenter = NSNotificationCenter.defaultCenter

        playToEndObserver = notificationCenter.addObserverForName(
            name = AVPlayerItemDidPlayToEndTimeNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            if (crossfadeController.isCrossfading) return@addObserverForName
            val finishedItem = notification?.`object` as? AVPlayerItem
            if (finishedItem == null || finishedItem != activePlayerItem) return@addObserverForName

            // End-of-Track sleep timer stops cleanly when the active track completes.
            if (sleepTimerService?.isEndOfTrackActive() == true) {
                sleepTimerService.cancelTimer()
                currentPlayer.pause()
                updateState(PlaybackStatus.PAUSED)
                updateNowPlaying(_playbackState.value.currentMedia, _playbackPosition.value)
                return@addObserverForName
            }

            if (repeatMode == RepeatMode.ONE) {
                val metadata = playlistItems.getOrNull(currentIndex) ?: return@addObserverForName
                scope.launch(Dispatchers.Main) {
                    val newItem = createPlayerItem(metadata.id)
                    if (newItem != null && isActive) {
                        activePlayerItem = newItem
                        currentPlayer.removeAllItems()
                        currentPlayer.insertItem(newItem, afterItem = null)
                        startPlayerWithConfiguredSpeed(currentPlayer)
                        _playbackPosition.value = 0L
                        updateNowPlaying(metadata, 0L)
                    }
                }
            } else {
                val nextIndex = getNextTrackIndex()
                if (nextIndex != -1) {
                    val nextMetadata = playlistItems[nextIndex]
                    val expectedPreload = preloadedPlayerItem
                    val backgroundTaskGeneration = beginTransitionBackgroundTask()

                    scope.launch(Dispatchers.Main) {
                        try {
                            // AVQueuePlayer advances asynchronously after the end notification.
                            delay(50L)
                            if (activePlayerItem != finishedItem) return@launch

                            currentIndex = nextIndex
                            if (!preloadedForSecondary && hasAcceptedPreloadedTransition(nextMetadata.id, expectedPreload)) {
                                activePlayerItem = expectedPreload
                                if (_playbackSpeed.value != 1.0f) {
                                    currentPlayer.rate = _playbackSpeed.value
                                }
                                val status = if (currentPlayer.timeControlStatus == AVPlayerTimeControlStatusPlaying) {
                                    PlaybackStatus.PLAYING
                                } else {
                                    PlaybackStatus.BUFFERING
                                }
                                updateState(status, nextMetadata)
                                updateNowPlaying(nextMetadata, 0L)

                                preloadedPlayerItem = null
                                preloadedSongId = null
                                preloadedForSecondary = false
                                preloadNextTrack()
                            } else {
                                Logger.w {
                                    "IOSMusicPlayer: Automatic transition to ${nextMetadata.id} rebuilding item"
                                }
                                playTrack(nextMetadata, protectBackgroundTransition = true)
                            }
                        } finally {
                            endTransitionBackgroundTask(backgroundTaskGeneration)
                        }
                    }
                } else {
                    stop()
                }
            }
        }

        playbackStalledObserver = notificationCenter.addObserverForName(
            name = AVPlayerItemPlaybackStalledNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            Logger.w { "IOSMusicPlayer: Playback stalled, attempting recovery..." }
            if (stallRecoveryJob?.isActive == true) return@addObserverForName
            beginStallBackgroundTask()
            stallRecoveryJob = scope.launch(Dispatchers.Main) {
                try {
                    delay(1000L)
                    if (shouldAttemptPlaybackStallRecovery(_playbackState.value.status)) {
                        if (audioSessionManager.configureAudioSession(activate = true)) {
                            startPlayerWithConfiguredSpeed(currentPlayer)
                        } else {
                            updateState(PlaybackStatus.ERROR)
                        }
                    }
                } finally {
                    stallRecoveryJob = null
                    endStallBackgroundTask()
                }
            }
        }
    }

    // --- Media Services Recovery ---

    private fun handleMediaServicesLost() {
        val playback = _playbackState.value
        val positionMs = _playbackPosition.value
        val metadata = playback.currentMedia
        val shouldPreserveTrack = metadata != null && playback.status in setOf(
            PlaybackStatus.PLAYING,
            PlaybackStatus.PAUSED,
            PlaybackStatus.BUFFERING,
        )

        playJob?.cancel()
        playJob = null
        invalidatePreload()
        crossfadeController.cancel(currentPlayer, secondaryPlayer, userVolume)

        if (metadata != null && shouldPreserveTrack) {
            mediaServicesRecovery.onLost(
                MediaServicesRecoverySnapshot(
                    mediaId = metadata.id,
                    positionMs = positionMs,
                    wasPlaying = playback.status == PlaybackStatus.PLAYING,
                ),
            )
            _playbackState.update { state ->
                state.copy(
                    status = PlaybackStatus.PAUSED,
                    currentPosition = positionMs,
                    currentMedia = metadata,
                )
            }
            updateNowPlaying(metadata, positionMs)
        } else {
            mediaServicesRecovery.clear()
        }
        Logger.w { "IOSMusicPlayer: Media services lost; deferring Play until reset completes" }
    }

    private fun handleMediaServicesReset() {
        val playback = _playbackState.value
        val positionMs = _playbackPosition.value
        val metadata = playback.currentMedia
        val shouldPreserveTrack = metadata != null && playback.status in setOf(
            PlaybackStatus.PLAYING,
            PlaybackStatus.PAUSED,
            PlaybackStatus.BUFFERING,
        )
        val recoverableMetadata = metadata?.takeIf { shouldPreserveTrack }

        playJob?.cancel()
        playJob = null
        invalidatePreload()
        crossfadeController.cancel(currentPlayer, secondaryPlayer, userVolume)

        val shouldResumeAfterReset = if (recoverableMetadata != null) {
            mediaServicesRecovery.onReset(
                MediaServicesRecoverySnapshot(
                    mediaId = recoverableMetadata.id,
                    positionMs = positionMs,
                    wasPlaying = playback.status == PlaybackStatus.PLAYING,
                ),
            )
        } else {
            mediaServicesRecovery.clear()
            false
        }

        disposeAudioPipeline()
        createAudioPipeline()
        activePlayerItem = null
        lastNowPlayingUpdateMs = 0L
        audioSessionManager.configureAudioSession(activate = false)

        if (recoverableMetadata != null) {
            _playbackPosition.value = positionMs
            _playbackState.update { state ->
                state.copy(
                    status = PlaybackStatus.PAUSED,
                    currentPosition = positionMs,
                    currentMedia = recoverableMetadata,
                )
            }
            updateNowPlaying(recoverableMetadata, positionMs)
        } else {
            updateNowPlaying(null, 0L)
        }
        Logger.w { "IOSMusicPlayer: Media services reset; rebuilt audio pipeline" }

        if (shouldResumeAfterReset) {
            val decision = mediaServicesRecovery.beginResume()
            if (decision is MediaServicesResumeDecision.Start) {
                resumeAfterMediaServicesReset(decision)
            }
        }
    }

    private fun resumeAfterMediaServicesReset(decision: MediaServicesResumeDecision.Start) {
        val metadata = _playbackState.value.currentMedia
        if (metadata == null || metadata.id != decision.snapshot.mediaId) {
            mediaServicesRecovery.clear()
            updateState(PlaybackStatus.ERROR)
            return
        }

        updateState(PlaybackStatus.BUFFERING, metadata)
        updateNowPlaying(metadata, decision.snapshot.positionMs)
        playJob = scope.launch(Dispatchers.Main) {
            if (!audioSessionManager.configureAudioSession(activate = true)) {
                if (mediaServicesRecovery.resumeFailed(decision)) {
                    updateState(PlaybackStatus.ERROR, metadata)
                    updateNowPlaying(metadata, decision.snapshot.positionMs)
                }
                return@launch
            }

            val playerItem = createPlayerItem(metadata.id)
            if (!isActive || !mediaServicesRecovery.isCurrent(decision)) return@launch
            if (playerItem == null) {
                if (mediaServicesRecovery.resumeFailed(decision)) {
                    updateState(PlaybackStatus.ERROR, metadata)
                    updateNowPlaying(metadata, decision.snapshot.positionMs)
                }
                return@launch
            }

            activePlayerItem = playerItem
            currentPlayer.removeAllItems()
            currentPlayer.insertItem(playerItem, afterItem = null)
            currentPlayer.seekToTime(CMTimeMake(decision.snapshot.positionMs, 1000))
            if (!mediaServicesRecovery.resumeSucceeded(decision)) {
                currentPlayer.removeAllItems()
                activePlayerItem = null
                return@launch
            }

            startPlayerWithConfiguredSpeed(currentPlayer)
            _playbackPosition.value = decision.snapshot.positionMs
            _playbackState.update { state ->
                state.copy(
                    status = PlaybackStatus.PLAYING,
                    currentPosition = decision.snapshot.positionMs,
                    currentMedia = metadata,
                )
            }
            updateNowPlaying(metadata, decision.snapshot.positionMs)
            preloadNextTrack()
        }
    }

    // --- Helpers ---

    private fun toggleCurrentTrackFavorite() {
        val current = _playbackState.value.currentMedia ?: return
        val nextFavorite = !current.isFavorite
        scope.launch {
            try {
                favoritesRepository.saveSongToFavorites(
                    id = current.id,
                    title = current.title,
                    user = UserModel(username = current.artist, id = current.artistId),
                    songImgList = SongIconList(
                        songImageURL150px = current.lowResArtworkUrl.orEmpty(),
                        songImageURL480px = current.artworkUrl.orEmpty(),
                    ),
                    playlistName = "Favorites",
                    isFavorite = nextFavorite,
                )
            } catch (e: Exception) {
                Logger.e(e) { "IOSMusicPlayer: Failed toggling favorite from lock-screen likeCommand" }
            }
        }
    }

    private fun updateState(
        status: PlaybackStatus,
        currentMedia: MediaMetadata? = _playbackState.value.currentMedia,
    ) {
        if (currentMedia != null && currentMedia.id != _playbackState.value.currentMedia?.id) {
            _playbackPosition.value = 0L
        }
        _playbackState.update { state ->
            state.copy(
                status = status,
                currentMedia = currentMedia ?: state.currentMedia,
            )
        }
    }

    private fun updateNowPlaying(metadata: MediaMetadata?, positionMs: Long) {
        nowPlayingController.updateNowPlayingInfo(
            metadata = metadata,
            positionMs = positionMs,
            isPlaying = _playbackState.value.status == PlaybackStatus.PLAYING,
            playbackSpeed = _playbackSpeed.value,
        )
    }

    private fun toMediaMetadata(item: Item): MediaMetadata = MediaMetadata(
        id = item.id,
        title = item.title,
        artist = item.user,
        duration = item.duration.toLong() * 1000L,
        artworkUrl = item.songIconList.songImageURL480px,
        lowResArtworkUrl = item.songIconList.songImageURL150px,
        isFavorite = favoriteIdsSet.contains(item.id),
        isReposted = item.isReposted,
        repostCount = item.repostCount,
        favoriteCount = item.favoriteCount,
        commentCount = item.commentCount,
        playCount = item.playCount,
        artistId = item.userId,
        isDownloadable = item.isDownloadable,
    )

    private fun beginTransitionBackgroundTask(): Long {
        transitionBackgroundTaskGeneration += 1L
        if (transitionBackgroundTaskId == UIBackgroundTaskInvalid) {
            transitionBackgroundTaskId = UIApplication.sharedApplication.beginBackgroundTaskWithExpirationHandler {
                endTransitionBackgroundTask()
            }
        }
        return transitionBackgroundTaskGeneration
    }

    private fun endTransitionBackgroundTask(generation: Long? = null) {
        if (generation != null && generation != transitionBackgroundTaskGeneration) return
        if (transitionBackgroundTaskId == UIBackgroundTaskInvalid) return
        UIApplication.sharedApplication.endBackgroundTask(transitionBackgroundTaskId)
        transitionBackgroundTaskId = UIBackgroundTaskInvalid
    }

    private fun beginStallBackgroundTask() {
        if (stallBackgroundTaskId != UIBackgroundTaskInvalid) return
        stallBackgroundTaskId = UIApplication.sharedApplication.beginBackgroundTaskWithExpirationHandler {
            stallRecoveryJob?.cancel()
            stallRecoveryJob = null
            endStallBackgroundTask()
        }
    }

    private fun endStallBackgroundTask() {
        if (stallBackgroundTaskId == UIBackgroundTaskInvalid) return
        UIApplication.sharedApplication.endBackgroundTask(stallBackgroundTaskId)
        stallBackgroundTaskId = UIBackgroundTaskInvalid
    }

    companion object {
        private const val MIN_PLAYBACK_SPEED = 0.5f
        private const val MAX_PLAYBACK_SPEED = 2.0f
        private const val PRELOAD_REMOTE_MAX_AGE_SEC = 180.0
        private val DEFAULT_EQ_BANDS = listOf(0f, 0f, 0f, 0f, 0f)
    }
}

/**
 * Compares two bridged Objective-C [AVPlayerItem] instances using Objective-C
 * pointer/object equality (`==` -> `isEqual:`). Do NOT use Kotlin `===` on
 * properties returned from Objective-C getters such as `AVPlayer.currentItem`,
 * because Kotlin/Native may allocate a fresh wrapper object per getter call.
 */
internal fun isSamePlayerItem(a: AVPlayerItem?, b: AVPlayerItem?): Boolean =
    a != null && b != null && a == b

/**
 * Pure shuffle-order preservation helpers (tested directly in `iosTest`).
 */
internal fun adjustShuffleIndicesOnRemove(
    existingShuffled: List<Int>,
    removedIndex: Int,
): List<Int> = existingShuffled.mapNotNull { idx ->
    when {
        idx == removedIndex -> null
        idx > removedIndex -> idx - 1
        else -> idx
    }
}

internal fun adjustShuffleIndicesOnAdd(
    existingShuffled: List<Int>,
    oldSize: Int,
    newSize: Int,
): List<Int> {
    if (newSize <= oldSize) return existingShuffled
    val addedShuffled = (oldSize until newSize).shuffled()
    return if (existingShuffled.isEmpty()) {
        (0 until newSize).shuffled()
    } else {
        existingShuffled + addedShuffled
    }
}

internal fun adjustShuffleIndicesOnMove(
    existingShuffled: List<Int>,
    fromIndex: Int,
    toIndex: Int,
): List<Int> {
    if (fromIndex == toIndex) return existingShuffled
    return existingShuffled.map { idx ->
        when {
            idx == fromIndex -> toIndex
            idx in (fromIndex + 1)..toIndex -> idx - 1
            idx in toIndex until fromIndex -> idx + 1
            else -> idx
        }
    }
}
