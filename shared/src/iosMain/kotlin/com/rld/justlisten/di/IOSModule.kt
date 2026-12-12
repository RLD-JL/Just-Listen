package com.rld.justlisten.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import co.touchlab.kermit.Logger
import com.rld.justlisten.datalayer.DatabaseSchemaHelper
import com.rld.justlisten.datalayer.localmedia.IosLocalMediaScanner
import com.rld.justlisten.datalayer.localmedia.LocalMediaScanner
import com.rld.justlisten.datalayer.offline.IosOfflineCrypto
import com.rld.justlisten.datalayer.offline.IosOfflineDownloadManager
import com.rld.justlisten.datalayer.offline.OfflineDownloadManager
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.repositories.SyncRepository
import com.rld.justlisten.datalayer.repositories.SyncRetryScheduler
import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.datalayer.webservices.AudiusHostProvider
import com.rld.justlisten.media.IOSMusicPlayer
import com.rld.justlisten.media.MusicPlayer
import com.rld.justlisten.media.PlayHistoryTracker
import com.rld.justlisten.ui.utils.IosSleepTimerService
import com.rld.justlisten.ui.utils.SleepTimerService
import com.rld.justlisten.util.DeepLinkRouter
import com.rld.justlisten.util.IosPkceCrypto
import com.rld.justlisten.util.IosSecureStorage
import com.rld.justlisten.util.IosSyncRetryScheduler
import com.rld.justlisten.util.PkceCrypto
import com.rld.justlisten.util.SecureStorage
import com.rld.justlisten.viewmodel.settings.SettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.koin.mp.KoinPlatform

private val iosBackgroundSyncScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * iOS-specific Koin module for providing iOS-only dependencies.
 */
fun iosModule() = module {
    single<SqlDriver> {
        NativeSqliteDriver(DatabaseSchemaHelper.SafeSchema, "Local.db")
    }

    single<SecureStorage> {
        IosSecureStorage()
    }

    single<PkceCrypto> {
        IosPkceCrypto()
    }

    single<SyncRetryScheduler> {
        IosSyncRetryScheduler()
    }

    single {
        DatabaseSchemaHelper.createDatabase(get())
    }

    single {
        IosOfflineCrypto()
    }

    single {
        IosOfflineDownloadManager(
            localDb = get(),
            settingsRepository = get(),
            hostProvider = AudiusHostProvider.shared,
            crypto = get(),
        )
    }

    single<OfflineDownloadManager> {
        get<IosOfflineDownloadManager>()
    }

    single<LocalMediaScanner> {
        IosLocalMediaScanner()
    }

    single<SleepTimerService> {
        IosSleepTimerService()
    }

    // Provide MusicPlayer implementation for iOS (decoupled from SettingsViewModel)
    single<MusicPlayer> {
        IOSMusicPlayer(
            favoritesRepository = get(),
            settingsRepository = get(),
            offlineDownloadManager = get(),
            sleepTimerService = get(),
            hostProvider = AudiusHostProvider.shared,
        )
    }
}

// Swift bridge helper to start Koin on iOS
fun initKoin(apiKey: String = "") {
    try {
        val key = apiKey.ifEmpty { com.rld.justlisten.BuildConfig.AUDIUS_API_KEY }
        val koinApplication = startKoin {
            modules(
                iosModule(),
                appModule(),
                module {
                    single {
                        ApiClient(
                            apiKey = key,
                            secureStorage = get(),
                            hostProvider = AudiusHostProvider.shared,
                        )
                    }
                },
            )
        }

        // PlayHistoryTracker starts collecting playback state in its initializer.
        // Koin singletons are lazy, so resolve it explicitly at app startup; otherwise
        // iOS never creates the tracker and Music Insights remains empty.
        koinApplication.koin.get<PlayHistoryTracker>()
    } catch (e: Exception) {
        Logger.e(e) { "Koin initialization failed on iOS launch" }
        throw e
    }
}

fun loginWithCode(code: String, redirectUri: String) {
    try {
        val settingsViewModel = KoinPlatform.getKoin().get<SettingsViewModel>()
        settingsViewModel.loginWithCode(code, redirectUri)
    } catch (e: Exception) {
        Logger.e(e) { "Unable to complete iOS loginWithCode" }
    }
}

fun iosHandleOAuthCallback(code: String, state: String?) {
    iosHandleOAuthCallback(code, state, "justlisten://oauth/callback")
}

fun iosHandleOAuthCallback(code: String, state: String?, redirectUri: String) {
    try {
        val koin = KoinPlatform.getKoin()
        val authRepository = koin.get<AuthRepository>()
        if (!authRepository.validateAndConsumeOAuthState(state)) {
            Logger.w { "iosHandleOAuthCallback: Rejected OAuth callback due to invalid or missing state" }
            return
        }
        val settingsViewModel = koin.get<SettingsViewModel>()
        settingsViewModel.loginWithCode(code, redirectUri)
    } catch (e: Exception) {
        Logger.e(e) { "Unable to handle iOS OAuth callback" }
    }
}

/**
 * Swift bridge for `BGTaskScheduler` background sync task (`com.rld.justlisten.sync`).
 * Returns a cancellation callback suitable for `BGTask.expirationHandler`.
 */
fun iosHandleBackgroundSyncTask(onComplete: (Boolean) -> Unit): () -> Unit {
    val job = iosBackgroundSyncScope.launch {
        val success = try {
            val syncRepository = KoinPlatform.getKoin().get<SyncRepository>()
            syncRepository.runPendingSync()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(e) { "iosHandleBackgroundSyncTask failed" }
            false
        }
        onComplete(success)
    }
    return { job.cancel() }
}

fun retrySessionRestoration() {
    try {
        val settingsViewModel = KoinPlatform.getKoin().get<SettingsViewModel>()
        settingsViewModel.retrySessionRestoration()
    } catch (e: Exception) {
        Logger.e(e) { "Unable to retry iOS session restoration" }
    }
}

fun handleDeepLink(url: String) {
    try {
        DeepLinkRouter.handleDeepLink(url)
    } catch (e: Exception) {
        Logger.e(e) { "Unable to handle iOS deep link" }
    }
}
