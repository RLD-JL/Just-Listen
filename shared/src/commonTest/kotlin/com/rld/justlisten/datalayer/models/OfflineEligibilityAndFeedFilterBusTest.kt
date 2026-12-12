package com.rld.justlisten.datalayer.models

import com.rld.justlisten.navigation.FeedFilterBus
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineEligibilityAndFeedFilterBusTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun canDownloadOfflineOnlyWhenArtistEnabledAndNotGated() {
        val openDownload = json.decodeFromString(
            PlayListModel.serializer(),
            """{"id":"t1","title":"Open","is_downloadable":true,"is_download_gated":false}""",
        )
        assertTrue(openDownload.canDownloadOffline)
        assertTrue(PlaylistItem(_data = openDownload).isDownloadable)

        val gatedDownload = json.decodeFromString(
            PlayListModel.serializer(),
            """{"id":"t2","title":"Gated","is_downloadable":true,"is_download_gated":true}""",
        )
        assertFalse(gatedDownload.canDownloadOffline)
        assertFalse(PlaylistItem(_data = gatedDownload).isDownloadable)

        val disabledDownload = json.decodeFromString(
            PlayListModel.serializer(),
            """{"id":"t3","title":"Disabled","is_downloadable":false,"is_download_gated":false}""",
        )
        assertFalse(disabledDownload.canDownloadOffline)
        assertFalse(PlaylistItem(_data = disabledDownload).isDownloadable)

        val omittedFlags = json.decodeFromString(
            PlayListModel.serializer(),
            """{"id":"t4","title":"Default"}""",
        )
        assertFalse(omittedFlags.canDownloadOffline)
        assertFalse(PlaylistItem(_data = omittedFlags).isDownloadable)
    }

    @Test
    fun feedFilterBusDispatchesAndClearsPendingFilters() {
        FeedFilterBus.pendingFilter.value?.let { FeedFilterBus.clear(it.id) }
        assertNull(FeedFilterBus.pendingFilter.value)

        FeedFilterBus.dispatch(category = null, timeRange = null)
        assertNull(FeedFilterBus.pendingFilter.value)

        FeedFilterBus.dispatch(category = "Electronic", timeRange = "MONTH")
        val pending = assertNotNull(FeedFilterBus.pendingFilter.value)
        assertEquals("Electronic", pending.category)
        assertEquals("MONTH", pending.timeRange)

        FeedFilterBus.clear(pending.id)
        assertNull(FeedFilterBus.pendingFilter.value)
    }
}
