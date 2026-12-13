package com.rld.justlisten.media.exoplayer

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import com.rld.justlisten.datalayer.repositories.SettingsRepository
import com.rld.justlisten.media.resolveTrackUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.IOException

@OptIn(UnstableApi::class)
class MusicPreloader(
    private val cacheDataSourceFactory: CacheDataSource.Factory,
    private val settingsRepository: SettingsRepository,
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
) {
    private val appContext = context.applicationContext
    private var preloadJob: Job? = null
    private val lock = Any()

    // Preload the first 512 KB of the next track (around 12.5 seconds of 320kbps MP3)
    private val PRELOAD_SIZE = 512 * 1024L

    fun preloadSong(songId: String) {
        if (songId.isBlank() || songId.startsWith("local://") || songId.startsWith("content://") || songId.startsWith("file://")) {
            return
        }
        synchronized(lock) {
            preloadJob?.cancel()

            preloadJob = scope.launch {
                // Debounce to prevent unnecessary downloads when the user is rapidly skipping tracks
                delay(2000L)

                if (settingsRepository.wifiOnlyPreload && !isOnWifi()) {
                    return@launch
                }

                val dataSpec = DataSpec.Builder()
                    .setUri(resolveTrackUri(songId))
                    .setKey(songId) // Crucial: must match the customCacheKey set in MediaMapper
                    .setLength(PRELOAD_SIZE)
                    .build()

                try {
                    val cacheDataSource = cacheDataSourceFactory.createDataSource()
                    val cacheWriter = CacheWriter(
                        cacheDataSource,
                        dataSpec,
                        null
                    ) { _, _, _ ->
                        // Check if the coroutine was cancelled to abort the cache writer
                        if (!isActive) {
                            throw InterruptedException("Preloading cancelled")
                        }
                    }

                    // Run the blocking cache writer in an interruptible coroutine block
                    runInterruptible(Dispatchers.IO) {
                        cacheWriter.cache()
                    }
                } catch (_: CancellationException) {
                    // Expected when coroutine is cancelled
                } catch (_: InterruptedException) {
                    // Expected when cancelled during download progress
                } catch (_: IOException) {
                    // Ignore download or write errors during background preloading
                }
            }
        }
    }

    private fun isOnWifi(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun cancel() {
        synchronized(lock) {
            preloadJob?.cancel()
        }
    }

    fun release() {
        synchronized(lock) {
            preloadJob?.cancel()
        }
        scope.coroutineContext.cancelChildren()
    }
}
