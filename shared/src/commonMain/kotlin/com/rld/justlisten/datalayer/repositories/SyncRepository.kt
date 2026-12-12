package com.rld.justlisten.datalayer.repositories

import com.rld.justlisten.LocalDb
import com.rld.justlisten.datalayer.models.PlayListModel
import com.rld.justlisten.datalayer.localdb.libraryscreen.saveSongToFavorites
import com.rld.justlisten.datalayer.localdb.libraryscreen.getFavoritePlaylist
import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.datalayer.webservices.ApiRequestException
import com.rld.justlisten.datalayer.webservices.apis.authcalls.getUserFavorites
import com.rld.justlisten.datalayer.webservices.apis.authcalls.getFavoriteTrackDetailsByRemoteId
import com.rld.justlisten.datalayer.webservices.apis.authcalls.getUserPlaylists
import com.rld.justlisten.datalayer.localdb.addplaylistscreen.updatePlaylistSongs
import com.rld.justlisten.datalayer.localdb.libraryscreen.getCustomPlaylistSongs
import com.rld.justlisten.datalayer.webservices.apis.writecalls.favoriteTrack
import com.rld.justlisten.datalayer.webservices.apis.writecalls.unfavoriteTrack
import com.rld.justlisten.datalayer.webservices.apis.writecalls.createPlaylist
import com.rld.justlisten.datalayer.webservices.apis.writecalls.updatePlaylistSongs
import com.rld.justlisten.datalayer.webservices.apis.writecalls.deletePlaylist
import com.rld.justlisten.datalayer.webservices.apis.writecalls.updatePlaylistDetails
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import co.touchlab.kermit.Logger
import com.rld.justlisten.util.SecureStorage
import com.rld.justlisten.util.authSessionLock
import com.rld.justlisten.datalayer.webservices.SyncSession
import com.rld.justlisten.datalayer.webservices.SyncSessionChanged

sealed interface SyncState {
    object Synced : SyncState
    data class Syncing(val pendingCount: Int) : SyncState
    data class SyncFailed(val errorMessage: String) : SyncState
}

interface SyncRepository {
    val syncState: StateFlow<SyncState>
    fun enqueueFavoriteTask(userId: String, trackId: String, isFavorite: Boolean)
    fun enqueuePlaylistCreateTask(name: String, description: String?, isPrivate: Boolean)
    fun enqueuePlaylistUpdateTask(playlistId: String, songs: List<String>)
    fun enqueuePlaylistDeleteTask(playlistId: String)
    fun enqueuePlaylistDetailsUpdateTask(playlistId: String, name: String, description: String?)
    fun triggerSync()
    fun clearQueue()
    fun clearQueue(userId: String?) { clearQueue() }
    suspend fun runPendingSync(): Boolean
    suspend fun performInboundSync(userId: String)

    companion object {
        const val MAX_RETRY_COUNT = 5
        const val LOCAL_PLAYLIST_TARGET_PREFIX = "LOCAL_NAME:"
    }
}

@Serializable
data class PlaylistTaskPayload(
    val name: String,
    val description: String?,
    val isPrivate: Boolean
)

@Serializable
data class PlaylistUpdateTaskPayload(
    val songs: List<String>
)

@Serializable
data class PlaylistDetailsUpdatePayload(
    val name: String,
    val description: String?
)

class SyncRepositoryImpl(
    private val localDb: LocalDb,
    private val apiClient: ApiClient,
    private val secureStorage: SecureStorage,
    private val retryScheduler: SyncRetryScheduler,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default + SupervisorJob()),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val startAutomatically: Boolean = true,
) : SyncRepository {

    private val _syncState = MutableStateFlow<SyncState>(SyncState.Synced)
    override val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    private val mutex = kotlinx.coroutines.sync.Mutex()
    private val syncRequests = Channel<Unit>(Channel.CONFLATED)
    private var retryJob: Job? = null
    private var lastActiveUserId: String? = null
    private var queueGeneration: Long = 0L

    private sealed interface TaskOutcome {
        data object Success : TaskOutcome
        data class TransientFailure(val errorMessage: String) : TaskOutcome
        data class PermanentFailure(val errorMessage: String) : TaskOutcome
    }

    init {
        val knownActiveUser = localDb.favoriteSyncQueries
            .getActiveFavoriteSyncUser()
            .executeAsOneOrNull()
            ?.activeUserId
        lastActiveUserId = activeUserId() ?: knownActiveUser
        if (knownActiveUser == null) {
            activeUserId()?.let { userId ->
                localDb.favoriteSyncQueries.setActiveFavoriteSyncUser(userId)
            }
        }
        if (startAutomatically) scope.launch {
            for (request in syncRequests) {
                try {
                    drainPendingSync(manageDurableRetry = true)
                } catch (_: SyncSessionChanged) {
                    // Keep the actor alive for a later login; old tasks remain owned.
                }
            }
        }
        if (startAutomatically) triggerSync()
    }

    override fun enqueueFavoriteTask(userId: String, trackId: String, isFavorite: Boolean) {
        if (userId.isBlank()) return
        authSessionLock.withLock {
            if (activeUserId() != userId) return@withLock
            lastActiveUserId = userId
            localDb.transaction {
                localDb.syncQueueQueries.deleteFavoriteTasksByTarget(userId, trackId)
                insertFavoriteTask(userId, trackId, isFavorite)
                queueGeneration++
                afterCommit {
                    triggerSync()
                    retryScheduler.scheduleRetry(0L)
                }
            }
        }
    }

    override fun enqueuePlaylistCreateTask(name: String, description: String?, isPrivate: Boolean) {
        authSessionLock.withLock {
            val userId = activeUserId() ?: return@withLock
            lastActiveUserId = userId
            val payloadJson = Json.encodeToString(
                PlaylistTaskPayload.serializer(),
                PlaylistTaskPayload(name, description, isPrivate)
            )
            localDb.transaction {
                localDb.syncQueueQueries.insertTask(
                    actionType = "PLAYLIST_CREATE",
                    targetId = "${SyncRepository.LOCAL_PLAYLIST_TARGET_PREFIX}$name",
                    userId = userId,
                    payload = payloadJson,
                    errorMessage = null,
                    retryCount = 0
                )
                queueGeneration++
                afterCommit {
                    triggerSync()
                    retryScheduler.scheduleRetry(0L)
                }
            }
        }
    }

    override fun enqueuePlaylistUpdateTask(playlistId: String, songs: List<String>) {
        if (playlistId.isBlank()) return
        authSessionLock.withLock {
            val userId = activeUserId() ?: return@withLock
            lastActiveUserId = userId
            val payloadJson = Json.encodeToString(
                PlaylistUpdateTaskPayload.serializer(),
                PlaylistUpdateTaskPayload(songs)
            )
            localDb.transaction {
                localDb.syncQueueQueries.insertTask(
                    actionType = "PLAYLIST_UPDATE",
                    targetId = playlistId,
                    userId = userId,
                    payload = payloadJson,
                    errorMessage = null,
                    retryCount = 0
                )
                queueGeneration++
                afterCommit {
                    triggerSync()
                    retryScheduler.scheduleRetry(0L)
                }
            }
        }
    }

    override fun enqueuePlaylistDeleteTask(playlistId: String) {
        if (playlistId.isBlank()) return
        authSessionLock.withLock {
            val userId = activeUserId() ?: return@withLock
            lastActiveUserId = userId
            localDb.transaction {
                if (playlistId.startsWith(SyncRepository.LOCAL_PLAYLIST_TARGET_PREFIX)) {
                    val localName = playlistId.removePrefix(SyncRepository.LOCAL_PLAYLIST_TARGET_PREFIX)
                    val pendingTasks = localDb.syncQueueQueries.getPendingTasks(userId).executeAsList()
                    val matchingCreates = pendingTasks.filter { task ->
                        task.actionType == "PLAYLIST_CREATE" && (
                            task.targetId == playlistId ||
                                runCatching {
                                    Json.decodeFromString(
                                        PlaylistTaskPayload.serializer(),
                                        task.payload.orEmpty()
                                    ).name == localName
                                }.getOrDefault(false)
                            )
                    }
                    if (matchingCreates.isNotEmpty()) {
                        // Playlist was created and deleted while offline before sync ran;
                        // cancel all pending tasks for this unsynced playlist.
                        matchingCreates.forEach { localDb.syncQueueQueries.deleteTask(it.id) }
                        pendingTasks
                            .filter { it.targetId == playlistId }
                            .forEach { localDb.syncQueueQueries.deleteTask(it.id) }
                        queueGeneration++
                        return@transaction
                    }
                }
                localDb.syncQueueQueries.insertTask(
                    actionType = "PLAYLIST_DELETE",
                    targetId = playlistId,
                    userId = userId,
                    payload = null,
                    errorMessage = null,
                    retryCount = 0
                )
                queueGeneration++
                afterCommit {
                    triggerSync()
                    retryScheduler.scheduleRetry(0L)
                }
            }
        }
    }

    override fun enqueuePlaylistDetailsUpdateTask(playlistId: String, name: String, description: String?) {
        if (playlistId.isBlank()) return
        authSessionLock.withLock {
            val userId = activeUserId() ?: return@withLock
            lastActiveUserId = userId
            val payloadJson = Json.encodeToString(
                PlaylistDetailsUpdatePayload.serializer(),
                PlaylistDetailsUpdatePayload(name, description)
            )
            localDb.transaction {
                localDb.syncQueueQueries.insertTask(
                    actionType = "PLAYLIST_DETAILS_UPDATE",
                    targetId = playlistId,
                    userId = userId,
                    payload = payloadJson,
                    errorMessage = null,
                    retryCount = 0
                )
                queueGeneration++
                afterCommit {
                    triggerSync()
                    retryScheduler.scheduleRetry(0L)
                }
            }
        }
    }

    override fun triggerSync() {
        syncRequests.trySend(Unit)
    }

    override fun clearQueue() {
        val targetUserId = authSessionLock.withLock {
            activeUserId()
                ?: lastActiveUserId
                ?: localDb.favoriteSyncQueries
                    .getActiveFavoriteSyncUser()
                    .executeAsOneOrNull()
                    ?.activeUserId
        }
        clearQueue(targetUserId)
    }

    override fun clearQueue(userId: String?) {
        authSessionLock.withLock {
            retryJob?.cancel()
            retryJob = null
            retryScheduler.cancelRetry()
            if (!userId.isNullOrBlank()) {
                localDb.syncQueueQueries.deleteByUserId(userId)
                queueGeneration++
            }
            _syncState.value = SyncState.Synced
        }
    }

    override suspend fun runPendingSync(): Boolean =
        try { drainPendingSync(manageDurableRetry = false) } catch (_: SyncSessionChanged) { true }

    private suspend fun drainPendingSync(manageDurableRetry: Boolean): Boolean = mutex.withLock {
        val userId = activeUserId() ?: return@withLock true
        authSessionLock.withLock { lastActiveUserId = userId }
        val session = SyncSession.capture(secureStorage, userId)
        withContext(session) { processQueue(userId, manageDurableRetry) }
    }

    private fun activeUserId(): String? =
        secureStorage.getToken("user_id")?.takeIf { it.isNotBlank() }

    private fun scheduleRetry(retryCount: Int, scheduleDurableRetry: Boolean) {
        retryJob?.cancel()
        val delayMs = (1_000L shl (retryCount - 1).coerceIn(0, 5)).coerceAtMost(30_000L)
        retryJob = scope.launch {
            delay(delayMs)
            triggerSync()
        }
        if (scheduleDurableRetry) {
            retryScheduler.scheduleRetry(delayMs)
        }
    }

    private fun resolvePlaylistTargetId(
        targetId: String,
        resolvedLocalPlaylists: Map<String, String>,
    ): String? {
        if (!targetId.startsWith(SyncRepository.LOCAL_PLAYLIST_TARGET_PREFIX)) return targetId
        val localName = targetId.removePrefix(SyncRepository.LOCAL_PLAYLIST_TARGET_PREFIX)
        resolvedLocalPlaylists[localName]?.let { return it }
        return localDb.addPlaylistQueries.getPlaylistByName(localName).executeAsOneOrNull()
            ?.playlistId?.takeIf { it.isNotBlank() }
    }

    private suspend fun processQueue(userId: String, manageDurableRetry: Boolean): Boolean {
        val resolvedLocalPlaylists = mutableMapOf<String, String>()
        val session = currentCoroutineContext()[SyncSession]!!

        while (true) {
            val (batchGeneration, pendingTasks) = authSessionLock.withLock {
                session.requireActive(secureStorage)
                queueGeneration to localDb.syncQueueQueries.getPendingTasks(userId).executeAsList()
            }
            if (pendingTasks.isEmpty()) {
                retryJob?.cancel()
                retryJob = null
                if (manageDurableRetry) {
                    retryScheduler.cancelRetry()
                }
                _syncState.value = SyncState.Synced
                return true
            }

            var needsBatchRefresh = false
            for (index in pendingTasks.indices) {
                val task = pendingTasks[index]
                val remainingCount = pendingTasks.size - index
                _syncState.value = SyncState.Syncing(remainingCount)

                // Stay within rate limits by introducing a 200ms delay between actions
                delay(200L)

                val mutatedConcurrently = authSessionLock.withLock {
                    session.requireActive(secureStorage)
                    queueGeneration != batchGeneration
                }
                if (mutatedConcurrently) {
                    needsBatchRefresh = true
                    break
                }

                val outcome = executeTask(task, session, resolvedLocalPlaylists)

                val shouldContinue = authSessionLock.withLock {
                    session.requireActive(secureStorage)
                    when (outcome) {
                        is TaskOutcome.Success -> {
                            if (task.actionType == "FAVORITE" || task.actionType == "UNFAVORITE") {
                                updateBaselineAfterSuccessfulMutation(
                                    userId = userId,
                                    trackId = task.targetId,
                                    isFavorite = task.actionType == "FAVORITE",
                                )
                            }
                            localDb.syncQueueQueries.deleteTask(task.id)
                            true
                        }
                        is TaskOutcome.PermanentFailure -> {
                            Logger.w {
                                "SyncRepository: Dead-lettering permanent failure for task ${task.id} " +
                                    "(${task.actionType} ${task.targetId}): ${outcome.errorMessage}"
                            }
                            localDb.syncQueueQueries.markDeadLetter(
                                lastError = outcome.errorMessage,
                                id = task.id,
                            )
                            true
                        }
                        is TaskOutcome.TransientFailure -> {
                            val nextRetryCount = task.retryCount + 1
                            localDb.syncQueueQueries.incrementRetryCount(
                                lastError = outcome.errorMessage,
                                id = task.id,
                            )
                            if (nextRetryCount >= SyncRepository.MAX_RETRY_COUNT) {
                                val deadLetterMsg =
                                    "Max retries (${SyncRepository.MAX_RETRY_COUNT}) exceeded: ${outcome.errorMessage}"
                                Logger.w {
                                    "SyncRepository: Dead-lettering task ${task.id} " +
                                        "(${task.actionType} ${task.targetId}): $deadLetterMsg"
                                }
                                localDb.syncQueueQueries.markDeadLetter(
                                    lastError = deadLetterMsg,
                                    id = task.id,
                                )
                                true
                            } else {
                                _syncState.value = SyncState.SyncFailed(outcome.errorMessage)
                                scheduleRetry(nextRetryCount, manageDurableRetry)
                                false
                            }
                        }
                    }
                }
                if (!shouldContinue) return false
            }

            if (!needsBatchRefresh) {
                // Loop back to verify no newly enqueued tasks arrived while draining this batch.
                continue
            }
        }
    }

    private suspend fun executeTask(
        task: com.rld.justlisten.database.sync.SyncQueue,
        session: SyncSession,
        resolvedLocalPlaylists: MutableMap<String, String>,
    ): TaskOutcome {
        return try {
            when (task.actionType) {
                "FAVORITE" -> {
                    val response = apiClient.favoriteTrack(task.targetId)
                    val isConflict = response?.error != null && (
                        response.error.contains("already favorited", ignoreCase = true) ||
                            response.error.contains("already exists", ignoreCase = true)
                        )
                    if (isConflict || (response != null && response.error == null)) {
                        TaskOutcome.Success
                    } else {
                        TaskOutcome.TransientFailure(
                            "Sync failed at task: ${task.actionType} for id ${task.targetId}"
                        )
                    }
                }
                "UNFAVORITE" -> {
                    val response = apiClient.unfavoriteTrack(task.targetId)
                    val isConflict = response?.error != null && (
                        response.error.contains("not favorited", ignoreCase = true) ||
                            response.error.contains("does not exist", ignoreCase = true)
                        )
                    if (isConflict || (response != null && response.error == null)) {
                        TaskOutcome.Success
                    } else {
                        TaskOutcome.TransientFailure(
                            "Sync failed at task: ${task.actionType} for id ${task.targetId}"
                        )
                    }
                }
                "PLAYLIST_CREATE" -> {
                    val payload = Json.decodeFromString(
                        PlaylistTaskPayload.serializer(),
                        task.payload ?: ""
                    )
                    val response = apiClient.createPlaylist(
                        name = payload.name,
                        description = payload.description,
                        isPrivate = payload.isPrivate
                    )
                    if (response != null && response.error == null) {
                        if (response.playlistId != null) {
                            resolvedLocalPlaylists[payload.name] = response.playlistId
                            authSessionLock.withLock {
                                session.requireActive(secureStorage)
                                localDb.addPlaylistQueries.updatePlaylistId(
                                    playlistId = response.playlistId,
                                    playlistName = payload.name
                                )
                            }
                        }
                        TaskOutcome.Success
                    } else {
                        TaskOutcome.TransientFailure(
                            "Sync failed at task: ${task.actionType} for id ${task.targetId}"
                        )
                    }
                }
                "PLAYLIST_UPDATE" -> {
                    val resolvedId = resolvePlaylistTargetId(task.targetId, resolvedLocalPlaylists)
                        ?: return TaskOutcome.PermanentFailure(
                            "Could not resolve remote playlist ID for ${task.targetId}"
                        )
                    val payload = Json.decodeFromString(
                        PlaylistUpdateTaskPayload.serializer(),
                        task.payload ?: ""
                    )
                    val response = apiClient.updatePlaylistSongs(
                        playlistId = resolvedId,
                        songList = payload.songs
                    )
                    if (response != null && response.error == null) {
                        TaskOutcome.Success
                    } else {
                        TaskOutcome.TransientFailure(
                            "Sync failed at task: ${task.actionType} for id $resolvedId"
                        )
                    }
                }
                "PLAYLIST_DELETE" -> {
                    val resolvedId = resolvePlaylistTargetId(task.targetId, resolvedLocalPlaylists)
                        ?: return TaskOutcome.Success
                    val response = apiClient.deletePlaylist(playlistId = resolvedId)
                    if (response != null && response.error == null) {
                        TaskOutcome.Success
                    } else {
                        TaskOutcome.TransientFailure(
                            "Sync failed at task: ${task.actionType} for id $resolvedId"
                        )
                    }
                }
                "PLAYLIST_DETAILS_UPDATE" -> {
                    val resolvedId = resolvePlaylistTargetId(task.targetId, resolvedLocalPlaylists)
                        ?: return TaskOutcome.PermanentFailure(
                            "Could not resolve remote playlist ID for ${task.targetId}"
                        )
                    val payload = Json.decodeFromString(
                        PlaylistDetailsUpdatePayload.serializer(),
                        task.payload ?: ""
                    )
                    val response = apiClient.updatePlaylistDetails(
                        playlistId = resolvedId,
                        name = payload.name,
                        description = payload.description
                    )
                    if (response != null && response.error == null) {
                        if (task.targetId.startsWith(SyncRepository.LOCAL_PLAYLIST_TARGET_PREFIX)) {
                            resolvedLocalPlaylists[payload.name] = resolvedId
                            authSessionLock.withLock {
                                session.requireActive(secureStorage)
                                localDb.addPlaylistQueries.updatePlaylistId(
                                    playlistId = resolvedId,
                                    playlistName = payload.name,
                                )
                            }
                        }
                        TaskOutcome.Success
                    } else {
                        TaskOutcome.TransientFailure(
                            "Sync failed at task: ${task.actionType} for id $resolvedId"
                        )
                    }
                }
                else -> TaskOutcome.Success
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SerializationException) {
            TaskOutcome.PermanentFailure("Corrupt sync task payload: ${e.message}")
        } catch (e: IllegalArgumentException) {
            TaskOutcome.PermanentFailure("Invalid sync task payload: ${e.message}")
        } catch (e: ApiRequestException) {
            when {
                task.actionType == "FAVORITE" && e.statusCode == 409 -> TaskOutcome.Success
                task.actionType == "UNFAVORITE" && (e.statusCode == 404 || e.statusCode == 409) ->
                    TaskOutcome.Success
                task.actionType == "PLAYLIST_DELETE" && e.statusCode == 404 -> TaskOutcome.Success
                e.statusCode in 400..499 && e.statusCode !in RETRYABLE_4XX_STATUS_CODES ->
                    TaskOutcome.PermanentFailure(
                        "Permanent HTTP ${e.statusCode} for ${task.actionType} (${task.targetId}): ${e.message}"
                    )
                else -> TaskOutcome.TransientFailure(
                    "HTTP ${e.statusCode} for ${task.actionType} (${task.targetId}): ${e.message}"
                )
            }
        } catch (e: Exception) {
            TaskOutcome.TransientFailure(
                "Sync failed at task: ${task.actionType} for id ${task.targetId}: ${e.message ?: "unknown error"}"
            )
        }
    }

    private fun updateBaselineAfterSuccessfulMutation(
        userId: String,
        trackId: String,
        isFavorite: Boolean,
    ) {
        val initialized = localDb.favoriteSyncQueries
            .isFavoriteSyncInitialized(userId)
            .executeAsOne()
        if (!initialized) return

        if (isFavorite) {
            localDb.favoriteSyncQueries.insertFavoriteSyncBaseline(userId, trackId)
        } else {
            localDb.favoriteSyncQueries.deleteFavoriteSyncBaseline(userId, trackId)
        }
    }

    override suspend fun performInboundSync(userId: String) {
        try {
            val session = SyncSession.capture(secureStorage, userId)
            withContext(ioDispatcher + session) {
                // Serialize remote snapshots with outbound writes; local taps only use
                // the short database/session critical section below.
                val shouldDrainQueue = mutex.withLock { reconcileFavoriteSnapshot(userId) }
                if (shouldDrainQueue) {
                    triggerSync()
                    retryScheduler.scheduleRetry(0L)
                }
                syncRemotePlaylists(userId)
            }
        } catch (_: SyncSessionChanged) {
            // A completed response from an old session must never replace this library.
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Logger.e(e) { "Error in performInboundSync" }
            _syncState.value = SyncState.SyncFailed("Inbound sync failed: ${e.message}")
        }
    }

    private suspend fun reconcileFavoriteSnapshot(userId: String): Boolean {
        val remoteTrackIds = apiClient.getUserFavorites(userId)
            .filter {
                it.type.equals("SaveType.track", ignoreCase = true) ||
                    it.type.equals("track", ignoreCase = true)
            }
            .map { it.itemId }.toSet()
        val identities = localDb.favoriteSyncQueries.getFavoriteTrackIdentities(userId)
            .executeAsList().associate { it.remoteTrackId to it.publicTrackId }.toMutableMap()
        val cachedTracks = remoteTrackIds.mapNotNull(identities::get).distinct().chunked(500)
            .flatMap { localDb.getCustomPlaylistSongs(it) }.associateBy { it.id }
        val idsNeedingMetadata = favoriteRemoteIdsNeedingMetadata(
            remoteTrackIds, identities, cachedTracks.keys,
        )
        val fetchedTracks = apiClient.getFavoriteTrackDetailsByRemoteId(idsNeedingMetadata)
        val snapshotComplete = idsNeedingMetadata.all { it in fetchedTracks }
        fetchedTracks.forEach { (remoteId, track) -> identities[remoteId] = track.id }
        val session = currentCoroutineContext()[SyncSession]!!

        // Read the latest local state and pending intent only after network I/O.
        // Favorite edits use this same short lock and a database transaction.
        return authSessionLock.withLock {
            session.requireActive(secureStorage)
            localDb.transactionWithResult {
                for ((remoteId, track) in fetchedTracks) {
                    localDb.favoriteSyncQueries.upsertFavoriteTrackIdentity(userId, remoteId, track.id)
                }
                val remoteFavorites = remoteTrackIds.mapNotNull(identities::get).toSet()
                val localTracks = localDb.getFavoritePlaylist().associateBy { it.id }
                val pendingFavorites = localDb.syncQueueQueries.getPendingFavoriteTasks(userId)
                    .executeAsList().associate { it.targetId to (it.actionType == "FAVORITE") }
                val initialized = localDb.favoriteSyncQueries.isFavoriteSyncInitialized(userId).executeAsOne()
                val baseline = if (initialized) {
                    localDb.favoriteSyncQueries.getFavoriteSyncBaseline(userId).executeAsList().toSet()
                } else null
                val previousUser = localDb.favoriteSyncQueries.getActiveFavoriteSyncUser()
                    .executeAsOneOrNull()?.activeUserId

                // An unresolved remote ID may refer to any local favorite. Until it
                // resolves, do not infer deletions or uploads from its absence.
                val plan = buildFavoriteSyncPlan(
                    localFavorites = localTracks.keys,
                    remoteFavorites = if (snapshotComplete) remoteFavorites else remoteFavorites + localTracks.keys,
                    baselineFavorites = baseline,
                    pendingFavorites = pendingFavorites,
                    remoteAuthoritative = previousUser != null && previousUser != userId,
                )
                val tracksById = (cachedTracks + fetchedTracks.values.associateBy { it.id }).toMutableMap()
                // Pending favorites from a prior login may already have metadata
                // in Library even when they are not in the remote favorite set.
                pendingFavorites.keys.chunked(500).flatMap { localDb.getCustomPlaylistSongs(it) }
                    .forEach { if (it.id !in tracksById) tracksById[it.id] = it }
                val tracksToAdd = plan.addLocally.intersect(tracksById.keys)
                for (trackId in plan.removeLocally) {
                    val track = localTracks.getValue(trackId)
                    localDb.saveSongToFavorites(
                        track.id, track.title, track.user, track.songImgList, "Favorite", false,
                    )
                }
                for (trackId in tracksToAdd) {
                    val track = tracksById.getValue(trackId)
                    localDb.saveSongToFavorites(
                        track.id, track.title, track.user, track.songImgList, "Favorite", true,
                    )
                }

                // Keep explicit actions for unresolved IDs; an incomplete read
                // cannot acknowledge or cancel a user's pending write.
                val unresolvedPending = if (snapshotComplete) emptySet() else pendingFavorites.keys - remoteFavorites
                val normalizedIds = (pendingFavorites.keys + plan.favoriteRemotely +
                    plan.unfavoriteRemotely) - unresolvedPending
                for (trackId in normalizedIds) {
                    localDb.syncQueueQueries.deleteFavoriteTasksByTarget(userId, trackId)
                }
                for (trackId in plan.favoriteRemotely - unresolvedPending) insertFavoriteTask(userId, trackId, true)
                for (trackId in plan.unfavoriteRemotely - unresolvedPending) insertFavoriteTask(userId, trackId, false)

                val appliedCompleteSnapshot = snapshotComplete && tracksToAdd == plan.addLocally
                if (appliedCompleteSnapshot) {
                    localDb.favoriteSyncQueries.clearFavoriteSyncBaseline(userId)
                    plan.desiredFavorites.forEach {
                        localDb.favoriteSyncQueries.insertFavoriteSyncBaseline(userId, it)
                    }
                    localDb.favoriteSyncQueries.markFavoriteSyncInitialized(userId)
                    localDb.favoriteSyncQueries.setActiveFavoriteSyncUser(userId)
                }
                val pendingCount = localDb.syncQueueQueries.getPendingTasks(userId).executeAsList().size
                _syncState.value = when {
                    !appliedCompleteSnapshot -> SyncState.SyncFailed(
                        "Some favorite details are unavailable; they will be retried on the next sync",
                    )
                    pendingCount > 0 -> SyncState.Syncing(pendingCount)
                    else -> SyncState.Synced
                }
                pendingCount > 0
            }
        }
    }

    private suspend fun syncRemotePlaylists(userId: String) {
        val remotePlaylists = try {
            apiClient.getUserPlaylists(userId)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Logger.e(e) { "Error fetching user playlists" }
            return
        }
        val snapshots = remotePlaylists.chunked(3).flatMap { chunk ->
            coroutineScope {
                chunk.map { playlist ->
                    async {
                        try {
                            val response = apiClient.getResponse<com.rld.justlisten.datalayer.webservices.apis.playlistcalls.PlayListResponse>(
                                "/playlists/${playlist.id}/tracks"
                            )
                            playlist to response?.data.orEmpty()
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            Logger.e(e) { "Error syncing playlist ${playlist.id}" }
                            null
                        }
                    }
                }.awaitAll().filterNotNull()
            }
        }
        val session = currentCoroutineContext()[SyncSession]!!
        for ((playlist, tracks) in snapshots) {
            val playlistName = playlist.playlistTitle.ifBlank { playlist.title }
            if (playlistName.isBlank()) continue
            authSessionLock.withLock {
                session.requireActive(secureStorage)
                localDb.transaction {
                    val existingTrackIds = tracks
                        .map { it.id }
                        .distinct()
                        .chunked(SQLITE_BIND_CHUNK_SIZE)
                        .flatMap { chunk -> localDb.getCustomPlaylistSongs(chunk) }
                        .map { it.id }
                        .toSet()
                    for (track in tracks) {
                        if (track.id !in existingTrackIds) {
                            localDb.saveSongToFavorites(
                                id = track.id,
                                title = track.title,
                                user = track.user,
                                songImgList = track.songImgList,
                                playlistName = playlistName,
                                isFavorite = false,
                            )
                        }
                    }
                    localDb.updatePlaylistSongs(
                        playlistName = playlistName,
                        playlistDescription = null,
                        songList = tracks.map { it.id },
                        isRemote = true,
                        isPrivate = false,
                        playlistId = playlist.id,
                    )
                }
            }
        }
    }

    private fun insertFavoriteTask(userId: String, trackId: String, isFavorite: Boolean) {
        localDb.syncQueueQueries.insertTask(
            actionType = if (isFavorite) "FAVORITE" else "UNFAVORITE",
            targetId = trackId,
            userId = userId,
            payload = null,
            errorMessage = null,
            retryCount = 0,
        )
    }

    private companion object {
        const val SQLITE_BIND_CHUNK_SIZE = 500
        val RETRYABLE_4XX_STATUS_CODES = setOf(401, 408, 429)
    }
}
