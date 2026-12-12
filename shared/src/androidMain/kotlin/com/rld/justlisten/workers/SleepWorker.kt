package com.rld.justlisten.workers

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.rld.justlisten.media.exoplayer.MusicServiceConnection
import com.rld.justlisten.ui.utils.AndroidSleepTimerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class SleepWorker(val context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters), KoinComponent {

    private val musicServiceConnection: MusicServiceConnection by inject()

    override suspend fun doWork(): Result {
        val sharedPrefs = context.getSharedPreferences(
            AndroidSleepTimerService.PREFS_NAME,
            Context.MODE_PRIVATE,
        )

        val endTimeMs = sharedPrefs.getLong(AndroidSleepTimerService.KEY_END_TIME_MS, 0L)
        if (endTimeMs == 0L) {
            // Timer was cancelled or already handled by the in-process coroutine deadline timer
            return Result.success()
        }

        val now = System.currentTimeMillis()
        if (endTimeMs - now > 5_000L) {
            // Timer was extended after this WorkRequest was scheduled
            return Result.success()
        }

        val fadeOutEnabled = sharedPrefs.getBoolean(AndroidSleepTimerService.KEY_FADE_OUT, true)

        // Clear timer state before fading so the in-process timer does not fire twice
        sharedPrefs.edit()
            .putLong(AndroidSleepTimerService.KEY_END_TIME_MS, 0L)
            .apply()

        withContext(Dispatchers.Main) {
            AndroidSleepTimerService.executeSleepFadeAndPause(
                musicServiceConnection = musicServiceConnection,
                fadeOut = fadeOutEnabled,
            )
        }

        return Result.success()
    }
}
