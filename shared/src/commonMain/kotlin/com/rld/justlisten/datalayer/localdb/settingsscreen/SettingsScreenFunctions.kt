package com.rld.justlisten.datalayer.localdb.settingsscreen

import com.rld.justlisten.LocalDb
import com.rld.justlisten.database.settingsscreen.SettingsInfo

fun defaultSettingsInfo(): SettingsInfo = SettingsInfo(
    id = 1L,
    hasNavigationSupportOn = false,
    isDarkThemeOn = true,
    palletColor = "Pink",
    customPrimary = null,
    customSecondary = null,
    customBackground = null,
    customSurface = null,
    isFirstLaunch = true,
    isOngoingStreamEnabled = true,
    isEqEnabled = false,
    eqPreset = "Flat",
    eqBands = "0.0,0.0,0.0,0.0,0.0",
    isCrossfadeEnabled = false,
    crossfadeDurationSeconds = 5L,
    crossfadeStyle = "Smooth Blend",
    isVolumeNormalizationEnabled = false,
    wifiOnlyPreload = false,
    wifiOnlyDownload = true,
    playbackSpeed = 1.0,
)

fun LocalDb.saveSettingsInfo(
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
    isCrossfadeEnabled: Boolean = false,
    crossfadeDurationSeconds: Long = 5L,
    crossfadeStyle: String = "Smooth Blend",
    isVolumeNormalizationEnabled: Boolean = false,
    wifiOnlyPreload: Boolean = false,
    wifiOnlyDownload: Boolean = true,
    playbackSpeed: Double = 1.0,
) {
    settingsScreenQueries.transaction {
        settingsScreenQueries.upsertSettingsInfo(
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
            crossfadeDurationSeconds = crossfadeDurationSeconds,
            crossfadeStyle = crossfadeStyle,
            isVolumeNormalizationEnabled = isVolumeNormalizationEnabled,
            wifiOnlyPreload = wifiOnlyPreload,
            wifiOnlyDownload = wifiOnlyDownload,
            playbackSpeed = playbackSpeed,
        )
    }
}

fun LocalDb.updateOngoingStreamEnabled(enabled: Boolean) {
    settingsScreenQueries.transaction {
        settingsScreenQueries.updateOngoingStreamEnabled(isOngoingStreamEnabled = enabled)
    }
}

fun LocalDb.updatePlaybackSpeed(speed: Double) {
    settingsScreenQueries.transaction {
        settingsScreenQueries.updatePlaybackSpeed(playbackSpeed = speed)
    }
}

fun LocalDb.updateWifiOnlyPreload(enabled: Boolean) {
    settingsScreenQueries.transaction {
        settingsScreenQueries.updateWifiOnlyPreload(wifiOnlyPreload = enabled)
    }
}

fun LocalDb.updateWifiOnlyDownload(enabled: Boolean) {
    settingsScreenQueries.transaction {
        settingsScreenQueries.updateWifiOnlyDownload(wifiOnlyDownload = enabled)
    }
}

fun LocalDb.updateCrossfadeSettings(enabled: Boolean, durationSeconds: Long, style: String) {
    settingsScreenQueries.transaction {
        settingsScreenQueries.updateCrossfadeSettings(
            isCrossfadeEnabled = enabled,
            crossfadeDurationSeconds = durationSeconds,
            crossfadeStyle = style,
        )
    }
}

fun LocalDb.updateVolumeNormalization(enabled: Boolean) {
    settingsScreenQueries.transaction {
        settingsScreenQueries.updateVolumeNormalization(isVolumeNormalizationEnabled = enabled)
    }
}

fun LocalDb.getSettingsInfo(): SettingsInfo {
    return settingsScreenQueries.getSettingsInfo().executeAsOneOrNull() ?: defaultSettingsInfo()
}

fun LocalDb.blockUser(userId: String, username: String) {
    settingsScreenQueries.transaction {
        settingsScreenQueries.insertBlockedUser(userId, username)
    }
}

fun LocalDb.unblockUser(userId: String) {
    settingsScreenQueries.transaction {
        settingsScreenQueries.deleteBlockedUser(userId)
    }
}

fun LocalDb.getBlockedUsers(): List<com.rld.justlisten.database.settingsscreen.BlockedUser> {
    return settingsScreenQueries.getBlockedUsers().executeAsList()
}

fun LocalDb.hideComment(commentId: String) {
    settingsScreenQueries.transaction {
        settingsScreenQueries.insertHiddenComment(commentId)
    }
}

fun LocalDb.unhideComment(commentId: String) {
    settingsScreenQueries.transaction {
        settingsScreenQueries.deleteHiddenComment(commentId)
    }
}

fun LocalDb.getHiddenComments(): List<String> {
    return settingsScreenQueries.getHiddenComments().executeAsList()
}