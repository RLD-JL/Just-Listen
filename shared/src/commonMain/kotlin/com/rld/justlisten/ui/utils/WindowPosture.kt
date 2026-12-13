package com.rld.justlisten.ui.utils

import androidx.compose.runtime.Composable

/**
 * Describes the physical foldable / dual-screen posture of the host window.
 */
sealed interface DevicePosture {
    /** Standard flat single-pane display (phones, unfolded flat tablets/foldables without separating hinge). */
    data object Normal : DevicePosture

    /**
     * Horizontal hinge splitting the screen into top and bottom panes
     * (e.g., Galaxy Z Fold / Pixel Fold half-opened in Tabletop mode).
     */
    data class Tabletop(
        val hingeTopDp: Float,
        val hingeBottomDp: Float,
    ) : DevicePosture

    /**
     * Vertical hinge splitting the screen into left and right panes
     * (e.g., Surface Duo physical gap, or Galaxy Z Fold / Pixel Fold half-opened in Book mode).
     */
    data class BookMode(
        val hingeLeftDp: Float,
        val hingeRightDp: Float,
        val isSeparating: Boolean,
    ) : DevicePosture
}

@Composable
expect fun rememberDevicePosture(): DevicePosture
