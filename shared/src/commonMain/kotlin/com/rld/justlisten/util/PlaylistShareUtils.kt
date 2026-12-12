package com.rld.justlisten.util

import com.rld.justlisten.navigation.Route
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString

object PlaylistShareUtils {
    private const val MAX_ENCODED_LENGTH = 64 * 1024
    private const val MAX_DECOMPRESSED_BYTES = 128 * 1024
    private val json = Json { ignoreUnknownKeys = true }

    fun exportPlaylist(playlist: Route.PlaylistDetail): String {
        val jsonStr = json.encodeToString(playlist)
        val bytes = jsonStr.encodeToByteArray()
        val compressed = gzipCompress(bytes)
        return base64UrlEncode(compressed)
    }

    fun importPlaylist(base64Data: String): Route.PlaylistDetail? {
        if (base64Data.isBlank() || base64Data.length > MAX_ENCODED_LENGTH) return null
        return try {
            val compressed = base64UrlDecode(base64Data)
            val decompressed = gzipDecompress(compressed)
            if (decompressed.isEmpty() || decompressed.size > MAX_DECOMPRESSED_BYTES) return null
            val jsonStr = decompressed.decodeToString()
            json.decodeFromString<Route.PlaylistDetail>(jsonStr)
        } catch (e: Exception) {
            null
        }
    }
}
