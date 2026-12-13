@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.rld.justlisten.ui.utils

import com.rld.justlisten.media.IOSMusicPlayer
import com.rld.justlisten.media.MusicPlayer
import kotlinx.coroutines.*
import org.koin.mp.KoinPlatform
import platform.Foundation.NSUserDefaults
import platform.UIKit.*
import platform.darwin.*

class IosSleepTimerService : SleepTimerService {
    private val defaults = NSUserDefaults.standardUserDefaults
    private var deadlineMs: Long = 0L
    private var endOfTrackActive: Boolean = false
    private var fadeOutOption: Boolean = true
    private var sleepJob: Job? = null
    private var nativeTimer: dispatch_source_t = null
    private var backgroundTaskId: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val musicPlayer: MusicPlayer by lazy {
        KoinPlatform.getKoin().get()
    }

    init {
        restorePersistedTimer()
    }

    override fun getRemainingTimeMs(): Long {
        if (endOfTrackActive || deadlineMs <= 0L) return 0L
        return (deadlineMs - getCurrentTimeMs()).coerceAtLeast(0L)
    }

    override fun setTimer(minutes: Int, fadeOut: Boolean) {
        require(minutes > 0) { "Sleep timer duration must be positive" }
        cancelTimer()
        fadeOutOption = fadeOut
        endOfTrackActive = false

        val delayMs = minutes.toLong() * MILLIS_PER_MINUTE
        deadlineMs = getCurrentTimeMs() + delayMs
        persistState()
        scheduleWallTimeTimer(delayMs)
    }

    override fun extendTimer(minutes: Int) {
        require(minutes > 0) { "Sleep timer extension must be positive" }
        endOfTrackActive = false
        val now = getCurrentTimeMs()
        deadlineMs = maxOf(deadlineMs, now) + minutes.toLong() * MILLIS_PER_MINUTE
        val newDelayMs = (deadlineMs - now).coerceAtLeast(0L)

        nativeTimer?.let { dispatch_source_cancel(it) }
        nativeTimer = null
        persistState()
        scheduleWallTimeTimer(newDelayMs)
    }

    override fun startEndOfTrackTimer() {
        cancelTimer()
        endOfTrackActive = true
        deadlineMs = 0L
        persistState()
    }

    override fun isEndOfTrackActive(): Boolean = endOfTrackActive

    override fun cancelTimer() {
        nativeTimer?.let { dispatch_source_cancel(it) }
        nativeTimer = null
        sleepJob?.cancel()
        sleepJob = null
        deadlineMs = 0L
        endOfTrackActive = false
        clearPersistedState()
        endBackgroundTask()
    }

    private fun restorePersistedTimer() {
        val persistedEndOfTrack = defaults.boolForKey(KEY_END_OF_TRACK)
        if (persistedEndOfTrack) {
            endOfTrackActive = true
            deadlineMs = 0L
            return
        }

        val persistedDeadline = defaults.integerForKey(KEY_DEADLINE_MS)
        if (persistedDeadline <= 0L) return

        val remainingMs = persistedDeadline - getCurrentTimeMs()
        if (remainingMs > 0L) {
            deadlineMs = persistedDeadline
            fadeOutOption = if (defaults.objectForKey(KEY_FADE_OUT) != null) {
                defaults.boolForKey(KEY_FADE_OUT)
            } else {
                true
            }
            scheduleWallTimeTimer(remainingMs)
        } else {
            clearPersistedState()
        }
    }

    private fun persistState() {
        defaults.setInteger(deadlineMs, forKey = KEY_DEADLINE_MS)
        defaults.setBool(fadeOutOption, forKey = KEY_FADE_OUT)
        defaults.setBool(endOfTrackActive, forKey = KEY_END_OF_TRACK)
    }

    private fun clearPersistedState() {
        defaults.removeObjectForKey(KEY_DEADLINE_MS)
        defaults.removeObjectForKey(KEY_FADE_OUT)
        defaults.removeObjectForKey(KEY_END_OF_TRACK)
    }

    private fun startBackgroundTask() {
        if (backgroundTaskId == UIBackgroundTaskInvalid) {
            backgroundTaskId = UIApplication.sharedApplication.beginBackgroundTaskWithExpirationHandler {
                endBackgroundTask()
            }
        }
    }

    private fun endBackgroundTask() {
        if (backgroundTaskId != UIBackgroundTaskInvalid) {
            UIApplication.sharedApplication.endBackgroundTask(backgroundTaskId)
            backgroundTaskId = UIBackgroundTaskInvalid
        }
    }

    /**
     * Uses `dispatch_walltime` instead of `dispatch_time` so the deadline advances
     * accurately while the device is locked or asleep.
     */
    private fun scheduleWallTimeTimer(delayMs: Long) {
        val queue = dispatch_get_main_queue()
        val timer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0uL, 0uL, queue)
        nativeTimer = timer

        val deltaNanos = delayMs.coerceAtLeast(0L) * 1_000_000L
        val wallTime = dispatch_walltime(null, deltaNanos)
        dispatch_source_set_timer(timer, wallTime, DISPATCH_TIME_FOREVER, 0uL)

        dispatch_source_set_event_handler(timer) {
            executeSleepActions()
        }
        dispatch_resume(timer)
    }

    private fun executeSleepActions() {
        startBackgroundTask()
        sleepJob = scope.launch {
            try {
                val iosPlayer = musicPlayer as? IOSMusicPlayer
                val fadePlan = if (fadeOutOption && iosPlayer != null) {
                    createSleepTimerFadePlan(iosPlayer.volume)
                } else {
                    null
                }
                if (fadePlan != null && iosPlayer != null) {
                    val delayStepMs = 1500L // 15 seconds total fade out
                    fadePlan.rampDownVolumes.forEachIndexed { index, volume ->
                        iosPlayer.volume = volume
                        if (index < fadePlan.rampDownVolumes.lastIndex) {
                            delay(delayStepMs)
                        }
                    }
                }

                musicPlayer.pause()

                // Restore the exact pre-fade level while playback is paused.
                if (fadePlan != null && iosPlayer != null) {
                    iosPlayer.volume = fadePlan.restoreVolume
                }
            } finally {
                cancelTimer()
                endBackgroundTask()
            }
        }
    }

    private companion object {
        const val MILLIS_PER_MINUTE = 60_000L
        const val KEY_DEADLINE_MS = "justlisten_sleep_timer_deadline_ms"
        const val KEY_FADE_OUT = "justlisten_sleep_timer_fade_out"
        const val KEY_END_OF_TRACK = "justlisten_sleep_timer_end_of_track"
    }
}
