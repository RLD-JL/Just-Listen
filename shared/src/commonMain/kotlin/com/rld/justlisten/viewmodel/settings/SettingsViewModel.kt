package com.rld.justlisten.viewmodel.settings

import androidx.lifecycle.viewModelScope
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.repositories.SessionState
import com.rld.justlisten.datalayer.repositories.SettingsRepository
import com.rld.justlisten.datalayer.repositories.SyncRepository
import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.viewmodel.BaseScreenViewModel
import com.rld.justlisten.viewmodel.screens.settings.SettingsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
    private val syncRepository: SyncRepository,
    @Suppress("UNUSED_PARAMETER")
    private val apiClient: ApiClient? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BaseScreenViewModel() {
    private data class EqualizerDraft(
        val enabled: Boolean,
        val preset: String,
        val bands: List<Float>,
    )

    private var equalizerPreviewOriginal: EqualizerDraft? = null
    private var sessionRestorationJob: Job? = null
    private val persistMutex = Mutex()

    private val _settingsState = MutableStateFlow(SettingsState())
    val settingsState: StateFlow<SettingsState> = _settingsState.asStateFlow()

    init {
        loadSettings()

        // Check/refresh an existing session on launch. Guest is already a
        // resolved state, so it does not need a network request.
        if (authRepository.sessionState.value !is SessionState.Guest) {
            startSessionRestoration()
        }

        // Collect session state
        viewModelScope.launch {
            authRepository.sessionState.collect { session ->
                _settingsState.update { state ->
                    state.copy(
                        sessionState = session,
                        isSessionRecoveryExhausted = if (session is SessionState.Restoring) {
                            state.isSessionRecoveryExhausted
                        } else {
                            false
                        },
                    )
                }
            }
        }

        // Collect sync state
        viewModelScope.launch {
            syncRepository.syncState.collect { sync ->
                _settingsState.update { it.copy(syncState = sync) }
            }
        }

        // Keep autoplay & playback speed in sync if updated from PlayerViewModel
        viewModelScope.launch {
            settingsRepository.settingsFlow.drop(1).collect { persisted ->
                if (equalizerPreviewOriginal == null) {
                    _settingsState.update { state ->
                        state.copy(
                            isOngoingStreamEnabled = persisted.isOngoingStreamEnabled,
                            playbackSpeed = persisted.playbackSpeed.toFloat(),
                        )
                    }
                }
            }
        }
    }

    private fun loadSettings() {
        viewModelScope.launch {
            try {
                val saved = withContext(ioDispatcher) {
                    settingsRepository.getSettingsInfo()
                }
                val blocked = withContext(ioDispatcher) {
                    settingsRepository.getBlockedUsers()
                }
                val hidden = withContext(ioDispatcher) {
                    settingsRepository.getHiddenComments()
                }
                val bands = try {
                    saved.eqBands.split(",").map { it.toFloat() }
                } catch (_: Exception) {
                    listOf(0f, 0f, 0f, 0f, 0f)
                }
                _settingsState.update {
                    it.copy(
                        hasSupportNavigationOn = saved.hasNavigationSupportOn,
                        blockedUsers = blocked,
                        hiddenComments = hidden,
                        isDarkThemeOn = saved.isDarkThemeOn,
                        palletColor = saved.palletColor,
                        customPrimary = saved.customPrimary,
                        customSecondary = saved.customSecondary,
                        customBackground = saved.customBackground,
                        customSurface = saved.customSurface,
                        isFirstLaunch = saved.isFirstLaunch,
                        isOngoingStreamEnabled = saved.isOngoingStreamEnabled,
                        isEqEnabled = saved.isEqEnabled,
                        eqPreset = saved.eqPreset,
                        eqBands = bands,
                        isCrossfadeEnabled = saved.isCrossfadeEnabled,
                        crossfadeDurationSeconds = saved.crossfadeDurationSeconds.toDouble(),
                        crossfadeStyle = saved.crossfadeStyle,
                        isVolumeNormalizationEnabled = saved.isVolumeNormalizationEnabled,
                        wifiOnlyPreload = saved.wifiOnlyPreload,
                        wifiOnlyDownload = saved.wifiOnlyDownload,
                        playbackSpeed = saved.playbackSpeed.toFloat(),
                        useLiquidGlassNavigation = com.rld.justlisten.ui.utils.isLiquidGlassNavigationEnabled(),
                        isSettingsLoaded = true
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // First run — use defaults
                _settingsState.update {
                    it.copy(
                        useLiquidGlassNavigation = com.rld.justlisten.ui.utils.isLiquidGlassNavigationEnabled(),
                        isSettingsLoaded = true
                    )
                }
            }
        }
    }

    private fun persistSettings() {
        com.rld.justlisten.ui.utils.setLiquidGlassNavigationEnabled(_settingsState.value.useLiquidGlassNavigation)
        viewModelScope.launch(ioDispatcher) {
            persistMutex.withLock {
                val state = _settingsState.value
                settingsRepository.saveAllSettings(
                    hasNavigationSupportOn = state.hasSupportNavigationOn,
                    isDarkThemeOn = state.isDarkThemeOn,
                    palletColor = state.palletColor,
                    customPrimary = state.customPrimary,
                    customSecondary = state.customSecondary,
                    customBackground = state.customBackground,
                    customSurface = state.customSurface,
                    isFirstLaunch = state.isFirstLaunch,
                    isOngoingStreamEnabled = state.isOngoingStreamEnabled,
                    isEqEnabled = state.isEqEnabled,
                    eqPreset = state.eqPreset,
                    eqBands = state.eqBands.joinToString(","),
                    isCrossfadeEnabled = state.isCrossfadeEnabled,
                    crossfadeDurationSeconds = state.crossfadeDurationSeconds,
                    crossfadeStyle = state.crossfadeStyle,
                    isVolumeNormalizationEnabled = state.isVolumeNormalizationEnabled,
                    wifiOnlyPreload = state.wifiOnlyPreload,
                    wifiOnlyDownload = state.wifiOnlyDownload,
                    playbackSpeed = state.playbackSpeed,
                )
            }
        }
    }

    fun onEqToggled(enabled: Boolean) {
        _settingsState.update { it.copy(isEqEnabled = enabled) }
        persistSettings()
    }

    fun onEqPresetSelected(preset: String) {
        val presets = mapOf(
            "Flat" to listOf(0f, 0f, 0f, 0f, 0f),
            "Bass Booster" to listOf(6f, 4f, 0f, 0f, 0f),
            "Rock" to listOf(4f, 2f, -2f, 2f, 5f),
            "Pop" to listOf(-2f, 1f, 4f, 2f, -2f),
            "Classical" to listOf(4f, 2f, 0f, 3f, 4f),
            "Vocal Booster" to listOf(-3f, 0f, 5f, 4f, -1f)
        )
        val bands = presets[preset] ?: listOf(0f, 0f, 0f, 0f, 0f)
        _settingsState.update { it.copy(eqPreset = preset, eqBands = bands) }
        persistSettings()
    }

    fun onEqBandChanged(index: Int, value: Float) {
        var updated = false
        _settingsState.update { state ->
            val currentBands = state.eqBands.toMutableList()
            if (index in currentBands.indices) {
                currentBands[index] = value
                updated = true
                state.copy(eqPreset = "Custom", eqBands = currentBands)
            } else {
                state
            }
        }
        if (updated) {
            persistSettings()
        }
    }

    fun onEqualizerSettingsChanged(enabled: Boolean, preset: String, bands: List<Float>) {
        saveEqualizerPreview(enabled, preset, bands)
    }

    fun previewEqualizerSettings(enabled: Boolean, preset: String, bands: List<Float>) {
        if (equalizerPreviewOriginal == null) {
            val current = _settingsState.value
            equalizerPreviewOriginal = EqualizerDraft(
                enabled = current.isEqEnabled,
                preset = current.eqPreset,
                bands = current.eqBands.toList(),
            )
        }
        _settingsState.update {
            it.copy(
                isEqEnabled = enabled,
                eqPreset = preset,
                eqBands = bands.toList(),
            )
        }
    }

    fun cancelEqualizerPreview() {
        val original = equalizerPreviewOriginal ?: return
        equalizerPreviewOriginal = null
        _settingsState.update {
            it.copy(
                isEqEnabled = original.enabled,
                eqPreset = original.preset,
                eqBands = original.bands,
            )
        }
    }

    fun saveEqualizerPreview(enabled: Boolean, preset: String, bands: List<Float>) {
        equalizerPreviewOriginal = null
        _settingsState.update {
            it.copy(
                isEqEnabled = enabled,
                eqPreset = preset,
                eqBands = bands.toList(),
            )
        }
        persistSettings()
    }

    fun onOngoingStreamToggled(enabled: Boolean) {
        _settingsState.update { it.copy(isOngoingStreamEnabled = enabled) }
        persistSettings()
    }

    fun onCrossfadeToggled(enabled: Boolean) {
        _settingsState.update { it.copy(isCrossfadeEnabled = enabled) }
        persistSettings()
    }

    fun onVolumeNormalizationToggled(enabled: Boolean) {
        _settingsState.update { it.copy(isVolumeNormalizationEnabled = enabled) }
        persistSettings()
    }

    fun onCrossfadeDurationChanged(duration: Double) {
        _settingsState.update { it.copy(crossfadeDurationSeconds = duration) }
        persistSettings()
    }

    fun onCrossfadeStyleChanged(style: String) {
        _settingsState.update { it.copy(crossfadeStyle = style) }
        persistSettings()
    }

    fun onWifiOnlyPreloadToggled(enabled: Boolean) {
        _settingsState.update { it.copy(wifiOnlyPreload = enabled) }
        persistSettings()
    }

    fun onWifiOnlyDownloadToggled(enabled: Boolean) {
        _settingsState.update { it.copy(wifiOnlyDownload = enabled) }
        persistSettings()
    }

    fun onPlaybackSpeedChanged(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        _settingsState.update { it.copy(playbackSpeed = clamped) }
        persistSettings()
    }

    fun getAuthUrl(redirectUri: String): String {
        return authRepository.getAuthUrl(redirectUri)
    }

    fun onLiquidGlassNavigationToggled(enabled: Boolean) {
        _settingsState.update { it.copy(useLiquidGlassNavigation = enabled) }
        persistSettings()
    }

    fun loginWithCode(code: String, redirectUri: String) {
        sessionRestorationJob?.cancel()
        sessionRestorationJob = null
        viewModelScope.launch {
            _settingsState.update {
                it.copy(
                    isLoading = true,
                    isSessionRecoveryExhausted = false,
                )
            }
            val success = authRepository.loginWithCode(code, redirectUri)
            _settingsState.update { it.copy(isLoading = false) }
            if (success) {
                completeOnboarding()
            } else if (authRepository.sessionState.value is SessionState.Restoring) {
                startSessionRestoration()
            }
        }
    }

    fun retrySessionRestoration() {
        if (authRepository.sessionState.value !is SessionState.Guest) {
            startSessionRestoration()
        }
    }

    private fun startSessionRestoration() {
        if (sessionRestorationJob?.isActive == true) return

        _settingsState.update { it.copy(isSessionRecoveryExhausted = false) }
        sessionRestorationJob = viewModelScope.launch {
            // A cached profile is available offline, but its credentials still
            // need validation on launch and when returning to the foreground.
            if (authRepository.sessionState.value is SessionState.Authenticated) {
                authRepository.refreshSession()
            }
            for (delayMs in SESSION_RESTORE_DELAYS_MS) {
                if (authRepository.sessionState.value !is SessionState.Restoring) return@launch
                if (delayMs > 0L) delay(delayMs)
                if (authRepository.sessionState.value !is SessionState.Restoring) return@launch

                authRepository.refreshSession()
                if (authRepository.sessionState.value !is SessionState.Restoring) return@launch
            }

            if (authRepository.sessionState.value is SessionState.Restoring) {
                _settingsState.update {
                    it.copy(
                        isSessionRecoveryExhausted = true,
                    )
                }
            }
        }
    }

    fun logout() {
        authRepository.logout()
        syncRepository.clearQueue()
    }

    fun completeOnboarding() {
        _settingsState.update { it.copy(isFirstLaunch = false) }
        persistSettings()
    }

    fun retryFailedSync() {
        syncRepository.triggerSync()
    }

    fun clearFailedSync() {
        syncRepository.clearQueue()
    }

    fun onDarkModeToggled(isDarkThemeOn: Boolean) {
        _settingsState.update { it.copy(isDarkThemeOn = isDarkThemeOn) }
        persistSettings()
    }

    fun onSupportToggled(hasSupportNavigationOn: Boolean) {
        _settingsState.update { it.copy(hasSupportNavigationOn = hasSupportNavigationOn) }
        persistSettings()
    }

    fun onPaletteSelected(color: String) {
        _settingsState.update { it.copy(palletColor = color) }
        persistSettings()
    }

    fun updateCustomColors(primary: String?, secondary: String?, background: String?, surface: String?) {
        _settingsState.update {
            it.copy(
                customPrimary = primary,
                customSecondary = secondary,
                customBackground = background,
                customSurface = surface,
                palletColor = "Custom"
            )
        }
        persistSettings()
    }

    fun blockUser(userId: String, username: String) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                settingsRepository.blockUser(userId, username)
            }
            val blocked = withContext(ioDispatcher) {
                settingsRepository.getBlockedUsers()
            }
            _settingsState.update { it.copy(blockedUsers = blocked) }
        }
    }

    fun unblockUser(userId: String) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                settingsRepository.unblockUser(userId)
            }
            val blocked = withContext(ioDispatcher) {
                settingsRepository.getBlockedUsers()
            }
            _settingsState.update { it.copy(blockedUsers = blocked) }
        }
    }

    fun hideComment(commentId: String) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                settingsRepository.hideComment(commentId)
            }
            val hidden = withContext(ioDispatcher) {
                settingsRepository.getHiddenComments()
            }
            _settingsState.update { it.copy(hiddenComments = hidden) }
        }
    }

    fun unhideComment(commentId: String) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                settingsRepository.unhideComment(commentId)
            }
            val hidden = withContext(ioDispatcher) {
                settingsRepository.getHiddenComments()
            }
            _settingsState.update { it.copy(hiddenComments = hidden) }
        }
    }
}

private val SESSION_RESTORE_DELAYS_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L)
