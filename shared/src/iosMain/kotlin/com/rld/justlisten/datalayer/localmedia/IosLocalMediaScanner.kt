@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
)

package com.rld.justlisten.datalayer.localmedia

import co.touchlab.kermit.Logger
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.util.SessionLock
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import platform.AVFoundation.*
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.*

/**
 * Discovers user-selected local audio on iOS **without duplicating files**:
 *
 * 1. Resolves persistent iOS Security-Scoped Bookmarks for files or folders the
 *    user linked via the Files picker (`asCopy = false` — zero extra disk space).
 * 2. Also scans the app's `Documents/` folder (including `Documents/LocalMusic/`)
 *    in case the user placed files directly into `Files → On My iPhone → Just Listen`.
 *
 * Offline encrypted downloads live strictly in `Library/Application Support/offline_media`
 * and are never exposed here.
 */
class IosLocalMediaScanner : LocalMediaScanner {

    private val _localTracks = MutableStateFlow<List<PlaylistItem>>(emptyList())
    override val localTracks: StateFlow<List<PlaylistItem>> = _localTracks.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    override val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    // Files picker bookmarks and app Documents require no Apple Music library permission.
    private val _hasPermission = MutableStateFlow(true)
    override val hasPermission: StateFlow<Boolean> = _hasPermission.asStateFlow()

    override suspend fun scanLocalAudio(): List<PlaylistItem> = withContext(Dispatchers.Default) {
        if (_isScanning.value) return@withContext _localTracks.value
        _isScanning.value = true
        try {
            val discoveredByPath = linkedMapOf<String, PlaylistItem>()

            // 1. Scan linked security-scoped files/folders (zero file duplication)
            val bookmarkedUrls = ensureBookmarkAccess()
            for (url in bookmarkedUrls) {
                scanUrlInto(url, discoveredByPath)
            }

            // 2. Also ensure Documents/LocalMusic exists for Files app visibility and scan Documents/
            resolveOrCreateLocalMusicDirectory()
            resolveDocumentsDirectory()?.let { docsDir ->
                scanUrlInto(docsDir, discoveredByPath)
            }

            val sorted = discoveredByPath.values.sortedBy { it.title.lowercase() }
            _localTracks.value = sorted
            sorted
        } catch (e: Exception) {
            Logger.e(e) { "IosLocalMediaScanner: Failed scanning local audio" }
            _localTracks.value
        } finally {
            _isScanning.value = false
        }
    }

    private fun scanUrlInto(url: NSURL, discoveredByPath: MutableMap<String, PlaylistItem>) {
        val path = url.path ?: return
        val fileManager = NSFileManager.defaultManager
        val isDirectory = memScoped {
            val isDir = alloc<BooleanVar>()
            val exists = fileManager.fileExistsAtPath(path, isDirectory = isDir.ptr)
            if (!exists) return
            isDir.value
        }

        if (!isDirectory) {
            val ext = url.pathExtension?.lowercase() ?: return
            if (ext !in SUPPORTED_AUDIO_EXTENSIONS) return
            if (!discoveredByPath.containsKey(path)) {
                discoveredByPath[path] = buildLocalPlaylistItem(url, path)
            }
            return
        }

        val enumerator = fileManager.enumeratorAtURL(
            url = url,
            includingPropertiesForKeys = null,
            options = 0UL,
            errorHandler = null,
        )
        while (true) {
            val entry = enumerator?.nextObject() ?: break
            val fileUrl = entry as? NSURL ?: continue
            val ext = fileUrl.pathExtension?.lowercase() ?: continue
            if (ext !in SUPPORTED_AUDIO_EXTENSIONS) continue
            val fullPath = fileUrl.path ?: continue
            if (!discoveredByPath.containsKey(fullPath)) {
                discoveredByPath[fullPath] = buildLocalPlaylistItem(fileUrl, fullPath)
            }
        }
    }

    private fun buildLocalPlaylistItem(fileUrl: NSURL, fullPath: String): PlaylistItem {
        val fallbackTitle = fileUrl.URLByDeletingPathExtension?.lastPathComponent
            ?.takeIf { it.isNotBlank() }
            ?: fileUrl.lastPathComponent
            ?: "Local Track"

        var title = fallbackTitle
        var artist = "Local Audio"
        var durationSeconds = 0

        try {
            val asset = AVURLAsset.URLAssetWithURL(fileUrl, options = null)
            val durationSec = CMTimeGetSeconds(asset.duration)
            if (!durationSec.isNaN() && durationSec > 0.0) {
                durationSeconds = durationSec.toInt()
            }

            val metadataItems = asset.commonMetadata.mapNotNull { it as? AVMetadataItem }
            for (meta in metadataItems) {
                val key = meta.commonKey ?: continue
                val value = meta.stringValue?.trim()?.takeIf { it.isNotBlank() } ?: continue
                when (key) {
                    AVMetadataCommonKeyTitle -> title = value
                    AVMetadataCommonKeyArtist -> artist = value
                }
            }
        } catch (e: Exception) {
            Logger.w(e) { "IosLocalMediaScanner: Metadata extraction fallback for $fullPath" }
        }

        val model = PlayListModel(
            id = "$LOCAL_URI_PREFIX$fullPath",
            title = title,
            songImgList = SongIconList(),
            user = UserModel(username = artist, id = "local"),
            isStreamable = true,
            duration = durationSeconds,
        )
        return PlaylistItem(_data = model)
    }

    private fun resolveDocumentsDirectory(): NSURL? {
        val fileManager = NSFileManager.defaultManager
        val docsUrls = fileManager.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask)
        return docsUrls.firstOrNull() as? NSURL
    }

    private fun resolveOrCreateLocalMusicDirectory(): NSURL? {
        val docsDir = resolveDocumentsDirectory() ?: return null
        return ensureLocalMusicDirectory(docsDir)
    }

    companion object {
        const val LOCAL_URI_PREFIX = "local://"
        const val LOCAL_MUSIC_DIR_NAME = "LocalMusic"
        private const val BOOKMARKS_DEFAULTS_KEY = "justlisten_local_audio_bookmarks_v1"
        private val SUPPORTED_AUDIO_EXTENSIONS = setOf(
            "mp3", "m4a", "aac", "wav", "flac", "aiff", "aif", "caf", "ogg", "opus",
        )

        private val bookmarkLock = SessionLock()
        private val activeScopedUrls = mutableMapOf<String, NSURL>()

        private fun ensureLocalMusicDirectory(docsDir: NSURL): NSURL? {
            val fileManager = NSFileManager.defaultManager
            val localMusicDir = docsDir.URLByAppendingPathComponent(LOCAL_MUSIC_DIR_NAME, isDirectory = true)
                ?: return null

            val path = localMusicDir.path ?: return null
            if (!fileManager.fileExistsAtPath(path)) {
                fileManager.createDirectoryAtURL(
                    url = localMusicDir,
                    withIntermediateDirectories = true,
                    attributes = null,
                    error = null,
                )
            }
            return localMusicDir
        }

        /**
         * Persists security-scoped bookmarks for user-selected audio files or
         * folders (`asCopy = false`) without copying or duplicating any audio data.
         */
        fun registerBookmarks(urls: List<NSURL>): Int {
            if (urls.isEmpty()) return 0
            val defaults = NSUserDefaults.standardUserDefaults
            val existing = loadStoredBookmarkMap(defaults).toMutableMap()
            var added = 0

            for (url in urls) {
                val path = url.path ?: continue
                val accessed = url.startAccessingSecurityScopedResource()
                try {
                    val bookmarkData = url.bookmarkDataWithOptions(
                        options = NSURLBookmarkCreationMinimalBookmark,
                        includingResourceValuesForKeys = null,
                        relativeToURL = null,
                        error = null,
                    )
                    if (bookmarkData != null) {
                        val encoded = bookmarkData.base64EncodedStringWithOptions(0UL)
                        existing[path] = encoded
                        added += 1
                    } else {
                        Logger.w { "IosLocalMediaScanner: Failed creating bookmark for $path" }
                    }
                } catch (e: Exception) {
                    Logger.e(e) { "IosLocalMediaScanner: Error bookmarking $path" }
                } finally {
                    if (accessed) {
                        url.stopAccessingSecurityScopedResource()
                    }
                }
            }

            if (added > 0) {
                defaults.setObject(existing, forKey = BOOKMARKS_DEFAULTS_KEY)
                ensureBookmarkAccess()
            }
            return added
        }

        /**
         * Resolves all stored security-scoped bookmarks and keeps their access
         * active for in-place scanning and `AVPlayer` playback (zero file copies).
         */
        fun ensureBookmarkAccess(): List<NSURL> = bookmarkLock.withLock {
            val defaults = NSUserDefaults.standardUserDefaults
            val stored = loadStoredBookmarkMap(defaults)
            if (stored.isEmpty()) return@withLock emptyList()

            val fileManager = NSFileManager.defaultManager
            val updated = stored.toMutableMap()
            var dirty = false
            val resolvedUrls = mutableListOf<NSURL>()

            for ((storedPath, base64) in stored) {
                activeScopedUrls[storedPath]?.let { existingUrl ->
                    val existingPath = existingUrl.path
                    if (existingPath != null && fileManager.fileExistsAtPath(existingPath)) {
                        resolvedUrls.add(existingUrl)
                        continue
                    } else {
                        existingUrl.stopAccessingSecurityScopedResource()
                        activeScopedUrls.remove(storedPath)
                    }
                }

                val data = NSData.create(base64EncodedString = base64, options = 0UL)
                if (data == null) {
                    updated.remove(storedPath)
                    dirty = true
                    continue
                }

                val resolved = NSURL.URLByResolvingBookmarkData(
                    bookmarkData = data,
                    options = 0UL,
                    relativeToURL = null,
                    bookmarkDataIsStale = null,
                    error = null,
                )
                if (resolved == null) {
                    updated.remove(storedPath)
                    dirty = true
                    continue
                }

                resolved.startAccessingSecurityScopedResource()
                val resolvedPath = resolved.path
                if (resolvedPath != null && fileManager.fileExistsAtPath(resolvedPath)) {
                    activeScopedUrls[resolvedPath] = resolved
                    if (resolvedPath != storedPath) {
                        updated.remove(storedPath)
                        updated[resolvedPath] = base64
                        dirty = true
                    }
                    resolvedUrls.add(resolved)
                } else {
                    resolved.stopAccessingSecurityScopedResource()
                    updated.remove(storedPath)
                    dirty = true
                }
            }

            if (dirty) {
                defaults.setObject(updated, forKey = BOOKMARKS_DEFAULTS_KEY)
            }
            resolvedUrls
        }

        private fun loadStoredBookmarkMap(defaults: NSUserDefaults): Map<String, String> {
            val raw = defaults.dictionaryForKey(BOOKMARKS_DEFAULTS_KEY) ?: return emptyMap()
            val result = linkedMapOf<String, String>()
            for ((k, v) in raw) {
                val key = k as? String ?: continue
                val value = v as? String ?: continue
                result[key] = value
            }
            return result
        }
    }
}
