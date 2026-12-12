package com.rld.justlisten.datalayer.localmedia

import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.coroutines.flow.StateFlow

interface LocalMediaScanner {
    val localTracks: StateFlow<List<PlaylistItem>>
    val isScanning: StateFlow<Boolean>
    val hasPermission: StateFlow<Boolean>
    suspend fun scanLocalAudio(): List<PlaylistItem>
}
