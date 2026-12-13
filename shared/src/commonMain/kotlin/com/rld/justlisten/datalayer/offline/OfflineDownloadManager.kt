package com.rld.justlisten.datalayer.offline

import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.coroutines.flow.StateFlow

enum class OfflineDownloadStatus { QUEUED, DOWNLOADING, COMPLETED, FAILED }

data class OfflineTrackInfo(
    val trackId: String,
    val title: String,
    val artistName: String,
    val artworkUrl: String?,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val status: OfflineDownloadStatus,
    val downloadedAt: Long,
    val playlistId: String? = null,
    val playlistItem: PlaylistItem? = null,
)

interface OfflineDownloadManager {
    val offlineTracks: StateFlow<List<OfflineTrackInfo>>
    val totalStorageBytes: StateFlow<Long>
    fun isTrackDownloaded(trackId: String): Boolean
    fun getTrackStatus(trackId: String): OfflineDownloadStatus?
    fun downloadTrack(item: PlaylistItem, playlistId: String? = null)
    fun downloadPlaylist(items: List<PlaylistItem>, playlistId: String)
    fun removeTrack(trackId: String)
    fun clearAllDownloads()
    fun getEncryptedFilePath(trackId: String): String?
}
