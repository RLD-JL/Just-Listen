package com.rld.justlisten.media

import android.content.ContentUris
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.utils.Constants.appName
import com.rld.justlisten.datalayer.webservices.AudiusHostProvider
import com.rld.justlisten.viewmodel.interfaces.Item
import java.net.URLEncoder

const val EXTRA_DURATION_MS = "duration"

fun Item.toMediaItem(): MediaItem {
    val durationMs = duration.toLong().coerceAtLeast(0L) * 1000L
    val artworkUrl = songIconList.songImageURL480px.ifBlank {
        songIconList.songImageURL150px.ifBlank { songIconList.songImageURL1000px }
    }
    return buildTrackMediaItem(
        id = id,
        title = title,
        artist = user,
        artworkUrl = artworkUrl,
        durationMs = durationMs,
    )
}

fun PlayListModel.toMediaItem(): MediaItem {
    val durationMs = duration.toLong().coerceAtLeast(0L) * 1000L
    val artworkUrl = songImgList.songImageURL480px.ifBlank {
        songImgList.songImageURL150px.ifBlank { songImgList.songImageURL1000px }
    }
    return buildTrackMediaItem(
        id = id,
        title = title.ifBlank { playlistTitle },
        artist = user.username,
        artworkUrl = artworkUrl,
        durationMs = durationMs,
    )
}

fun buildTrackMediaItem(
    id: String,
    title: String,
    artist: String,
    artworkUrl: String?,
    durationMs: Long = 0L,
): MediaItem {
    val extras = Bundle().apply {
        putLong(EXTRA_DURATION_MS, durationMs)
    }
    val metadataBuilder = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setDisplayTitle(title)
        .setSubtitle(artist)
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        .setExtras(extras)

    if (durationMs > 0L) {
        metadataBuilder.setDurationMs(durationMs)
    }
    if (!artworkUrl.isNullOrBlank()) {
        metadataBuilder.setArtworkUri(Uri.parse(artworkUrl))
    }

    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(resolveTrackUri(id))
        .setCustomCacheKey(id)
        .setMediaMetadata(metadataBuilder.build())
        .build()
}

fun resolveTrackUri(songId: String): Uri {
    return when {
        songId.startsWith("local://") -> {
            val rawId = songId.removePrefix("local://")
            val numericId = rawId.toLongOrNull()
            if (numericId != null) {
                ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, numericId)
            } else {
                Uri.parse(songId)
            }
        }
        songId.startsWith("content://") || songId.startsWith("file://") -> {
            Uri.parse(songId)
        }
        else -> {
            val host = AudiusHostProvider.shared.currentHost()
            val encodedAppName = URLEncoder.encode(appName, "UTF-8").replace("+", "%20")
            Uri.parse("$host/v1/tracks/$songId/stream?app_name=$encodedAppName")
        }
    }
}
