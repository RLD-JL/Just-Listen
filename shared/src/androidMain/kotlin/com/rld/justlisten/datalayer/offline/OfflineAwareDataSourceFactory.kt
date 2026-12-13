package com.rld.justlisten.datalayer.offline

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.AesCipherDataSource
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import java.io.File

/**
 * ExoPlayer [DataSource.Factory] that seamlessly resolves:
 * 1. Completed app-private encrypted offline files via [AesCipherDataSource] + [FileDataSource]
 * 2. Local device audio (`content://` / `local://`) via [ContentDataSource] / [DefaultDataSource]
 * 3. Remote Audius streams via [CacheDataSource] (`FLAG_IGNORE_CACHE_ON_ERROR`)
 */
@OptIn(UnstableApi::class)
class OfflineAwareDataSourceFactory(
    context: Context,
    private val offlineDownloadManager: OfflineDownloadManager,
    private val offlineCrypto: AndroidOfflineCrypto,
    private val cacheDataSourceFactory: CacheDataSource.Factory,
) : DataSource.Factory {

    private val appContext = context.applicationContext

    override fun createDataSource(): DataSource {
        return OfflineAwareDataSource(
            context = appContext,
            offlineDownloadManager = offlineDownloadManager,
            offlineCrypto = offlineCrypto,
            cacheDataSourceFactory = cacheDataSourceFactory,
        )
    }

    private class OfflineAwareDataSource(
        private val context: Context,
        private val offlineDownloadManager: OfflineDownloadManager,
        private val offlineCrypto: AndroidOfflineCrypto,
        private val cacheDataSourceFactory: CacheDataSource.Factory,
    ) : DataSource {

        private val transferListeners = mutableListOf<TransferListener>()
        private var activeDelegate: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            transferListeners.add(transferListener)
            activeDelegate?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val scheme = dataSpec.uri.scheme?.lowercase()

            // 1. Local MediaStore / content:// audio
            if (scheme == "content" || scheme == "local") {
                val resolvedUri = if (scheme == "local") {
                    resolveLocalUri(dataSpec.uri)
                } else {
                    dataSpec.uri
                }
                val delegate: DataSource = if (resolvedUri.scheme == "content") {
                    ContentDataSource(context)
                } else {
                    DefaultDataSource(context, false)
                }
                transferListeners.forEach(delegate::addTransferListener)
                activeDelegate = delegate
                val localSpec = dataSpec.buildUpon().setUri(resolvedUri).build()
                return delegate.open(localSpec)
            }

            if (scheme == "file") {
                val delegate = DefaultDataSource(context, false)
                transferListeners.forEach(delegate::addTransferListener)
                activeDelegate = delegate
                return delegate.open(dataSpec)
            }

            // 2. App-private AES-256 encrypted offline track
            val trackId = dataSpec.key?.takeIf { it.isNotBlank() } ?: extractTrackIdFromUri(dataSpec.uri)
            if (trackId != null) {
                val encryptedPath = offlineDownloadManager.getEncryptedFilePath(trackId)
                if (encryptedPath != null) {
                    val file = File(encryptedPath)
                    if (file.isFile && file.length() > 0L) {
                        val secretKey = offlineCrypto.getOrCreateDataKey()
                        val delegate = AesCipherDataSource(secretKey, FileDataSource())
                        transferListeners.forEach(delegate::addTransferListener)
                        activeDelegate = delegate
                        val encryptedSpec = dataSpec.buildUpon()
                            .setUri(Uri.fromFile(file))
                            .setKey(trackId)
                            .build()
                        return delegate.open(encryptedSpec)
                    }
                }
            }

            // 3. Remote Audius stream backed by ExoPlayer SimpleCache
            val delegate = cacheDataSourceFactory.createDataSource()
            transferListeners.forEach(delegate::addTransferListener)
            activeDelegate = delegate
            return delegate.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return activeDelegate?.read(buffer, offset, length) ?: -1
        }

        override fun getUri(): Uri? {
            return activeDelegate?.uri
        }

        override fun getResponseHeaders(): Map<String, List<String>> {
            return activeDelegate?.responseHeaders ?: emptyMap()
        }

        override fun close() {
            val delegate = activeDelegate
            activeDelegate = null
            delegate?.close()
        }

        private fun resolveLocalUri(uri: Uri): Uri {
            val rawId = uri.host?.takeIf { it.isNotBlank() }
                ?: uri.schemeSpecificPart?.trimStart('/')
                ?: return uri
            val numericId = rawId.toLongOrNull() ?: return uri
            return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, numericId)
        }

        private fun extractTrackIdFromUri(uri: Uri): String? {
            val segments = uri.pathSegments ?: return null
            val tracksIdx = segments.indexOf("tracks")
            if (tracksIdx != -1 && tracksIdx + 1 < segments.size) {
                return segments[tracksIdx + 1].takeIf { it.isNotBlank() }
            }
            return null
        }
    }
}
