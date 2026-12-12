package com.rld.justlisten.ui.utils

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker

@Composable
actual fun rememberDevicePosture(): DevicePosture {
    val context = LocalContext.current
    val density = LocalDensity.current
    val activity = remember(context) { context.findActivity() }
    var posture by remember { mutableStateOf<DevicePosture>(DevicePosture.Normal) }

    LaunchedEffect(activity, density) {
        if (activity == null) {
            posture = DevicePosture.Normal
            return@LaunchedEffect
        }
        try {
            WindowInfoTracker.getOrCreate(activity)
                .windowLayoutInfo(activity)
                .collect { layoutInfo ->
                    val foldingFeature = layoutInfo.displayFeatures
                        .filterIsInstance<FoldingFeature>()
                        .firstOrNull()
                    posture = when {
                        foldingFeature == null -> DevicePosture.Normal
                        foldingFeature.orientation == FoldingFeature.Orientation.HORIZONTAL &&
                            (foldingFeature.state == FoldingFeature.State.HALF_OPENED || foldingFeature.isSeparating) -> {
                            with(density) {
                                DevicePosture.Tabletop(
                                    hingeTopDp = foldingFeature.bounds.top.toDp().value,
                                    hingeBottomDp = foldingFeature.bounds.bottom.toDp().value,
                                )
                            }
                        }
                        foldingFeature.orientation == FoldingFeature.Orientation.VERTICAL &&
                            (foldingFeature.state == FoldingFeature.State.HALF_OPENED || foldingFeature.isSeparating) -> {
                            with(density) {
                                DevicePosture.BookMode(
                                    hingeLeftDp = foldingFeature.bounds.left.toDp().value,
                                    hingeRightDp = foldingFeature.bounds.right.toDp().value,
                                    isSeparating = foldingFeature.isSeparating,
                                )
                            }
                        }
                        else -> DevicePosture.Normal
                    }
                }
        } catch (_: Throwable) {
            posture = DevicePosture.Normal
        }
    }

    return posture
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
