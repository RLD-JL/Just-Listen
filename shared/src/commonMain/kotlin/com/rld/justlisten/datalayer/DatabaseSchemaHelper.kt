package com.rld.justlisten.datalayer

import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import co.touchlab.kermit.Logger
import com.rld.justlisten.LocalDb

object DatabaseSchemaHelper {

    /**
     * Durable user-data tables that must NEVER be silently dropped on migration
     * or sanity-check errors.
     */
    private val PROTECTED_TABLES = setOf(
        "Library",
        "PlayHistory",
        "AddPlaylist",
        "SettingsInfo",
        "UserProfileOverrides",
        "BlockedUser",
        "HiddenComment",
        "SyncQueue",
        "FavoriteSyncAccount",
        "FavoriteSyncBaseline",
        "FavoriteSyncDeviceState",
        "FavoriteTrackIdentity",
        "OfflineTrack",
        "SmartPlaylistRule",
        "PlaybackSession",
    )

    /**
     * Expendable cache tables that can safely be recreated individually if missing
     * or corrupted without losing durable user data.
     */
    private val CACHE_TABLE_DDL: Map<String, String> = mapOf(
        "PlaylistDetail" to """
            CREATE TABLE IF NOT EXISTS PlaylistDetail (
                id TEXT NOT NULL PRIMARY KEY,
                title TEXT NOT NULL,
                playlistName TEXT NOT NULL,
                songImgList TEXT NOT NULL,
                user TEXT NOT NULL
            );
        """.trimIndent(),
        "SearchScreenInfo" to """
            CREATE TABLE IF NOT EXISTS SearchScreenInfo (
                searchFor TEXT NOT NULL PRIMARY KEY
            );
        """.trimIndent(),
    )

    val SafeSchema: SqlSchema<QueryResult.Value<Unit>> = object : SqlSchema<QueryResult.Value<Unit>> {
        override val version: Long get() = LocalDb.Schema.version

        override fun create(driver: SqlDriver): QueryResult.Value<Unit> {
            return LocalDb.Schema.create(driver)
        }

        override fun migrate(
            driver: SqlDriver,
            oldVersion: Long,
            newVersion: Long,
            vararg callbacks: AfterVersion
        ): QueryResult.Value<Unit> {
            return try {
                LocalDb.Schema.migrate(driver, oldVersion, newVersion, *callbacks)
            } catch (firstError: Exception) {
                Logger.e(firstError) {
                    "SafeSchema: Database migration failed from v$oldVersion to v$newVersion; retrying once without dropping user tables"
                }
                try {
                    LocalDb.Schema.migrate(driver, oldVersion, newVersion, *callbacks)
                } catch (retryError: Exception) {
                    Logger.e(retryError) {
                        "SafeSchema: Retry migration failed from v$oldVersion to v$newVersion. Preserving all user tables and ensuring cache tables exist."
                    }
                    ensureCacheTablesExist(driver)
                    QueryResult.Value(Unit)
                }
            }
        }
    }

    fun createDatabase(driver: SqlDriver): LocalDb {
        val db = LocalDb(
            driver,
            Repository.addPlaylistAdapter,
            Repository.libraryAdapter,
            Repository.playlistDetailAdapter,
            Repository.syncQueueAdapter
        )

        // Verify durable user tables without ever dropping them.
        verifyProtectedTable("SyncQueue") {
            db.syncQueueQueries.getPendingTasks("").executeAsList()
        }
        verifyProtectedTable("SettingsInfo") {
            db.settingsScreenQueries.getSettingsInfo().executeAsOneOrNull()
        }

        // Verify expendable cache tables individually; only recreate a specific
        // cache table if it is missing or corrupted.
        verifyOrRecreateCacheTable(driver, "PlaylistDetail") {
            db.playlistDetailQueries.getPlaylistDetail().executeAsList()
        }
        verifyOrRecreateCacheTable(driver, "SearchScreenInfo") {
            db.searchScreenInfoQueries.getSearchScreenInfo().executeAsList()
        }

        return db
    }

    private fun verifyProtectedTable(tableName: String, check: () -> Unit) {
        try {
            check()
        } catch (firstError: Exception) {
            Logger.w(firstError) {
                "DatabaseSchemaHelper: Sanity check failed for protected table '$tableName'; retrying once (table will NOT be dropped)"
            }
            try {
                check()
            } catch (retryError: Exception) {
                Logger.e(retryError) {
                    "DatabaseSchemaHelper: Protected table '$tableName' failed sanity check on retry; preserving existing data"
                }
            }
        }
    }

    private fun verifyOrRecreateCacheTable(
        driver: SqlDriver,
        tableName: String,
        check: () -> Unit,
    ) {
        require(tableName !in PROTECTED_TABLES) {
            "Refusing to recreate protected table '$tableName'"
        }
        try {
            check()
        } catch (e: Exception) {
            Logger.w(e) {
                "DatabaseSchemaHelper: Cache table '$tableName' check failed; recreating only '$tableName'"
            }
            recreateCacheTable(driver, tableName)
        }
    }

    private fun ensureCacheTablesExist(driver: SqlDriver) {
        CACHE_TABLE_DDL.forEach { (tableName, ddl) ->
            if (tableName in PROTECTED_TABLES) return@forEach
            try {
                driver.execute(null, ddl, 0)
            } catch (e: Exception) {
                Logger.w(e) { "DatabaseSchemaHelper: Failed ensuring cache table '$tableName'" }
            }
        }
    }

    private fun recreateCacheTable(driver: SqlDriver, tableName: String) {
        require(tableName !in PROTECTED_TABLES) {
            "Refusing to drop protected table '$tableName'"
        }
        val ddl = CACHE_TABLE_DDL[tableName] ?: return
        try {
            driver.execute(null, "DROP TABLE IF EXISTS $tableName;", 0)
            driver.execute(null, ddl, 0)
        } catch (e: Exception) {
            Logger.e(e) { "DatabaseSchemaHelper: Failed recreating cache table '$tableName'" }
        }
    }
}
