package com.rld.justlisten.ui.playlistscreen.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.rld.justlisten.ui.components.AnimatedShimmer
import com.rld.justlisten.ui.components.NowPlayingIndicator
import com.rld.justlisten.ui.seeallscreen.formatCount
import com.rld.justlisten.ui.theme.typography
import com.rld.justlisten.viewmodel.screens.playlist.PlaylistItem

@Composable
fun PlaylistRowItem(
    playlistItem: PlaylistItem,
    onPlaylistClicked: (String, String, String, String, Boolean) -> Unit,
    onArtistClicked: ((String, String) -> Unit)? = null,
    isPlaying: Boolean = false,
    isFeatured: Boolean = false
) {
    val cardSize = if (isFeatured) 164.dp else 148.dp
    val cornerRadius = if (isFeatured) 16.dp else 14.dp

    Column(
        modifier = Modifier.width(cardSize)
    ) {
        val context = LocalPlatformContext.current
        val painter = rememberAsyncImagePainter(
            model = remember(playlistItem.songIconList.songImageURL480px, context) {
                ImageRequest.Builder(context)
                    .data(playlistItem.songIconList.songImageURL480px)
                    .size(360, 360)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .build()
            }
        )
        val state by painter.state.collectAsState()

        val badgeText = remember(playlistItem.playCount, playlistItem.favoriteCount) {
            when {
                playlistItem.playCount > 0 -> formatCount(playlistItem.playCount)
                playlistItem.favoriteCount > 0 -> "${formatCount(playlistItem.favoriteCount)} ♥"
                else -> ""
            }
        }

        Box(
            modifier = Modifier
                .size(cardSize)
                .clip(RoundedCornerShape(cornerRadius))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = if (isPlaying) 1.5.dp else 0.75.dp,
                    color = if (isPlaying) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                    },
                    shape = RoundedCornerShape(cornerRadius)
                )
                .clickable(onClick = {
                    onPlaylistClicked(
                        playlistItem.id,
                        playlistItem.songIconList.songImageURL480px,
                        playlistItem.user,
                        playlistItem.playlistTitle,
                        playlistItem.isFavorite
                    )
                })
        ) {
            Image(
                painter = painter,
                contentDescription = playlistItem.playlistTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (state is AsyncImagePainter.State.Loading) {
                AnimatedShimmer(cardSize, cardSize)
            }

            // Subtle bottom gradient scrim for badge readability
            if (badgeText.isNotEmpty() || isPlaying) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.58f))
                            )
                        )
                )
            }

            if (badgeText.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (playlistItem.playCount > 0) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                    }
                    Text(
                        text = badgeText,
                        style = typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }

            if (isPlaying) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    NowPlayingIndicator(
                        size = 16.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = playlistItem.playlistTitle.ifBlank { playlistItem.title },
            style = typography.bodyMedium.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp
            ),
            color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        val artistId = playlistItem._data.user.id
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(top = 2.dp)
                .then(
                    if (onArtistClicked != null && artistId.isNotBlank()) {
                        Modifier.clickable { onArtistClicked(artistId, playlistItem.user) }
                    } else Modifier
                )
        ) {
            Text(
                text = playlistItem.user,
                style = typography.bodySmall.copy(fontSize = 12.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (playlistItem.isVerified) {
                Spacer(modifier = Modifier.width(3.dp))
                Icon(
                    imageVector = Icons.Default.Verified,
                    contentDescription = "Verified",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }
}
