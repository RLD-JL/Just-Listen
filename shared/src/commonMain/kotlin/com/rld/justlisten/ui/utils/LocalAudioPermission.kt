package com.rld.justlisten.ui.utils

import androidx.compose.runtime.Composable

/**
 * Returns an on-demand launcher that requests local audio library permission ONLY when
 * invoked (never on app install/launch), calling [onResult] with whether permission was granted.
 */
@Composable
expect fun rememberLocalAudioPermissionRequester(
    onResult: (granted: Boolean) -> Unit,
): () -> Unit
