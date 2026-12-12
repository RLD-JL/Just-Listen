package com.rld.justlisten.ui.utils

import androidx.compose.runtime.Composable

/**
 * Returns a platform audio-file importer lambda when the platform requires
 * user-selected file import into app-accessible storage (iOS Files picker),
 * or `null` on platforms that scan the device media store directly (Android).
 */
@Composable
expect fun rememberLocalAudioImporter(
    onImported: (importedCount: Int) -> Unit,
): (() -> Unit)?
