@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
)

package com.rld.justlisten.media

import co.touchlab.kermit.Logger
import com.rld.justlisten.datalayer.offline.IosOfflineDownloadManager
import com.rld.justlisten.datalayer.offline.toNSData
import platform.AVFoundation.*
import platform.Foundation.*
import platform.darwin.NSObject
import platform.darwin.dispatch_queue_create

/**
 * Custom `AVAssetResourceLoaderDelegate` for `justlisten-offline://<trackId>`.
 *
 * Serves AES-256-CTR decrypted byte ranges directly from [IosOfflineDownloadManager]
 * into `AVURLAsset` in memory so plaintext audio is never written to disk.
 *
 * IMPORTANT: `AVAssetResourceLoader` holds a weak reference to its delegate;
 * callers (such as [IOSMusicPlayer]) must retain a strong reference to this instance.
 */
internal const val OFFLINE_URL_SCHEME = "justlisten-offline"
private const val ERROR_DOMAIN = "com.rld.justlisten.offline"
private const val CHUNK_SIZE_BYTES = 256 * 1024

internal class IosEncryptedResourceLoader(
    private val offlineDownloadManager: IosOfflineDownloadManager,
) : NSObject(), AVAssetResourceLoaderDelegateProtocol {

    private val loaderQueue = dispatch_queue_create("com.rld.justlisten.offline.loader", null)

    fun createOfflineAsset(trackId: String): AVURLAsset? {
        if (!offlineDownloadManager.isTrackDownloaded(trackId)) return null
        if (offlineDownloadManager.getDecryptedSize(trackId) == null) return null

        val url = NSURL.URLWithString("$OFFLINE_URL_SCHEME://$trackId") ?: return null
        val asset = AVURLAsset.URLAssetWithURL(url, options = null)
        asset.resourceLoader().setDelegate(this, queue = loaderQueue)
        return asset
    }

    @kotlinx.cinterop.ObjCSignatureOverride
    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource: AVAssetResourceLoadingRequest,
    ): Boolean {
        val loadingRequest = shouldWaitForLoadingOfRequestedResource
        val requestUrl = loadingRequest.request().URL
        if (requestUrl == null || requestUrl.scheme != OFFLINE_URL_SCHEME) {
            return false
        }

        val trackId = extractTrackId(requestUrl)
        if (trackId.isNullOrBlank()) {
            loadingRequest.finishLoadingWithError(
                NSError.errorWithDomain(ERROR_DOMAIN, code = 400L, userInfo = null),
            )
            return true
        }

        val totalSize = offlineDownloadManager.getDecryptedSize(trackId)
        if (totalSize == null || totalSize <= 0L) {
            Logger.w { "IosEncryptedResourceLoader: Missing or empty encrypted asset for $trackId" }
            loadingRequest.finishLoadingWithError(
                NSError.errorWithDomain(ERROR_DOMAIN, code = 404L, userInfo = null),
            )
            return true
        }

        val contentInfo = loadingRequest.contentInformationRequest()
        if (contentInfo != null) {
            val headerBytes = offlineDownloadManager.decryptRange(trackId, 0L, 12)
            contentInfo.setContentType(detectContentType(headerBytes))
            contentInfo.setContentLength(totalSize)
            contentInfo.setByteRangeAccessSupported(true)
        }

        val dataRequest = loadingRequest.dataRequest()
        if (dataRequest != null) {
            var currentOffset = dataRequest.currentOffset()
            if (currentOffset < 0L) currentOffset = dataRequest.requestedOffset()

            val remainingInFile = (totalSize - currentOffset).coerceAtLeast(0L)
            var bytesRemaining = if (dataRequest.requestsAllDataToEndOfResource()) {
                remainingInFile
            } else {
                minOf(dataRequest.requestedLength(), remainingInFile)
            }

            while (bytesRemaining > 0L) {
                if (loadingRequest.isCancelled()) {
                    return true
                }
                val chunkSize = minOf(bytesRemaining, CHUNK_SIZE_BYTES.toLong()).toInt()
                val decrypted = offlineDownloadManager.decryptRange(trackId, currentOffset, chunkSize)
                if (decrypted == null) {
                    Logger.e { "IosEncryptedResourceLoader: Decryption failed for $trackId at offset $currentOffset" }
                    loadingRequest.finishLoadingWithError(
                        NSError.errorWithDomain(ERROR_DOMAIN, code = 500L, userInfo = null),
                    )
                    return true
                }
                if (decrypted.isEmpty()) break

                dataRequest.respondWithData(decrypted.toNSData())
                currentOffset += decrypted.size.toLong()
                bytesRemaining -= decrypted.size.toLong()
            }
        }

        if (!loadingRequest.isCancelled()) {
            loadingRequest.finishLoading()
        }
        return true
    }

    @kotlinx.cinterop.ObjCSignatureOverride
    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        didCancelLoadingRequest: AVAssetResourceLoadingRequest,
    ) {
        // Cancellation is checked cooperatively inside the chunk loop.
    }

    private fun extractTrackId(url: NSURL): String? {
        val host = url.host?.takeIf { it.isNotBlank() }
        if (host != null) return host
        return url.path?.trimStart('/')?.takeIf { it.isNotBlank() }
    }

    private fun detectContentType(header: ByteArray?): String {
        if (header != null && header.size >= 8) {
            // MP4 / M4A container: ....ftyp
            if (header[4] == 'f'.code.toByte() &&
                header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() &&
                header[7] == 'p'.code.toByte()
            ) {
                return AVFileTypeAppleM4A ?: "public.mpeg-4-audio"
            }
            // FLAC: fLaC
            if (header[0] == 'f'.code.toByte() &&
                header[1] == 'L'.code.toByte() &&
                header[2] == 'a'.code.toByte() &&
                header[3] == 'C'.code.toByte()
            ) {
                return "org.xiph.flac"
            }
            // WAV: RIFF
            if (header[0] == 'R'.code.toByte() &&
                header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() &&
                header[3] == 'F'.code.toByte()
            ) {
                return "com.microsoft.waveform-audio"
            }
            // Ogg: OggS
            if (header[0] == 'O'.code.toByte() &&
                header[1] == 'g'.code.toByte() &&
                header[2] == 'g'.code.toByte() &&
                header[3] == 'S'.code.toByte()
            ) {
                return "org.xiph.ogg"
            }
        }
        return AVFileTypeMPEGLayer3 ?: "public.mp3"
    }
}
