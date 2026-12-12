package com.rld.justlisten.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class FeedFilterRequest(
    val id: Long,
    val category: String?,
    val timeRange: String?,
)

/**
 * Coordinates cross-tab Feed filter handoffs (e.g. tapping the list button on
 * Playlists to jump into the Feed tab with the selected genre and time range)
 * on platforms whose top-level tabs retain separate navigation stacks (iOS).
 */
object FeedFilterBus {
    private var nextId = 0L
    private val _pendingFilter = MutableStateFlow<FeedFilterRequest?>(null)
    val pendingFilter: StateFlow<FeedFilterRequest?> = _pendingFilter.asStateFlow()

    fun dispatch(category: String?, timeRange: String?) {
        if (category == null && timeRange == null) return
        nextId += 1L
        _pendingFilter.value = FeedFilterRequest(
            id = nextId,
            category = category,
            timeRange = timeRange,
        )
    }

    fun clear(requestId: Long) {
        if (_pendingFilter.value?.id == requestId) {
            _pendingFilter.value = null
        }
    }
}
