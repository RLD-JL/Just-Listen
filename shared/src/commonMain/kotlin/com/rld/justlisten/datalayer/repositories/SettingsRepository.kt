package com.rld.justlisten.datalayer.repositories

import com.rld.justlisten.LocalDb
import com.rld.justlisten.database.settingsscreen.SettingsInfo
import com.rld.justlisten.datalayer.localdb.settingsscreen.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.roundToLong

interface SettingsRepository {
    val settingsFlow: StateFlow<SettingsInfo>
        get() = MutableStateFlow(getSettingsInfo())

    fun saveSettingsInfo(
        hasNavigationSupportOn: Boolean,
        isDarkThemeOn: Boolean,
        palletColor: String,
        customPrimary: String?,
        customSecondary: String?,
        customBackground: String?,
        customSurface: String?,
        isFirstLaunch: Boolean,
        isOngoingStreamEnabled: Boolean,
        isEqEnabled: Boolean = false,
        eqPreset: String = "Flat",
        eqBands: String = ""
    )

    fun saveAllSettings(
        hasNavigationSupportOn: Boolean,
        isDarkThemeOn: Boolean,
        palletColor: String,
        customPrimary: String?,
        customSecondary: String?,
        customBackground: String?,
        customSurface: String?,
        isFirstLaunch: Boolean,
        isOngoingStreamEnabled: Boolean,
        isEqEnabled: Boolean = false,
        eqPreset: String = "Flat",
        eqBands: String = "",
        isCrossfadeEnabled: Boolean = this.isCrossfadeEnabled,
        crossfadeDurationSeconds: Double = this.crossfadeDurationSeconds,
        crossfadeStyle: String = this.crossfadeStyle,
        isVolumeNormalizationEnabled: Boolean = this.isVolumeNormalizationEnabled,
        wifiOnlyPreload: Boolean = this.wifiOnlyPreload,
        wifiOnlyDownload: Boolean = this.wifiOnlyDownload,
        playbackSpeed: Float = this.playbackSpeed,
    ) {
        this.isCrossfadeEnabled = isCrossfadeEnabled
        this.crossfadeDurationSeconds = crossfadeDurationSeconds
        this.crossfadeStyle = crossfadeStyle
        this.isVolumeNormalizationEnabled = isVolumeNormalizationEnabled
        this.wifiOnlyPreload = wifiOnlyPreload
        this.wifiOnlyDownload = wifiOnlyDownload
        this.playbackSpeed = playbackSpeed
        saveSettingsInfo(
            hasNavigationSupportOn = hasNavigationSupportOn,
            isDarkThemeOn = isDarkThemeOn,
            palletColor = palletColor,
            customPrimary = customPrimary,
            customSecondary = customSecondary,
            customBackground = customBackground,
            customSurface = customSurface,
            isFirstLaunch = isFirstLaunch,
            isOngoingStreamEnabled = isOngoingStreamEnabled,
            isEqEnabled = isEqEnabled,
            eqPreset = eqPreset,
            eqBands = eqBands,
        )
    }

    fun getSettingsInfo(): SettingsInfo

    var isCrossfadeEnabled: Boolean
    var crossfadeDurationSeconds: Double
    var crossfadeStyle: String
    var isVolumeNormalizationEnabled: Boolean

    var wifiOnlyPreload: Boolean
        get() = getSettingsInfo().wifiOnlyPreload
        set(_) {}

    var wifiOnlyDownload: Boolean
        get() = getSettingsInfo().wifiOnlyDownload
        set(_) {}

    var playbackSpeed: Float
        get() = getSettingsInfo().playbackSpeed.toFloat()
        set(_) {}

    fun updateAutoplayEnabled(enabled: Boolean) {
        val current = getSettingsInfo()
        saveSettingsInfo(
            hasNavigationSupportOn = current.hasNavigationSupportOn,
            isDarkThemeOn = current.isDarkThemeOn,
            palletColor = current.palletColor,
            customPrimary = current.customPrimary,
            customSecondary = current.customSecondary,
            customBackground = current.customBackground,
            customSurface = current.customSurface,
            isFirstLaunch = current.isFirstLaunch,
            isOngoingStreamEnabled = enabled,
            isEqEnabled = current.isEqEnabled,
            eqPreset = current.eqPreset,
            eqBands = current.eqBands,
        )
    }

    fun updatePlaybackSpeed(speed: Float) {
        playbackSpeed = speed
    }

    fun updateWifiOnlyPreload(enabled: Boolean) {
        wifiOnlyPreload = enabled
    }

    fun updateWifiOnlyDownload(enabled: Boolean) {
        wifiOnlyDownload = enabled
    }

    fun blockUser(userId: String, username: String)
    fun unblockUser(userId: String)
    fun getBlockedUsers(): List<com.rld.justlisten.database.settingsscreen.BlockedUser>
    fun hideComment(commentId: String)
    fun unhideComment(commentId: String)
    fun getHiddenComments(): List<String>
}

class SettingsRepositoryImpl(
    private val localDb: LocalDb
) : SettingsRepository {

    private val _settingsFlow = MutableStateFlow(loadInitialSettings())
    override val settingsFlow: StateFlow<SettingsInfo> = _settingsFlow.asStateFlow()

    private fun loadInitialSettings(): SettingsInfo {
        return try {
            localDb.getSettingsInfo()
        } catch (_: Exception) {
            defaultSettingsInfo()
        }
    }

    override var isCrossfadeEnabled: Boolean
        get() = _settingsFlow.value.isCrossfadeEnabled
        set(value) {
            val current = _settingsFlow.value
            if (current.isCrossfadeEnabled == value) return
            localDb.updateCrossfadeSettings(
                enabled = value,
                durationSeconds = current.crossfadeDurationSeconds,
                style = current.crossfadeStyle,
            )
            _settingsFlow.update { it.copy(isCrossfadeEnabled = value) }
        }

    override var crossfadeDurationSeconds: Double
        get() = _settingsFlow.value.crossfadeDurationSeconds.toDouble()
        set(value) {
            val clamped = value.roundToLong().coerceAtLeast(1L)
            val current = _settingsFlow.value
            if (current.crossfadeDurationSeconds == clamped) return
            localDb.updateCrossfadeSettings(
                enabled = current.isCrossfadeEnabled,
                durationSeconds = clamped,
                style = current.crossfadeStyle,
            )
            _settingsFlow.update { it.copy(crossfadeDurationSeconds = clamped) }
        }

    override var crossfadeStyle: String
        get() = _settingsFlow.value.crossfadeStyle
        set(value) {
            val current = _settingsFlow.value
            if (current.crossfadeStyle == value) return
            localDb.updateCrossfadeSettings(
                enabled = current.isCrossfadeEnabled,
                durationSeconds = current.crossfadeDurationSeconds,
                style = value,
            )
            _settingsFlow.update { it.copy(crossfadeStyle = value) }
        }

    override var isVolumeNormalizationEnabled: Boolean
        get() = _settingsFlow.value.isVolumeNormalizationEnabled
        set(value) {
            if (_settingsFlow.value.isVolumeNormalizationEnabled == value) return
            localDb.updateVolumeNormalization(value)
            _settingsFlow.update { it.copy(isVolumeNormalizationEnabled = value) }
        }

    override var wifiOnlyPreload: Boolean
        get() = _settingsFlow.value.wifiOnlyPreload
        set(value) {
            if (_settingsFlow.value.wifiOnlyPreload == value) return
            localDb.updateWifiOnlyPreload(value)
            _settingsFlow.update { it.copy(wifiOnlyPreload = value) }
        }

    override var wifiOnlyDownload: Boolean
        get() = _settingsFlow.value.wifiOnlyDownload
        set(value) {
            if (_settingsFlow.value.wifiOnlyDownload == value) return
            localDb.updateWifiOnlyDownload(value)
            _settingsFlow.update { it.copy(wifiOnlyDownload = value) }
        }

    override var playbackSpeed: Float
        get() = _settingsFlow.value.playbackSpeed.toFloat()
        set(value) {
            val clamped = value.coerceIn(0.5f, 2.0f).toDouble()
            if (_settingsFlow.value.playbackSpeed == clamped) return
            localDb.updatePlaybackSpeed(clamped)
            _settingsFlow.update { it.copy(playbackSpeed = clamped) }
        }

    override fun saveSettingsInfo(
        hasNavigationSupportOn: Boolean,
        isDarkThemeOn: Boolean,
        palletColor: String,
        customPrimary: String?,
        customSecondary: String?,
        customBackground: String?,
        customSurface: String?,
        isFirstLaunch: Boolean,
        isOngoingStreamEnabled: Boolean,
        isEqEnabled: Boolean,
        eqPreset: String,
        eqBands: String
    ) {
        val current = _settingsFlow.value
        saveAllSettings(
            hasNavigationSupportOn = hasNavigationSupportOn,
            isDarkThemeOn = isDarkThemeOn,
            palletColor = palletColor,
            customPrimary = customPrimary,
            customSecondary = customSecondary,
            customBackground = customBackground,
            customSurface = customSurface,
            isFirstLaunch = isFirstLaunch,
            isOngoingStreamEnabled = isOngoingStreamEnabled,
            isEqEnabled = isEqEnabled,
            eqPreset = eqPreset,
            eqBands = eqBands,
            isCrossfadeEnabled = current.isCrossfadeEnabled,
            crossfadeDurationSeconds = current.crossfadeDurationSeconds.toDouble(),
            crossfadeStyle = current.crossfadeStyle,
            isVolumeNormalizationEnabled = current.isVolumeNormalizationEnabled,
            wifiOnlyPreload = current.wifiOnlyPreload,
            wifiOnlyDownload = current.wifiOnlyDownload,
            playbackSpeed = current.playbackSpeed.toFloat(),
        )
    }

    override fun saveAllSettings(
        hasNavigationSupportOn: Boolean,
        isDarkThemeOn: Boolean,
        palletColor: String,
        customPrimary: String?,
        customSecondary: String?,
        customBackground: String?,
        customSurface: String?,
        isFirstLaunch: Boolean,
        isOngoingStreamEnabled: Boolean,
        isEqEnabled: Boolean,
        eqPreset: String,
        eqBands: String,
        isCrossfadeEnabled: Boolean,
        crossfadeDurationSeconds: Double,
        crossfadeStyle: String,
        isVolumeNormalizationEnabled: Boolean,
        wifiOnlyPreload: Boolean,
        wifiOnlyDownload: Boolean,
        playbackSpeed: Float,
    ) {
        val durationSec = crossfadeDurationSeconds.roundToLong().coerceAtLeast(1L)
        val clampedSpeed = playbackSpeed.coerceIn(0.5f, 2.0f).toDouble()
        localDb.saveSettingsInfo(
            hasNavigationSupportOn = hasNavigationSupportOn,
            isDarkThemeOn = isDarkThemeOn,
            palletColor = palletColor,
            customPrimary = customPrimary,
            customSecondary = customSecondary,
            customBackground = customBackground,
            customSurface = customSurface,
            isFirstLaunch = isFirstLaunch,
            isOngoingStreamEnabled = isOngoingStreamEnabled,
            isEqEnabled = isEqEnabled,
            eqPreset = eqPreset,
            eqBands = eqBands,
            isCrossfadeEnabled = isCrossfadeEnabled,
            crossfadeDurationSeconds = durationSec,
            crossfadeStyle = crossfadeStyle,
            isVolumeNormalizationEnabled = isVolumeNormalizationEnabled,
            wifiOnlyPreload = wifiOnlyPreload,
            wifiOnlyDownload = wifiOnlyDownload,
            playbackSpeed = clampedSpeed,
        )
        _settingsFlow.value = SettingsInfo(
            id = 1L,
            hasNavigationSupportOn = hasNavigationSupportOn,
            isDarkThemeOn = isDarkThemeOn,
            palletColor = palletColor,
            customPrimary = customPrimary,
            customSecondary = customSecondary,
            customBackground = customBackground,
            customSurface = customSurface,
            isFirstLaunch = isFirstLaunch,
            isOngoingStreamEnabled = isOngoingStreamEnabled,
            isEqEnabled = isEqEnabled,
            eqPreset = eqPreset,
            eqBands = eqBands,
            isCrossfadeEnabled = isCrossfadeEnabled,
            crossfadeDurationSeconds = durationSec,
            crossfadeStyle = crossfadeStyle,
            isVolumeNormalizationEnabled = isVolumeNormalizationEnabled,
            wifiOnlyPreload = wifiOnlyPreload,
            wifiOnlyDownload = wifiOnlyDownload,
            playbackSpeed = clampedSpeed,
        )
    }

    override fun updateAutoplayEnabled(enabled: Boolean) {
        localDb.updateOngoingStreamEnabled(enabled)
        _settingsFlow.update { it.copy(isOngoingStreamEnabled = enabled) }
    }

    override fun updatePlaybackSpeed(speed: Float) {
        playbackSpeed = speed
    }

    override fun updateWifiOnlyPreload(enabled: Boolean) {
        wifiOnlyPreload = enabled
    }

    override fun updateWifiOnlyDownload(enabled: Boolean) {
        wifiOnlyDownload = enabled
    }

    override fun getSettingsInfo(): SettingsInfo {
        val loaded = localDb.getSettingsInfo()
        _settingsFlow.value = loaded
        return loaded
    }

    override fun blockUser(userId: String, username: String) {
        localDb.blockUser(userId, username)
    }

    override fun unblockUser(userId: String) {
        localDb.unblockUser(userId)
    }

    override fun getBlockedUsers(): List<com.rld.justlisten.database.settingsscreen.BlockedUser> {
        return localDb.getBlockedUsers()
    }

    override fun hideComment(commentId: String) {
        localDb.hideComment(commentId)
    }

    override fun unhideComment(commentId: String) {
        localDb.unhideComment(commentId)
    }

    override fun getHiddenComments(): List<String> {
        return localDb.getHiddenComments()
    }
}
