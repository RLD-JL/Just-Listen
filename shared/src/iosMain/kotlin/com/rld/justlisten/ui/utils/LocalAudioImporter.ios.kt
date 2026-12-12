@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.rld.justlisten.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.rld.justlisten.datalayer.localmedia.IosLocalMediaScanner
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UINavigationController
import platform.UIKit.UITabBarController
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UniformTypeIdentifiers.UTTypeAudio
import platform.UniformTypeIdentifiers.UTTypeFolder
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

private var activeAudioPickerDelegate: AudioDocumentPickerDelegate? = null

private class AudioDocumentPickerDelegate(
    private val onFinished: (Int) -> Unit,
) : NSObject(), UIDocumentPickerDelegateProtocol {

    override fun documentPicker(
        controller: UIDocumentPickerViewController,
        didPickDocumentsAtURLs: List<*>,
    ) {
        val urls = didPickDocumentsAtURLs.mapNotNull { it as? NSURL }
        val linked = IosLocalMediaScanner.registerBookmarks(urls)
        activeAudioPickerDelegate = null
        dispatch_async(dispatch_get_main_queue()) {
            onFinished(linked)
        }
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        activeAudioPickerDelegate = null
    }
}

private fun keyWindow(): UIWindow? = UIApplication.sharedApplication.connectedScenes
    .mapNotNull { it as? UIWindowScene }
    .flatMap { it.windows }
    .mapNotNull { it as? UIWindow }
    .firstOrNull { it.isKeyWindow() }

private tailrec fun topPresenter(controller: UIViewController?): UIViewController? {
    val next = when {
        controller?.presentedViewController != null -> controller.presentedViewController
        controller is UINavigationController -> controller.visibleViewController
        controller is UITabBarController -> controller.selectedViewController
        else -> null
    }
    return if (next == null) controller else topPresenter(next)
}

@Composable
actual fun rememberLocalAudioImporter(
    onImported: (importedCount: Int) -> Unit,
): (() -> Unit)? {
    val latestOnImported = rememberUpdatedState(onImported)
    return remember {
        {
            val presenter = topPresenter(keyWindow()?.rootViewController)
            if (presenter != null) {
                // asCopy = false links audio files or entire folders in place via
                // security-scoped bookmarks with zero file duplication.
                val picker = UIDocumentPickerViewController(
                    forOpeningContentTypes = listOf(UTTypeAudio, UTTypeFolder),
                    asCopy = false,
                )
                picker.allowsMultipleSelection = true
                val delegate = AudioDocumentPickerDelegate { count ->
                    latestOnImported.value(count)
                }
                activeAudioPickerDelegate = delegate
                picker.delegate = delegate
                presenter.presentViewController(picker, animated = true, completion = null)
            }
        }
    }
}
