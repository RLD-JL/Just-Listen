@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
)

package com.rld.justlisten.media

import co.touchlab.kermit.Logger
import com.rld.justlisten.datalayer.utils.Constants
import com.rld.justlisten.datalayer.webservices.AudiusHostProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.*
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_sync
import kotlin.coroutines.resume

internal sealed class IosPlayableSource {
    data class LocalFile(val url: NSURL) : IosPlayableSource()
    data class RemoteProgressive(val url: NSURL) : IosPlayableSource()
}

/**
 * Manages the 150 MB iOS audio stream cache and progressive streaming resolution.
 *
 * - Validates HTTP 2xx responses before accepting any cached payload.
 * - Protects currently active and preloaded track IDs from LRU cache eviction.
 * - Uses [AudiusHostProvider] for resilient multi-host failover.
 * - Probes byte-range support (`Range: bytes=0-1`): nodes returning `206` stream
 *   progressively immediately while caching in the background; nodes ignoring
 *   Range requests fall back to stall-aware full download (never timing out
 *   healthy long mixes).
 */
internal class IosAudioCacheManager(
    private val scope: CoroutineScope,
    private val hostProvider: AudiusHostProvider = AudiusHostProvider.shared,
    private val protectedSongIdsProvider: () -> Set<String> = { emptySet() },
    private val maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES,
) {
    // Accessed exclusively on Main.
    private val activeDownloads = mutableMapOf<String, NSURLSessionDownloadTask>()
    private val downloadUsers = mutableMapOf<String, Int>()

    fun getCacheFileUrl(songId: String): NSURL? {
        val fileManager = NSFileManager.defaultManager
        val cacheUrls = fileManager.URLsForDirectory(NSCachesDirectory, NSUserDomainMask)
        val cacheDirectory = cacheUrls.firstOrNull() as? NSURL ?: return null
        return cacheDirectory.URLByAppendingPathComponent("$CACHE_FILE_PREFIX$songId$CACHE_FILE_SUFFIX")
    }

    fun isSongCached(songId: String): Boolean {
        val path = getCacheFileUrl(songId)?.path ?: return false
        return NSFileManager.defaultManager.fileExistsAtPath(path)
    }

    suspend fun resolvePlayableSource(songId: String): IosPlayableSource? {
        getCacheFileUrl(songId)?.takeIf { cachedUrl ->
            cachedUrl.path?.let(NSFileManager.defaultManager::fileExistsAtPath) == true
        }?.let { return IosPlayableSource.LocalFile(it) }

        val appName = Constants.appName.replace(" ", "%20")
        val hosts = hostProvider.candidateHosts()

        for (host in hosts) {
            val streamUrl = NSURL.URLWithString("$host/v1/tracks/$songId/stream?app_name=$appName")
                ?: continue

            val probe = probeStreamRangeSupport(streamUrl)
            when (probe) {
                is RangeProbeResult.SupportsRange -> {
                    hostProvider.recordSuccess(host)
                    withContext(Dispatchers.Main) {
                        triggerBackgroundDownload(songId, probe.resolvedUrl)
                    }
                    return IosPlayableSource.RemoteProgressive(probe.resolvedUrl)
                }
                is RangeProbeResult.FullDownloadRequired -> {
                    hostProvider.recordSuccess(host)
                    val localUrl = downloadToLocalCache(songId, probe.resolvedUrl)
                    if (localUrl != null) {
                        return IosPlayableSource.LocalFile(localUrl)
                    }
                    hostProvider.recordFailure(host)
                }
                is RangeProbeResult.Failed -> {
                    if (probe.isHostFailure) {
                        hostProvider.recordFailure(host)
                    }
                    Logger.w { "IosAudioCacheManager: Host $host failed for $songId (HTTP ${probe.statusCode})" }
                }
            }
        }
        return null
    }

    /**
     * Pre-warms the local cache in the background for upcoming tracks without blocking.
     */
    fun preloadIntoCache(songId: String) {
        if (isSongCached(songId)) return
        val host = hostProvider.currentHost()
        val appName = Constants.appName.replace(" ", "%20")
        val streamUrl = NSURL.URLWithString("$host/v1/tracks/$songId/stream?app_name=$appName") ?: return
        scope.launch(Dispatchers.Main) {
            triggerBackgroundDownload(songId, streamUrl)
        }
    }

    private sealed class RangeProbeResult {
        data class SupportsRange(val resolvedUrl: NSURL) : RangeProbeResult()
        data class FullDownloadRequired(val resolvedUrl: NSURL) : RangeProbeResult()
        data class Failed(val statusCode: Long, val isHostFailure: Boolean) : RangeProbeResult()
    }

    private suspend fun probeStreamRangeSupport(streamUrl: NSURL): RangeProbeResult =
        suspendCancellableCoroutine { continuation ->
            val request = NSMutableURLRequest.requestWithURL(
                URL = streamUrl,
                cachePolicy = NSURLRequestReloadIgnoringLocalCacheData,
                timeoutInterval = RANGE_PROBE_TIMEOUT_SEC,
            )
            request.setHTTPMethod("GET")
            request.setValue("bytes=0-1", forHTTPHeaderField = "Range")

            val task = NSURLSession.sharedSession.dataTaskWithRequest(request) { _, response, error ->
                if (!continuation.isActive) return@dataTaskWithRequest
                if (error != null) {
                    continuation.resume(RangeProbeResult.Failed(statusCode = -1L, isHostFailure = true))
                    return@dataTaskWithRequest
                }
                val httpResponse = response as? NSHTTPURLResponse
                val statusCode = httpResponse?.statusCode ?: -1L
                val finalUrl = httpResponse?.URL ?: streamUrl
                when {
                    statusCode == 206L -> {
                        continuation.resume(RangeProbeResult.SupportsRange(finalUrl))
                    }
                    statusCode in 200L..299L -> {
                        // Node ignored Range header; AVFoundation may reject direct streaming.
                        continuation.resume(RangeProbeResult.FullDownloadRequired(finalUrl))
                    }
                    else -> {
                        continuation.resume(
                            RangeProbeResult.Failed(
                                statusCode = statusCode,
                                isHostFailure = statusCode >= 500L || statusCode == 429L || statusCode <= 0L,
                            )
                        )
                    }
                }
            }
            continuation.invokeOnCancellation { task.cancel() }
            task.resume()
        }

    private suspend fun downloadToLocalCache(songId: String, streamUrl: NSURL): NSURL? {
        getCacheFileUrl(songId)?.takeIf { cachedUrl ->
            cachedUrl.path?.let(NSFileManager.defaultManager::fileExistsAtPath) == true
        }?.let { return it }

        var registered = false
        try {
            withContext(Dispatchers.Main) {
                downloadUsers[songId] = (downloadUsers[songId] ?: 0) + 1
                registered = true
                triggerBackgroundDownload(songId, streamUrl)
            }

            // Stall-aware wait: as long as bytes keep arriving, never cut off long tracks.
            var lastBytesReceived = -1L
            var stalledMillis = 0L

            while (true) {
                getCacheFileUrl(songId)?.takeIf { cachedUrl ->
                    cachedUrl.path?.let(NSFileManager.defaultManager::fileExistsAtPath) == true
                }?.let { return it }

                val (isActiveDownload, bytesReceived) = withContext(Dispatchers.Main) {
                    val task = activeDownloads[songId]
                    (task != null) to (task?.countOfBytesReceived ?: -1L)
                }
                if (!isActiveDownload) {
                    // Check one last time in case it finished between checks
                    return getCacheFileUrl(songId)?.takeIf { cachedUrl ->
                        cachedUrl.path?.let(NSFileManager.defaultManager::fileExistsAtPath) == true
                    }
                }

                if (bytesReceived > lastBytesReceived) {
                    lastBytesReceived = bytesReceived
                    stalledMillis = 0L
                } else {
                    stalledMillis += POLL_INTERVAL_MS
                    if (stalledMillis >= STALL_TIMEOUT_MS) {
                        Logger.e { "IosAudioCacheManager: Download stalled for $songId after ${STALL_TIMEOUT_MS}ms" }
                        return null
                    }
                }
                delay(POLL_INTERVAL_MS)
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            withContext(NonCancellable + Dispatchers.Main) {
                if (!registered) return@withContext
                val remaining = (downloadUsers[songId] ?: 1) - 1
                if (remaining > 0) {
                    downloadUsers[songId] = remaining
                } else {
                    downloadUsers.remove(songId)
                    activeDownloads.remove(songId)?.cancel()
                }
            }
        }
    }

    private fun triggerBackgroundDownload(songId: String, nsUrl: NSURL) {
        if (isSongCached(songId) || activeDownloads.containsKey(songId)) {
            return
        }

        val localUrl = getCacheFileUrl(songId) ?: return
        var task: NSURLSessionDownloadTask? = null
        val newTask = NSURLSession.sharedSession.downloadTaskWithURL(nsUrl) { location, response, error ->
            val statusCode = (response as? NSHTTPURLResponse)?.statusCode ?: -1L
            val isValidHttp = statusCode in 200L..299L

            // The temporary URL is valid only during this completion callback.
            dispatch_sync(dispatch_get_main_queue()) {
                if (activeDownloads[songId] != task) return@dispatch_sync
                activeDownloads.remove(songId)
                if (error == null && location != null && isValidHttp) {
                    val fileManager = NSFileManager.defaultManager
                    try {
                        val path = localUrl.path
                        if (path != null) {
                            if (fileManager.fileExistsAtPath(path)) {
                                fileManager.removeItemAtURL(localUrl, error = null)
                            }
                            fileManager.moveItemAtURL(location, toURL = localUrl, error = null)
                            scope.launch(Dispatchers.Default) {
                                cleanCache()
                            }
                        }
                    } catch (e: Exception) {
                        Logger.e(e) { "IosAudioCacheManager: Failed to save cached song $songId" }
                    }
                } else if (!isValidHttp && error == null) {
                    Logger.w { "IosAudioCacheManager: Discarded non-2xx ($statusCode) cache response for $songId" }
                }
            }
        }
        task = newTask
        activeDownloads[songId] = newTask
        newTask.resume()
    }

    fun cleanCache() {
        val fileManager = NSFileManager.defaultManager
        val cacheUrls = fileManager.URLsForDirectory(NSCachesDirectory, NSUserDomainMask)
        val cacheDirectory = cacheUrls.firstOrNull() as? NSURL ?: return

        val files = fileManager.contentsOfDirectoryAtURL(
            cacheDirectory,
            includingPropertiesForKeys = null,
            options = 0UL,
            error = null,
        )?.mapNotNull { it as? NSURL } ?: return

        val protectedNames = protectedSongIdsProvider()
            .map { "$CACHE_FILE_PREFIX$it$CACHE_FILE_SUFFIX" }
            .toSet()

        val cachedMusicFiles = files.filter { url ->
            val name = url.lastPathComponent ?: return@filter false
            name.startsWith(CACHE_FILE_PREFIX) && name.endsWith(CACHE_FILE_SUFFIX)
        }

        val fileInfos = cachedMusicFiles.mapNotNull { url ->
            val path = url.path ?: return@mapNotNull null
            val attributes = fileManager.attributesOfItemAtPath(path, error = null) ?: return@mapNotNull null
            val size = (attributes[NSFileSize] as? NSNumber)?.longLongValue() ?: 0L
            val modDate = (attributes[NSFileModificationDate] as? NSDate)?.timeIntervalSince1970 ?: 0.0
            Triple(url, size, modDate)
        }

        val totalSize = fileInfos.sumOf { it.second }
        if (totalSize <= maxCacheBytes) return

        val sortedEvictable = fileInfos
            .filter { (url, _, _) -> url.lastPathComponent !in protectedNames }
            .sortedBy { it.third }

        var currentSize = totalSize
        for ((url, size, _) in sortedEvictable) {
            if (currentSize <= maxCacheBytes) break
            fileManager.removeItemAtURL(url, error = null)
            currentSize -= size
        }
    }

    fun release() {
        activeDownloads.values.forEach { it.cancel() }
        activeDownloads.clear()
        downloadUsers.clear()
    }

    companion object {
        private const val CACHE_FILE_PREFIX = "music_"
        private const val CACHE_FILE_SUFFIX = ".mp3"
        private const val DEFAULT_MAX_CACHE_BYTES = 150L * 1024L * 1024L
        private const val RANGE_PROBE_TIMEOUT_SEC = 10.0
        private const val POLL_INTERVAL_MS = 100L
        private const val STALL_TIMEOUT_MS = 25_000L
    }
}
