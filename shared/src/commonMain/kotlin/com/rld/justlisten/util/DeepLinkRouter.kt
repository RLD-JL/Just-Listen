package com.rld.justlisten.util

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

data class JustListenDeepLink(
    val path: String,
    val parameters: Map<String, String>,
)

fun parseJustListenDeepLink(url: String): JustListenDeepLink? {
    val cleanUrl = url.substringBefore('#')

    if (cleanUrl.startsWith("https://justlisten.cloud/comments/", ignoreCase = true)) {
        val pathSegments = cleanUrl
            .substringAfter("https://justlisten.cloud/comments/", missingDelimiterValue = "")
            .substringBefore('?')
            .trim('/')
            .split('/')
            .filter(String::isNotBlank)
        val trackId = pathSegments.getOrNull(0) ?: return null
        if (pathSegments.size > 2) return null
        return JustListenDeepLink(
            path = "comments/share",
            parameters = buildMap {
                put("trackId", trackId)
                pathSegments.getOrNull(1)?.let { put("commentId", it) }
            },
        )
    }

    if (cleanUrl.startsWith("https://justlisten.cloud/track/", ignoreCase = true)) {
        val trackId = cleanUrl
            .substringAfter("https://justlisten.cloud/track/", missingDelimiterValue = "")
            .substringBefore('?')
            .trim('/')
        return trackId.takeIf { it.isNotBlank() }?.let {
            JustListenDeepLink(path = "track/share", parameters = mapOf("id" to it))
        }
    }

    if (cleanUrl.startsWith("https://justlisten.cloud/playlist/", ignoreCase = true)) {
        val afterPrefix = cleanUrl.substringAfter("https://justlisten.cloud/playlist/", missingDelimiterValue = "")
        val pathPart = afterPrefix.substringBefore('?').trim('/')
        val query = afterPrefix.substringAfter('?', missingDelimiterValue = "")
        val queryParams = parseQueryParameters(query)
        val data = queryParams["data"]
            ?: pathPart.substringAfter("import/", missingDelimiterValue = "").takeIf {
                pathPart.startsWith("import/", ignoreCase = true) && it.isNotBlank()
            }
        if (!data.isNullOrBlank()) {
            return JustListenDeepLink(path = "playlist/import", parameters = mapOf("data" to data))
        }
        val playlistId = pathPart.takeIf {
            it.isNotBlank() && !it.equals("import", ignoreCase = true) && !it.contains('/')
        }
        return playlistId?.let {
            JustListenDeepLink(path = "playlist/share", parameters = mapOf("id" to it))
        }
    }

    if (!cleanUrl.startsWith("justlisten://", ignoreCase = true)) return null

    val path = cleanUrl.substringAfter("justlisten://").substringBefore('?')
    val query = cleanUrl.substringAfter('?', missingDelimiterValue = "")
    val parameters = parseQueryParameters(query)
    return JustListenDeepLink(path = path, parameters = parameters)
}

private fun parseQueryParameters(query: String): Map<String, String> {
    if (query.isBlank()) return emptyMap()
    return query.split('&').mapNotNull { item ->
        val parts = item.split('=', limit = 2)
        parts.takeIf { it.size == 2 }?.let { it[0] to it[1] }
    }.toMap()
}

fun playlistShareUrl(encodedData: String): String =
    "https://justlisten.cloud/playlist/import?data=$encodedData"

fun publicPlaylistShareUrl(playlistId: String): String =
    "https://justlisten.cloud/playlist/$playlistId"

fun commentsShareUrl(trackId: String, commentId: String? = null): String = buildString {
    append("https://justlisten.cloud/comments/")
    append(trackId)
    if (!commentId.isNullOrBlank()) {
        append('/')
        append(commentId)
    }
}

object DeepLinkRouter {
    private val pendingDeepLinks = Channel<String>(capacity = Channel.BUFFERED)
    val deepLinkFlow = pendingDeepLinks.receiveAsFlow()

    fun handleDeepLink(url: String) {
        pendingDeepLinks.trySend(url)
    }
}
