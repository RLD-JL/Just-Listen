package com.rld.justlisten.ui.libraryscreen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.rld.justlisten.LocalDb
import com.rld.justlisten.datalayer.localdb.libraryscreen.PlayLogEntry
import com.rld.justlisten.datalayer.localdb.libraryscreen.getPlayLogsForInsights
import com.rld.justlisten.datalayer.repositories.LibraryRepository
import com.rld.justlisten.media.MusicPlayer
import com.rld.justlisten.media.PlaybackStatus
import com.rld.justlisten.ui.components.NowPlayingIndicator
import com.rld.justlisten.ui.utils.playMusicFromId
import com.rld.justlisten.viewmodel.screens.library.LibraryState
import com.rld.justlisten.navigation.LocalNativeBottomOverlayPadding
import com.rld.justlisten.navigation.LocalUseNativeNavigation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.koinInject
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicInsightsScreen(
    libraryState: LibraryState,
    musicPlayer: MusicPlayer,
    libraryRepository: LibraryRepository,
    onBackPressed: () -> Unit,
    onLoadMoreMostPlayed: (Int) -> Unit
) {
    val context = LocalPlatformContext.current
    val localDb: LocalDb = koinInject()
    val useNativeNavigation = LocalUseNativeNavigation.current
    val bottomContentPadding = LocalNativeBottomOverlayPadding.current
    val totalPlays = libraryState.totalPlays
    val isNewUser = totalPlays == 0
    val topArtistName = libraryState.topArtistName
    val topArtistPlays = libraryState.topArtistPlays

    var advancedInsights by remember { mutableStateOf<AdvancedListeningInsights?>(null) }
    LaunchedEffect(libraryState.totalPlays, libraryState.hoursPlayed) {
        if (libraryState.totalPlays > 0) {
            advancedInsights = withContext(Dispatchers.IO) {
                computeAdvancedInsights(localDb.getPlayLogsForInsights())
            }
        }
    }

    // Observe player playback state
    val playbackState by musicPlayer.playbackState.collectAsState()
    val isPlayingAny = playbackState.status == PlaybackStatus.PLAYING
    val currentMediaId = playbackState.currentMedia?.id

    // Capture initial order of tracks to prevent rearranging in real-time
    val initialTrackIds = remember(libraryState.isLoading) {
        if (libraryState.isLoading) emptyList() else libraryState.mostPlayedSongs.map { it.id }
    }
    val displayedTracks = remember(libraryState.mostPlayedSongs, initialTrackIds) {
        if (initialTrackIds.isEmpty()) {
            libraryState.mostPlayedSongs
        } else {
            initialTrackIds.mapNotNull { id ->
                libraryState.mostPlayedSongs.find { it.id == id }
            }
        }
    }
    // Get exact hours listened from state
    val hoursListened = libraryState.hoursPlayed

    Scaffold(
        contentWindowInsets = if (useNativeNavigation) {
            WindowInsets(0, 0, 0, 0)
        } else {
            ScaffoldDefaults.contentWindowInsets
        },
        containerColor = if (useNativeNavigation) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = {
            if (!useNativeNavigation) {
                TopAppBar(
                    windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                    title = {
                        Column {
                            Text(
                                text = "Music Insights",
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp
                            )
                            Text(
                                text = "Calculated completely locally and privately",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBackPressed) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        }
    ) { innerPadding ->
        if (isNewUser) {
            // --- ONBOARDING / EMPTY STATE SCREEN ---
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(100.dp)
                            .background(
                                brush = Brush.linearGradient(
                                    colors = listOf(Color(0xFF6B11CB), Color(0xFF2575FC))
                                ),
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(48.dp)
                        )
                    }
                    
                    Spacer(modifier = Modifier.height(24.dp))
                    
                    Text(
                        text = "No Statistics Yet!",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    
                    Spacer(modifier = Modifier.height(12.dp))
                    
                    Text(
                        text = "We collect your play history completely locally and privately on your device. Start listening to songs from the feed to calculate your Listening Hours, Top Artists, and playable Top Tracks!",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    
                    Spacer(modifier = Modifier.height(32.dp))
                    
                    Button(
                        onClick = onBackPressed,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier
                            .fillMaxWidth(0.8f)
                            .height(50.dp)
                    ) {
                        Text(
                            text = "Explore Trending Music 🎵",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        } else {
            // --- FULL DEDICATED STATISTICS SCREEN ---
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(
                    bottom = maxOf(24.dp, bottomContentPadding)
                )
            ) {
                // 1. Core Stats Row Grid
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Stat A: Hours Listened
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .heightIn(min = 100.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 100.dp)
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "$hoursListened hrs",
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF4CAF50)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Hours Listened",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                )
                            }
                        }

                        // Stat B: Total Plays
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .heightIn(min = 100.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 100.dp)
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "$totalPlays",
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF2575FC)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Total Plays",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                )
                            }
                        }

                        // Stat C: Unique Tracks
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .heightIn(min = 100.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 100.dp)
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "${libraryState.uniquePlays}",
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF6B11CB)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Unique Played",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                )
                            }
                        }
                    }
                }

                // 2. Top Artist Visual Banner
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 130.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 130.dp)
                                .background(
                                    brush = Brush.linearGradient(
                                        colors = listOf(Color(0xFF6B11CB), Color(0xFFFF416C))
                                    )
                                )
                                .padding(16.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 98.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "YOUR TOP ARTIST",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White.copy(alpha = 0.8f)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .background(Color.White.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = if (topArtistPlays >= 25) "Super Fan Tier 🌟" else "Rising Listener",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }
                                }

                                Column {
                                    Text(
                                        text = topArtistName,
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.Black,
                                        color = Color.White
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "With a total of $topArtistPlays plays • ${libraryState.topArtistHours} hrs in your history!",
                                        fontSize = 12.sp,
                                        color = Color.White.copy(alpha = 0.9f)
                                    )
                                }
                            }
                        }
                    }
                }

                // 2.5 Advanced Listening Insights (7-Day Activity, Peak Listening Time, Completion/Skip Rate)
                advancedInsights?.let { insights ->
                    item {
                        SevenDayActivityCard(days = insights.lastSevenDays)
                    }
                    item {
                        CompletionSkipRateRow(
                            completionRatePercent = insights.completionRatePercent,
                            skipRatePercent = insights.skipRatePercent,
                            completedSessions = insights.completedSessions,
                            skippedSessions = insights.skippedSessions,
                        )
                    }
                    item {
                        PeakListeningTimeCard(
                            peakPeriodLabel = insights.peakPeriodLabel,
                            peakPeriodHours = insights.peakPeriodHours,
                            buckets = insights.timeOfDayBuckets,
                        )
                    }
                }

                // 3. Section Title
                item {
                    Text(
                        text = "Your Top Played Tracks",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }

                // 4. Playable list of top tracks
                itemsIndexed(displayedTracks) { index, track ->
                    val isPlayingThis = isPlayingAny && currentMediaId == track.id
                    
                    LaunchedEffect(index) {
                        if (index >= displayedTracks.lastIndex - 3 && !libraryState.lastMostPlayedIndexReached) {
                            onLoadMoreMostPlayed(displayedTracks.size)
                        }
                    }
                    
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                playMusicFromId(
                                    musicPlayer = musicPlayer,
                                    playlist = displayedTracks,
                                    songId = track.id,
                                    repository = libraryRepository,
                                    playlistId = "MusicInsights"
                                )
                            },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isPlayingThis) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f)
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Ranking Number
                            Text(
                                text = "#${index + 1}",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isPlayingThis) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier
                                    .width(32.dp)
                                    .padding(start = 4.dp)
                            )

                            // Track Cover Image with overlay equalizer
                            val painter = rememberAsyncImagePainter(
                                model = remember(track.songIconList.songImageURL150px, context) {
                                    ImageRequest.Builder(context)
                                        .data(track.songIconList.songImageURL150px)
                                        .build()
                                }
                            )

                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            ) {
                                Image(
                                    painter = painter,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                if (isPlayingThis) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color.Black.copy(alpha = 0.5f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        NowPlayingIndicator(
                                            size = 18.dp,
                                            color = Color.White
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            // Title & Artist
                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = track.title,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isPlayingThis) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = track.user,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    maxLines = 1
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            // Dynamic playing badge & counter with listening duration
                            val trackHours = remember(track.durationPlayedSec) {
                                ((track.durationPlayedSec / 3600.0) * 10).toInt() / 10.0
                            }
                            val badgeText = remember(track.songCounter, trackHours, track.durationPlayedSec) {
                                if (trackHours > 0.0) {
                                    "${track.songCounter} plays • $trackHours hrs"
                                } else {
                                    val trackMins = ((track.durationPlayedSec / 60.0) * 10).toInt() / 10.0
                                    if (trackMins > 0.0) {
                                        "${track.songCounter} plays • $trackMins mins"
                                    } else {
                                        "${track.songCounter} plays • <1 min"
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .background(
                                        if (isPlayingThis) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                                        RoundedCornerShape(12.dp)
                                    )
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = badgeText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isPlayingThis) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class DailyActivityBucket(
    val dayLabel: String,
    val plays: Int,
    val minutes: Int,
)

private data class TimeOfDayBucket(
    val label: String,
    val rangeLabel: String,
    val count: Int,
    val fraction: Float,
)

private data class AdvancedListeningInsights(
    val lastSevenDays: List<DailyActivityBucket>,
    val peakPeriodLabel: String,
    val peakPeriodHours: String,
    val timeOfDayBuckets: List<TimeOfDayBucket>,
    val completionRatePercent: Int,
    val skipRatePercent: Int,
    val completedSessions: Int,
    val skippedSessions: Int,
)

private fun normalizeEpochSeconds(rawTimestamp: Long): Long =
    if (rawTimestamp > 10_000_000_000L) rawTimestamp / 1000L else rawTimestamp

private fun computeAdvancedInsights(logs: List<PlayLogEntry>): AdvancedListeningInsights {
    val tz = TimeZone.currentSystemDefault()
    val nowSec = kotlin.time.Clock.System.now().epochSeconds

    // Build ordered list of last 7 local dates (oldest -> today)
    val dayKeys = (6 downTo 0).map { daysAgo ->
        val dt = kotlin.time.Instant.fromEpochSeconds(nowSec - daysAgo * 86_400L).toLocalDateTime(tz)
        val key = "${dt.year}-${dt.month.ordinal}-${dt.day}"
        val shortDay = dt.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }.take(3)
        key to shortDay
    }
    val playsPerDay = mutableMapOf<String, Int>()
    val secondsPerDay = mutableMapOf<String, Long>()

    var morningCount = 0
    var afternoonCount = 0
    var eveningCount = 0
    var nightCount = 0

    val completedBySong = mutableMapOf<String, MutableList<Long>>()
    val nonCompletedBySong = mutableMapOf<String, MutableList<Long>>()

    for (entry in logs) {
        val epochSec = normalizeEpochSeconds(entry.playedAt)
        val dt = kotlin.time.Instant.fromEpochSeconds(epochSec).toLocalDateTime(tz)
        val key = "${dt.year}-${dt.month.ordinal}-${dt.day}"

        if (entry.completed) {
            playsPerDay[key] = (playsPerDay[key] ?: 0) + 1
            completedBySong.getOrPut(entry.songId) { mutableListOf() }.add(epochSec)
            when (dt.hour) {
                in 5..11 -> morningCount++
                in 12..16 -> afternoonCount++
                in 17..20 -> eveningCount++
                else -> nightCount++
            }
        } else if (entry.durationPlayed > 0L) {
            secondsPerDay[key] = (secondsPerDay[key] ?: 0L) + entry.durationPlayed
            nonCompletedBySong.getOrPut(entry.songId) { mutableListOf() }.add(epochSec)
        }
    }

    // If all logs are non-completed duration flushes, still reflect time-of-day activity
    if (morningCount + afternoonCount + eveningCount + nightCount == 0) {
        for (entry in logs) {
            val epochSec = normalizeEpochSeconds(entry.playedAt)
            val dt = kotlin.time.Instant.fromEpochSeconds(epochSec).toLocalDateTime(tz)
            when (dt.hour) {
                in 5..11 -> morningCount++
                in 12..16 -> afternoonCount++
                in 17..20 -> eveningCount++
                else -> nightCount++
            }
        }
    }

    val lastSevenDays = dayKeys.map { (key, label) ->
        DailyActivityBucket(
            dayLabel = label,
            plays = playsPerDay[key] ?: 0,
            minutes = ((secondsPerDay[key] ?: 0L) / 60L).toInt(),
        )
    }

    val totalTimeEvents = (morningCount + afternoonCount + eveningCount + nightCount).coerceAtLeast(1)
    val buckets = listOf(
        TimeOfDayBucket("Morning", "5 AM – 12 PM", morningCount, morningCount.toFloat() / totalTimeEvents),
        TimeOfDayBucket("Afternoon", "12 PM – 5 PM", afternoonCount, afternoonCount.toFloat() / totalTimeEvents),
        TimeOfDayBucket("Evening", "5 PM – 9 PM", eveningCount, eveningCount.toFloat() / totalTimeEvents),
        TimeOfDayBucket("Night", "9 PM – 5 AM", nightCount, nightCount.toFloat() / totalTimeEvents),
    )
    val peak = buckets.maxByOrNull { it.count } ?: buckets.first()

    // Pair duration flushes against completed play markers for the same track within ±180s
    val completedSessions = completedBySong.values.sumOf { it.size }
    var skippedSessions = 0
    for ((songId, flushTimestamps) in nonCompletedBySong) {
        val completedTimestamps = completedBySong[songId].orEmpty()
        val sortedFlushes = flushTimestamps.sorted()
        var lastCountedSkipTs = Long.MIN_VALUE
        for (ts in sortedFlushes) {
            val matchedCompleted = completedTimestamps.any { abs(it - ts) <= 180L }
            if (!matchedCompleted && (lastCountedSkipTs == Long.MIN_VALUE || ts - lastCountedSkipTs > 60L)) {
                skippedSessions++
                lastCountedSkipTs = ts
            }
        }
    }

    val totalSessions = completedSessions + skippedSessions
    val completionRate = if (totalSessions > 0) {
        ((completedSessions * 100.0) / totalSessions).toInt().coerceIn(0, 100)
    } else {
        100
    }
    val skipRate = (100 - completionRate).coerceIn(0, 100)

    return AdvancedListeningInsights(
        lastSevenDays = lastSevenDays,
        peakPeriodLabel = peak.label,
        peakPeriodHours = peak.rangeLabel,
        timeOfDayBuckets = buckets,
        completionRatePercent = completionRate,
        skipRatePercent = skipRate,
        completedSessions = completedSessions,
        skippedSessions = skippedSessions,
    )
}

@Composable
private fun SevenDayActivityCard(days: List<DailyActivityBucket>) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    val trackBgColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)

    val usePlays = remember(days) { days.any { it.plays > 0 } }
    val values = remember(days, usePlays) {
        days.map { if (usePlays) it.plays else it.minutes }
    }
    val maxVal = remember(values) { (values.maxOrNull() ?: 0).coerceAtLeast(1) }
    val totalWeekValue = remember(values) { values.sum() }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "7-Day Listening Activity",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (usePlays) "$totalWeekValue completed plays this week" else "$totalWeekValue mins listened this week",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                    contentDescription = null,
                    tint = primaryColor,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(Modifier.height(16.dp))

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(136.dp)
            ) {
                val width = size.width
                val height = size.height
                val gridLines = 3
                for (i in 0..gridLines) {
                    val y = height * (i.toFloat() / gridLines)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(width, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                if (values.isNotEmpty()) {
                    val slotWidth = width / values.size
                    val barWidth = (slotWidth * 0.44f).coerceAtMost(28.dp.toPx())
                    val points = mutableListOf<Offset>()

                    values.forEachIndexed { index, count ->
                        val centerX = slotWidth * index + slotWidth / 2f
                        val ratio = (count.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
                        val barHeight = (height * 0.88f) * ratio
                        val topY = height - barHeight

                        // Subtle background bar slot
                        drawRoundRect(
                            color = trackBgColor,
                            topLeft = Offset(centerX - barWidth / 2f, height * 0.12f),
                            size = Size(barWidth, height * 0.88f),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                        )

                        if (barHeight > 0f) {
                            drawRoundRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(primaryColor, secondaryColor.copy(alpha = 0.75f))
                                ),
                                topLeft = Offset(centerX - barWidth / 2f, topY),
                                size = Size(barWidth, barHeight),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                            )
                        }
                        points.add(Offset(centerX, topY.coerceAtMost(height - 3.dp.toPx())))
                    }

                    // Overlay smooth trend line
                    if (points.size > 1) {
                        val linePath = Path().apply {
                            moveTo(points.first().x, points.first().y)
                            for (i in 1 until points.size) {
                                lineTo(points[i].x, points[i].y)
                            }
                        }
                        drawPath(
                            path = linePath,
                            color = primaryColor.copy(alpha = 0.85f),
                            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                        )
                        points.forEach { pt ->
                            drawCircle(
                                color = primaryColor,
                                radius = 3.5.dp.toPx(),
                                center = pt
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                days.forEachIndexed { index, bucket ->
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = bucket.dayLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${values[index]}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (values[index] > 0) primaryColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompletionSkipRateRow(
    completionRatePercent: Int,
    skipRatePercent: Int,
    completedSessions: Int,
    skippedSessions: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = Color(0xFF4CAF50),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Completion Rate",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "$completionRatePercent%",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF4CAF50)
                )
                LinearProgressIndicator(
                    progress = { completionRatePercent / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = Color(0xFF4CAF50),
                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                )
                Text(
                    text = "$completedSessions finished listens",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )
            }
        }

        Card(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Skip Rate",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "$skipRatePercent%",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.secondary
                )
                LinearProgressIndicator(
                    progress = { skipRatePercent / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.secondary,
                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                )
                Text(
                    text = "$skippedSessions quick skips",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )
            }
        }
    }
}

@Composable
private fun PeakListeningTimeCard(
    peakPeriodLabel: String,
    peakPeriodHours: String,
    buckets: List<TimeOfDayBucket>,
) {
    val peakIcon = when (peakPeriodLabel) {
        "Morning", "Afternoon" -> Icons.Default.WbSunny
        "Night" -> Icons.Default.NightsStay
        else -> Icons.Default.Schedule
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Peak Listening Time",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Most active in the $peakPeriodLabel ($peakPeriodHours)",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = peakIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                buckets.forEach { bucket ->
                    val isPeak = bucket.label == peakPeriodLabel
                    val percent = (bucket.fraction * 100f).toInt()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = bucket.label,
                            fontSize = 12.sp,
                            fontWeight = if (isPeak) FontWeight.Bold else FontWeight.Medium,
                            color = if (isPeak) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.width(74.dp)
                        )
                        LinearProgressIndicator(
                            progress = { bucket.fraction.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .weight(1f)
                                .height(8.dp)
                                .clip(CircleShape),
                            color = if (isPeak) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f),
                            trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "$percent%",
                            fontSize = 12.sp,
                            fontWeight = if (isPeak) FontWeight.Bold else FontWeight.Medium,
                            color = if (isPeak) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(36.dp)
                        )
                    }
                }
            }
        }
    }
}
