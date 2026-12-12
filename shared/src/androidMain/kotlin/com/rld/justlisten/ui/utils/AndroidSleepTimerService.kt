package com.rld.justlisten.ui.utils

import android.content.Context
import androidx.media3.common.Player
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import co.touchlab.kermit.Logger
import com.rld.justlisten.media.exoplayer.MusicServiceConnection
import com.rld.justlisten.workers.SleepWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class AndroidSleepTimerService(
    private val context: Context,
    private val musicServiceConnection: MusicServiceConnection,
) : SleepTimerService {

    private val workManager by lazy { WorkManager.getInstance(context) }
    private val sharedPrefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var countdownJob: Job? = null
    private var endOfTrackJob: Job? = null

    init {
        restorePersistedTimer()
    }

    private fun restorePersistedTimer() {
        val endOfTrack = sharedPrefs.getBoolean(KEY_END_OF_TRACK, false)
        if (endOfTrack) {
            startEndOfTrackObserver()
            return
        }

        val endTimeMs = sharedPrefs.getLong(KEY_END_TIME_MS, 0L)
        if (endTimeMs > 0L) {
            val remainingMs = endTimeMs - System.currentTimeMillis()
            if (remainingMs > 0L) {
                val fadeOut = sharedPrefs.getBoolean(KEY_FADE_OUT, true)
                startCountdownJob(endTimeMs, fadeOut)
                scheduleSleepWorkerMs(remainingMs)
            } else {
                sharedPrefs.edit().putLong(KEY_END_TIME_MS, 0L).apply()
            }
        }
    }

    override fun getRemainingTimeMs(): Long {
        if (isEndOfTrackActive()) return 0L
        val endTimeMs = sharedPrefs.getLong(KEY_END_TIME_MS, 0L)
        val now = System.currentTimeMillis()
        return if (endTimeMs > now) endTimeMs - now else 0L
    }

    override fun setTimer(minutes: Int, fadeOut: Boolean) {
        if (minutes <= 0) return
        val delayMs = minutes.toLong() * MILLIS_PER_MINUTE
        val endTimeMs = System.currentTimeMillis() + delayMs

        endOfTrackJob?.cancel()
        endOfTrackJob = null

        sharedPrefs.edit()
            .putLong(KEY_END_TIME_MS, endTimeMs)
            .putBoolean(KEY_FADE_OUT, fadeOut)
            .putInt(KEY_DURATION_MINS, minutes)
            .putBoolean(KEY_END_OF_TRACK, false)
            .apply()

        startCountdownJob(endTimeMs, fadeOut)
        scheduleSleepWorkerMs(delayMs)
    }

    override fun extendTimer(minutes: Int) {
        if (minutes <= 0) return
        val now = System.currentTimeMillis()
        val currentEndTimeMs = sharedPrefs.getLong(KEY_END_TIME_MS, 0L)
        val baseTimeMs = if (currentEndTimeMs > now) currentEndTimeMs else now
        val newEndTimeMs = baseTimeMs + minutes.toLong() * MILLIS_PER_MINUTE
        val remainingMs = (newEndTimeMs - now).coerceAtLeast(1_000L)
        val fadeOut = sharedPrefs.getBoolean(KEY_FADE_OUT, true)

        endOfTrackJob?.cancel()
        endOfTrackJob = null

        sharedPrefs.edit()
            .putLong(KEY_END_TIME_MS, newEndTimeMs)
            .putBoolean(KEY_END_OF_TRACK, false)
            .apply()

        startCountdownJob(newEndTimeMs, fadeOut)
        scheduleSleepWorkerMs(remainingMs)
    }

    override fun startEndOfTrackTimer() {
        countdownJob?.cancel()
        countdownJob = null
        workManager.cancelUniqueWork(WORK_NAME)

        sharedPrefs.edit()
            .putLong(KEY_END_TIME_MS, 0L)
            .putBoolean(KEY_END_OF_TRACK, true)
            .apply()

        startEndOfTrackObserver()
    }

    override fun isEndOfTrackActive(): Boolean {
        return sharedPrefs.getBoolean(KEY_END_OF_TRACK, false)
    }

    override fun cancelTimer() {
        countdownJob?.cancel()
        countdownJob = null
        endOfTrackJob?.cancel()
        endOfTrackJob = null
        workManager.cancelUniqueWork(WORK_NAME)
        sharedPrefs.edit()
            .putLong(KEY_END_TIME_MS, 0L)
            .putBoolean(KEY_END_OF_TRACK, false)
            .apply()
    }

    private fun startCountdownJob(expectedEndTimeMs: Long, fadeOut: Boolean) {
        countdownJob?.cancel()
        countdownJob = scope.launch {
            val fadeLeadMs = if (fadeOut) FADE_DURATION_MS else 0L
            while (true) {
                val remainingMs = expectedEndTimeMs - System.currentTimeMillis()
                val waitMs = remainingMs - fadeLeadMs
                if (waitMs <= 0L) break
                // Sleep in bounded slices so system clock drift or Doze wakeups stay accurate
                delay(minOf(waitMs, 30_000L))
            }

            // Confirm this deadline is still the active timer (was not cancelled or extended)
            if (sharedPrefs.getLong(KEY_END_TIME_MS, 0L) != expectedEndTimeMs) {
                return@launch
            }

            // Cancel WorkManager fallback so SleepWorker does not fire redundantly
            workManager.cancelUniqueWork(WORK_NAME)
            sharedPrefs.edit().putLong(KEY_END_TIME_MS, 0L).apply()

            executeSleepFadeAndPause(musicServiceConnection, fadeOut)
        }
    }

    private fun startEndOfTrackObserver() {
        endOfTrackJob?.cancel()
        endOfTrackJob = scope.launch {
            var trackedMediaId: String? =
                musicServiceConnection.currentPlayingSong.value?.mediaId
                    ?: musicServiceConnection.mediaController?.currentMediaItem?.mediaId

            fun completeEndOfTrack(seekToStart: Boolean) {
                sharedPrefs.edit().putBoolean(KEY_END_OF_TRACK, false).apply()
                val controller = musicServiceConnection.mediaController
                controller?.pause()
                if (seekToStart) {
                    controller?.seekTo(0L)
                }
                endOfTrackJob?.cancel()
                endOfTrackJob = null
            }

            launch {
                musicServiceConnection.currentPlayingSong.collect { mediaItem ->
                    val newId = mediaItem?.mediaId ?: return@collect
                    if (trackedMediaId == null) {
                        trackedMediaId = newId
                    } else if (newId != trackedMediaId) {
                        Logger.d { "AndroidSleepTimerService: End of track reached ($trackedMediaId -> $newId); pausing" }
                        completeEndOfTrack(seekToStart = true)
                    }
                }
            }

            launch {
                musicServiceConnection.playbackState.collect { state ->
                    if (state == Player.STATE_ENDED && sharedPrefs.getBoolean(KEY_END_OF_TRACK, false)) {
                        Logger.d { "AndroidSleepTimerService: Playback reached STATE_ENDED; completing end-of-track timer" }
                        completeEndOfTrack(seekToStart = false)
                    }
                }
            }
        }
    }

    private fun scheduleSleepWorkerMs(delayMs: Long) {
        val safeDelayMs = delayMs.coerceAtLeast(1_000L)
        val workRequest = OneTimeWorkRequestBuilder<SleepWorker>()
            .setInitialDelay(safeDelayMs, TimeUnit.MILLISECONDS)
            .build()
        workManager.beginUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            workRequest,
        ).enqueue()
    }

    companion object {
        internal const val PREFS_NAME = "sleep_timer_prefs"
        internal const val KEY_END_TIME_MS = "sleep_timer_end_time_ms"
        internal const val KEY_FADE_OUT = "sleep_timer_fade_out"
        internal const val KEY_DURATION_MINS = "sleep_timer_duration_mins"
        internal const val KEY_END_OF_TRACK = "sleep_timer_end_of_track"
        internal const val WORK_NAME = "SleepWorker"
        private const val MILLIS_PER_MINUTE = 60_000L
        private const val FADE_STEP_DELAY_MS = 1_500L
        private const val FADE_DURATION_MS = 15_000L

        internal suspend fun executeSleepFadeAndPause(
            musicServiceConnection: MusicServiceConnection,
            fadeOut: Boolean,
        ) {
            val controller = musicServiceConnection.mediaController ?: runCatching {
                musicServiceConnection.awaitController()
            }.getOrNull() ?: return

            val originalVolume = controller.volume.coerceIn(0f, 1f)
            val fadePlan = createSleepTimerFadePlan(originalVolume)

            try {
                if (fadeOut && controller.isPlaying) {
                    fadePlan.rampDownVolumes.forEachIndexed { index, volume ->
                        if (!controller.isPlaying) return@forEachIndexed
                        controller.volume = volume
                        if (index < fadePlan.rampDownVolumes.lastIndex) {
                            delay(FADE_STEP_DELAY_MS)
                        }
                    }
                }
                controller.pause()
            } catch (e: CancellationException) {
                throw e
            } finally {
                // Always restore original player volume even if fade-out was cancelled or interrupted
                runCatching {
                    controller.volume = fadePlan.restoreVolume
                }
            }
        }
    }
}
