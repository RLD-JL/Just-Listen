@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
)

package com.rld.justlisten.datalayer.offline

import co.touchlab.kermit.Logger
import com.rld.justlisten.LocalDb
import com.rld.justlisten.database.offline.OfflineTrack
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.repositories.SettingsRepository
import com.rld.justlisten.datalayer.utils.Constants
import com.rld.justlisten.datalayer.webservices.AudiusHostProvider
import com.rld.justlisten.ui.utils.getCurrentTimeMs
import com.rld.justlisten.util.SessionLock
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import platform.Foundation.*
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_monitor_t
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.darwin.dispatch_queue_create
import kotlin.coroutines.resume

/**
 * iOS app-private encrypted offline download manager.
 *
 * Security & privacy guarantees:
 * - Encrypted `.bin` blobs live strictly in `NSApplicationSupportDirectory/offline_media/`
 *   (NEVER `Documents/`), invisible to Files app, Finder, and external apps.
 * - Both the directory and every file are marked `NSURLIsExcludedFromBackupKey = true`
 *   so iCloud and Finder backups never copy offline audio.
 * - Files are encrypted on the fly with AES-256-CTR ([IosOfflineCrypto]) using a
 *   device-only Keychain key; decrypted bytes are served exclusively in memory via
 *   [decryptRange] and [getDecryptedSize].
 */
class IosOfflineDownloadManager(
    private val localDb: LocalDb,
    private val settingsRepository: SettingsRepository,
    private val hostProvider: AudiusHostProvider = AudiusHostProvider.shared,
    private val crypto: IosOfflineCrypto = IosOfflineCrypto(),
) : OfflineDownloadManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val downloadMutex = Mutex()
    private val stateLock = SessionLock()
    private val activeJobs = mutableMapOf<String, Job>()
    private val activeTasks = mutableMapOf<String, NSURLSessionDownloadTask>()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    private val _offlineTracks = MutableStateFlow<List<OfflineTrackInfo>>(emptyList())
    override val offlineTracks: StateFlow<List<OfflineTrackInfo>> = _offlineTracks.asStateFlow()

    private val _totalStorageBytes = MutableStateFlow(0L)
    override val totalStorageBytes: StateFlow<Long> = _totalStorageBytes.asStateFlow()

    @kotlin.concurrent.Volatile
    private var isOnWifi: Boolean = true

    private var pathMonitor: nw_path_monitor_t = null

    private val offlineDirectoryUrl: NSURL by lazy { resolveOrCreateOfflineDirectory() }

    init {
        startNetworkMonitor()
        normalizeStaleEntriesAndRefresh()
    }

    override fun isTrackDownloaded(trackId: String): Boolean {
        val path = getEncryptedFilePath(trackId) ?: return false
        return NSFileManager.defaultManager.fileExistsAtPath(path)
    }

    override fun getTrackStatus(trackId: String): OfflineDownloadStatus? {
        return _offlineTracks.value.firstOrNull { it.trackId == trackId }?.status
    }

    override fun downloadTrack(item: PlaylistItem, playlistId: String?) {
        val trackId = item.id
        if (trackId.isBlank() || trackId.startsWith("local://")) return
        if (!item.isDownloadable) {
            Logger.i { "IosOfflineDownloadManager: Skipping $trackId (artist has downloads disabled or gated)" }
            return
        }

        val existingStatus = getTrackStatus(trackId)
        if (existingStatus == OfflineDownloadStatus.COMPLETED && isTrackDownloaded(trackId)) {
            return
        }
        val alreadyRunning = stateLock.withLock { activeJobs[trackId]?.isActive == true }
        if (alreadyRunning) return

        val hashedFileName = "${crypto.hashTrackId(trackId)}.bin"
        val serialized = try {
            json.encodeToString(PlayListModel.serializer(), item._data)
        } catch (e: Exception) {
            Logger.e(e) { "IosOfflineDownloadManager: Failed to serialize track metadata for $trackId" }
            "{}"
        }

        localDb.offlineTrackQueries.upsertOfflineTrack(
            trackId = trackId,
            hashedFileName = hashedFileName,
            fileSizeBytes = 0L,
            status = OfflineDownloadStatus.QUEUED.name,
            downloadedAt = getCurrentTimeMs(),
            trackJson = serialized,
            keyVersion = CURRENT_KEY_VERSION,
            playlistId = playlistId,
        )
        refreshStateFromDb()

        val job = scope.launch {
            try {
                downloadMutex.withLock {
                    executeDownload(trackId = trackId, hashedFileName = hashedFileName)
                }
            } finally {
                stateLock.withLock {
                    activeJobs.remove(trackId)
                    activeTasks.remove(trackId)
                }
            }
        }
        stateLock.withLock {
            activeJobs[trackId] = job
        }
    }

    override fun downloadPlaylist(items: List<PlaylistItem>, playlistId: String) {
        items.filter { it.isDownloadable }.forEach { item ->
            downloadTrack(item, playlistId = playlistId)
        }
    }

    override fun removeTrack(trackId: String) {
        stateLock.withLock {
            activeTasks.remove(trackId)?.cancel()
            activeJobs.remove(trackId)?.cancel()
        }

        val row = try {
            localDb.offlineTrackQueries.getOfflineTrackById(trackId).executeAsOneOrNull()
        } catch (_: Exception) {
            null
        }
        val fileName = row?.hashedFileName ?: "${crypto.hashTrackId(trackId)}.bin"
        offlineDirectoryUrl.URLByAppendingPathComponent(fileName)?.path?.let { filePath ->
            val fileManager = NSFileManager.defaultManager
            if (fileManager.fileExistsAtPath(filePath)) {
                fileManager.removeItemAtPath(filePath, error = null)
            }
        }

        try {
            localDb.offlineTrackQueries.deleteOfflineTrack(trackId)
        } catch (e: Exception) {
            Logger.e(e) { "IosOfflineDownloadManager: Failed deleting DB row for $trackId" }
        }
        refreshStateFromDb()
    }

    override fun clearAllDownloads() {
        val (tasksToCancel, jobsToCancel) = stateLock.withLock {
            val tasks = activeTasks.values.toList()
            val jobs = activeJobs.values.toList()
            activeTasks.clear()
            activeJobs.clear()
            tasks to jobs
        }
        tasksToCancel.forEach { it.cancel() }
        jobsToCancel.forEach { it.cancel() }

        val fileManager = NSFileManager.defaultManager
        val contents = fileManager.contentsOfDirectoryAtURL(
            offlineDirectoryUrl,
            includingPropertiesForKeys = null,
            options = 0UL,
            error = null,
        )?.mapNotNull { it as? NSURL }.orEmpty()
        contents.forEach { fileUrl ->
            fileManager.removeItemAtURL(fileUrl, error = null)
        }

        try {
            localDb.offlineTrackQueries.deleteAllOfflineTracks()
        } catch (e: Exception) {
            Logger.e(e) { "IosOfflineDownloadManager: Failed clearing OfflineTrack table" }
        }
        refreshStateFromDb()
    }

    override fun getEncryptedFilePath(trackId: String): String? {
        val row = try {
            localDb.offlineTrackQueries.getOfflineTrackById(trackId).executeAsOneOrNull()
        } catch (_: Exception) {
            null
        } ?: return null

        if (row.status != OfflineDownloadStatus.COMPLETED.name) return null
        val path = offlineDirectoryUrl.URLByAppendingPathComponent(row.hashedFileName)?.path ?: return null
        return if (NSFileManager.defaultManager.fileExistsAtPath(path)) path else null
    }

    /**
     * Decrypts plaintext byte range `[offset, offset + length)` directly in memory
     * for on-the-fly playback via [com.rld.justlisten.media.IosEncryptedResourceLoader].
     */
    fun decryptRange(trackId: String, offset: Long, length: Int): ByteArray? {
        val path = getEncryptedFilePath(trackId) ?: return null
        return crypto.decryptRangeFromFile(path, offset, length)
    }

    /**
     * Returns the decrypted plaintext byte size of a completed offline track.
     */
    fun getDecryptedSize(trackId: String): Long? {
        val path = getEncryptedFilePath(trackId) ?: return null
        return crypto.getPlaintextSize(path)
    }

    fun release() {
        pathMonitor?.let { nw_path_monitor_cancel(it) }
        pathMonitor = null
    }

    private suspend fun executeDownload(trackId: String, hashedFileName: String) {
        if (settingsRepository.wifiOnlyDownload && !isOnWifi) {
            Logger.w { "IosOfflineDownloadManager: Skipping download for $trackId (Wi-Fi only enabled)" }
            localDb.offlineTrackQueries.updateOfflineTrackStatus(
                status = OfflineDownloadStatus.FAILED.name,
                trackId = trackId,
            )
            refreshStateFromDb()
            return
        }

        localDb.offlineTrackQueries.updateOfflineTrackStatus(
            status = OfflineDownloadStatus.DOWNLOADING.name,
            trackId = trackId,
        )
        refreshStateFromDb()

        val destUrl = offlineDirectoryUrl.URLByAppendingPathComponent(hashedFileName)
        if (destUrl == null) {
            markFailed(trackId)
            return
        }

        val appName = Constants.appName.replace(" ", "%20")
        val hosts = hostProvider.candidateHosts()

        for (host in hosts) {
            val streamUrl = NSURL.URLWithString("$host/v1/tracks/$trackId/stream?app_name=$appName")
                ?: continue
            val stagingUrl = createStagingUrl(hashedFileName) ?: continue

            try {
                val downloaded = downloadToStagingFile(
                    trackId = trackId,
                    streamUrl = streamUrl,
                    stagingUrl = stagingUrl,
                )
                if (!downloaded) {
                    hostProvider.recordFailure(host)
                    continue
                }

                hostProvider.recordSuccess(host)
                val encryptedSize = crypto.encryptFileToFile(
                    sourceUrl = stagingUrl,
                    destUrl = destUrl,
                )
                localDb.offlineTrackQueries.markOfflineTrackCompleted(
                    fileSizeBytes = encryptedSize,
                    downloadedAt = getCurrentTimeMs(),
                    trackId = trackId,
                )
                refreshStateFromDb()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                hostProvider.recordFailure(host)
                Logger.e(e) { "IosOfflineDownloadManager: Failed downloading/encrypting $trackId from $host" }
            } finally {
                stagingUrl.path?.let { stagingPath ->
                    if (NSFileManager.defaultManager.fileExistsAtPath(stagingPath)) {
                        NSFileManager.defaultManager.removeItemAtPath(stagingPath, error = null)
                    }
                }
            }
        }

        markFailed(trackId)
    }

    private suspend fun downloadToStagingFile(
        trackId: String,
        streamUrl: NSURL,
        stagingUrl: NSURL,
    ): Boolean = suspendCancellableCoroutine { continuation ->
        val task = NSURLSession.sharedSession.downloadTaskWithURL(streamUrl) { location, response, error ->
            stateLock.withLock {
                activeTasks.remove(trackId)
            }
            if (error != null || location == null) {
                if (continuation.isActive) continuation.resume(false)
                return@downloadTaskWithURL
            }
            val statusCode = (response as? NSHTTPURLResponse)?.statusCode ?: -1L
            if (statusCode !in 200L..299L) {
                Logger.w { "IosOfflineDownloadManager: Rejecting HTTP $statusCode for $trackId" }
                if (continuation.isActive) continuation.resume(false)
                return@downloadTaskWithURL
            }

            val fileManager = NSFileManager.defaultManager
            val stagingPath = stagingUrl.path
            if (stagingPath == null) {
                if (continuation.isActive) continuation.resume(false)
                return@downloadTaskWithURL
            }

            // Move the temporary file out of NSURLSession's volatile temp location
            // BEFORE returning from the completion handler.
            val moved = try {
                if (fileManager.fileExistsAtPath(stagingPath)) {
                    fileManager.removeItemAtPath(stagingPath, error = null)
                }
                memScoped {
                    val moveErr = alloc<ObjCObjectVar<NSError?>>()
                    val ok = fileManager.moveItemAtURL(location, toURL = stagingUrl, error = moveErr.ptr)
                    if (!ok) {
                        Logger.e {
                            "IosOfflineDownloadManager: Move staging failed for $trackId: ${moveErr.value?.localizedDescription}"
                        }
                    }
                    ok
                }
            } catch (e: Exception) {
                Logger.e(e) { "IosOfflineDownloadManager: Exception staging download for $trackId" }
                false
            }

            if (continuation.isActive) {
                continuation.resume(moved)
            }
        }

        stateLock.withLock {
            activeTasks[trackId] = task
        }
        continuation.invokeOnCancellation {
            stateLock.withLock {
                activeTasks.remove(trackId)
            }
            task.cancel()
        }
        task.resume()
    }

    private fun markFailed(trackId: String) {
        try {
            localDb.offlineTrackQueries.updateOfflineTrackStatus(
                status = OfflineDownloadStatus.FAILED.name,
                trackId = trackId,
            )
        } catch (e: Exception) {
            Logger.e(e) { "IosOfflineDownloadManager: Failed marking track $trackId FAILED" }
        }
        refreshStateFromDb()
    }

    private fun normalizeStaleEntriesAndRefresh() {
        try {
            val fileManager = NSFileManager.defaultManager
            val rows = localDb.offlineTrackQueries.getAllOfflineTracks().executeAsList()
            for (row in rows) {
                when (row.status) {
                    OfflineDownloadStatus.QUEUED.name,
                    OfflineDownloadStatus.DOWNLOADING.name,
                    -> {
                        localDb.offlineTrackQueries.updateOfflineTrackStatus(
                            status = OfflineDownloadStatus.FAILED.name,
                            trackId = row.trackId,
                        )
                    }
                    OfflineDownloadStatus.COMPLETED.name -> {
                        val path = offlineDirectoryUrl.URLByAppendingPathComponent(row.hashedFileName)?.path
                        if (path == null || !fileManager.fileExistsAtPath(path)) {
                            localDb.offlineTrackQueries.updateOfflineTrackStatus(
                                status = OfflineDownloadStatus.FAILED.name,
                                trackId = row.trackId,
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Logger.e(e) { "IosOfflineDownloadManager: Initial DB reconciliation failed" }
        }
        refreshStateFromDb()
    }

    private fun refreshStateFromDb() {
        try {
            val rows = localDb.offlineTrackQueries.getAllOfflineTracks().executeAsList()
            val mapped = rows.map { it.toOfflineTrackInfo() }
            val totalBytes = localDb.offlineTrackQueries.getTotalOfflineBytes().executeAsOneOrNull() ?: 0L
            _offlineTracks.value = mapped
            _totalStorageBytes.value = totalBytes
        } catch (e: Exception) {
            Logger.e(e) { "IosOfflineDownloadManager: Failed refreshing state from DB" }
        }
    }

    private fun OfflineTrack.toOfflineTrackInfo(): OfflineTrackInfo {
        val model = try {
            json.decodeFromString(PlayListModel.serializer(), trackJson)
        } catch (_: Exception) {
            PlayListModel(id = trackId, title = trackId)
        }
        val parsedStatus = try {
            OfflineDownloadStatus.valueOf(status)
        } catch (_: Exception) {
            OfflineDownloadStatus.FAILED
        }
        val artwork = model.songImgList.songImageURL480px
            .ifBlank { model.songImgList.songImageURL150px }
            .ifBlank { null }

        return OfflineTrackInfo(
            trackId = trackId,
            title = model.title.ifBlank { trackId },
            artistName = model.user.username,
            artworkUrl = artwork,
            durationMs = model.duration.toLong() * 1000L,
            fileSizeBytes = fileSizeBytes,
            status = parsedStatus,
            downloadedAt = downloadedAt,
            playlistId = playlistId,
            playlistItem = PlaylistItem(_data = model),
        )
    }

    private fun resolveOrCreateOfflineDirectory(): NSURL {
        val fileManager = NSFileManager.defaultManager
        val appSupportUrls = fileManager.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask)
        val appSupportDir = (appSupportUrls.firstOrNull() as? NSURL)
            ?: error("Unable to locate NSApplicationSupportDirectory")
        val offlineDir = appSupportDir.URLByAppendingPathComponent(OFFLINE_DIR_NAME, isDirectory = true)
            ?: error("Unable to construct offline_media directory URL")

        memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            fileManager.createDirectoryAtURL(
                url = offlineDir,
                withIntermediateDirectories = true,
                attributes = mapOf(
                    NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication,
                ),
                error = err.ptr,
            )
            err.value?.let {
                Logger.e { "IosOfflineDownloadManager: createDirectory failed: ${it.localizedDescription}" }
            }
        }

        // Explicitly exclude from iCloud & Finder backups
        offlineDir.setResourceValue(
            value = NSNumber(bool = true),
            forKey = NSURLIsExcludedFromBackupKey,
            error = null,
        )
        return offlineDir
    }

    private fun createStagingUrl(hashedFileName: String): NSURL? {
        val fileManager = NSFileManager.defaultManager
        val cacheUrls = fileManager.URLsForDirectory(NSCachesDirectory, NSUserDomainMask)
        val cacheDir = cacheUrls.firstOrNull() as? NSURL ?: return null
        return cacheDir.URLByAppendingPathComponent("offline_stage_$hashedFileName.tmp")
    }

    private fun startNetworkMonitor() {
        val monitor = nw_path_monitor_create() ?: return
        pathMonitor = monitor
        val queue = dispatch_queue_create("com.rld.justlisten.offline.network", null)
        nw_path_monitor_set_update_handler(monitor) { path ->
            if (path != null) {
                val satisfied = nw_path_get_status(path) == nw_path_status_satisfied
                val wifiOrWired = nw_path_uses_interface_type(path, nw_interface_type_wifi) ||
                    nw_path_uses_interface_type(path, nw_interface_type_wired)
                isOnWifi = satisfied && wifiOrWired
            }
        }
        nw_path_monitor_set_queue(monitor, queue)
        nw_path_monitor_start(monitor)
    }

    private companion object {
        const val OFFLINE_DIR_NAME = "offline_media"
        const val CURRENT_KEY_VERSION = 1L
    }
}
