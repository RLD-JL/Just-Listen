package com.rld.justlisten.media.exoplayer

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.rld.justlisten.viewmodel.interfaces.Item
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class MusicServiceConnection(
    val musicSource: MusicSource,
    private val musicPreloader: Lazy<MusicPreloader>,
    private val context: Context
) {

    private val _isConnected: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isConnected = _isConnected.asStateFlow()

    private val _networkError: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val networkError = _networkError.asStateFlow()

    private val _playbackState: MutableStateFlow<Int> = MutableStateFlow(Player.STATE_IDLE)
    val playbackState = _playbackState.asStateFlow()

    private val _playWhenReady: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val playWhenReady = _playWhenReady.asStateFlow()

    private val _shuffleModeEnabled: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val shuffleModeEnabled = _shuffleModeEnabled.asStateFlow()

    private val _repeatMode: MutableStateFlow<Int> = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode = _repeatMode.asStateFlow()

    private val _playbackSpeed: MutableStateFlow<Float> = MutableStateFlow(1.0f)
    val playbackSpeed = _playbackSpeed.asStateFlow()

    val sliderClicked: MutableStateFlow<Boolean> = MutableStateFlow(false)

    private val _currentPlayingSong: MutableStateFlow<MediaItem?> = MutableStateFlow(null)
    val currentPlayingSong = _currentPlayingSong.asStateFlow()

    private val _currentPlaylist: MutableStateFlow<List<MediaItem>> = MutableStateFlow(emptyList())
    val currentPlaylist = _currentPlaylist.asStateFlow()

    var mediaController: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val playerListener = PlayerListener()

    @Synchronized
    fun ensureConnected() {
        if (controllerFuture != null) return
        val sessionToken = SessionToken(context, ComponentName(context, MusicService::class.java))
        val future = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val controller = future.get()
                mediaController = controller
                controller.addListener(playerListener)
                syncFromController(controller)
                _isConnected.value = true
            } catch (e: Exception) {
                if (controllerFuture === future) controllerFuture = null
                _networkError.value = true
            }
        }, MoreExecutors.directExecutor())
    }

    private fun syncFromController(controller: MediaController) {
        _playbackState.value = controller.playbackState
        _playWhenReady.value = controller.playWhenReady
        _shuffleModeEnabled.value = controller.shuffleModeEnabled
        _repeatMode.value = controller.repeatMode
        _playbackSpeed.value = controller.playbackParameters.speed
        _currentPlayingSong.value = controller.currentMediaItem
        val list = ArrayList<MediaItem>(controller.mediaItemCount)
        for (i in 0 until controller.mediaItemCount) {
            list.add(controller.getMediaItemAt(i))
        }
        _currentPlaylist.value = list
    }

    suspend fun awaitController(): MediaController {
        ensureConnected()
        mediaController?.let { return it }
        val future = controllerFuture ?: error("Media controller connection failed")
        return suspendCancellableCoroutine { continuation ->
            future.addListener({
                try {
                    val controller = future.get()
                    if (continuation.isActive) continuation.resume(controller)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }, MoreExecutors.directExecutor())
        }
    }

    fun updatePlaylist(list: List<Item>, startIndex: Int = 0) {
        musicSource.playlist = list
        musicSource.fetchMediaData()
        mediaController?.setMediaItems(musicSource.songs, startIndex, 0L)
        mediaController?.prepare()
    }

    private inner class PlayerListener : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            _playbackState.value = state
            if (state == Player.STATE_READY) {
                _networkError.value = false
            }
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            val controller = mediaController ?: return
            val list = ArrayList<MediaItem>(controller.mediaItemCount)
            for (i in 0 until controller.mediaItemCount) {
                list.add(controller.getMediaItemAt(i))
            }
            _currentPlaylist.value = list
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            _playWhenReady.value = playWhenReady
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _shuffleModeEnabled.value = shuffleModeEnabled
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _repeatMode.value = repeatMode
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            _playbackSpeed.value = playbackParameters.speed
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            _currentPlayingSong.value = mediaItem
            mediaItem?.let {
                preloadNextSong()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            _networkError.value = true
        }
    }

    private fun preloadNextSong() {
        val controller = mediaController ?: return
        val nextIndex = controller.nextMediaItemIndex
        if (nextIndex != C.INDEX_UNSET && nextIndex < controller.mediaItemCount) {
            val nextSong = controller.getMediaItemAt(nextIndex)
            musicPreloader.value.preloadSong(nextSong.mediaId)
        }
    }

    fun release() {
        mediaController?.removeListener(playerListener)
        controllerFuture?.let {
            MediaController.releaseFuture(it)
        }
        controllerFuture = null
        mediaController = null
        _isConnected.value = false
    }
}
