@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
)

package com.rld.justlisten.media

import co.touchlab.kermit.Logger
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.AVFAudio.*
import platform.Foundation.*
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_monitor_t
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create

/**
 * Manages iOS `AVAudioSession` activation/deactivation, audio interruptions,
 * route changes, MediaServicesWereLost/Reset notifications, and reactive
 * IPv4+IPv6 network connectivity via `NWPathMonitor`.
 */
internal class IosAudioSessionManager(
    private val onPauseRequested: () -> Unit,
    private val onResumeRequested: () -> Unit,
    private val onMediaServicesLost: () -> Unit,
    private val onMediaServicesReset: () -> Unit,
) {
    private val _isConnected = MutableStateFlow(true)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _networkError = MutableStateFlow(false)
    val networkError: StateFlow<Boolean> = _networkError.asStateFlow()

    private val _isOnWifi = MutableStateFlow(true)
    val isOnWifi: StateFlow<Boolean> = _isOnWifi.asStateFlow()

    private var interruptionObserver: Any? = null
    private var routeChangeObserver: Any? = null
    private var mediaServicesLostObserver: Any? = null
    private var mediaServicesResetObserver: Any? = null
    private var pathMonitor: nw_path_monitor_t = null

    fun start() {
        configureAudioSession(activate = false)
        registerObservers()
        startNetworkMonitor()
    }

    fun configureAudioSession(activate: Boolean): Boolean {
        return try {
            val audioSession = AVAudioSession.sharedInstance()
            var succeeded = true
            memScoped {
                val categoryError = alloc<ObjCObjectVar<NSError?>>()
                audioSession.setCategory(AVAudioSessionCategoryPlayback, error = categoryError.ptr)
                categoryError.value?.let {
                    succeeded = false
                    Logger.e { "IosAudioSessionManager: setCategory failed: ${it.localizedDescription}" }
                }

                if (activate) {
                    val activeError = alloc<ObjCObjectVar<NSError?>>()
                    audioSession.setActive(true, error = activeError.ptr)
                    activeError.value?.let {
                        succeeded = false
                        Logger.e { "IosAudioSessionManager: setActive(true) failed: ${it.localizedDescription}" }
                    }
                }
            }
            succeeded
        } catch (e: Exception) {
            Logger.e(e) { "IosAudioSessionManager: Audio session setup error" }
            false
        }
    }

    fun deactivateAudioSession() {
        try {
            val audioSession = AVAudioSession.sharedInstance()
            memScoped {
                val err = alloc<ObjCObjectVar<NSError?>>()
                audioSession.setActive(
                    active = false,
                    withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation,
                    error = err.ptr,
                )
            }
        } catch (e: Exception) {
            Logger.w(e) { "IosAudioSessionManager: deactivateAudioSession error" }
        }
    }

    private fun registerObservers() {
        val notificationCenter = NSNotificationCenter.defaultCenter

        mediaServicesLostObserver = notificationCenter.addObserverForName(
            name = AVAudioSessionMediaServicesWereLostNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            onMediaServicesLost()
        }

        mediaServicesResetObserver = notificationCenter.addObserverForName(
            name = AVAudioSessionMediaServicesWereResetNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            onMediaServicesReset()
        }

        interruptionObserver = notificationCenter.addObserverForName(
            name = AVAudioSessionInterruptionNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val userInfo = notification?.userInfo ?: return@addObserverForName
            val typeNum = userInfo[AVAudioSessionInterruptionTypeKey] as? NSNumber ?: return@addObserverForName
            when (typeNum.unsignedLongValue) {
                AVAudioSessionInterruptionTypeBegan -> {
                    onPauseRequested()
                }
                AVAudioSessionInterruptionTypeEnded -> {
                    val optionsNum = userInfo[AVAudioSessionInterruptionOptionKey] as? NSNumber
                    val options = optionsNum?.unsignedLongValue ?: 0UL
                    if ((options and AVAudioSessionInterruptionOptionShouldResume) != 0UL) {
                        if (configureAudioSession(activate = true)) {
                            onResumeRequested()
                        }
                    }
                }
            }
        }

        routeChangeObserver = notificationCenter.addObserverForName(
            name = AVAudioSessionRouteChangeNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val userInfo = notification?.userInfo ?: return@addObserverForName
            val reasonNum = userInfo[AVAudioSessionRouteChangeReasonKey] as? NSNumber ?: return@addObserverForName
            if (reasonNum.unsignedLongValue == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
                onPauseRequested()
            }
        }
    }

    private fun startNetworkMonitor() {
        val monitor = nw_path_monitor_create() ?: return
        pathMonitor = monitor
        val queue = dispatch_queue_create("com.rld.justlisten.player.network", null)
        nw_path_monitor_set_update_handler(monitor) { path ->
            val connected = path != null && nw_path_get_status(path) == nw_path_status_satisfied
            val wifiOrWired = path != null && connected && (
                nw_path_uses_interface_type(path, nw_interface_type_wifi) ||
                    nw_path_uses_interface_type(path, nw_interface_type_wired)
                )
            dispatch_async(dispatch_get_main_queue()) {
                if (_isConnected.value != connected) {
                    _isConnected.value = connected
                    _networkError.value = !connected
                }
                if (_isOnWifi.value != wifiOrWired) {
                    _isOnWifi.value = wifiOrWired
                }
            }
        }
        nw_path_monitor_set_queue(monitor, queue)
        nw_path_monitor_start(monitor)
    }

    fun release() {
        pathMonitor?.let { nw_path_monitor_cancel(it) }
        pathMonitor = null

        val notificationCenter = NSNotificationCenter.defaultCenter
        interruptionObserver?.let { notificationCenter.removeObserver(it) }
        routeChangeObserver?.let { notificationCenter.removeObserver(it) }
        mediaServicesLostObserver?.let { notificationCenter.removeObserver(it) }
        mediaServicesResetObserver?.let { notificationCenter.removeObserver(it) }

        interruptionObserver = null
        routeChangeObserver = null
        mediaServicesLostObserver = null
        mediaServicesResetObserver = null
    }
}
