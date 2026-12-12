package com.rld.justlisten.util

import com.rld.justlisten.navigation.Route
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PlaylistShareUtilsTest {

    @Test
    fun exportAndImportRoundTripUsesStandardGzipFormat() {
        val original = Route.PlaylistDetail(
            playlistId = "pl_123",
            playlistIcon = "https://creatornode.audius.co/content/abc/480x480.jpg",
            playlistTitle = "Late Night Synth",
            playlistCreatedBy = "ME",
            playlistEnum = "CREATED_BY_USER",
            songsList = listOf("track1", "track2", "track3"),
        )

        val encoded = PlaylistShareUtils.exportPlaylist(original)
        assertTrue(encoded.isNotBlank())

        // Verify standard RFC 1952 GZIP magic header (0x1F 0x8B) for Android <-> iOS interop
        val rawBytes = base64UrlDecode(encoded)
        assertTrue(rawBytes.size >= 18)
        assertEquals(0x1F.toByte(), rawBytes[0])
        assertEquals(0x8B.toByte(), rawBytes[1])

        val decoded = assertNotNull(PlaylistShareUtils.importPlaylist(encoded))
        assertEquals(original, decoded)

        // Universal link & custom scheme both parse cleanly to playlist/import
        val universalUrl = playlistShareUrl(encoded)
        assertTrue(universalUrl.startsWith("https://justlisten.cloud/playlist/import?data="))
        val parsedUniversal = assertNotNull(parseJustListenDeepLink(universalUrl))
        assertEquals("playlist/import", parsedUniversal.path)
        assertEquals(encoded, parsedUniversal.parameters["data"])
        assertEquals(original, PlaylistShareUtils.importPlaylist(parsedUniversal.parameters["data"]!!))

        val parsedScheme = assertNotNull(parseJustListenDeepLink("justlisten://playlist/import?data=$encoded"))
        assertEquals("playlist/import", parsedScheme.path)
        assertEquals(encoded, parsedScheme.parameters["data"])
    }

    @Test
    fun gzipDecompressHandlesStandardGzipPayloadCrossPlatform() {
        val sampleText = """{"title":"Hello Cross-Platform","tracks":["a","b","c"]}"""
        val compressed = gzipCompress(sampleText.encodeToByteArray())
        assertEquals(0x1F.toByte(), compressed[0])
        assertEquals(0x8B.toByte(), compressed[1])

        val roundTripped = gzipDecompress(compressed).decodeToString()
        assertEquals(sampleText, roundTripped)
    }

    @Test
    fun importPlaylistRejectsOversizedDecompressedPayload() {
        // 200 KB of repetitive JSON compresses to ~300 bytes (GZIP bomb pattern) but exceeds the 128 KB cap
        val hugePayload = """{"title":"${"A".repeat(200_000)}"}"""
        val encoded = base64UrlEncode(gzipCompress(hugePayload.encodeToByteArray()))
        assertTrue(encoded.length < 4096)
        assertEquals(null, PlaylistShareUtils.importPlaylist(encoded))
    }

    @Test
    fun publicPlaylistShortLinksParseCleanly() {
        val shortUrl = publicPlaylistShareUrl("DOPRl")
        assertEquals("https://justlisten.cloud/playlist/DOPRl", shortUrl)

        val parsedHttps = assertNotNull(parseJustListenDeepLink(shortUrl))
        assertEquals("playlist/share", parsedHttps.path)
        assertEquals("DOPRl", parsedHttps.parameters["id"])

        val parsedScheme = assertNotNull(parseJustListenDeepLink("justlisten://playlist/share?id=DOPRl"))
        assertEquals("playlist/share", parsedScheme.path)
        assertEquals("DOPRl", parsedScheme.parameters["id"])
    }
}
