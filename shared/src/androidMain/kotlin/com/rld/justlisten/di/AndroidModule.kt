package com.rld.justlisten.di

import android.content.pm.ApplicationInfo
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.rld.justlisten.datalayer.DatabaseSchemaHelper
import com.rld.justlisten.datalayer.localmedia.AndroidLocalMediaScanner
import com.rld.justlisten.datalayer.localmedia.LocalMediaScanner
import com.rld.justlisten.datalayer.offline.AndroidOfflineCrypto
import com.rld.justlisten.datalayer.offline.AndroidOfflineDownloadManager
import com.rld.justlisten.datalayer.offline.OfflineAwareDataSourceFactory
import com.rld.justlisten.datalayer.offline.OfflineDownloadManager
import com.rld.justlisten.datalayer.offline.OfflineRepository
import com.rld.justlisten.datalayer.repositories.SyncRetryScheduler
import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.datalayer.webservices.AudiusHostProvider
import com.rld.justlisten.media.AndroidMusicPlayer
import com.rld.justlisten.media.MusicPlayer
import com.rld.justlisten.media.exoplayer.MusicPreloader
import com.rld.justlisten.media.exoplayer.MusicServiceConnection
import com.rld.justlisten.media.exoplayer.MusicSource
import com.rld.justlisten.ui.utils.AndroidSleepTimerService
import com.rld.justlisten.ui.utils.SleepTimerService
import com.rld.justlisten.util.AndroidPkceCrypto
import com.rld.justlisten.util.AndroidSecureStorage
import com.rld.justlisten.util.PkceCrypto
import com.rld.justlisten.util.SecureStorage
import com.rld.justlisten.workers.AndroidSyncRetryScheduler
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import java.io.File

@OptIn(UnstableApi::class)
fun androidModule(apiKey: String = "") = module {

    single<SecureStorage> { AndroidSecureStorage(androidContext()) }

    single<PkceCrypto> { AndroidPkceCrypto() }

    single<SyncRetryScheduler> { AndroidSyncRetryScheduler(androidContext()) }

    single {
        val isDebuggable =
            (androidContext().applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        ApiClient(
            apiKey = apiKey,
            secureStorage = get(),
            enableVerboseLogging = isDebuggable,
            hostProvider = AudiusHostProvider.shared,
        )
    }

    single<SqlDriver> {
        AndroidSqliteDriver(DatabaseSchemaHelper.SafeSchema, androidContext(), "Local.db")
    }
    single {
        DatabaseSchemaHelper.createDatabase(get())
    }

    single { OfflineRepository(get()) }
    single { AndroidOfflineCrypto(androidContext()) }
    single<OfflineDownloadManager> {
        AndroidOfflineDownloadManager(
            context = androidContext(),
            offlineRepository = get(),
            offlineCrypto = get(),
            settingsRepository = get(),
            apiKey = apiKey,
            hostProvider = AudiusHostProvider.shared,
        )
    }
    single<LocalMediaScanner> { AndroidLocalMediaScanner(androidContext()) }

    single { MusicSource() }
    single {
        AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()
    }
    single {
        val evictor = LeastRecentlyUsedCacheEvictor(150 * 1024 * 1024L)
        val databaseProvider = StandaloneDatabaseProvider(androidContext())
        SimpleCache(File(androidContext().cacheDir, "media"), evictor, databaseProvider)
    }
    single {
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
        CacheDataSource.Factory()
            .setCache(get<SimpleCache>())
            .setUpstreamDataSourceFactory(httpDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }
    single {
        OfflineAwareDataSourceFactory(
            context = androidContext(),
            offlineDownloadManager = get(),
            offlineCrypto = get(),
            cacheDataSourceFactory = get(),
        )
    }
    single { MusicPreloader(get(), get(), androidContext()) }
    single { MusicServiceConnection(get(), lazy { get<MusicPreloader>() }, androidContext()) }
    single<SleepTimerService> { AndroidSleepTimerService(androidContext(), get()) }
    single<MusicPlayer> { AndroidMusicPlayer(get(), get(), get()) }
}
