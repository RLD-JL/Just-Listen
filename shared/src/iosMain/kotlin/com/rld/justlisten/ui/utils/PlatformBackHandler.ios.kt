package com.rld.justlisten.ui.utils

import androidx.compose.runtime.Composable

@Composable
actual fun PlatformBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
) {
    // No-op on iOS; native navigation & swipe gestures handle back dismissal.
}
