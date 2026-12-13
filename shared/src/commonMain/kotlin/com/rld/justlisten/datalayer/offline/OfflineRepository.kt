package com.rld.justlisten.datalayer.offline

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOne
import com.rld.justlisten.LocalDb
import com.rld.justlisten.database.offline.OfflineTrack
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class SerializedOfflineTrack(
    val data: PlayListModel,
    val isFavorite: Boolean = false,
    val isReposted: Boolean = false,
    val repostCount: Int = 0,
    val favoriteCount: Int = 0,
)

class OfflineRepository(
    private val localDb: LocalDb,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    fun observeAllOfflineTracks(): Flow<List<OfflineTrackInfo>> {
        return localDb.offlineTrackQueries
            .getAllOfflineTracks()
            .asFlow()
            .mapToList(Dispatchers.IO)
            .map { rows -> rows.map(::mapRowToInfo) }
    }

    fun observeTotalStorageBytes(): Flow<Long> {
        return localDb.offlineTrackQueries
            .getTotalOfflineBytes()
            .asFlow()
            .mapToOne(Dispatchers.IO)
    }

    fun getAllOfflineTracks(): List<OfflineTrackInfo> {
        return localDb.offlineTrackQueries
            .getAllOfflineTracks()
            .executeAsList()
            .map(::mapRowToInfo)
    }

    fun getCompletedOfflineTracks(): List<OfflineTrackInfo> {
        return localDb.offlineTrackQueries
            .getCompletedOfflineTracks()
            .executeAsList()
            .map(::mapRowToInfo)
    }

    fun getOfflineTrackRow(trackId: String): OfflineTrack? {
        return localDb.offlineTrackQueries
            .getOfflineTrackById(trackId)
            .executeAsOneOrNull()
    }

    fun getOfflineTrackInfo(trackId: String): OfflineTrackInfo? {
        return getOfflineTrackRow(trackId)?.let(::mapRowToInfo)
    }

    fun upsertTrack(
        item: PlaylistItem,
        hashedFileName: String = hashedFileNameForTrack(item.id),
        status: OfflineDownloadStatus = OfflineDownloadStatus.QUEUED,
        fileSizeBytes: Long = 0L,
        downloadedAt: Long = 0L,
        keyVersion: Long = 1L,
        playlistId: String? = null,
    ) {
        val trackJson = encodePlaylistItem(item)
        localDb.offlineTrackQueries.transaction {
            localDb.offlineTrackQueries.upsertOfflineTrack(
                trackId = item.id,
                hashedFileName = hashedFileName,
                fileSizeBytes = fileSizeBytes,
                status = status.name,
                downloadedAt = downloadedAt,
                trackJson = trackJson,
                keyVersion = keyVersion,
                playlistId = playlistId,
            )
        }
    }

    fun updateStatus(trackId: String, status: OfflineDownloadStatus) {
        localDb.offlineTrackQueries.transaction {
            localDb.offlineTrackQueries.updateOfflineTrackStatus(
                status = status.name,
                trackId = trackId,
            )
        }
    }

    fun markCompleted(trackId: String, fileSizeBytes: Long, downloadedAt: Long) {
        localDb.offlineTrackQueries.transaction {
            localDb.offlineTrackQueries.markOfflineTrackCompleted(
                fileSizeBytes = fileSizeBytes,
                downloadedAt = downloadedAt,
                trackId = trackId,
            )
        }
    }

    fun deleteTrack(trackId: String) {
        localDb.offlineTrackQueries.transaction {
            localDb.offlineTrackQueries.deleteOfflineTrack(trackId)
        }
    }

    fun deleteAllTracks() {
        localDb.offlineTrackQueries.transaction {
            localDb.offlineTrackQueries.deleteAllOfflineTracks()
        }
    }

    fun getTotalOfflineBytes(): Long {
        return localDb.offlineTrackQueries.getTotalOfflineBytes().executeAsOne()
    }

    fun encodePlaylistItem(item: PlaylistItem): String {
        val payload = SerializedOfflineTrack(
            data = item._data,
            isFavorite = item.isFavorite,
            isReposted = item.isReposted,
            repostCount = item.repostCount,
            favoriteCount = item.favoriteCount,
        )
        return json.encodeToString(SerializedOfflineTrack.serializer(), payload)
    }

    fun decodePlaylistItem(rawJson: String): PlaylistItem? {
        if (rawJson.isBlank()) return null
        return try {
            val payload = json.decodeFromString(SerializedOfflineTrack.serializer(), rawJson)
            PlaylistItem(
                _data = payload.data,
                isFavorite = payload.isFavorite,
                isReposted = payload.isReposted,
                repostCount = payload.repostCount,
                favoriteCount = payload.favoriteCount,
            )
        } catch (_: Exception) {
            try {
                // Fallback if raw PlayListModel JSON was stored directly
                val model = json.decodeFromString(PlayListModel.serializer(), rawJson)
                PlaylistItem(_data = model)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun mapRowToInfo(row: OfflineTrack): OfflineTrackInfo {
        val item = decodePlaylistItem(row.trackJson)
        val status = OfflineDownloadStatus.entries.firstOrNull { it.name == row.status }
            ?: OfflineDownloadStatus.FAILED
        val artwork = item?.songIconList?.let { icon ->
            icon.songImageURL480px.ifBlank {
                icon.songImageURL150px.ifBlank { icon.songImageURL1000px }
            }
        }?.takeIf { it.isNotBlank() }

        return OfflineTrackInfo(
            trackId = row.trackId,
            title = item?.title?.ifBlank { row.trackId } ?: row.trackId,
            artistName = item?.user ?: "",
            artworkUrl = artwork,
            durationMs = (item?.duration ?: 0) * 1000L,
            fileSizeBytes = row.fileSizeBytes,
            status = status,
            downloadedAt = row.downloadedAt,
            playlistId = row.playlistId,
            playlistItem = item,
        )
    }

    companion object {
        /**
         * Produces an opaque, non-guessable filename (`<sha256(trackId)>.bin`) with no audio extension
         * so downloaded files stored in app-private storage cannot be identified or indexed externally.
         */
        fun hashedFileNameForTrack(trackId: String): String {
            return "${sha256Hex(trackId)}.bin"
        }

        internal fun sha256Hex(input: String): String {
            val digest = sha256(input.encodeToByteArray())
            val hexChars = "0123456789abcdef"
            val result = CharArray(digest.size * 2)
            for (i in digest.indices) {
                val v = digest[i].toInt() and 0xFF
                result[i * 2] = hexChars[v ushr 4]
                result[i * 2 + 1] = hexChars[v and 0x0F]
            }
            return result.concatToString()
        }

        // Pure-Kotlin FIPS 180-4 SHA-256 implementation for cross-platform consistency (Android & iOS)
        private val SHA256_K = intArrayOf(
            0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(),
            0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
            0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3,
            0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
            0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc,
            0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
            0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(),
            0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
            0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
            0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
            0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(),
            0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
            0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
            0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
            0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(),
            0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
        )

        private fun sha256(message: ByteArray): ByteArray {
            val bitLen = message.size.toLong() * 8L
            val padLen = ((56 - (message.size + 1) % 64) + 64) % 64
            val padded = ByteArray(message.size + 1 + padLen + 8)
            message.copyInto(padded)
            padded[message.size] = 0x80.toByte()
            for (i in 0 until 8) {
                padded[padded.size - 8 + i] = ((bitLen ushr (56 - i * 8)) and 0xFFL).toByte()
            }

            var h0 = 0x6a09e667
            var h1 = 0xbb67ae85.toInt()
            var h2 = 0x3c6ef372
            var h3 = 0xa54ff53a.toInt()
            var h4 = 0x510e527f
            var h5 = 0x9b05688c.toInt()
            var h6 = 0x1f83d9ab
            var h7 = 0x5be0cd19

            val w = IntArray(64)
            var offset = 0
            while (offset < padded.size) {
                for (i in 0 until 16) {
                    val idx = offset + i * 4
                    w[i] = ((padded[idx].toInt() and 0xFF) shl 24) or
                        ((padded[idx + 1].toInt() and 0xFF) shl 16) or
                        ((padded[idx + 2].toInt() and 0xFF) shl 8) or
                        (padded[idx + 3].toInt() and 0xFF)
                }
                for (i in 16 until 64) {
                    val s0 = w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
                    val s1 = w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
                    w[i] = w[i - 16] + s0 + w[i - 7] + s1
                }

                var a = h0
                var b = h1
                var c = h2
                var d = h3
                var e = h4
                var f = h5
                var g = h6
                var h = h7

                for (i in 0 until 64) {
                    val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
                    val ch = (e and f) xor (e.inv() and g)
                    val temp1 = h + s1 + ch + SHA256_K[i] + w[i]
                    val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
                    val maj = (a and b) xor (a and c) xor (b and c)
                    val temp2 = s0 + maj

                    h = g
                    g = f
                    f = e
                    e = d + temp1
                    d = c
                    c = b
                    b = a
                    a = temp1 + temp2
                }

                h0 += a
                h1 += b
                h2 += c
                h3 += d
                h4 += e
                h5 += f
                h6 += g
                h7 += h
                offset += 64
            }

            val out = ByteArray(32)
            val hs = intArrayOf(h0, h1, h2, h3, h4, h5, h6, h7)
            for (i in 0 until 8) {
                out[i * 4] = (hs[i] ushr 24).toByte()
                out[i * 4 + 1] = (hs[i] ushr 16).toByte()
                out[i * 4 + 2] = (hs[i] ushr 8).toByte()
                out[i * 4 + 3] = hs[i].toByte()
            }
            return out
        }
    }
}
