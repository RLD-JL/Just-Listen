package com.rld.justlisten.datalayer.offline

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.rld.justlisten.LocalDb
import com.rld.justlisten.datalayer.Repository
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineRepositoryTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var db: LocalDb
    private lateinit var repository: OfflineRepository

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        LocalDb.Schema.create(driver)
        db = LocalDb(
            driver,
            Repository.addPlaylistAdapter,
            Repository.libraryAdapter,
            Repository.playlistDetailAdapter,
            Repository.syncQueueAdapter,
        )
        repository = OfflineRepository(db)
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun hashedFileNameForTrackIsDeterministicOpaqueSha256Bin() {
        val trackId = "secret_track_12345"
        val first = OfflineRepository.hashedFileNameForTrack(trackId)
        val second = OfflineRepository.hashedFileNameForTrack(trackId)
        val other = OfflineRepository.hashedFileNameForTrack("another_track_67890")

        assertEquals(first, second)
        assertNotEquals(first, other)
        assertTrue(first.endsWith(".bin"))
        assertEquals(68, first.length) // 64 hex chars + ".bin"
        assertTrue(Regex("^[0-9a-f]{64}\\.bin$").matches(first))

        // Must never leak raw trackId or recognizable audio extensions
        assertFalse(first.contains(trackId))
        assertFalse(first.contains(".mp3", ignoreCase = true))
        assertFalse(first.contains(".m4a", ignoreCase = true))
        assertFalse(first.contains(".aac", ignoreCase = true))
        assertFalse(first.contains(".wav", ignoreCase = true))

        // Verify FIPS 180-4 SHA-256 test vector for "abc"
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad.bin",
            OfflineRepository.hashedFileNameForTrack("abc"),
        )
    }

    @Test
    fun upsertAndStatusTransitionsPersistAndDecodeTrackMetadata() {
        val item = playlistItem("track-42", "Midnight Echoes", "Nova", durationSec = 215)

        repository.upsertTrack(
            item = item,
            status = OfflineDownloadStatus.QUEUED,
            playlistId = "pl-chill",
        )

        val queuedRow = assertNotNull(repository.getOfflineTrackRow("track-42"))
        assertEquals(OfflineRepository.hashedFileNameForTrack("track-42"), queuedRow.hashedFileName)
        assertEquals(OfflineDownloadStatus.QUEUED.name, queuedRow.status)
        assertTrue(repository.getCompletedOfflineTracks().isEmpty())

        repository.updateStatus("track-42", OfflineDownloadStatus.DOWNLOADING)
        assertEquals(
            OfflineDownloadStatus.DOWNLOADING,
            repository.getOfflineTrackInfo("track-42")?.status,
        )

        repository.markCompleted(
            trackId = "track-42",
            fileSizeBytes = 5_242_880L,
            downloadedAt = 1_700_000_000L,
        )

        val completed = assertNotNull(repository.getOfflineTrackInfo("track-42"))
        assertEquals(OfflineDownloadStatus.COMPLETED, completed.status)
        assertEquals("Midnight Echoes", completed.title)
        assertEquals("Nova", completed.artistName)
        assertEquals(215_000L, completed.durationMs)
        assertEquals(5_242_880L, completed.fileSizeBytes)
        assertEquals(1_700_000_000L, completed.downloadedAt)
        assertEquals("pl-chill", completed.playlistId)
        assertNotNull(completed.playlistItem)
        assertEquals(listOf("track-42"), repository.getCompletedOfflineTracks().map { it.trackId })
    }

    @Test
    fun totalStorageBytesCountsOnlyCompletedTracksAndUpdatesOnRemovalAndClearAll() = runBlocking {
        repository.upsertTrack(playlistItem("t1", "Song 1", "A"), status = OfflineDownloadStatus.QUEUED)
        repository.markCompleted("t1", fileSizeBytes = 1_000_000L, downloadedAt = 100L)

        repository.upsertTrack(playlistItem("t2", "Song 2", "B"), status = OfflineDownloadStatus.QUEUED)
        repository.markCompleted("t2", fileSizeBytes = 2_500_000L, downloadedAt = 200L)

        // Non-completed statuses should NOT contribute to totalStorageBytes
        repository.upsertTrack(
            playlistItem("t3", "Song 3", "C"),
            status = OfflineDownloadStatus.DOWNLOADING,
            fileSizeBytes = 9_000_000L,
        )
        repository.upsertTrack(
            playlistItem("t4", "Song 4", "D"),
            status = OfflineDownloadStatus.QUEUED,
            fileSizeBytes = 500_000L,
        )
        repository.upsertTrack(
            playlistItem("t5", "Song 5", "E"),
            status = OfflineDownloadStatus.FAILED,
            fileSizeBytes = 750_000L,
        )

        assertEquals(3_500_000L, repository.getTotalOfflineBytes())
        assertEquals(3_500_000L, repository.observeTotalStorageBytes().first())
        assertEquals(5, repository.getAllOfflineTracks().size)
        assertEquals(2, repository.getCompletedOfflineTracks().size)

        // Delete a single completed track
        repository.deleteTrack("t1")
        assertNull(repository.getOfflineTrackInfo("t1"))
        assertEquals(2_500_000L, repository.getTotalOfflineBytes())

        // Clear all tracks
        repository.deleteAllTracks()
        assertTrue(repository.getAllOfflineTracks().isEmpty())
        assertEquals(0L, repository.getTotalOfflineBytes())
    }

    private fun playlistItem(
        id: String,
        title: String,
        artist: String,
        durationSec: Int = 180,
    ) = PlaylistItem(
        _data = PlayListModel(
            id = id,
            title = title,
            user = UserModel(username = artist, id = "artist-$id"),
            songImgList = SongIconList(
                songImageURL150px = "https://creatornode.audius.co/content/$id/150x150.jpg",
                songImageURL480px = "https://creatornode.audius.co/content/$id/480x480.jpg",
                songImageURL1000px = "https://creatornode.audius.co/content/$id/1000x1000.jpg",
            ),
            duration = durationSec,
        ),
        isFavorite = true,
    )
}
