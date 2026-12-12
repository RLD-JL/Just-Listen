package com.rld.justlisten.ui.bottombars.playbar.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.rld.justlisten.ui.components.MusicLoadingSpinner
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.rld.justlisten.media.PlaybackStatus

@Composable
fun PlayBarActionsMinimized(
    modifier: Modifier = Modifier,
    currentFractionProvider: () -> Float,
    status: PlaybackStatus,
    onPlayPause: () -> Unit,
    onSkipNextPressed: () -> Unit,
    isWideScreen: Boolean = false,
    isFavorite: Boolean = false,
    isShuffleEnabled: Boolean = false,
    onToggleFavorite: () -> Unit = {},
    onSkipPreviousPressed: () -> Unit = {},
    onToggleShuffle: () -> Unit = {},
) {
    val contentTint = MaterialTheme.colorScheme.onBackground
    val accentTint = MaterialTheme.colorScheme.primary
    val playPauseLabel = when (status) {
        PlaybackStatus.BUFFERING -> "Loading track"
        PlaybackStatus.PLAYING -> "Pause"
        else -> "Play"
    }
    val playPauseState = when (status) {
        PlaybackStatus.BUFFERING -> "Loading"
        PlaybackStatus.PLAYING -> "Playing"
        else -> "Paused"
    }

    Row(
        modifier = modifier
            // Exactly 65dp — same as minibar height in JustListenScaffold
            .height(65.dp)
            .padding(end = if (isWideScreen) 8.dp else 0.dp)
            .graphicsLayer {
                val currentFraction = currentFractionProvider()
                // Fade out fast so it's gone before the image reaches mid-expansion
                alpha = (1f - currentFraction * 3f).coerceIn(0f, 1f)
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isWideScreen) {
            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.semantics {
                    role = Role.Button
                    contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites"
                    stateDescription = if (isFavorite) "Favorited" else "Not favorited"
                }
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                    contentDescription = null,
                    tint = if (isFavorite) accentTint else contentTint.copy(alpha = 0.8f)
                )
            }

            IconButton(
                onClick = onToggleShuffle,
                modifier = Modifier.semantics {
                    role = Role.Button
                    contentDescription = "Shuffle"
                    stateDescription = if (isShuffleEnabled) "On" else "Off"
                }
            ) {
                Icon(
                    imageVector = Icons.Default.Shuffle,
                    contentDescription = null,
                    tint = if (isShuffleEnabled) accentTint else contentTint.copy(alpha = 0.8f)
                )
            }

            IconButton(
                onClick = onSkipPreviousPressed,
                modifier = Modifier.semantics {
                    role = Role.Button
                    contentDescription = "Previous track"
                }
            ) {
                Icon(
                    imageVector = Icons.Default.SkipPrevious,
                    contentDescription = null,
                    tint = contentTint
                )
            }
        }

        IconButton(
            onClick = onPlayPause,
            modifier = Modifier.semantics {
                role = Role.Button
                contentDescription = playPauseLabel
                stateDescription = playPauseState
            }
        ) {
            if (status == PlaybackStatus.BUFFERING) {
                MusicLoadingSpinner(
                    size = 20.dp,
                    color = contentTint
                )
            } else {
                Icon(
                    imageVector = if (status == PlaybackStatus.PLAYING)
                        Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = contentTint
                )
            }
        }

        IconButton(
            onClick = onSkipNextPressed,
            modifier = Modifier.semantics {
                role = Role.Button
                contentDescription = "Next track"
            }
        ) {
            Icon(
                imageVector = Icons.Default.SkipNext,
                contentDescription = null,
                tint = contentTint
            )
        }
    }
}
