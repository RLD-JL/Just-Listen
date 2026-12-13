@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
)

package com.rld.justlisten.media

import platform.Foundation.*
import platform.MediaPlayer.*
import platform.UIKit.UIImage
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * Encapsulates iOS `MPNowPlayingInfoCenter` metadata/artwork updates and
 * `MPRemoteCommandCenter` lock-screen / Control Center / CarPlay / AirPods controls.
 */
internal class IosNowPlayingController(
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onTogglePlayPause: () -> Unit,
    private val onNextTrack: () -> Unit,
    private val onPreviousTrack: () -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val onSkipBy: (Long) -> Unit,
    private val onChangePlaybackRate: (Float) -> Unit,
    private val onChangeShuffleMode: (Boolean) -> Unit,
    private val onChangeRepeatMode: (RepeatMode) -> Unit,
    private val onToggleLike: () -> Unit,
) {
    private val artworkCache = mutableMapOf<String, UIImage>()
    private var lastLoadedArtworkUrl: String? = null
    private var lastLoadedArtwork: UIImage? = null

    fun setupRemoteCommands() {
        val commandCenter = MPRemoteCommandCenter.sharedCommandCenter()

        commandCenter.playCommand.enabled = true
        commandCenter.playCommand.addTargetWithHandler { _ ->
            onPlay()
            MPRemoteCommandHandlerStatusSuccess
        }

        commandCenter.pauseCommand.enabled = true
        commandCenter.pauseCommand.addTargetWithHandler { _ ->
            onPause()
            MPRemoteCommandHandlerStatusSuccess
        }

        commandCenter.togglePlayPauseCommand.enabled = true
        commandCenter.togglePlayPauseCommand.addTargetWithHandler { _ ->
            onTogglePlayPause()
            MPRemoteCommandHandlerStatusSuccess
        }

        commandCenter.nextTrackCommand.enabled = true
        commandCenter.nextTrackCommand.addTargetWithHandler { _ ->
            onNextTrack()
            MPRemoteCommandHandlerStatusSuccess
        }

        commandCenter.previousTrackCommand.enabled = true
        commandCenter.previousTrackCommand.addTargetWithHandler { _ ->
            onPreviousTrack()
            MPRemoteCommandHandlerStatusSuccess
        }

        commandCenter.changePlaybackPositionCommand.enabled = true
        commandCenter.changePlaybackPositionCommand.addTargetWithHandler { event ->
            val posEvent = event as? MPChangePlaybackPositionCommandEvent
            if (posEvent != null) {
                onSeekTo((posEvent.positionTime * 1000.0).toLong().coerceAtLeast(0L))
                MPRemoteCommandHandlerStatusSuccess
            } else {
                MPRemoteCommandHandlerStatusCommandFailed
            }
        }

        commandCenter.skipForwardCommand.enabled = true
        commandCenter.skipForwardCommand.setPreferredIntervals(listOf(NSNumber(double = DEFAULT_SKIP_INTERVAL_SEC)))
        commandCenter.skipForwardCommand.addTargetWithHandler { event ->
            val skipEvent = event as? MPSkipIntervalCommandEvent
            val intervalSec = skipEvent?.interval() ?: DEFAULT_SKIP_INTERVAL_SEC
            onSkipBy((intervalSec * 1000.0).toLong())
            MPRemoteCommandHandlerStatusSuccess
        }

        commandCenter.skipBackwardCommand.enabled = true
        commandCenter.skipBackwardCommand.setPreferredIntervals(listOf(NSNumber(double = DEFAULT_SKIP_INTERVAL_SEC)))
        commandCenter.skipBackwardCommand.addTargetWithHandler { event ->
            val skipEvent = event as? MPSkipIntervalCommandEvent
            val intervalSec = skipEvent?.interval() ?: DEFAULT_SKIP_INTERVAL_SEC
            onSkipBy(-(intervalSec * 1000.0).toLong())
            MPRemoteCommandHandlerStatusSuccess
        }

        commandCenter.changePlaybackRateCommand.enabled = true
        commandCenter.changePlaybackRateCommand.setSupportedPlaybackRates(
            SUPPORTED_PLAYBACK_RATES.map { NSNumber(double = it) },
        )
        commandCenter.changePlaybackRateCommand.addTargetWithHandler { event ->
            val rateEvent = event as? MPChangePlaybackRateCommandEvent
            if (rateEvent != null) {
                onChangePlaybackRate(rateEvent.playbackRate())
                MPRemoteCommandHandlerStatusSuccess
            } else {
                MPRemoteCommandHandlerStatusCommandFailed
            }
        }

        commandCenter.changeShuffleModeCommand.enabled = true
        commandCenter.changeShuffleModeCommand.setCurrentShuffleType(MPShuffleType.MPShuffleTypeOff)
        commandCenter.changeShuffleModeCommand.addTargetWithHandler { event ->
            val shuffleEvent = event as? MPChangeShuffleModeCommandEvent
            if (shuffleEvent != null) {
                val enabled = shuffleEvent.shuffleType() != MPShuffleType.MPShuffleTypeOff
                onChangeShuffleMode(enabled)
                MPRemoteCommandHandlerStatusSuccess
            } else {
                MPRemoteCommandHandlerStatusCommandFailed
            }
        }

        commandCenter.changeRepeatModeCommand.enabled = true
        commandCenter.changeRepeatModeCommand.setCurrentRepeatType(MPRepeatType.MPRepeatTypeOff)
        commandCenter.changeRepeatModeCommand.addTargetWithHandler { event ->
            val repeatEvent = event as? MPChangeRepeatModeCommandEvent
            if (repeatEvent != null) {
                val mode = when (repeatEvent.repeatType()) {
                    MPRepeatType.MPRepeatTypeOne -> RepeatMode.ONE
                    MPRepeatType.MPRepeatTypeAll -> RepeatMode.ALL
                    else -> RepeatMode.NONE
                }
                onChangeRepeatMode(mode)
                MPRemoteCommandHandlerStatusSuccess
            } else {
                MPRemoteCommandHandlerStatusCommandFailed
            }
        }

        commandCenter.likeCommand.enabled = true
        commandCenter.likeCommand.localizedTitle = "Favorite"
        commandCenter.likeCommand.setActive(false)
        commandCenter.likeCommand.addTargetWithHandler { _ ->
            onToggleLike()
            MPRemoteCommandHandlerStatusSuccess
        }
    }

    fun updateCommandStates(
        isShuffleEnabled: Boolean,
        repeatMode: RepeatMode,
        isFavorite: Boolean,
    ) {
        val commandCenter = MPRemoteCommandCenter.sharedCommandCenter()
        commandCenter.changeShuffleModeCommand.setCurrentShuffleType(
            if (isShuffleEnabled) MPShuffleType.MPShuffleTypeItems else MPShuffleType.MPShuffleTypeOff,
        )
        commandCenter.changeRepeatModeCommand.setCurrentRepeatType(
            when (repeatMode) {
                RepeatMode.NONE -> MPRepeatType.MPRepeatTypeOff
                RepeatMode.ONE -> MPRepeatType.MPRepeatTypeOne
                RepeatMode.ALL -> MPRepeatType.MPRepeatTypeAll
            },
        )
        commandCenter.likeCommand.setActive(isFavorite)
    }

    fun updateNowPlayingInfo(
        metadata: MediaMetadata?,
        positionMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
    ) {
        val nowPlayingInfoCenter = MPNowPlayingInfoCenter.defaultCenter()
        if (metadata == null) {
            nowPlayingInfoCenter.nowPlayingInfo = null
            lastLoadedArtworkUrl = null
            lastLoadedArtwork = null
            MPRemoteCommandCenter.sharedCommandCenter().likeCommand.setActive(false)
            return
        }

        MPRemoteCommandCenter.sharedCommandCenter().likeCommand.setActive(metadata.isFavorite)

        val artworkUrl = metadata.artworkUrl
        val effectiveRate = if (isPlaying) playbackSpeed.toDouble() else 0.0

        val cachedImage = if (!artworkUrl.isNullOrEmpty()) artworkCache[artworkUrl] else null
        if (cachedImage != null) {
            lastLoadedArtworkUrl = artworkUrl
            lastLoadedArtwork = cachedImage
        } else if (!artworkUrl.isNullOrEmpty() && artworkUrl != lastLoadedArtworkUrl) {
            lastLoadedArtworkUrl = artworkUrl
            lastLoadedArtwork = null

            val nsUrl = NSURL.URLWithString(artworkUrl)
            if (nsUrl != null) {
                val task = NSURLSession.sharedSession.dataTaskWithURL(nsUrl) { data, response, error ->
                    val statusCode = (response as? NSHTTPURLResponse)?.statusCode ?: 200L
                    if (error == null && data != null && statusCode in 200L..299L) {
                        val uiImage = UIImage.imageWithData(data)
                        if (uiImage != null) {
                            dispatch_async(dispatch_get_main_queue()) {
                                if (lastLoadedArtworkUrl == artworkUrl) {
                                    if (artworkCache.size >= MAX_ARTWORK_CACHE_ENTRIES) {
                                        artworkCache.keys.firstOrNull()?.let { artworkCache.remove(it) }
                                    }
                                    artworkCache[artworkUrl] = uiImage
                                    lastLoadedArtwork = uiImage
                                    updateNowPlayingInfo(metadata, positionMs, isPlaying, playbackSpeed)
                                }
                            }
                        }
                    }
                }
                task.resume()
            }
        }

        val info = mutableMapOf<Any?, Any?>().apply {
            put(MPMediaItemPropertyTitle, metadata.title)
            put(MPMediaItemPropertyArtist, metadata.artist)
            put(MPMediaItemPropertyPlaybackDuration, metadata.duration / 1000.0)
            put(MPNowPlayingInfoPropertyElapsedPlaybackTime, positionMs / 1000.0)
            put(MPNowPlayingInfoPropertyPlaybackRate, effectiveRate)
            put(MPNowPlayingInfoPropertyDefaultPlaybackRate, playbackSpeed.toDouble())

            val loadedArt = lastLoadedArtwork
            if (loadedArt != null) {
                val artwork = MPMediaItemArtwork(loadedArt.size) { _ -> loadedArt }
                put(MPMediaItemPropertyArtwork, artwork)
            }
        }

        nowPlayingInfoCenter.nowPlayingInfo = info as Map<Any?, *>?
    }

    fun release() {
        val commandCenter = MPRemoteCommandCenter.sharedCommandCenter()
        val commands = listOf(
            commandCenter.playCommand,
            commandCenter.pauseCommand,
            commandCenter.togglePlayPauseCommand,
            commandCenter.nextTrackCommand,
            commandCenter.previousTrackCommand,
            commandCenter.changePlaybackPositionCommand,
            commandCenter.skipForwardCommand,
            commandCenter.skipBackwardCommand,
            commandCenter.changePlaybackRateCommand,
            commandCenter.changeShuffleModeCommand,
            commandCenter.changeRepeatModeCommand,
            commandCenter.likeCommand,
        )
        commands.forEach { cmd ->
            cmd.enabled = false
            cmd.removeTarget(null)
        }
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
        artworkCache.clear()
        lastLoadedArtworkUrl = null
        lastLoadedArtwork = null
    }

    companion object {
        private const val DEFAULT_SKIP_INTERVAL_SEC = 15.0
        private const val MAX_ARTWORK_CACHE_ENTRIES = 15
        private val SUPPORTED_PLAYBACK_RATES = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 2.0)
    }
}
