package com.rld.justlisten.datalayer.localmedia

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import co.touchlab.kermit.Logger
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.models.SongIconList
import com.rld.justlisten.datalayer.models.UserModel
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

class AndroidLocalMediaScanner(
    context: Context,
) : LocalMediaScanner {

    private val appContext = context.applicationContext

    private val _localTracks = MutableStateFlow<List<PlaylistItem>>(emptyList())
    override val localTracks: StateFlow<List<PlaylistItem>> = _localTracks.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    override val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _hasPermission = MutableStateFlow(checkAudioPermission())
    override val hasPermission: StateFlow<Boolean> = _hasPermission.asStateFlow()

    fun refreshPermissionState(): Boolean {
        val granted = checkAudioPermission()
        _hasPermission.value = granted
        return granted
    }

    override suspend fun scanLocalAudio(): List<PlaylistItem> = withContext(Dispatchers.IO) {
        val granted = refreshPermissionState()
        if (!granted) {
            _localTracks.value = emptyList()
            return@withContext emptyList()
        }

        _isScanning.value = true
        try {
            val scanned = mutableListOf<PlaylistItem>()
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION,
            )
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > ?"
            val selectionArgs = arrayOf(MIN_DURATION_MS.toString())
            val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

            appContext.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "Untitled Track"
                    val rawArtist = cursor.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                        ?: "Unknown Artist"
                    val album = cursor.getString(albumCol)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                        ?: "Local Music"
                    val albumId = cursor.getLong(albumIdCol)
                    val durationMs = cursor.getLong(durationCol).coerceAtLeast(0L)

                    val artworkUri = if (albumId > 0L) {
                        ContentUris.withAppendedId(ALBUM_ART_URI, albumId).toString()
                    } else {
                        ""
                    }

                    scanned.add(
                        PlaylistItem(
                            _data = PlayListModel(
                                id = "local://$mediaId",
                                title = title,
                                playlistTitle = album,
                                songImgList = SongIconList(
                                    songImageURL150px = artworkUri,
                                    songImageURL480px = artworkUri,
                                    songImageURL1000px = artworkUri,
                                ),
                                user = UserModel(
                                    username = rawArtist,
                                    id = "local_artist_${rawArtist.lowercase().hashCode()}",
                                ),
                                isStreamable = true,
                                duration = (durationMs / 1000L).toInt(),
                            ),
                        )
                    )
                }
            }

            _localTracks.value = scanned
            scanned
        } catch (e: SecurityException) {
            Logger.w(e) { "AndroidLocalMediaScanner: Permission revoked during local audio scan" }
            _hasPermission.value = false
            _localTracks.value = emptyList()
            emptyList()
        } catch (e: Exception) {
            Logger.e(e) { "AndroidLocalMediaScanner: Failed scanning local audio" }
            _localTracks.value
        } finally {
            _isScanning.value = false
        }
    }

    private fun checkAudioPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        private const val MIN_DURATION_MS = 5_000L
        private val ALBUM_ART_URI: Uri = Uri.parse("content://media/external/audio/albumart")
    }
}
