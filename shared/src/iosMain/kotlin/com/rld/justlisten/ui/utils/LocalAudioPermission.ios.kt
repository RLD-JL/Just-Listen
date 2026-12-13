package com.rld.justlisten.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

@Composable
actual fun rememberLocalAudioPermissionRequester(
    onResult: (granted: Boolean) -> Unit,
): () -> Unit {
    val latestOnResult = rememberUpdatedState(onResult)
    return remember {
        { latestOnResult.value(true) }
    }
}
