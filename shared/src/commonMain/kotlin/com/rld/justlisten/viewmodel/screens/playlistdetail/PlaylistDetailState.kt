package com.rld.justlisten.viewmodel.screens.playlistdetail

import com.rld.justlisten.ScreenState
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem

data class PlaylistDetailState(
    val isLoading: Boolean = false,
    val playlistName: String = "",
    val playListCreatedBy: String ="",
    val playlistIcon: String= "",
    val songPlaylist: List<PlaylistItem> = emptyList(),
    val dominantColor: Int = 0,
    val playlistId: String = "",
    val showConnectPrompt: Boolean = false,
    val playlistEnum: String = ""
): ScreenState
