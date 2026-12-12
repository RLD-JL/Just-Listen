@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
)

package com.rld.justlisten.util

import co.touchlab.kermit.Logger
import com.rld.justlisten.datalayer.repositories.SyncRepository
import com.rld.justlisten.datalayer.repositories.SyncRetryScheduler
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import org.koin.mp.KoinPlatform
import platform.BackgroundTasks.BGAppRefreshTaskRequest
import platform.BackgroundTasks.BGTaskScheduler
import platform.Foundation.*
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_monitor_t
import platform.Network.nw_path_status_satisfied
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create

/**
 * iOS background sync retry scheduler combining:
 * 1. `BGTaskScheduler` (`BGAppRefreshTaskRequest` for `com.rld.justlisten.sync`)
 *    so pending sync mutations drain even when the app is suspended.
 * 2. `NWPathMonitor` connectivity recovery so pending retries fire immediately
 *    as soon as network connectivity returns while the app is active.
 */
class IosSyncRetryScheduler(
    private val triggerSyncNow: () -> Unit = {
        try {
            KoinPlatform.getKoin().get<SyncRepository>().triggerSync()
        } catch (e: Exception) {
            Logger.w(e) { "IosSyncRetryScheduler: Unable to resolve SyncRepository for connectivity retry" }
        }
    },
) : SyncRetryScheduler {

    @kotlin.concurrent.Volatile
    private var hasPendingRetry: Boolean = false

    @kotlin.concurrent.Volatile
    private var wasOffline: Boolean = false

    private var pathMonitor: nw_path_monitor_t = null

    init {
        startConnectivityMonitor()
    }

    override fun scheduleRetry(delayMs: Long) {
        hasPendingRetry = true
        submitBackgroundRefreshTask(delayMs)
    }

    override fun cancelRetry() {
        hasPendingRetry = false
        try {
            BGTaskScheduler.sharedScheduler().cancelTaskRequestWithIdentifier(SYNC_TASK_IDENTIFIER)
        } catch (e: Exception) {
            Logger.w(e) { "IosSyncRetryScheduler: Failed cancelling BGTask request" }
        }
    }

    fun release() {
        pathMonitor?.let { nw_path_monitor_cancel(it) }
        pathMonitor = null
    }

    private fun submitBackgroundRefreshTask(delayMs: Long) {
        try {
            val request = BGAppRefreshTaskRequest(identifier = SYNC_TASK_IDENTIFIER)
            val delaySeconds = maxOf(delayMs / 1000.0, MIN_BG_REFRESH_DELAY_SEC)
            request.earliestBeginDate = NSDate.dateWithTimeIntervalSinceNow(delaySeconds)

            memScoped {
                val err = alloc<ObjCObjectVar<NSError?>>()
                val submitted = BGTaskScheduler.sharedScheduler().submitTaskRequest(
                    taskRequest = request,
                    error = err.ptr,
                )
                if (!submitted) {
                    val reason = err.value?.localizedDescription ?: "unknown error"
                    // Note: iOS Simulator does not support BGTaskScheduler submission and returns error code 1.
                    Logger.w { "IosSyncRetryScheduler: BGTaskScheduler submit failed: $reason" }
                }
            }
        } catch (e: Exception) {
            Logger.w(e) { "IosSyncRetryScheduler: Exception submitting BGAppRefreshTaskRequest" }
        }
    }

    private fun startConnectivityMonitor() {
        val monitor = nw_path_monitor_create() ?: return
        pathMonitor = monitor
        val queue = dispatch_queue_create("com.rld.justlisten.sync.network", null)
        nw_path_monitor_set_update_handler(monitor) { path ->
            val satisfied = path != null && nw_path_get_status(path) == nw_path_status_satisfied
            if (!satisfied) {
                wasOffline = true
            } else {
                val shouldRetry = hasPendingRetry && wasOffline
                wasOffline = false
                if (shouldRetry) {
                    dispatch_async(dispatch_get_main_queue()) {
                        triggerSyncNow()
                    }
                }
            }
        }
        nw_path_monitor_set_queue(monitor, queue)
        nw_path_monitor_start(monitor)
    }

    companion object {
        const val SYNC_TASK_IDENTIFIER = "com.rld.justlisten.sync"
        private const val MIN_BG_REFRESH_DELAY_SEC = 15.0
    }
}
