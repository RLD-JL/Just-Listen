package com.rld.justlisten.android

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.ui.JustListenApp
import com.rld.justlisten.viewmodel.settings.SettingsViewModel
import org.koin.mp.KoinPlatform

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val splashScreen = installSplashScreen()
        val settingsViewModel = KoinPlatform.getKoin().get<SettingsViewModel>()
        splashScreen.setKeepOnScreenCondition {
            !settingsViewModel.settingsState.value.isSettingsLoaded
        }

        setContent {
            JustListenAppContent()
        }

        handleIntent(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: android.content.Intent?) {
        val data: android.net.Uri? = intent?.data
        if (data != null) {
            if (data.scheme == "justlisten" && data.host == "oauth") {
                val code = data.getQueryParameter("code")
                val state = data.getQueryParameter("state")
                if (code != null) {
                    val redirectUri = "justlisten://oauth/callback"
                    try {
                        val koin = KoinPlatform.getKoin()
                        val authRepository = koin.get<AuthRepository>()
                        if (!authRepository.validateAndConsumeOAuthState(state)) {
                            Log.w("MainActivity", "Rejected OAuth callback due to invalid or missing state")
                            return
                        }
                        val settingsViewModel = koin.get<SettingsViewModel>()
                        settingsViewModel.loginWithCode(code, redirectUri)
                    } catch (e: Exception) {
                        Log.e("MainActivity", "Error handling OAuth callback", e)
                    }
                }
            } else if (
                data.scheme == "justlisten" ||
                (data.scheme == "https" && data.host == "justlisten.cloud")
            ) {
                com.rld.justlisten.util.DeepLinkRouter.handleDeepLink(data.toString())
            }
        }
    }
}

@Composable
fun JustListenAppContent() {
    JustListenApp()
}
