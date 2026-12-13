@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
)

package com.rld.justlisten.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.AVFoundation.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Manages dual-`AVQueuePlayer` crossfading on iOS.
 *
 * - Guards against `RepeatMode.ONE` and End-of-Track sleep timers.
 * - Reuses preloaded secondary player items when available without overwriting
 *   `activePlayerItem` before the transition actually completes.
 * - Applies constant-power equal-sum volume curves for Smooth Blend, Radio Segue,
 *   and Compressed styles.
 */
internal class IosCrossfadeController(
    private val scope: CoroutineScope,
) {
    var isCrossfading: Boolean = false
        private set

    private var crossfadeJob: Job? = null

    fun shouldTriggerCrossfade(
        isCrossfadeEnabled: Boolean,
        repeatMode: RepeatMode,
        isEndOfTrackSleepTimerActive: Boolean,
        status: PlaybackStatus,
        durationSec: Double,
        currentSec: Double,
        crossfadeDurationSeconds: Double,
        crossfadeStyle: String,
    ): Boolean {
        if (!isCrossfadeEnabled || isCrossfading) return false
        if (repeatMode == RepeatMode.ONE) return false
        if (isEndOfTrackSleepTimerActive) return false
        if (status != PlaybackStatus.PLAYING) return false
        if (durationSec.isNaN() || currentSec.isNaN() || durationSec <= 0.0) return false
        if (crossfadeDurationSeconds <= 0.0) return false

        val remainingSec = durationSec - currentSec
        val triggerSec = if (crossfadeStyle == STYLE_RADIO_SEGUE) {
            crossfadeDurationSeconds * 1.5
        } else {
            crossfadeDurationSeconds
        }
        return remainingSec <= triggerSec
    }

    fun startCrossfade(
        primary: AVQueuePlayer,
        secondary: AVQueuePlayer,
        nextIndex: Int,
        nextMetadata: MediaMetadata,
        durationSeconds: Double,
        style: String,
        getUserVolume: () -> Float,
        getCurrentMediaId: () -> String?,
        consumePreloadedSecondaryItem: (String) -> AVPlayerItem?,
        createSecondaryItem: suspend (String) -> AVPlayerItem?,
        startSecondaryPlayback: (AVQueuePlayer) -> Unit,
        onCrossfadeCompleted: (
            nextIndex: Int,
            nextMetadata: MediaMetadata,
            newActiveItem: AVPlayerItem,
            newCurrentPlayer: AVQueuePlayer,
            newSecondaryPlayer: AVQueuePlayer,
        ) -> Unit,
    ) {
        if (isCrossfading) return
        isCrossfading = true

        crossfadeJob = scope.launch(Dispatchers.Main) {
            try {
                val nextItem = consumePreloadedSecondaryItem(nextMetadata.id)
                    ?: createSecondaryItem(nextMetadata.id)

                if (nextItem == null) {
                    isCrossfading = false
                    return@launch
                }

                // Do NOT overwrite activePlayerItem yet: primary is still the active track
                // until the fade finishes cleanly.
                primary.removeItem(nextItem)
                secondary.removeAllItems()
                secondary.insertItem(nextItem, afterItem = null)
                secondary.volume = 0f

                val intervalMs = STEP_INTERVAL_MS
                val durationMs = (durationSeconds * 1000.0).toLong().coerceAtLeast(intervalMs)
                val totalDurationMs = if (style == STYLE_RADIO_SEGUE) {
                    (durationMs * 1.5).toLong()
                } else {
                    durationMs
                }
                val totalSteps = (totalDurationMs / intervalMs).coerceAtLeast(1L)
                val baseSteps = (durationMs / intervalMs).coerceAtLeast(1L)
                val halfSteps = if (style == STYLE_RADIO_SEGUE) baseSteps / 2L else totalSteps / 2L
                var secondaryStarted = false

                if (style == STYLE_SMOOTH_BLEND || (style != STYLE_RADIO_SEGUE && style != STYLE_COMPRESSED)) {
                    startSecondaryPlayback(secondary)
                    secondaryStarted = true
                }

                val initialActiveSongId = getCurrentMediaId()

                for (step in 1L..totalSteps) {
                    if (getCurrentMediaId() != initialActiveSongId) {
                        restoreAfterAbort(primary, secondary, getUserVolume())
                        return@launch
                    }

                    val userVol = getUserVolume()
                    var primaryVol = userVol
                    var secondaryVol = 0f

                    when (style) {
                        STYLE_RADIO_SEGUE -> {
                            primaryVol = if (step > baseSteps) {
                                val denom = (totalSteps - baseSteps).coerceAtLeast(1L).toFloat()
                                val progressPrimary = (step - baseSteps).toFloat() / denom
                                userVol * cos(progressPrimary * (PI.toFloat() / 2f))
                            } else {
                                userVol
                            }

                            secondaryVol = if (step > halfSteps) {
                                if (!secondaryStarted) {
                                    startSecondaryPlayback(secondary)
                                    secondaryStarted = true
                                }
                                if (step <= baseSteps) {
                                    val denom = (baseSteps - halfSteps).coerceAtLeast(1L).toFloat()
                                    val progressSecondary = (step - halfSteps).toFloat() / denom
                                    userVol * sin(progressSecondary * (PI.toFloat() / 2f))
                                } else {
                                    userVol
                                }
                            } else {
                                0f
                            }
                        }
                        STYLE_COMPRESSED -> {
                            if (step > halfSteps) {
                                if (!secondaryStarted) {
                                    startSecondaryPlayback(secondary)
                                    secondaryStarted = true
                                }
                                val denom = (totalSteps - halfSteps).coerceAtLeast(1L).toFloat()
                                val progress = (step - halfSteps).toFloat() / denom
                                val angle = progress * (PI.toFloat() / 2f)
                                primaryVol = userVol * cos(angle)
                                secondaryVol = userVol * sin(angle)
                            } else {
                                primaryVol = userVol
                                secondaryVol = 0f
                            }
                        }
                        else -> {
                            val progress = step.toFloat() / totalSteps.toFloat()
                            val angle = progress * (PI.toFloat() / 2f)
                            primaryVol = userVol * cos(angle)
                            secondaryVol = userVol * sin(angle)
                        }
                    }

                    val sumVol = primaryVol + secondaryVol
                    if (sumVol > userVol && userVol > 0f) {
                        primaryVol = (primaryVol * userVol) / sumVol
                        secondaryVol = (secondaryVol * userVol) / sumVol
                    }

                    primary.volume = primaryVol
                    secondary.volume = secondaryVol

                    delay(intervalMs)
                }

                // Transition completed cleanly: finalize players & hand control to secondary.
                val finalVol = getUserVolume()
                primary.pause()
                primary.removeAllItems()
                primary.volume = finalVol
                secondary.volume = finalVol
                if (!secondaryStarted) {
                    startSecondaryPlayback(secondary)
                }

                isCrossfading = false
                onCrossfadeCompleted(nextIndex, nextMetadata, nextItem, secondary, primary)
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (isCrossfading) {
                    isCrossfading = false
                }
                crossfadeJob = null
            }
        }
    }

    fun cancel(
        currentPlayer: AVQueuePlayer,
        secondaryPlayer: AVQueuePlayer,
        userVolume: Float,
        pauseActivePlayer: Boolean = false,
    ) {
        crossfadeJob?.cancel()
        crossfadeJob = null

        if (isCrossfading) {
            currentPlayer.volume = userVolume
            secondaryPlayer.volume = userVolume
            secondaryPlayer.pause()
            secondaryPlayer.removeAllItems()
            if (pauseActivePlayer) {
                currentPlayer.pause()
            }
            isCrossfading = false
        }
    }

    private fun restoreAfterAbort(
        primary: AVQueuePlayer,
        secondary: AVQueuePlayer,
        userVolume: Float,
    ) {
        primary.volume = userVolume
        secondary.volume = userVolume
        secondary.pause()
        secondary.removeAllItems()
        isCrossfading = false
    }

    companion object {
        private const val STEP_INTERVAL_MS = 100L
        const val STYLE_SMOOTH_BLEND = "Smooth Blend"
        const val STYLE_RADIO_SEGUE = "Radio Segue"
        const val STYLE_COMPRESSED = "Compressed"
    }
}
