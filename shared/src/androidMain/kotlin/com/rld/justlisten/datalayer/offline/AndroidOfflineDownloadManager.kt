package com.rld.justlisten.datalayer.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.AesCipherDataSink
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import co.touchlab.kermit.Logger
import com.rld.justlisten.datalayer.repositories.SettingsRepository
import com.rld.justlisten.datalayer.utils.Constants
import com.rld.justlisten.datalayer.webservices.AudiusHostProvider
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * App-private AES-256 encrypted offline download manager for Android.
 *
 * All downloaded audio streams are encrypted on-the-fly through Media3 [AesCipherDataSink]
 * and stored exclusively inside `File(context.filesDir, "offline_media")/<sha256(trackId)>.bin`,
 * completely invisible to system file managers, MediaStore, and external apps.
 */
@OptIn(UnstableApi::class)
class AndroidOfflineDownloadManager(
    context: Context,
    private val offlineRepository: OfflineRepository,
    private val offlineCrypto: AndroidOfflineCrypto,
    private val settingsRepository: SettingsRepository,
    private val apiKey: String = "",
    private val hostProvider: AudiusHostProvider = AudiusHostProvider.shared,
) : OfflineDownloadManager {

    private val appContext = context.applicationContext
    private val offlineDir: File = File(appContext.filesDir, OFFLINE_MEDIA_DIR).apply {
        if (!exists()) mkdirs()
        val noMedia = File(this, ".nomedia")
        if (!noMedia.exists()) {
            runCatching { noMedia.createNewFile() }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadSemaphore = Semaphore(MAX_CONCURRENT_DOWNLOADS)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val trackStatusCache = ConcurrentHashMap<String, OfflineDownloadStatus>()

    private val _offlineTracks = MutableStateFlow<List<OfflineTrackInfo>>(emptyList())
    override val offlineTracks: StateFlow<List<OfflineTrackInfo>> = _offlineTracks.asStateFlow()

    private val _totalStorageBytes = MutableStateFlow(0L)
    override val totalStorageBytes: StateFlow<Long> = _totalStorageBytes.asStateFlow()

    init {
        scope.launch {
            reconcileOnStartup()
        }
        scope.launch {
            offlineRepository.observeAllOfflineTracks().collect { tracks ->
                trackStatusCache.clear()
                tracks.forEach { trackStatusCache[it.trackId] = it.status }
                _offlineTracks.value = tracks
            }
        }
        scope.launch {
            offlineRepository.observeTotalStorageBytes().collect { bytes ->
                _totalStorageBytes.value = bytes
            }
        }
    }

    override fun isTrackDownloaded(trackId: String): Boolean {
        return getEncryptedFilePath(trackId) != null
    }

    override fun getTrackStatus(trackId: String): OfflineDownloadStatus? {
        trackStatusCache[trackId]?.let { return it }
        return offlineRepository.getOfflineTrackInfo(trackId)?.status
    }

    override fun getEncryptedFilePath(trackId: String): String? {
        if (trackId.isBlank() || trackId.startsWith("local://") || trackId.startsWith("content://")) {
            return null
        }
        val cachedStatus = trackStatusCache[trackId]
        if (cachedStatus != null && cachedStatus != OfflineDownloadStatus.COMPLETED) {
            return null
        }
        val row = offlineRepository.getOfflineTrackRow(trackId) ?: return null
        if (row.status != OfflineDownloadStatus.COMPLETED.name) return null
        val file = File(offlineDir, row.hashedFileName)
        return if (file.isFile && file.length() > 0L) file.absolutePath else null
    }

    override fun downloadTrack(item: PlaylistItem, playlistId: String?) {
        val trackId = item.id
        if (trackId.isBlank() || trackId.startsWith("local://") || trackId.startsWith("content://")) {
            return
        }
        if (!item.isDownloadable) {
            Logger.i { "AndroidOfflineDownloadManager: Skipping $trackId (artist has downloads disabled or gated)" }
            return
        }
        if (isTrackDownloaded(trackId)) return
        if (activeJobs[trackId]?.isActive == true) return

        val hashedFileName = offlineCrypto.sha256FileName(trackId)
        val job = scope.launch {
            try {
                offlineRepository.upsertTrack(
                    item = item,
                    hashedFileName = hashedFileName,
                    status = OfflineDownloadStatus.QUEUED,
                    fileSizeBytes = 0L,
                    downloadedAt = System.currentTimeMillis(),
                    keyVersion = CURRENT_KEY_VERSION,
                    playlistId = playlistId,
                )
                trackStatusCache[trackId] = OfflineDownloadStatus.QUEUED

                downloadSemaphore.withPermit {
                    performEncryptedDownload(trackId, hashedFileName)
                }
            } catch (e: CancellationException) {
                cleanupTempFile(hashedFileName)
                throw e
            } catch (e: Exception) {
                Logger.e(e) { "AndroidOfflineDownloadManager: Failed downloading track=$trackId" }
                cleanupTempFile(hashedFileName)
                runCatching {
                    offlineRepository.updateStatus(trackId, OfflineDownloadStatus.FAILED)
                    trackStatusCache[trackId] = OfflineDownloadStatus.FAILED
                }
            } finally {
                activeJobs.remove(trackId)
            }
        }
        activeJobs[trackId] = job
    }

    override fun downloadPlaylist(items: List<PlaylistItem>, playlistId: String) {
        items.filter { it.isDownloadable }.forEach { item ->
            downloadTrack(item, playlistId = playlistId)
        }
    }

    override fun removeTrack(trackId: String) {
        activeJobs.remove(trackId)?.cancel()
        trackStatusCache.remove(trackId)
        scope.launch {
            val hashedName = offlineRepository.getOfflineTrackRow(trackId)?.hashedFileName
                ?: offlineCrypto.sha256FileName(trackId)
            File(offlineDir, hashedName).delete()
            File(offlineDir, "$hashedName.tmp").delete()
            offlineRepository.deleteTrack(trackId)
        }
    }

    override fun clearAllDownloads() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        trackStatusCache.clear()
        scope.launch {
            offlineDir.listFiles()?.forEach { file ->
                if (file.name != ".nomedia") {
                    file.delete()
                }
            }
            offlineRepository.deleteAllTracks()
        }
    }

    private suspend fun performEncryptedDownload(trackId: String, hashedFileName: String) {
        if (settingsRepository.wifiOnlyDownload && !isOnUnmeteredWifi()) {
            Logger.w { "AndroidOfflineDownloadManager: Skipping download for $trackId — Wi-Fi only is enabled" }
            offlineRepository.updateStatus(trackId, OfflineDownloadStatus.FAILED)
            trackStatusCache[trackId] = OfflineDownloadStatus.FAILED
            return
        }

        offlineRepository.updateStatus(trackId, OfflineDownloadStatus.DOWNLOADING)
        trackStatusCache[trackId] = OfflineDownloadStatus.DOWNLOADING

        val secretKey = offlineCrypto.getOrCreateDataKey()
        val targetFile = File(offlineDir, hashedFileName)
        val tempFile = File(offlineDir, "$hashedFileName.tmp")
        val encodedAppName = URLEncoder.encode(Constants.appName, "UTF-8").replace("+", "%20")

        val candidateHosts = hostProvider.candidateHosts()
        var lastError: Exception? = null

        for (host in candidateHosts) {
            coroutineContext.ensureActive()
            tempFile.delete()
            val streamUrl = "$host/v1/tracks/$trackId/stream?app_name=$encodedAppName"

            val httpFactory = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(CONNECT_TIMEOUT_MS)
                .setReadTimeoutMs(READ_TIMEOUT_MS)
                .apply {
                    if (apiKey.isNotBlank()) {
                        setDefaultRequestProperties(mapOf("X-API-KEY" to apiKey))
                    }
                }
            val httpDataSource = httpFactory.createDataSource()
            val fileSink = FileOutputDataSink(tempFile)
            val cipherSink = AesCipherDataSink(secretKey, fileSink, ByteArray(BUFFER_SIZE))

            try {
                val httpSpec = DataSpec.Builder()
                    .setUri(Uri.parse(streamUrl))
                    .build()
                httpDataSource.open(httpSpec)

                val sinkSpec = DataSpec.Builder()
                    .setUri(Uri.fromFile(tempFile))
                    .setKey(trackId)
                    .build()
                cipherSink.open(sinkSpec)

                val buffer = ByteArray(BUFFER_SIZE)
                var totalBytes = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val read = httpDataSource.read(buffer, 0, buffer.size)
                    if (read == C.RESULT_END_OF_INPUT) break
                    if (read > 0) {
                        cipherSink.write(buffer, 0, read)
                        totalBytes += read
                    }
                }

                cipherSink.close()
                httpDataSource.close()

                if (totalBytes <= 0L || !tempFile.isFile || tempFile.length() <= 0L) {
                    throw IOException("Empty audio stream received for track=$trackId")
                }

                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }

                hostProvider.recordSuccess(host)
                offlineRepository.markCompleted(
                    trackId = trackId,
                    fileSizeBytes = targetFile.length(),
                    downloadedAt = System.currentTimeMillis(),
                )
                trackStatusCache[trackId] = OfflineDownloadStatus.COMPLETED
                return
            } catch (e: CancellationException) {
                runCatching { cipherSink.close() }
                runCatching { httpDataSource.close() }
                tempFile.delete()
                throw e
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                runCatching { cipherSink.close() }
                runCatching { httpDataSource.close() }
                tempFile.delete()
                if (e.responseCode >= 500) {
                    hostProvider.recordFailure(host)
                }
                lastError = e
                Logger.w(e) { "AndroidOfflineDownloadManager: HTTP ${e.responseCode} from $host for track=$trackId" }
            } catch (e: Exception) {
                runCatching { cipherSink.close() }
                runCatching { httpDataSource.close() }
                tempFile.delete()
                hostProvider.recordFailure(host)
                lastError = e
                Logger.w(e) { "AndroidOfflineDownloadManager: Download failed from $host for track=$trackId" }
            }
        }

        throw lastError ?: IOException("Failed to download track=$trackId from all Audius hosts")
    }

    private fun reconcileOnStartup() {
        try {
            // Remove leftover partial temporary files
            offlineDir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".tmp")) {
                    file.delete()
                }
            }

            val rows = offlineRepository.getAllOfflineTracks()
            for (info in rows) {
                when (info.status) {
                    OfflineDownloadStatus.DOWNLOADING,
                    OfflineDownloadStatus.QUEUED -> {
                        offlineRepository.updateStatus(info.trackId, OfflineDownloadStatus.FAILED)
                    }
                    OfflineDownloadStatus.COMPLETED -> {
                        val row = offlineRepository.getOfflineTrackRow(info.trackId)
                        val file = row?.let { File(offlineDir, it.hashedFileName) }
                        if (file == null || !file.isFile || file.length() <= 0L) {
                            offlineRepository.deleteTrack(info.trackId)
                        }
                    }
                    OfflineDownloadStatus.FAILED -> Unit
                }
            }
        } catch (e: Exception) {
            Logger.w(e) { "AndroidOfflineDownloadManager: Startup reconciliation error" }
        }
    }

    private fun cleanupTempFile(hashedFileName: String) {
        runCatching { File(offlineDir, "$hashedFileName.tmp").delete() }
    }

    private fun isOnUnmeteredWifi(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private class FileOutputDataSink(private val file: File) : DataSink {
        private var outputStream: FileOutputStream? = null

        override fun open(dataSpec: DataSpec) {
            file.parentFile?.mkdirs()
            outputStream = FileOutputStream(file, false)
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            outputStream?.write(buffer, offset, length)
                ?: throw IOException("FileOutputDataSink is not open")
        }

        override fun close() {
            val stream = outputStream ?: return
            outputStream = null
            try {
                stream.flush()
                runCatching { stream.fd.sync() }
            } finally {
                stream.close()
            }
        }
    }

    companion object {
        private const val OFFLINE_MEDIA_DIR = "offline_media"
        private const val MAX_CONCURRENT_DOWNLOADS = 2
        private const val BUFFER_SIZE = 16 * 1024
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val CURRENT_KEY_VERSION = 1L
    }
}
