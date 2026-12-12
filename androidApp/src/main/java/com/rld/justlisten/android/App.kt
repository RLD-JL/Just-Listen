package com.rld.justlisten.android

import android.app.Application
import com.rld.justlisten.di.androidModule
import com.rld.justlisten.di.appModule
import com.rld.justlisten.media.PlayHistoryTracker
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class JustListenApp : Application() {
    override fun onCreate() {
        super.onCreate()

        val koinApp = startKoin {
            androidContext(this@JustListenApp)
            modules(androidModule(BuildConfig.AUDIUS_API_KEY), appModule())
        }

        // Eagerly resolve PlayHistoryTracker so Music Insights tracks playback from launch
        koinApp.koin.get<PlayHistoryTracker>()
    }
}
