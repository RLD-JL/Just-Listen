@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.rld.justlisten.ui.utils

import kotlinx.cinterop.useContents
import platform.UIKit.*
import platform.CoreGraphics.CGRectMake
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import co.touchlab.kermit.Logger

actual fun showToast(message: String) {
    Logger.i { "iOS Toast: $message" }
    dispatch_async(dispatch_get_main_queue()) {
        val window = UIApplication.sharedApplication.connectedScenes
            .mapNotNull { it as? UIWindowScene }
            .flatMap { it.windows }
            .mapNotNull { it as? UIWindow }
            .firstOrNull { it.isKeyWindow() }
            ?: return@dispatch_async
        val view: UIView = window
        
        val screenBounds = window.bounds
        val width = screenBounds.useContents { size.width }
        val height = screenBounds.useContents { size.height }
        
        val toastLabel = UILabel().apply {
            backgroundColor = UIColor.blackColor.colorWithAlphaComponent(0.85)
            textColor = UIColor.whiteColor
            textAlignment = NSTextAlignmentCenter
            font = UIFont.systemFontOfSize(14.0)
            text = message
            alpha = 0.0
            layer.cornerRadius = 12.0
            clipsToBounds = true
            userInteractionEnabled = false
        }
        
        val toastWidth = (width - 40.0).coerceAtMost(300.0)
        val toastHeight = 45.0
        val toastX = (width - toastWidth) / 2.0
        val safeBottom = window.safeAreaInsets.useContents { bottom }
        // Position above the native iOS 26+ Liquid Glass tab bar + mini-player accessory.
        val toastY = (height - 155.0 - safeBottom).coerceAtLeast(80.0)
        
        toastLabel.setFrame(CGRectMake(toastX, toastY, toastWidth, toastHeight))
        view.addSubview(toastLabel)
        
        UIView.animateWithDuration(
            duration = 0.3,
            animations = {
                toastLabel.alpha = 1.0
            },
            completion = { _ ->
                UIView.animateWithDuration(
                    duration = 0.3,
                    delay = 2.0,
                    options = 0UL,
                    animations = {
                        toastLabel.alpha = 0.0
                    },
                    completion = { _ ->
                        toastLabel.removeFromSuperview()
                    }
                )
            }
        )
    }
}
