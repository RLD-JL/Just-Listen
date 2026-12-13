package com.rld.justlisten.viewmodel.artistdashboard

import androidx.lifecycle.viewModelScope
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.repositories.ArtistDashboardRepository
import com.rld.justlisten.datalayer.repositories.AuthRepository
import com.rld.justlisten.datalayer.repositories.SessionState
import com.rld.justlisten.datalayer.utils.AudiusHashId
import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.datalayer.webservices.ApiRequestException
import com.rld.justlisten.datalayer.webservices.apis.authcalls.getTrackDetails
import com.rld.justlisten.datalayer.webservices.apis.playlistcalls.PlayListResponse
import com.rld.justlisten.viewmodel.BaseScreenViewModel
import com.rld.justlisten.viewmodel.screens.artistdashboard.ArtistDashboardState
import com.rld.justlisten.viewmodel.screens.artistdashboard.ResolvedTrackInfo
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class ArtistDashboardViewModel(
    private val artistDashboardRepository: ArtistDashboardRepository,
    private val authRepository: AuthRepository,
    private val apiClient: ApiClient? = null,
) : BaseScreenViewModel() {
    private val _state = MutableStateFlow(ArtistDashboardState())
    val state: StateFlow<ArtistDashboardState> = _state.asStateFlow()
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            authRepository.sessionState.collect { load(it) }
        }
    }

    fun retry() = load(authRepository.sessionState.value)

    private fun load(session: SessionState) {
        loadJob?.cancel()
        val userId = (session as? SessionState.Authenticated)?.userProfile?.userId
        if (userId.isNullOrBlank()) {
            // Do not retain another session's creator metrics.
            _state.value = ArtistDashboardState(isLoading = false,
                errorMessage = "Please log in to view creator metrics")
            return
        }
        _state.value = ArtistDashboardState(isLoading = false,
            listensLoading = true, downloadsLoading = true, salesLoading = true)
        loadJob = viewModelScope.launch {
            val now = kotlin.time.Clock.System.now().epochSeconds
            val end = kotlin.time.Instant.fromEpochSeconds(now).toString()
            val start = kotlin.time.Instant.fromEpochSeconds(now - 180L * 24 * 60 * 60).toString()

            // Preload creator catalog tracks so track analytics resolve titles, artwork, and repost counts.
            val catalogJob = launch {
                val catalogMap = fetchCreatorTrackCatalog(userId)
                ensureActive()
                if (catalogMap.isNotEmpty() && authRepository.sessionState.value == session) {
                    _state.update { it.copy(resolvedTracks = it.resolvedTracks + catalogMap) }
                }
            }

            // Publish each result independently; unavailable does not mean zero.
            launch {
                val result = metric { artistDashboardRepository.getMonthlyListens(userId, start, end) }
                ensureActive()
                val listens = result.getOrDefault(emptyMap())
                if (authRepository.sessionState.value == session) _state.update { it.copy(
                    listensLoading = false, monthlyListens = listens,
                    listensError = result.exceptionOrNull()?.messageFor("Listen statistics")) }

                if (listens.isNotEmpty() && apiClient != null) {
                    catalogJob.join()
                    val trackIds = listens.values
                        .flatMap { it.listenCounts }
                        .map { it.trackId.toString() }
                        .distinct()
                    resolveMissingTracks(trackIds, session)
                }
            }
            launch {
                val result = metric { artistDashboardRepository.getDownloadsCount(userId) }
                ensureActive()
                if (authRepository.sessionState.value == session) _state.update { it.copy(
                    downloadsLoading = false, downloadsCount = result.getOrDefault(0L),
                    downloadsError = result.exceptionOrNull()?.messageFor("Download statistics")) }
            }
            launch {
                val result = metric { artistDashboardRepository.getSalesAggregate(userId) }
                ensureActive()
                val sales = result.getOrDefault(emptyList())
                if (authRepository.sessionState.value == session) _state.update { it.copy(
                    salesLoading = false, salesAggregate = sales,
                    salesError = result.exceptionOrNull()?.messageFor("Sales statistics")) }

                if (sales.isNotEmpty() && apiClient != null) {
                    catalogJob.join()
                    val trackSaleIds = sales
                        .filter { it.contentType.equals("track", ignoreCase = true) }
                        .map { it.contentId }
                        .distinct()
                    resolveMissingTracks(trackSaleIds, session)
                }
            }
        }
    }

    private suspend fun fetchCreatorTrackCatalog(userId: String): Map<String, ResolvedTrackInfo> {
        val client = apiClient ?: return emptyMap()
        return try {
            val response: PlayListResponse? = client.getResponse(
                "/users/${userId.encodeURLPathPart()}/tracks?limit=100",
                allowGuestFallback = true,
            )
            val resolved = linkedMapOf<String, ResolvedTrackInfo>()
            response?.data.orEmpty().forEach { track ->
                val info = track.toResolvedTrackInfo()
                if (track.id.isNotBlank()) {
                    resolved[track.id] = info
                    AudiusHashId.decode(track.id)?.toString()?.let { numericId ->
                        resolved[numericId] = info
                    }
                }
            }
            resolved
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private suspend fun resolveMissingTracks(trackIds: List<String>, session: SessionState) {
        val client = apiClient ?: return
        val existing = _state.value.resolvedTracks
        val missing = trackIds.filter { it.isNotBlank() && it !in existing }.take(20)
        if (missing.isEmpty()) return

        val resolved = coroutineScope {
            val semaphore = Semaphore(4)
            missing.map { rawId ->
                async {
                    semaphore.withPermit {
                        try {
                            client.getTrackDetails(rawId)?.let { track ->
                                rawId to track.toResolvedTrackInfo()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }

        if (resolved.isNotEmpty() && authRepository.sessionState.value == session) {
            _state.update { it.copy(resolvedTracks = it.resolvedTracks + resolved) }
        }
    }

    private fun PlayListModel.toResolvedTrackInfo(): ResolvedTrackInfo {
        val resolvedArtwork = songImgList.songImageURL150px
            .ifBlank { songImgList.songImageURL480px }
            .ifBlank { songImgList.songImageURL1000px }
            .takeIf { it.isNotBlank() }
        return ResolvedTrackInfo(
            title = title.ifBlank { playlistTitle },
            artworkUrl = resolvedArtwork,
            repostCount = repostCount,
            favoriteCount = favoriteCount,
        )
    }

    private suspend fun <T> metric(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun Throwable.messageFor(section: String): String =
        if (this is ApiRequestException && statusCode == 403)
            "$section unavailable: Audius denied access."
        else "$section unavailable. Please try again."

    fun handleBack() = popBackStack()
}
