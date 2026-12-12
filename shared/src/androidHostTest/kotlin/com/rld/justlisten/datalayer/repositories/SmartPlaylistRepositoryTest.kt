package com.rld.justlisten.datalayer.repositories

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.rld.justlisten.LocalDb
import com.rld.justlisten.datalayer.Repository
import com.rld.justlisten.datalayer.localdb.libraryscreen.insertPlayLog
import com.rld.justlisten.datalayer.localdb.libraryscreen.saveSongToFavorites
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartPlaylistRepositoryTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var db: LocalDb
    private lateinit var repository: SmartPlaylistRepositoryImpl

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
        repository = SmartPlaylistRepositoryImpl(db)
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun defaultRulesAreSeededOnceOnFirstRead() = runBlocking {
        val seeded = repository.getAllSmartPlaylists()
        assertEquals(3, seeded.size)
        assertEquals(
            setOf("Heavy Rotation", "Favorites Mix", "Recent Discoveries"),
            seeded.map { it.name }.toSet(),
        )
        assertTrue(seeded.all { it.isDefault })

        // Subsequent reads do not duplicate default rules
        val secondRead = repository.getAllSmartPlaylists()
        assertEquals(3, secondRead.size)
    }

    @Test
    fun customRuleCrudSavesUpdatesObservesAndDeletes() = runBlocking {
        // Seed defaults first
        repository.getAllSmartPlaylists()

        val custom = SmartPlaylist(
            id = "custom_gym",
            name = "  Gym Bangers  ",
            ruleType = SmartPlaylistRuleType.MOST_PLAYED,
            minPlayCount = 2,
            favoritesOnly = true,
            recentDays = 0,
            genreFilter = "Electronic",
            maxTracks = 500, // Should clamp to 200
            createdAt = 1_700_000_000L,
        )
        repository.saveSmartPlaylist(custom)

        val afterCreate = repository.observeSmartPlaylists().first()
        val stored = afterCreate.first { it.id == "custom_gym" }
        assertFalse(stored.isDefault)
        assertEquals("Gym Bangers", stored.name)
        assertEquals(200, stored.maxTracks)
        assertTrue(stored.favoritesOnly)

        // Update existing custom rule
        repository.saveSmartPlaylist(stored.copy(name = "Cardio Mix", minPlayCount = 5, maxTracks = 25))
        val updated = repository.getAllSmartPlaylists().first { it.id == "custom_gym" }
        assertEquals("Cardio Mix", updated.name)
        assertEquals(5, updated.minPlayCount)
        assertEquals(25, updated.maxTracks)

        // Delete custom rule
        repository.deleteSmartPlaylist("custom_gym")
        val afterDelete = repository.getAllSmartPlaylists()
        assertTrue(afterDelete.none { it.id == "custom_gym" })
        assertEquals(3, afterDelete.size)
    }

    @Test
    fun evaluateMostPlayedFiltersByMinPlayCountFavoritesAndMaxTracks() = runBlocking {
        val now = kotlin.time.Clock.System.now().epochSeconds
        seedTrack("heavy-fav", "Heavy Fav", isFavorite = true)
        seedTrack("heavy-nonfav", "Heavy NonFav", isFavorite = false)
        seedTrack("light-fav", "Light Fav", isFavorite = true)

        repeat(5) { db.insertPlayLog("heavy-fav", now - it * 60L, 180L, completed = true) }
        repeat(4) { db.insertPlayLog("heavy-nonfav", now - it * 60L, 180L, completed = true) }
        db.insertPlayLog("light-fav", now - 60L, 180L, completed = true)
        // Incomplete plays should not count toward completed play total
        repeat(5) { db.insertPlayLog("light-fav", now - 120L, 10L, completed = false) }

        val heavyRotation = repository.getAllSmartPlaylists().first { it.name == "Heavy Rotation" }
        val result = repository.evaluateSmartPlaylist(heavyRotation)
        assertEquals(listOf("heavy-fav", "heavy-nonfav"), result.map { it.id })
        assertTrue(result[0].isFavorite)
        assertFalse(result[1].isFavorite)

        val favHeavy = heavyRotation.copy(id = "custom_fav_heavy", favoritesOnly = true)
        assertEquals(listOf("heavy-fav"), repository.evaluateSmartPlaylist(favHeavy).map { it.id })
    }

    @Test
    fun evaluateFavoritesRespectsFavoriteRowsAndOptionalHistoryConstraints() = runBlocking {
        val now = kotlin.time.Clock.System.now().epochSeconds
        val sixtyDaysAgo = now - 60 * 86_400L

        seedTrack("fav-hot", "Fav Hot", isFavorite = true)
        seedTrack("fav-old", "Fav Old", isFavorite = true)
        seedTrack("fav-unplayed", "Fav Unplayed", isFavorite = true)
        seedTrack("non-fav", "Non Fav", isFavorite = false)

        repeat(3) { db.insertPlayLog("fav-hot", now - 3_600L - it * 60L, 200L, completed = true) }
        db.insertPlayLog("fav-old", sixtyDaysAgo, 200L, completed = true)
        repeat(4) { db.insertPlayLog("non-fav", now - 600L, 200L, completed = true) }

        val favoritesMix = repository.getAllSmartPlaylists().first { it.name == "Favorites Mix" }
        val allFavorites = repository.evaluateSmartPlaylist(favoritesMix)
        assertEquals(setOf("fav-hot", "fav-old", "fav-unplayed"), allFavorites.map { it.id }.toSet())
        assertTrue(allFavorites.all { it.isFavorite })

        val recentActiveFavorites = SmartPlaylist(
            id = "custom_recent_favs",
            name = "Recent Active Favorites",
            ruleType = SmartPlaylistRuleType.FAVORITES,
            minPlayCount = 2,
            favoritesOnly = true,
            recentDays = 30,
            maxTracks = 10,
        )
        assertEquals(listOf("fav-hot"), repository.evaluateSmartPlaylist(recentActiveFavorites).map { it.id })
    }

    @Test
    fun evaluateRecentFiltersByRecentDaysCutoffAndPreservesMostRecentOrder() = runBlocking {
        val now = kotlin.time.Clock.System.now().epochSeconds
        val fiveDaysAgo = now - 5 * 86_400L
        val fortyFiveDaysAgo = now - 45 * 86_400L

        seedTrack("recent-fav", "Recent Fav", isFavorite = true)
        seedTrack("recent-other", "Recent Other", isFavorite = false)
        seedTrack("stale-track", "Stale Track", isFavorite = true)

        db.insertPlayLog("recent-fav", now - 1_200L, 190L, completed = true)
        db.insertPlayLog("recent-other", fiveDaysAgo, 180L, completed = true)
        db.insertPlayLog("stale-track", fortyFiveDaysAgo, 180L, completed = true)

        val recentDiscoveries = repository.getAllSmartPlaylists().first { it.name == "Recent Discoveries" }
        val recentResult = repository.evaluateSmartPlaylist(recentDiscoveries)
        assertEquals(listOf("recent-fav", "recent-other"), recentResult.map { it.id })

        val recentFavsOnly = recentDiscoveries.copy(id = "custom_recent_fav", favoritesOnly = true)
        assertEquals(listOf("recent-fav"), repository.evaluateSmartPlaylist(recentFavsOnly).map { it.id })

        val cappedRecent = recentDiscoveries.copy(id = "custom_recent_cap", maxTracks = 1)
        assertEquals(listOf("recent-fav"), repository.evaluateSmartPlaylist(cappedRecent).map { it.id })
    }

    private fun seedTrack(id: String, title: String, isFavorite: Boolean) {
        db.saveSongToFavorites(
            id = id,
            title = title,
            user = UserModel(username = "Artist", id = "artist-1"),
            songImgList = SongIconList(),
            playlistName = "Library",
            isFavorite = isFavorite,
        )
    }
}
