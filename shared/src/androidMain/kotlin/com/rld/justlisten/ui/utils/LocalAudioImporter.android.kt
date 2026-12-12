package com.rld.justlisten.ui.utils

import androidx.compose.runtime.Composable

@Composable
actual fun rememberLocalAudioImporter(
    onImported: (importedCount: Int) -> Unit,
): (() -> Unit)? = null
