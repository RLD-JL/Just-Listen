package com.rld.justlisten.datalayer.repositories

import com.rld.justlisten.datalayer.models.FollowNotificationUIModel
import com.rld.justlisten.datalayer.models.NotificationsResponse
import com.rld.justlisten.datalayer.webservices.ApiClient
import com.rld.justlisten.datalayer.webservices.apis.authcalls.getUserProfile
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

interface NotificationRepository {
    suspend fun getFollowNotifications(userId: String): List<FollowNotificationUIModel>
    suspend fun getFollowNotificationsPage(
        userId: String,
        limit: Int = DEFAULT_PAGE_LIMIT,
        timestamp: Long? = null,
    ): List<FollowNotificationUIModel> = getFollowNotifications(userId)

    companion object {
        const val DEFAULT_PAGE_LIMIT = 50
    }
}

class NotificationRepositoryImpl(
    private val apiClient: ApiClient
) : NotificationRepository {

    override suspend fun getFollowNotifications(userId: String): List<FollowNotificationUIModel> =
        getFollowNotificationsPage(userId, limit = NotificationRepository.DEFAULT_PAGE_LIMIT, timestamp = null)

    override suspend fun getFollowNotificationsPage(
        userId: String,
        limit: Int,
        timestamp: Long?,
    ): List<FollowNotificationUIModel> = coroutineScope {
        try {
            val encodedUserId = userId.encodeURLPathPart()
            val timestampParam = if (timestamp != null) "&timestamp=$timestamp" else ""
            val response: NotificationsResponse? =
                apiClient.getResponse("/notifications/$encodedUserId?types=follow&limit=$limit$timestampParam")
            val items = response?.data?.notifications ?: emptyList()

            val followActions = items.flatMap { it.actions }
            val followerIds = followActions.mapNotNull { it.data?.followerUserId }.distinct()

            val semaphore = Semaphore(4)
            val deferredProfiles = followerIds.map { id ->
                async {
                    semaphore.withPermit {
                        try {
                            apiClient.getUserProfile(id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null
                        }
                    }
                }
            }
            val profiles = deferredProfiles.awaitAll().filterNotNull()
            val profilesMap = profiles.associateBy { it.id }

            val uiModels = mutableListOf<FollowNotificationUIModel>()
            for (item in items) {
                for (action in item.actions) {
                    val actionData = action.data ?: continue
                    val profile = profilesMap[actionData.followerUserId] ?: continue

                    uiModels.add(
                        FollowNotificationUIModel(
                            followerId = profile.id,
                            followerName = profile.name,
                            followerHandle = profile.handle,
                            followerAvatar = profile.profilePicture?.image150 ?: "",
                            timestamp = action.timestamp.toLong(),
                            isSeen = item.isSeen,
                            isFollowingBack = profile.doesCurrentUserFollow
                        )
                    )
                }
            }
            uiModels.sortByDescending { it.timestamp }
            uiModels
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            co.touchlab.kermit.Logger.e(e) { "Error fetching follow notifications" }
            emptyList()
        }
    }
}
