package com.rld.justlisten.viewmodel.screens.artistdashboard

import com.rld.justlisten.datalayer.models.MonthlyAggregatePlay
import com.rld.justlisten.datalayer.models.SalesAggregate

data class ResolvedTrackInfo(
    val title: String,
    val artworkUrl: String? = null,
    val repostCount: Int = 0,
    val favoriteCount: Int = 0,
)

data class ArtistDashboardState(
    val isLoading: Boolean = true,
    val downloadsCount: Long = 0L,
    val monthlyListens: Map<String, MonthlyAggregatePlay> = emptyMap(),
    val salesAggregate: List<SalesAggregate> = emptyList(),
    val resolvedTracks: Map<String, ResolvedTrackInfo> = emptyMap(),
    val errorMessage: String? = null,
    val listensLoading: Boolean = false,
    val downloadsLoading: Boolean = false,
    val salesLoading: Boolean = false,
    val listensError: String? = null,
    val downloadsError: String? = null,
    val salesError: String? = null,
)
